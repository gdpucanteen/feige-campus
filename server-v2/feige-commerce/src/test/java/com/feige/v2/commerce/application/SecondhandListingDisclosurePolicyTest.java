package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.trade.SecondhandListing.CategoryDisclosure;
import com.feige.v2.commerce.domain.trade.SecondhandListing.DisclosureAnswer;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import java.util.List;
import org.junit.jupiter.api.Test;

class SecondhandListingDisclosurePolicyTest {
    private final SecondhandListingDisclosurePolicy policy = new SecondhandListingDisclosurePolicy();

    @Test
    void validatesCategoryTemplateVersionRequiredValuesAndAssociatedPhotos() {
        var templates = templates(true, List.of(
                field("EDITION", SecondhandGlobalSettings.DisclosureFieldType.TEXT, true, 32, List.of(), false),
                field("MISSING_PAGES", SecondhandGlobalSettings.DisclosureFieldType.SINGLE_SELECT,
                        true, 0, List.of(option("UNKNOWN"), option("NONE"), option("SOME")), true)));

        CategoryDisclosure disclosure = policy.validate(templates, "BOOKS", 7, List.of(
                new DisclosureAnswer("EDITION", "第 3 版", List.of()),
                new DisclosureAnswer("MISSING_PAGES", "NONE", List.of(1))), 2);

        assertThat(disclosure.templateCode()).isEqualTo("BOOKS");
        assertThat(disclosure.templateVersion()).isEqualTo(7);
        assertThat(disclosure.answers()).containsExactly(
                new DisclosureAnswer("EDITION", "第 3 版", List.of(), "字段 EDITION", "第 3 版"),
                new DisclosureAnswer("MISSING_PAGES", "NONE", List.of(1), "字段 MISSING_PAGES", "NONE"));
    }

    @Test
    void rejectsMissingRequiredAndUnknownFields() {
        var templates = templates(true, List.of(
                field("REPAIR_HISTORY", SecondhandGlobalSettings.DisclosureFieldType.TEXT, true, 120,
                        List.of(), false)));

        assertError(() -> policy.validate(templates, "HEADPHONES", 7, List.of(), 1), ErrorCode.VALIDATION_FAILED);
        assertError(() -> policy.validate(templates, "HEADPHONES", 7, List.of(
                new DisclosureAnswer("HIDDEN", "value", List.of())), 1), ErrorCode.VALIDATION_FAILED);
    }

    @Test
    void rejectsStaleTemplateSelectionAndInvalidPhotoPositions() {
        var templates = templates(true, List.of(
                field("DEFECT", SecondhandGlobalSettings.DisclosureFieldType.TEXT, true, 100, List.of(), true)));

        assertError(() -> policy.validate(templates, "HEADPHONES", 6, List.of(
                new DisclosureAnswer("DEFECT", "左耳有裂痕", List.of(0))), 1), ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertError(() -> policy.validate(templates, "HEADPHONES", 7, List.of(
                new DisclosureAnswer("DEFECT", "左耳有裂痕", List.of(1))), 1), ErrorCode.VALIDATION_FAILED);
    }

    @Test
    void disabledTemplateAcceptsNoAnswersAndDoesNotInvalidateLegacyListings() {
        var templates = templates(false, List.of());

        assertThat(policy.validate(templates, "BOOKS", 0, List.of(), 0)).isEqualTo(CategoryDisclosure.empty());
    }

    @Test
    void rejectsSelectValuesOutsideTheOperatorConfiguredOptions() {
        var templates = templates(true, List.of(
                field("ACCESSORY", SecondhandGlobalSettings.DisclosureFieldType.SINGLE_SELECT, true,
                        0, List.of(option("BOX"), option("CABLE"), option("NONE")), false)));

        assertError(() -> policy.validate(templates, "HEADPHONES", 7, List.of(
                new DisclosureAnswer("ACCESSORY", "CHARGER", List.of())), 0), ErrorCode.VALIDATION_FAILED);
    }

    private static SecondhandGlobalSettings.CategoryDisclosureTemplates templates(
            boolean enabled, List<SecondhandGlobalSettings.DisclosureField> fields) {
        return new SecondhandGlobalSettings.CategoryDisclosureTemplates(List.of(
                new SecondhandGlobalSettings.CategoryDisclosureTemplate("BOOKS", enabled, 7, fields),
                new SecondhandGlobalSettings.CategoryDisclosureTemplate("HEADPHONES", enabled, 7, fields)));
    }

    private static SecondhandGlobalSettings.DisclosureField field(
            String code, SecondhandGlobalSettings.DisclosureFieldType type, boolean required,
            int maxLength, List<SecondhandGlobalSettings.DisclosureOption> options, boolean requiresPhoto) {
        return new SecondhandGlobalSettings.DisclosureField(code, "字段 " + code, type, required,
                "请如实填写", maxLength, options, requiresPhoto);
    }

    private static SecondhandGlobalSettings.DisclosureOption option(String value) {
        return new SecondhandGlobalSettings.DisclosureOption(value, value);
    }

    private static void assertError(org.assertj.core.api.ThrowableAssert.ThrowingCallable action, ErrorCode expected) {
        assertThatThrownBy(action).isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(expected);
    }
}
