package pl.commercelink.marketplace.allegro;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import pl.commercelink.marketplace.api.CatalogProduct;
import pl.commercelink.marketplace.api.CategorySuggestion;
import pl.commercelink.marketplace.api.ProductParameter;
import pl.commercelink.rest.client.RestApi;
import pl.commercelink.rest.client.RestApiWithRetry;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Takes an access token only (never a refresh token), so running it does not rotate the token kept by auth.py
@EnabledIfSystemProperty(named = "allegro.sandbox.smoke", matches = "true")
class AllegroCatalogSandboxSmokeTest {

    private static final String API_URL = "https://api.allegro.pl.allegrosandbox.pl";
    private static final String POWER_SUPPLIES_CATEGORY = "259437";
    private static final String EAN_PARAMETER = "225693";
    private static final String SANDBOX_PRODUCT_EAN = "5900003477043";
    private static final String LONG_EMPIK_TITLE = "Pamięć do gier Kingston Fury Renegade czarna RGB 32 GB 6400 MT/s DDR5 CL32 "
            + "DIMM do komputerów stacjonarnych (zestaw 2 szt.) — KF564C32RSAK2-32";

    private final AllegroCatalog catalog = new AllegroCatalog(new RestApiWithRetry(
            RestApi.builder(API_URL)
                    .defaultHeader("Accept", "application/vnd.allegro.public.v1+json")
                    .defaultHeader("Content-Type", "application/vnd.allegro.public.v1+json")
                    .build(),
            () -> System.getenv("ALLEGRO_ACCESS_TOKEN")));

    @Test
    void readsCatalogProductByEan() {
        // when
        Optional<CatalogProduct> product = catalog.findByEan(SANDBOX_PRODUCT_EAN);

        // then
        assertTrue(product.isPresent());
        assertFalse(product.get().id().isBlank());
        assertEquals(POWER_SUPPLIES_CATEGORY, product.get().categoryId());
    }

    @Test
    void suggestsCategoryForLongEmpikTitle() {
        // given
        assertTrue(LONG_EMPIK_TITLE.length() > 75);

        // when
        List<CategorySuggestion> suggestions = catalog.suggestCategories(LONG_EMPIK_TITLE);

        // then
        assertFalse(suggestions.isEmpty());
        assertFalse(suggestions.get(0).path().isBlank());
    }

    @Test
    void readsRequiredProductParametersOfPowerSupplies() {
        // when
        List<ProductParameter> parameters = catalog.productParameters(POWER_SUPPLIES_CATEGORY);

        // then
        ProductParameter ean = parameters.stream()
                .filter(parameter -> EAN_PARAMETER.equals(parameter.id()))
                .findFirst()
                .orElseThrow();
        assertTrue(ean.required());
    }
}
