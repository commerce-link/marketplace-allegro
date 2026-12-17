package pl.commercelink.marketplace.allegro;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
record AllegroCategoryParametersResponse(List<CategoryParameter> parameters) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record CategoryParameter(String id, String name, String type, boolean requiredForProduct, String unit,
                             Options options, List<DictionaryEntry> dictionary, Restrictions restrictions) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Options(boolean describesProduct, boolean customValuesEnabled) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record DictionaryEntry(String id, String value) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Restrictions(BigDecimal min, BigDecimal max, boolean multipleChoices, Integer maxLength, Integer precision) {
    }
}
