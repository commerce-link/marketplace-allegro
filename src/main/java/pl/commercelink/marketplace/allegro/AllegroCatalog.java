package pl.commercelink.marketplace.allegro;

import pl.commercelink.marketplace.api.CatalogProduct;
import pl.commercelink.marketplace.api.CategorySuggestion;
import pl.commercelink.marketplace.api.ContentRules;
import pl.commercelink.marketplace.api.DictionaryValue;
import pl.commercelink.marketplace.api.MarketplaceCatalog;
import pl.commercelink.marketplace.api.MarketplaceCategoryNotFoundException;
import pl.commercelink.marketplace.api.MarketplaceRateLimitedException;
import pl.commercelink.marketplace.api.ProductParameter;
import pl.commercelink.rest.client.HttpClientException;
import pl.commercelink.rest.client.RestApiWithRetry;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

class AllegroCatalog implements MarketplaceCatalog {

    // Measured in the sandbox on 2026-12-14; the Allegro API does not publish these limits
    private static final int MAX_NAME_LENGTH = 75;
    // An offer description over 40 000 bytes is rejected with DESCRIPTION_TOO_LONG; a catalog product takes far more
    private static final int MAX_DESCRIPTION_BYTES = 40_000;
    private static final ContentRules CONTENT_RULES = new ContentRules(
            400, AllegroOfferExport.MAX_OFFER_IMAGES, MAX_NAME_LENGTH, Set.of("h1", "h2", "p", "ul", "ol", "li", "b"),
            MAX_DESCRIPTION_BYTES);

    private final RestApiWithRetry restApi;
    private final AllegroCatalogProducts products;

    AllegroCatalog(RestApiWithRetry restApi) {
        this.restApi = restApi;
        this.products = new AllegroCatalogProducts(restApi);
    }

    @Override
    public Optional<CatalogProduct> findByEan(String ean) {
        return call(() -> products.search(ean))
                .map(p -> new CatalogProduct(p.id(), p.name(), p.category().id()));
    }

    @Override
    public List<CategorySuggestion> suggestCategories(String productName) {
        AllegroMatchingCategoriesResponse response = call(() -> restApi.fetchWithAuthRetry(
                "/sale/matching-categories", Map.of("name", truncated(productName)), AllegroMatchingCategoriesResponse.class));
        if (response.matchingCategories() == null) {
            return List.of();
        }
        return response.matchingCategories().stream()
                .map(category -> new CategorySuggestion(category.id(), path(category)))
                .toList();
    }

    @Override
    public List<ProductParameter> productParameters(String categoryId) {
        AllegroCategoryParametersResponse response;
        try {
            response = call(() -> restApi.fetchWithAuthRetry(
                    "/sale/categories/" + categoryId + "/parameters", Map.of(), AllegroCategoryParametersResponse.class));
        } catch (HttpClientException e) {
            if (e.getStatusCode() == 404) {
                throw new MarketplaceCategoryNotFoundException(categoryId);
            }
            throw e;
        }
        if (response.parameters() == null) {
            return List.of();
        }
        return response.parameters().stream()
                .filter(parameter -> parameter.options() != null && parameter.options().describesProduct())
                .map(AllegroCatalog::toProductParameter)
                .toList();
    }

    @Override
    public ContentRules contentRules() {
        return CONTENT_RULES;
    }

    // Longer names are not rejected: /sale/matching-categories answers 200 with no categories at all
    private static String truncated(String productName) {
        return productName.length() <= MAX_NAME_LENGTH ? productName : productName.substring(0, MAX_NAME_LENGTH);
    }

    private static String path(AllegroMatchingCategoriesResponse.MatchingCategory leaf) {
        List<String> names = new ArrayList<>();
        for (var category = leaf; category != null; category = category.parent()) {
            names.add(0, category.name());
        }
        return String.join(" > ", names);
    }

    private static ProductParameter toProductParameter(AllegroCategoryParametersResponse.CategoryParameter parameter) {
        List<DictionaryValue> values = parameter.dictionary() == null ? List.of()
                : parameter.dictionary().stream().map(entry -> new DictionaryValue(entry.id(), entry.value())).toList();
        var restrictions = parameter.restrictions();
        return new ProductParameter(parameter.id(), parameter.name(), type(parameter.type()),
                parameter.requiredForProduct(), parameter.unit(), values,
                parameter.options().customValuesEnabled(),
                restrictions == null ? null : restrictions.min(),
                restrictions == null ? null : restrictions.max(),
                restrictions != null && restrictions.multipleChoices(),
                restrictions == null ? null : restrictions.maxLength(),
                restrictions == null ? null : restrictions.precision());
    }

    private static ProductParameter.Type type(String allegroType) {
        if (allegroType == null) {
            throw new IllegalStateException("Unknown Allegro parameter type: null");
        }
        try {
            return ProductParameter.Type.valueOf(allegroType.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Unknown Allegro parameter type: " + allegroType);
        }
    }

    private <T> T call(Supplier<T> request) {
        try {
            return request.get();
        } catch (HttpClientException e) {
            if (e.getStatusCode() == 429) {
                throw new MarketplaceRateLimitedException(AllegroOffersListing.RATE_LIMIT_RETRY_AFTER);
            }
            throw e;
        }
    }
}
