package pl.commercelink.marketplace.allegro;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pl.commercelink.marketplace.api.CatalogProduct;
import pl.commercelink.marketplace.api.CategorySuggestion;
import pl.commercelink.marketplace.api.ContentRules;
import pl.commercelink.marketplace.api.DictionaryValue;
import pl.commercelink.marketplace.api.MarketplaceCategoryNotFoundException;
import pl.commercelink.marketplace.api.MarketplaceRateLimitedException;
import pl.commercelink.marketplace.api.ProductParameter;
import pl.commercelink.rest.client.HttpClientException;
import pl.commercelink.rest.client.RestApiWithRetry;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AllegroCatalogTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    private RestApiWithRetry restApi;

    private void stubSearch(String json) throws Exception {
        when(restApi.fetchWithAuthRetry(eq("/sale/products"), anyMap(), eq(AllegroProductsResponse.class)))
                .thenReturn(objectMapper.readValue(json, AllegroProductsResponse.class));
    }

    private void stubParameters(String parametersJson) throws Exception {
        when(restApi.fetchWithAuthRetry(eq("/sale/categories/259437/parameters"), anyMap(),
                eq(AllegroCategoryParametersResponse.class)))
                .thenReturn(objectMapper.readValue("{\"parameters\":[" + parametersJson + "]}",
                        AllegroCategoryParametersResponse.class));
    }

    private ProductParameter onlyParameter(String parameterJson) throws Exception {
        stubParameters(parameterJson);
        List<ProductParameter> parameters = new AllegroCatalog(restApi).productParameters("259437");
        assertEquals(1, parameters.size());
        return parameters.get(0);
    }

    private static final String POWER = """
            {"id":"18109","name":"Moc zasilacza","type":"integer","required":true,"requiredForProduct":true,
             "unit":"W","options":{"describesProduct":true,"customValuesEnabled":false},
             "restrictions":{"min":0,"max":10000,"range":false}}
            """;

    @Captor
    private ArgumentCaptor<Map<String, String>> params;

    @Test
    void findsCatalogProductByEan() throws Exception {
        // given
        stubSearch("""
                {"products":[{"id":"8af80678","name":"Zasilacze Liteon",
                  "category":{"id":"259437","path":[{"id":"2","name":"Komputery"}]}}]}
                """);

        // when
        Optional<CatalogProduct> result = new AllegroCatalog(restApi).findByEan("4064061303452");

        // then
        assertEquals(Optional.of(new CatalogProduct("8af80678", "Zasilacze Liteon", "259437")), result);
        verify(restApi, never()).fetchWithAuthRetry(startsWith("/sale/products/"), anyMap(), any());
    }

    @Test
    void findByEanIsEmptyForUnknownEan() throws Exception {
        // given
        stubSearch("{\"products\":[]}");

        // when
        Optional<CatalogProduct> result = new AllegroCatalog(restApi).findByEan("0000000000000");

        // then
        assertTrue(result.isEmpty());
    }

    @Test
    void suggestionPathRunsFromRootToLeaf() throws Exception {
        // given
        String json = """
                {"matchingCategories":[{"id":"259437","name":"Zasilacze",
                  "parent":{"id":"4226","name":"Podzespoły komputerowe",
                    "parent":{"id":"2","name":"Komputery",
                      "parent":{"id":"42540aec","name":"Elektronika","parent":null}}}}]}
                """;
        when(restApi.fetchWithAuthRetry(eq("/sale/matching-categories"), anyMap(),
                eq(AllegroMatchingCategoriesResponse.class)))
                .thenReturn(objectMapper.readValue(json, AllegroMatchingCategoriesResponse.class));

        // when
        List<CategorySuggestion> result = new AllegroCatalog(restApi).suggestCategories("Zasilacz Corsair RM650e");

        // then
        assertEquals(List.of(new CategorySuggestion("259437",
                "Elektronika > Komputery > Podzespoły komputerowe > Zasilacze")), result);
        verify(restApi).fetchWithAuthRetry(eq("/sale/matching-categories"), params.capture(),
                eq(AllegroMatchingCategoriesResponse.class));
        assertEquals(Map.of("name", "Zasilacz Corsair RM650e"), params.getValue());
    }

    @Test
    void truncatesLongNameToAllegroLimit() throws Exception {
        // given
        String longName = "x".repeat(76) + " tail";
        when(restApi.fetchWithAuthRetry(eq("/sale/matching-categories"), anyMap(),
                eq(AllegroMatchingCategoriesResponse.class)))
                .thenReturn(objectMapper.readValue("{\"matchingCategories\":[]}", AllegroMatchingCategoriesResponse.class));

        // when
        new AllegroCatalog(restApi).suggestCategories(longName);

        // then
        verify(restApi).fetchWithAuthRetry(eq("/sale/matching-categories"), params.capture(),
                eq(AllegroMatchingCategoriesResponse.class));
        assertEquals(Map.of("name", "x".repeat(75)), params.getValue());
    }

    @Test
    void keepsOnlyParametersDescribingTheProduct() throws Exception {
        // given
        stubParameters("""
                {"id":"11323","name":"Stan","type":"dictionary","required":true,"requiredForProduct":false,
                 "options":{"describesProduct":false,"customValuesEnabled":false},
                 "dictionary":[{"id":"11323_1","value":"Nowy"}]},
                """ + POWER);

        // when
        List<ProductParameter> result = new AllegroCatalog(restApi).productParameters("259437");

        // then
        assertEquals(List.of("18109"), result.stream().map(ProductParameter::id).toList());
    }

    @Test
    void mapsParameterRequiredForProductAsRequired() throws Exception {
        // given
        String json = """
                {"id":"215594","name":"Certyfikat","type":"dictionary","required":true,"requiredForProduct":false,
                 "options":{"describesProduct":true,"customValuesEnabled":false}}
                """;

        // when
        ProductParameter parameter = onlyParameter(json);

        // then
        assertFalse(parameter.required());
        assertTrue(onlyParameter(POWER).required());
    }

    @Test
    void mapsDictionaryUnitAndDecimalRange() throws Exception {
        // given
        String dictionary = """
                {"id":"215594","name":"Certyfikat","type":"dictionary","requiredForProduct":false,
                 "options":{"describesProduct":true,"customValuesEnabled":true},
                 "dictionary":[{"id":"215594_270734","value":"80 PLUS","dependsOnValueIds":[]},
                               {"id":"215594_270738","value":"80 PLUS Bronze"}],
                 "restrictions":{"multipleChoices":false}}
                """;
        String weight = """
                {"id":"17448","name":"Waga","type":"float","requiredForProduct":false,"unit":"kg",
                 "options":{"describesProduct":true,"customValuesEnabled":false},
                 "restrictions":{"min":0.5,"max":1000000.0,"range":false,"precision":3}}
                """;

        // when
        ProductParameter certificate = onlyParameter(dictionary);
        ProductParameter weightParameter = onlyParameter(weight);

        // then
        assertEquals(ProductParameter.Type.DICTIONARY, certificate.type());
        assertEquals(List.of(new DictionaryValue("215594_270734", "80 PLUS"),
                new DictionaryValue("215594_270738", "80 PLUS Bronze")), certificate.values());
        assertTrue(certificate.customValuesAllowed());
        assertEquals(ProductParameter.Type.FLOAT, weightParameter.type());
        assertEquals("kg", weightParameter.unit());
        assertEquals(0, new BigDecimal("0.5").compareTo(weightParameter.min()));
        assertEquals(0, new BigDecimal("1000000").compareTo(weightParameter.max()));
    }

    @Test
    void parameterWithoutDictionaryOrRestrictionsParses() throws Exception {
        // given
        String json = """
                {"id":"224017","name":"Kod producenta","type":"string","requiredForProduct":true,
                 "options":{"describesProduct":true,"customValuesEnabled":false}}
                """;

        // when
        ProductParameter parameter = onlyParameter(json);

        // then
        assertEquals(ProductParameter.Type.STRING, parameter.type());
        assertEquals(List.of(), parameter.values());
        assertNull(parameter.min());
        assertNull(parameter.max());
        assertNull(parameter.unit());
    }

    @Test
    void readsMultipleChoices() throws Exception {
        // given
        String json = """
                {"id":"1","name":"Parametr","type":"string","requiredForProduct":false,
                 "options":{"describesProduct":true,"customValuesEnabled":false},
                 "restrictions":{"multipleChoices":true}}
                """;

        // when
        ProductParameter parameter = onlyParameter(json);

        // then
        assertTrue(parameter.multipleChoices());
    }

    @Test
    void readsMaxLength() throws Exception {
        // given
        String json = """
                {"id":"1","name":"Parametr","type":"string","requiredForProduct":false,
                 "options":{"describesProduct":true,"customValuesEnabled":false},
                 "restrictions":{"maxLength":50}}
                """;

        // when
        ProductParameter parameter = onlyParameter(json);

        // then
        assertEquals(50, parameter.maxLength());
    }

    @Test
    void readsPrecision() throws Exception {
        // given
        String json = """
                {"id":"1","name":"Parametr","type":"string","requiredForProduct":false,
                 "options":{"describesProduct":true,"customValuesEnabled":false},
                 "restrictions":{"precision":2}}
                """;

        // when
        ProductParameter parameter = onlyParameter(json);

        // then
        assertEquals(2, parameter.precision());
    }

    @Test
    void parameterWithoutRestrictionsHasNoLimits() throws Exception {
        // given
        String json = """
                {"id":"1","name":"Parametr","type":"string","requiredForProduct":false,
                 "options":{"describesProduct":true,"customValuesEnabled":false}}
                """;

        // when
        ProductParameter parameter = onlyParameter(json);

        // then
        assertFalse(parameter.multipleChoices());
        assertNull(parameter.maxLength());
        assertNull(parameter.precision());
    }

    @Test
    void unknownParameterTypeFailsLoudly() throws Exception {
        // given
        stubParameters("""
                {"id":"1","name":"Data","type":"date","requiredForProduct":false,
                 "options":{"describesProduct":true,"customValuesEnabled":false}}
                """);

        // when
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> new AllegroCatalog(restApi).productParameters("259437"));

        // then
        assertEquals("Unknown Allegro parameter type: date", e.getMessage());
    }

    @Test
    void contentRulesLimitDescriptionTo40000Bytes() {
        // when
        ContentRules rules = new AllegroCatalog(restApi).contentRules();

        // then
        assertEquals(new ContentRules(400, 16, 75, Set.of("h1", "h2", "p", "ul", "ol", "li", "b"), 40_000), rules);
    }

    @Test
    void productParametersOfUnknownCategoryThrowCategoryNotFound() {
        // given
        when(restApi.fetchWithAuthRetry(eq("/sale/categories/999/parameters"), anyMap(),
                eq(AllegroCategoryParametersResponse.class)))
                .thenThrow(new HttpClientException(404, "{\"errors\":[{\"code\":\"CategoryNotFound\"}]}"));

        // when
        MarketplaceCategoryNotFoundException e = assertThrows(MarketplaceCategoryNotFoundException.class,
                () -> new AllegroCatalog(restApi).productParameters("999"));

        // then
        assertTrue(e.getMessage().contains("999"));
    }

    @Test
    void throttledRequestRaisesRateLimit() {
        // given
        when(restApi.fetchWithAuthRetry(eq("/sale/products"), anyMap(), eq(AllegroProductsResponse.class)))
                .thenThrow(new HttpClientException(429, "too many requests"));

        // when
        MarketplaceRateLimitedException e = assertThrows(MarketplaceRateLimitedException.class,
                () -> new AllegroCatalog(restApi).findByEan("4064061303452"));

        // then
        assertEquals(Duration.ofSeconds(60), e.retryAfter());
    }
}
