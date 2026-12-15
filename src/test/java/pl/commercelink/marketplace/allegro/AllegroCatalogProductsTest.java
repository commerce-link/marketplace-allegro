package pl.commercelink.marketplace.allegro;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pl.commercelink.rest.client.RestApiWithRetry;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AllegroCatalogProductsTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    private RestApiWithRetry restApi;

    private void stubSearch(String json) throws Exception {
        when(restApi.fetchWithAuthRetry(eq("/sale/products"), anyMap(), eq(AllegroProductsResponse.class)))
                .thenReturn(objectMapper.readValue(json, AllegroProductsResponse.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchReturnsFirstProductForEan() throws Exception {
        // given
        stubSearch("""
                {"products":[{"id":"prod-1","name":"Karta graficzna","category":{"id":"260001"}},
                             {"id":"prod-2","name":"Inny produkt"}]}
                """);

        // when
        Optional<AllegroProductsResponse.CatalogProduct> result =
                new AllegroCatalogProducts(restApi).search("2000000000015");

        // then
        ArgumentCaptor<Map<String, String>> params = ArgumentCaptor.forClass(Map.class);
        verify(restApi).fetchWithAuthRetry(eq("/sale/products"), params.capture(), eq(AllegroProductsResponse.class));
        assertEquals(Map.of("phrase", "2000000000015", "mode", "GTIN", "language", "pl-PL"), params.getValue());
        assertTrue(result.isPresent());
        assertEquals("prod-1", result.get().id());
        assertEquals("Karta graficzna", result.get().name());
        assertEquals("260001", result.get().category().id());
    }

    @Test
    void searchIsEmptyWhenAllegroKnowsNoProduct() throws Exception {
        // given
        stubSearch("{\"products\":[]}");

        // when
        Optional<AllegroProductsResponse.CatalogProduct> result =
                new AllegroCatalogProducts(restApi).search("2000000000015");

        // then
        assertTrue(result.isEmpty());
    }
}
