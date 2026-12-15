package pl.commercelink.marketplace.allegro;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
record AllegroMatchingCategoriesResponse(List<MatchingCategory> matchingCategories) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record MatchingCategory(String id, String name, MatchingCategory parent) {
    }
}
