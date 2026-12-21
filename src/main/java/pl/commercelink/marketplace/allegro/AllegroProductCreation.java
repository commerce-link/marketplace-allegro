package pl.commercelink.marketplace.allegro;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import pl.commercelink.marketplace.api.MarketplaceProductCreation;
import pl.commercelink.marketplace.api.MarketplaceRateLimitedException;
import pl.commercelink.marketplace.api.ProductDraft;
import pl.commercelink.marketplace.api.ProductStatus;
import pl.commercelink.marketplace.api.ProductSubmission;
import pl.commercelink.rest.client.HttpClientException;
import pl.commercelink.rest.client.RestApiWithRetry;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

class AllegroProductCreation implements MarketplaceProductCreation {

    private static final System.Logger LOGGER = System.getLogger(AllegroProductCreation.class.getName());

    private static final String STATUS_PROPOSED = "PROPOSED";
    private static final String STATUS_LISTED = "LISTED";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RestApiWithRetry restApi;
    private final String uploadUrl;

    AllegroProductCreation(RestApiWithRetry restApi, String uploadUrl) {
        this.restApi = restApi;
        this.uploadUrl = uploadUrl;
    }

    @Override
    public Optional<String> uploadImage(byte[] content, String contentType) {
        try {
            AllegroImageResponse response = restApi.postFileWithAuthRetry(
                    uploadUrl + "/sale/images", content, contentType, AllegroImageResponse.class);
            return Optional.ofNullable(response.location());
        } catch (HttpClientException e) {
            int status = e.getStatusCode();
            if (status == 429) {
                throw rateLimited();
            }
            // Only these statuses say something about the file itself (too big, unsupported type, unprocessable).
            // Anything else (400, 403, 404, 405, 5xx) is about the account, scope or URL, so it must reach the caller
            // as a target error instead of making every image look refused; 401 was already renewed by RestApiWithRetry.
            if (status != 413 && status != 415 && status != 422) {
                throw e;
            }
            LOGGER.log(System.Logger.Level.WARNING, "Allegro refused image ({0}, {1} bytes): HTTP {2} {3}",
                    contentType, content.length, status, e.getResponseBody());
            return Optional.empty();
        }
    }

    @Override
    public ProductSubmission submit(ProductDraft draft) {
        try {
            AllegroProductResponse created = restApi.postWithAuthRetry(
                    "/sale/product-proposals", AllegroProductProposalRequest.from(draft), AllegroProductResponse.class);
            return new ProductSubmission.Submitted(created.id());
        } catch (HttpClientException e) {
            return switch (e.getStatusCode()) {
                case 409 -> duplicate(e);
                case 400, 422 -> new ProductSubmission.Rejected(messages(e));
                case 429 -> throw rateLimited();
                default -> throw e;
            };
        }
    }

    @Override
    public ProductStatus status(String productId) {
        try {
            AllegroProductResponse product = restApi.fetchWithAuthRetry(
                    "/sale/products/" + productId, Map.of(), AllegroProductResponse.class);
            if (STATUS_LISTED.equals(product.publicationStatus())) {
                return new ProductStatus(ProductStatus.State.LISTED, product.id());
            }
            if (!STATUS_PROPOSED.equals(product.publicationStatus())) {
                LOGGER.log(System.Logger.Level.WARNING, "Allegro product {0} has unexpected publication status {1}",
                        productId, product.publicationStatus());
            }
            return new ProductStatus(ProductStatus.State.PENDING, null);
        } catch (HttpClientException e) {
            if (e.getStatusCode() == 404) {
                return new ProductStatus(ProductStatus.State.NOT_FOUND, null);
            }
            if (e.getStatusCode() == 429) {
                throw rateLimited();
            }
            throw e;
        }
    }

    // Allegro answers 409 only once the existing product is indexed; before that a repeated EAN creates a new product.
    // A 409 proves nothing was created, so a conflict that names no readable product is a plain refusal.
    private ProductSubmission duplicate(HttpClientException conflict) {
        String existingId = firstError(conflict).path("metadata").path("existingProductId").asText(null);
        if (existingId == null) {
            return new ProductSubmission.Rejected(userMessages(conflict));
        }
        AllegroProductResponse existing;
        try {
            existing = restApi.fetchWithAuthRetry(
                    "/sale/products/" + existingId, Map.of(), AllegroProductResponse.class);
        } catch (HttpClientException e) {
            return switch (e.getStatusCode()) {
                case 404 -> new ProductSubmission.Rejected(userMessages(conflict));
                // Safe to retry for the same reason
                case 429 -> throw rateLimited();
                default -> throw e;
            };
        }
        return new ProductSubmission.Duplicate(existingId, existing.eans());
    }

    private List<String> userMessages(HttpClientException e) {
        List<String> messages = new ArrayList<>();
        for (JsonNode error : errors(e)) {
            String userMessage = error.path("userMessage").asText(null);
            if (userMessage != null) {
                messages.add(userMessage);
            }
        }
        return messages.isEmpty() ? List.of("HTTP " + e.getStatusCode()) : messages;
    }

    private List<String> messages(HttpClientException e) {
        List<String> messages = new ArrayList<>();
        for (JsonNode error : errors(e)) {
            String userMessage = error.path("userMessage").asText(null);
            String message = userMessage != null ? userMessage : error.path("message").asText(null);
            if (message != null) {
                messages.add(message);
            }
        }
        if (!messages.isEmpty()) {
            return messages;
        }
        // The seller sees the messages: a body without Allegro's errors (e.g. a gateway's page) goes to the log only
        LOGGER.log(System.Logger.Level.WARNING, "Allegro refused a product proposal: HTTP {0} {1}",
                e.getStatusCode(), e.getResponseBody());
        return List.of("HTTP " + e.getStatusCode());
    }

    private JsonNode firstError(HttpClientException e) {
        return errors(e).path(0);
    }

    private JsonNode errors(HttpClientException e) {
        try {
            return objectMapper.readTree(e.getResponseBody()).path("errors");
        } catch (IOException | RuntimeException ignored) {
            return objectMapper.missingNode();
        }
    }

    private static MarketplaceRateLimitedException rateLimited() {
        return new MarketplaceRateLimitedException(AllegroOffersListing.RATE_LIMIT_RETRY_AFTER);
    }
}
