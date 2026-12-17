package pl.commercelink.marketplace.allegro;

import com.fasterxml.jackson.annotation.JsonInclude;
import pl.commercelink.marketplace.api.ProductDraft;

import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
record AllegroProductProposalRequest(
        String name,
        Category category,
        List<Parameter> parameters,
        List<Image> images,
        Description description,
        String language) {

    private static final String LANGUAGE = "pl-PL";
    private static final String TEXT_ITEM = "TEXT";

    static AllegroProductProposalRequest from(ProductDraft draft) {
        return new AllegroProductProposalRequest(
                draft.name(),
                new Category(draft.categoryId()),
                draft.parameters().stream().map(AllegroProductProposalRequest::parameter).toList(),
                draft.imageUrls().stream().map(Image::new).toList(),
                draft.description() == null ? null : description(draft.description()),
                LANGUAGE);
    }

    private static Parameter parameter(ProductDraft.ParameterValue value) {
        return new Parameter(value.parameterId(),
                value.valueIds().isEmpty() ? null : value.valueIds(),
                value.values().isEmpty() ? null : value.values());
    }

    private static Description description(String html) {
        return new Description(List.of(new Section(List.of(new Item(TEXT_ITEM, html)))));
    }

    record Category(String id) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Parameter(String id, List<String> valuesIds, List<String> values) {
    }

    record Image(String url) {
    }

    record Description(List<Section> sections) {
    }

    record Section(List<Item> items) {
    }

    record Item(String type, String content) {
    }
}
