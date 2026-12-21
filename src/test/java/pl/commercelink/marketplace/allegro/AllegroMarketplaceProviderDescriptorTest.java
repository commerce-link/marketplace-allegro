package pl.commercelink.marketplace.allegro;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import pl.commercelink.marketplace.api.MarketplaceProvider;
import pl.commercelink.marketplace.api.MarketplaceProviderDescriptor;
import pl.commercelink.provider.api.AuthConfig;
import pl.commercelink.provider.api.ProviderField;
import pl.commercelink.rest.client.RestApiWithRetry;

import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AllegroMarketplaceProviderDescriptorTest {

    @AfterEach
    void clearOverrides() {
        System.clearProperty("ALLEGRO_API_URL");
        System.clearProperty("ALLEGRO_TOKEN_URL");
        System.clearProperty("ALLEGRO_DEVICE_URL");
        System.clearProperty("ALLEGRO_UPLOAD_URL");
    }

    @Test
    void isDiscoverableViaServiceLoader() {
        // when
        boolean found = ServiceLoader.load(MarketplaceProviderDescriptor.class).stream()
                .anyMatch(p -> p.type() == AllegroMarketplaceProviderDescriptor.class);

        // then
        assertTrue(found);
    }

    @Test
    void exposesAllegroIdentity() {
        // given
        AllegroMarketplaceProviderDescriptor descriptor = new AllegroMarketplaceProviderDescriptor();

        // when / then
        assertEquals("Allegro", descriptor.name());
        assertEquals("Allegro", descriptor.displayName());
    }

    @Test
    void exposesOnlyClientIdAndSecretFields() {
        // given: refresh token is obtained via the in-dashboard device flow, not typed into the form
        AllegroMarketplaceProviderDescriptor descriptor = new AllegroMarketplaceProviderDescriptor();

        // when
        List<ProviderField> fields = descriptor.configurationFields();

        // then
        assertEquals(2, fields.size());
        assertEquals("clientId", fields.get(0).key());
        assertEquals(ProviderField.FieldType.TEXT, fields.get(0).type());
        assertTrue(fields.get(0).required());
        assertEquals("clientSecret", fields.get(1).key());
        assertEquals(ProviderField.FieldType.PASSWORD, fields.get(1).type());
    }

    @Test
    void authConfigDefaultsToProductionUrls() {
        // given
        AllegroMarketplaceProviderDescriptor descriptor = new AllegroMarketplaceProviderDescriptor();

        // when
        AuthConfig.OAuth2 authConfig = (AuthConfig.OAuth2) descriptor.authConfig();

        // then
        assertEquals("https://api.allegro.pl", authConfig.apiUrl());
        assertEquals("https://allegro.pl/auth/oauth/token", authConfig.authEndpointPath());
        assertEquals("https://allegro.pl/auth/oauth/token", authConfig.refreshEndpointPath());
        assertEquals(90L * 24 * 60 * 60, authConfig.refreshTokenExpirationSeconds());
        assertEquals("application/vnd.allegro.public.v1+json", authConfig.acceptHeader());
        assertNull(authConfig.refreshTokenFieldKey());
        assertEquals(AllegroMarketplaceProviderDescriptor.ACCEPT_HEADER, authConfig.contentTypeHeader());
        assertEquals("https://allegro.pl/auth/oauth/device", authConfig.deviceAuthUrl());
    }

    @Test
    void authConfigRespectsSandboxOverrides() {
        // given
        System.setProperty("ALLEGRO_API_URL", "https://api.allegro.pl.allegrosandbox.pl");
        System.setProperty("ALLEGRO_TOKEN_URL", "https://allegro.pl.allegrosandbox.pl/auth/oauth/token");
        System.setProperty("ALLEGRO_DEVICE_URL", "https://allegro.pl.allegrosandbox.pl/auth/oauth/device");
        AllegroMarketplaceProviderDescriptor descriptor = new AllegroMarketplaceProviderDescriptor();

        // when
        AuthConfig.OAuth2 authConfig = (AuthConfig.OAuth2) descriptor.authConfig();

        // then
        assertEquals("https://api.allegro.pl.allegrosandbox.pl", authConfig.apiUrl());
        assertEquals("https://allegro.pl.allegrosandbox.pl/auth/oauth/token", authConfig.authEndpointPath());
        assertEquals("https://allegro.pl.allegrosandbox.pl/auth/oauth/device", authConfig.deviceAuthUrl());
    }

    @Test
    void createRequiresContext() {
        // given
        AllegroMarketplaceProviderDescriptor descriptor = new AllegroMarketplaceProviderDescriptor();

        // when / then
        assertThrows(UnsupportedOperationException.class, () -> descriptor.create(Map.of()));
    }

    @Test
    void createBuildsProviderFromContextRestApi() {
        // given
        AllegroMarketplaceProviderDescriptor descriptor = new AllegroMarketplaceProviderDescriptor();
        RestApiWithRetry restApi = mock(RestApiWithRetry.class);

        // when
        MarketplaceProvider provider = descriptor.create(Map.of(), Map.of("restApi", restApi));

        // then
        assertInstanceOf(AllegroMarketplaceProvider.class, provider);
    }

    @Test
    void providerUploadsImagesToDefaultUploadHost() {
        // given
        RestApiWithRetry restApi = mock(RestApiWithRetry.class);
        when(restApi.postFileWithAuthRetry(any(), any(), any(), eq(AllegroImageResponse.class))).thenReturn(new AllegroImageResponse("loc"));
        MarketplaceProvider provider = new AllegroMarketplaceProviderDescriptor().create(Map.of(), Map.of("restApi", restApi));

        // when
        provider.productCreation().orElseThrow().uploadImage(new byte[]{1}, "image/png");

        // then
        verify(restApi).postFileWithAuthRetry(eq("https://upload.allegro.pl/sale/images"), any(), eq("image/png"), eq(AllegroImageResponse.class));
    }

    @Test
    void providerUploadsImagesToConfiguredUploadHost() {
        // given
        System.setProperty("ALLEGRO_UPLOAD_URL", "https://upload.allegro.pl.allegrosandbox.pl");
        RestApiWithRetry restApi = mock(RestApiWithRetry.class);
        when(restApi.postFileWithAuthRetry(any(), any(), any(), eq(AllegroImageResponse.class))).thenReturn(new AllegroImageResponse("loc"));
        MarketplaceProvider provider = new AllegroMarketplaceProviderDescriptor().create(Map.of(), Map.of("restApi", restApi));

        // when
        provider.productCreation().orElseThrow().uploadImage(new byte[]{1}, "image/png");

        // then
        verify(restApi).postFileWithAuthRetry(eq("https://upload.allegro.pl.allegrosandbox.pl/sale/images"), any(), eq("image/png"), eq(AllegroImageResponse.class));
    }

    @Test
    void createFailsFastWithoutRestApiInContext() {
        // given
        AllegroMarketplaceProviderDescriptor descriptor = new AllegroMarketplaceProviderDescriptor();

        // when
        NullPointerException exception = assertThrows(NullPointerException.class,
                () -> descriptor.create(Map.of(), Map.of()));

        // then
        assertEquals("restApi missing in provider context", exception.getMessage());
    }

    @Test
    void providerExposesCustomerReturns() {
        // given
        AllegroMarketplaceProviderDescriptor descriptor = new AllegroMarketplaceProviderDescriptor();
        RestApiWithRetry restApi = mock(RestApiWithRetry.class);

        // when
        MarketplaceProvider provider = descriptor.create(
                Map.of("clientId", "id", "clientSecret", "secret"), Map.of("restApi", restApi));

        // then
        assertTrue(provider.returns().isPresent());
        assertInstanceOf(AllegroReturns.class, provider.returns().get());
    }

    @Test
    void descriptorSupportsOfferListing() {
        // given
        AllegroMarketplaceProviderDescriptor descriptor = new AllegroMarketplaceProviderDescriptor();

        // when / then
        assertTrue(descriptor.supportsOfferListing());
    }

    @Test
    void advertisesCatalog() {
        // given
        AllegroMarketplaceProviderDescriptor descriptor = new AllegroMarketplaceProviderDescriptor();
        RestApiWithRetry restApi = mock(RestApiWithRetry.class);

        // when
        MarketplaceProvider provider = descriptor.create(Map.of(), Map.of("restApi", restApi));

        // then
        assertTrue(descriptor.supportsCatalog());
        assertTrue(provider.catalog().isPresent());
    }

    @Test
    void providerExposesOfferListing() {
        // given
        AllegroMarketplaceProviderDescriptor descriptor = new AllegroMarketplaceProviderDescriptor();
        RestApiWithRetry restApi = mock(RestApiWithRetry.class);

        // when
        MarketplaceProvider provider = descriptor.create(Map.of(), Map.of("restApi", restApi));

        // then
        assertTrue(provider.offers().isPresent());
        assertInstanceOf(AllegroOffersListing.class, provider.offers().get());
    }
}
