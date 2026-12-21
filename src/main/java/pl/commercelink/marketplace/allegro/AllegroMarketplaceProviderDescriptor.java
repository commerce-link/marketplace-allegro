package pl.commercelink.marketplace.allegro;

import pl.commercelink.marketplace.api.MarketplaceProvider;
import pl.commercelink.marketplace.api.MarketplaceProviderDescriptor;
import pl.commercelink.provider.api.AuthConfig;
import pl.commercelink.provider.api.ProviderField;
import pl.commercelink.rest.client.RestApiWithRetry;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public class AllegroMarketplaceProviderDescriptor implements MarketplaceProviderDescriptor {

    static final String DEFAULT_API_URL = "https://api.allegro.pl";
    static final String DEFAULT_UPLOAD_URL = "https://upload.allegro.pl";
    static final String DEFAULT_TOKEN_URL = "https://allegro.pl/auth/oauth/token";
    static final String DEFAULT_DEVICE_URL = "https://allegro.pl/auth/oauth/device";
    static final String ACCEPT_HEADER = "application/vnd.allegro.public.v1+json";

    @Override
    public String name() {
        return "Allegro";
    }

    @Override
    public boolean supportsReturns() {
        return true;
    }

    @Override
    public boolean supportsOfferListing() {
        return true;
    }

    @Override
    public boolean supportsCatalog() {
        return true;
    }

    @Override
    public String displayName() {
        return "Allegro";
    }

    @Override
    public List<ProviderField> configurationFields() {
        return List.of(
                new ProviderField("clientId", "Client ID", ProviderField.FieldType.TEXT, true, "Client ID"),
                new ProviderField("clientSecret", "Client Secret", ProviderField.FieldType.PASSWORD, true, "******"));
    }

    @Override
    public MarketplaceProvider create(Map<String, String> configuration) {
        throw new UnsupportedOperationException("Use create(configuration, context) instead");
    }

    @Override
    public MarketplaceProvider create(Map<String, String> configuration, Map<String, Object> context) {
        RestApiWithRetry restApi = (RestApiWithRetry) Objects.requireNonNull(
                context.get("restApi"), "restApi missing in provider context");
        return new AllegroMarketplaceProvider(restApi, resolve("ALLEGRO_UPLOAD_URL", DEFAULT_UPLOAD_URL));
    }

    @Override
    public AuthConfig authConfig() {
        String tokenUrl = resolve("ALLEGRO_TOKEN_URL", DEFAULT_TOKEN_URL);
        return new AuthConfig.OAuth2(
                resolve("ALLEGRO_API_URL", DEFAULT_API_URL),
                tokenUrl,
                tokenUrl,
                90L * 24 * 60 * 60,
                ACCEPT_HEADER,
                null,
                ACCEPT_HEADER,
                resolve("ALLEGRO_DEVICE_URL", DEFAULT_DEVICE_URL));
    }

    private static String resolve(String key, String defaultValue) {
        String property = System.getProperty(key);
        if (property != null && !property.isBlank()) {
            return property;
        }
        String env = System.getenv(key);
        return env != null && !env.isBlank() ? env : defaultValue;
    }
}
