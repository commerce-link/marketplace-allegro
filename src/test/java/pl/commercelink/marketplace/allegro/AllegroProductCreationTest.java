package pl.commercelink.marketplace.allegro;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pl.commercelink.marketplace.api.MarketplaceRateLimitedException;
import pl.commercelink.marketplace.api.ProductDraft;
import pl.commercelink.marketplace.api.ProductDraft.ParameterValue;
import pl.commercelink.marketplace.api.ProductStatus;
import pl.commercelink.marketplace.api.ProductSubmission;
import pl.commercelink.rest.client.HttpClientException;
import pl.commercelink.rest.client.RestApiWithRetry;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AllegroProductCreationTest {

    private static final String DUPLICATE_ID = "eb0b8f3c-1323-4c37-afd2-39bea139ec24";
    private static final String CREATED_ID = "f1bd0e4c-a5c5-473e-8b15-cd2bcbb1a4a6";

    private static final String UPLOAD_URL = "https://upload.example";
    private static final byte[] IMAGE = {1, 2, 3};

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    private RestApiWithRetry restApi;

    @Captor
    private ArgumentCaptor<Object> body;

    private AllegroProductCreation creation() {
        return new AllegroProductCreation(restApi, UPLOAD_URL);
    }

    private static String fixture(String name) throws IOException {
        try (var in = AllegroProductCreationTest.class.getResourceAsStream("/product-creation/" + name + ".json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private AllegroProductResponse product(String name) throws Exception {
        return objectMapper.readValue(fixture(name), AllegroProductResponse.class);
    }

    private static ProductDraft draft(String description) {
        return new ProductDraft("Zasilacz Testowy", "259437", description,
                List.of("https://a.allegroimg.allegrosandbox.pl/original/11b6e1/dbe5f48040379828c89753b2408f"),
                List.of(new ParameterValue("248914", List.of("248914_961879"), List.of()),
                        new ParameterValue("224017", List.of(), List.of("Test-X1"))));
    }

    private void whenSubmitThrows(int status, String responseBody) {
        when(restApi.postWithAuthRetry(eq("/sale/product-proposals"), any(), eq(AllegroProductResponse.class)))
                .thenThrow(new HttpClientException(status, responseBody));
    }

    @Test
    void submitSendsProposalWithValueIdsValuesImagesAndDescription() throws Exception {
        // given
        when(restApi.postWithAuthRetry(eq("/sale/product-proposals"), any(), eq(AllegroProductResponse.class)))
                .thenReturn(product("created-product"));

        // when
        creation().submit(draft("<p>Opis</p>"));

        // then
        verify(restApi).postWithAuthRetry(eq("/sale/product-proposals"), body.capture(), eq(AllegroProductResponse.class));
        JsonNode json = objectMapper.valueToTree(body.getValue());
        assertEquals("Zasilacz Testowy", json.get("name").asText());
        assertEquals("259437", json.at("/category/id").asText());
        assertEquals("pl-PL", json.get("language").asText());
        assertEquals("248914", json.at("/parameters/0/id").asText());
        assertEquals("248914_961879", json.at("/parameters/0/valuesIds/0").asText());
        assertFalse(json.at("/parameters/0").has("values"));
        assertEquals("224017", json.at("/parameters/1/id").asText());
        assertEquals("Test-X1", json.at("/parameters/1/values/0").asText());
        assertFalse(json.at("/parameters/1").has("valuesIds"));
        assertEquals("https://a.allegroimg.allegrosandbox.pl/original/11b6e1/dbe5f48040379828c89753b2408f",
                json.at("/images/0/url").asText());
        assertEquals("TEXT", json.at("/description/sections/0/items/0/type").asText());
        assertEquals("<p>Opis</p>", json.at("/description/sections/0/items/0/content").asText());
    }

    @Test
    void submitOmitsDescriptionWhenThereIsNone() throws Exception {
        // given
        when(restApi.postWithAuthRetry(eq("/sale/product-proposals"), any(), eq(AllegroProductResponse.class)))
                .thenReturn(product("created-product"));

        // when
        creation().submit(draft(null));

        // then
        verify(restApi).postWithAuthRetry(eq("/sale/product-proposals"), body.capture(), eq(AllegroProductResponse.class));
        JsonNode json = objectMapper.valueToTree(body.getValue());
        assertFalse(json.has("description"));
        assertEquals("pl-PL", json.get("language").asText());
    }

    @Test
    void submitMapsCreatedToSubmitted() throws Exception {
        // given
        when(restApi.postWithAuthRetry(eq("/sale/product-proposals"), any(), eq(AllegroProductResponse.class)))
                .thenReturn(product("created-product"));

        // when
        ProductSubmission result = creation().submit(draft("<p>Opis</p>"));

        // then
        assertEquals(new ProductSubmission.Submitted(CREATED_ID), result);
    }

    @Test
    void submitMapsDuplicateToExistingProductWithItsEans() throws Exception {
        // given
        whenSubmitThrows(409, fixture("duplicate"));
        when(restApi.fetchWithAuthRetry("/sale/products/" + DUPLICATE_ID, Map.of(), AllegroProductResponse.class))
                .thenReturn(product("created-product"));

        // when
        ProductSubmission result = creation().submit(draft("<p>Opis</p>"));

        // then: the id comes from the 409, not from the follow-up body (which carries CREATED_ID)
        assertEquals(new ProductSubmission.Duplicate(DUPLICATE_ID, List.of("5900975365096")), result);
    }

    @Test
    void submitMapsValidationErrorsToRejectedWithUserMessages() throws Exception {
        // given
        whenSubmitThrows(422, fixture("missing-parameter"));

        // when
        ProductSubmission missing = creation().submit(draft("<p>Opis</p>"));
        whenSubmitThrows(422, fixture("image-320"));
        ProductSubmission image = creation().submit(draft("<p>Opis</p>"));

        // then
        assertEquals(new ProductSubmission.Rejected(List.of(
                "Nie można stworzyć produktu bez podania poprawnych wartości wszystkich parametrów wymaganych: [Kod producenta]")),
                missing);
        assertEquals(new ProductSubmission.Rejected(List.of(
                "Żadne ze zdjęć nie spełnia wymagań do stworzenia produktu: niektóre zdjęcia są za małe (dłuższy bok min. 400px)")),
                image);
    }

    @Test
    void submitFallsBackToMessageWhenUserMessageIsMissing() {
        // given
        whenSubmitThrows(400, "{\"errors\":[{\"code\":\"X\",\"message\":\"Bad thing\"}]}");

        // when
        ProductSubmission result = creation().submit(draft("<p>Opis</p>"));

        // then
        assertEquals(new ProductSubmission.Rejected(List.of("Bad thing")), result);
    }

    @Test
    void submitThrowsRateLimitedOn429() {
        // given
        whenSubmitThrows(429, "too many requests");

        // when
        MarketplaceRateLimitedException e = assertThrows(MarketplaceRateLimitedException.class,
                () -> creation().submit(draft("<p>Opis</p>")));

        // then
        assertEquals(Duration.ofSeconds(60), e.retryAfter());
    }

    @Test
    void submitPropagatesServerErrorAsUnknownOutcome() {
        // given
        whenSubmitThrows(500, "boom");

        // when / then
        HttpClientException e = assertThrows(HttpClientException.class, () -> creation().submit(draft("<p>Opis</p>")));
        assertEquals(500, e.getStatusCode());
    }

    @Test
    void uploadImageSendsBytesToUploadHostAndReturnsAllegroAddress() throws Exception {
        // given
        when(restApi.postFileWithAuthRetry(eq(UPLOAD_URL + "/sale/images"), eq(IMAGE), eq("image/webp"), eq(AllegroImageResponse.class)))
                .thenReturn(objectMapper.readValue(fixture("image-uploaded"), AllegroImageResponse.class));

        // when
        Optional<String> result = creation().uploadImage(IMAGE, "image/webp");

        // then
        assertEquals(Optional.of("https://a.allegroimg.allegrosandbox.pl/original/117ca5/52c78348450cba98e484ffa2bb2e"), result);
    }

    @ParameterizedTest
    @ValueSource(ints = {413, 415, 422})
    void uploadImageIsEmptyWhenAllegroRefusesFile(int status) {
        // given
        whenUploadThrows(status, "refused");

        // when
        Optional<String> result = creation().uploadImage(IMAGE, "image/png");

        // then
        assertTrue(result.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 403, 404, 405, 500})
    void uploadImageRethrowsRefusalsThatAreNotAboutTheFile(int status) {
        // given
        whenUploadThrows(status, "not about the file");

        // when / then
        HttpClientException e = assertThrows(HttpClientException.class, () -> creation().uploadImage(IMAGE, "image/png"));
        assertEquals(status, e.getStatusCode());
    }

    @Test
    void uploadImagePropagatesUnauthorized() {
        // given
        whenUploadThrows(401, "expired");

        // when / then
        assertThrows(HttpClientException.class, () -> creation().uploadImage(IMAGE, "image/png"));
    }

    @Test
    void uploadImagePropagatesServerError() {
        // given
        whenUploadThrows(503, "unavailable");

        // when / then
        HttpClientException e = assertThrows(HttpClientException.class, () -> creation().uploadImage(IMAGE, "image/png"));
        assertEquals(503, e.getStatusCode());
    }

    @Test
    void uploadImageThrowsRateLimitedOn429() {
        // given
        whenUploadThrows(429, "too many requests");

        // when / then
        assertThrows(MarketplaceRateLimitedException.class, () -> creation().uploadImage(IMAGE, "image/png"));
    }

    private void whenUploadThrows(int status, String body) {
        when(restApi.postFileWithAuthRetry(eq(UPLOAD_URL + "/sale/images"), any(), any(), eq(AllegroImageResponse.class)))
                .thenThrow(new HttpClientException(status, body));
    }

    @Test
    void statusMapsProposedListedAndNotFound() throws Exception {
        // given
        when(restApi.fetchWithAuthRetry("/sale/products/proposed", Map.of(), AllegroProductResponse.class))
                .thenReturn(product("created-product"));
        when(restApi.fetchWithAuthRetry("/sale/products/listed", Map.of(), AllegroProductResponse.class))
                .thenReturn(product("listed-product"));
        when(restApi.fetchWithAuthRetry("/sale/products/gone", Map.of(), AllegroProductResponse.class))
                .thenThrow(new HttpClientException(404, "{\"errors\":[{\"code\":\"ProductNotFound\"}]}"));

        // when / then
        assertEquals(ProductStatus.State.PENDING, creation().status("proposed").state());
        assertEquals(ProductStatus.State.LISTED, creation().status("listed").state());
        assertEquals(new ProductStatus(ProductStatus.State.NOT_FOUND, null), creation().status("gone"));
    }

    @Test
    void statusReturnsTheIdAllegroAnswersWith() throws Exception {
        // given: a merged duplicate answers with another product
        when(restApi.fetchWithAuthRetry("/sale/products/old-id", Map.of(), AllegroProductResponse.class))
                .thenReturn(product("listed-product"));

        // when
        ProductStatus status = creation().status("old-id");

        // then
        assertEquals(new ProductStatus(ProductStatus.State.LISTED, "0a1b2c3d-merged-product-id"), status);
    }

    @Test
    void statusKeepsUnknownPublicationStatesPending() throws Exception {
        // given
        AllegroProductResponse unknown = objectMapper.readValue(
                "{\"id\":\"p\",\"publication\":{\"status\":\"SUSPENDED\"}}", AllegroProductResponse.class);
        when(restApi.fetchWithAuthRetry("/sale/products/p", Map.of(), AllegroProductResponse.class)).thenReturn(unknown);

        // when / then
        assertEquals(ProductStatus.State.PENDING, creation().status("p").state());
    }

    @Test
    void statusThrowsRateLimitedOn429() {
        // given
        when(restApi.fetchWithAuthRetry("/sale/products/p", Map.of(), AllegroProductResponse.class))
                .thenThrow(new HttpClientException(429, "too many requests"));

        // when / then
        assertThrows(MarketplaceRateLimitedException.class, () -> creation().status("p"));
    }

    @Test
    void submitRejectsConflictWithoutExistingProductId() {
        // given
        whenSubmitThrows(409, "{\"errors\":[{\"code\":\"ProductDuplicate\",\"message\":\"An error\",\"metadata\":{}}]}");

        // when
        ProductSubmission result = creation().submit(draft("<p>Opis</p>"));

        // then
        assertEquals(new ProductSubmission.Rejected(List.of("HTTP 409")), result);
    }

    @Test
    void submitRejectsConflictWithItsUserMessageWhenTheExistingProductIsGone() throws Exception {
        // given
        whenSubmitThrows(409, fixture("duplicate"));
        when(restApi.fetchWithAuthRetry("/sale/products/" + DUPLICATE_ID, Map.of(), AllegroProductResponse.class))
                .thenThrow(new HttpClientException(404, "not found"));

        // when
        ProductSubmission result = creation().submit(draft("<p>Opis</p>"));

        // then
        assertEquals(new ProductSubmission.Rejected(
                List.of("Produkt z takimi danymi już istnieje. Skontaktuj się z autorem aplikacji.")), result);
    }

    @Test
    void submitPropagatesOtherDuplicateLookupErrors() throws Exception {
        // given
        whenSubmitThrows(409, fixture("duplicate"));
        when(restApi.fetchWithAuthRetry("/sale/products/" + DUPLICATE_ID, Map.of(), AllegroProductResponse.class))
                .thenThrow(new HttpClientException(500, "boom"));

        // when / then
        assertEquals(500, assertThrows(HttpClientException.class, () -> creation().submit(draft("<p>Opis</p>"))).getStatusCode());
    }

    @Test
    void submitReportsHttpStatusWhenValidationBodyHasNoErrors() {
        // given
        whenSubmitThrows(422, "<html>gateway said no</html>");

        // when
        ProductSubmission result = creation().submit(draft("<p>Opis</p>"));

        // then: the seller does not get the gateway's page
        assertEquals(new ProductSubmission.Rejected(List.of("HTTP 422")), result);
    }

    @Test
    void submitPropagatesForbidden() {
        // given: e.g. a blocked account, which is no fault of the product's data
        whenSubmitThrows(403, "{\"errors\":[{\"code\":\"AccessDenied\"}]}");

        // when / then
        assertEquals(403, assertThrows(HttpClientException.class, () -> creation().submit(draft("<p>Opis</p>"))).getStatusCode());
    }

    @Test
    void submitReportsHttpStatusWhenValidationBodyIsNull() {
        // given
        whenSubmitThrows(422, null);

        // when
        ProductSubmission result = creation().submit(draft("<p>Opis</p>"));

        // then
        assertEquals(new ProductSubmission.Rejected(List.of("HTTP 422")), result);
    }

    @Test
    void submitPropagatesUnauthorized() {
        // given
        whenSubmitThrows(401, "expired");

        // when / then
        assertEquals(401, assertThrows(HttpClientException.class, () -> creation().submit(draft("<p>Opis</p>"))).getStatusCode());
    }

    @Test
    void submitThrowsRateLimitedWhenDuplicateLookupIsThrottled() throws Exception {
        // given
        whenSubmitThrows(409, fixture("duplicate"));
        when(restApi.fetchWithAuthRetry("/sale/products/" + DUPLICATE_ID, Map.of(), AllegroProductResponse.class))
                .thenThrow(new HttpClientException(429, "too many requests"));

        // when / then
        assertThrows(MarketplaceRateLimitedException.class, () -> creation().submit(draft("<p>Opis</p>")));
    }
}
