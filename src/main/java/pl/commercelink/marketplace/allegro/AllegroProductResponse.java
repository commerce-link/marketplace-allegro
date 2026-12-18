package pl.commercelink.marketplace.allegro;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
record AllegroProductResponse(String id, Publication publication, List<Parameter> parameters) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Publication(String status) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Parameter(String id, List<String> values) {
    }

    String publicationStatus() {
        return publication == null ? null : publication.status();
    }

    List<String> eans() {
        if (parameters == null) {
            return List.of();
        }
        return parameters.stream()
                .filter(parameter -> parameter != null
                        && AllegroOffersListing.EAN_PARAMETER_ID.equals(parameter.id())
                        && parameter.values() != null)
                .flatMap(parameter -> parameter.values().stream())
                .filter(value -> value != null && !value.isBlank())
                .toList();
    }
}
