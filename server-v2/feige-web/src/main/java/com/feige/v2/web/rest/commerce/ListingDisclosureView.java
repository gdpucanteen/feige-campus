package com.feige.v2.web.rest.commerce;

import com.feige.v2.commerce.domain.trade.SecondhandListing.CategoryDisclosure;
import java.util.List;

/** Disclosure as published with the listing or frozen at order placement. */
public record ListingDisclosureView(String categoryCode, int templateVersion, List<Field> fields) {
    public ListingDisclosureView {
        fields = List.copyOf(fields);
    }

    public static ListingDisclosureView of(CategoryDisclosure disclosure) {
        return disclosure.templateVersion() == 0 ? null : new ListingDisclosureView(disclosure.templateCode(),
                disclosure.templateVersion(),
                disclosure.answers().stream().map(answer -> new Field(answer.code(), answer.label(), answer.value(),
                        answer.displayValue(), answer.photoPositions())).toList());
    }

    public record Field(String code, String label, String value, String displayValue, List<Integer> photoPositions) {
        public Field {
            photoPositions = List.copyOf(photoPositions);
        }
    }
}
