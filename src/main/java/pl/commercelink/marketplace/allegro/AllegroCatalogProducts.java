package pl.commercelink.marketplace.allegro;

import pl.commercelink.rest.client.RestApiWithRetry;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

class AllegroCatalogProducts {

    private final RestApiWithRetry restApi;

    AllegroCatalogProducts(RestApiWithRetry restApi) {
        this.restApi = restApi;
    }

    Optional<AllegroProductsResponse.CatalogProduct> search(String ean) {
        Map<String, String> params = new HashMap<>();
        params.put("phrase", ean);
        params.put("mode", "GTIN");
        params.put("language", "pl-PL");
        AllegroProductsResponse response =
                restApi.fetchWithAuthRetry("/sale/products", params, AllegroProductsResponse.class);
        if (response.products() == null || response.products().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(response.products().get(0));
    }

    AllegroProductsResponse.CatalogProduct details(String productId) {
        return restApi.fetchWithAuthRetry("/sale/products/" + productId, Map.of(),
                AllegroProductsResponse.CatalogProduct.class);
    }
}
