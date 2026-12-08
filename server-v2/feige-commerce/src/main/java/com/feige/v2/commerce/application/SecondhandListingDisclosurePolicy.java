package com.feige.v2.commerce.application;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.CategoryDisclosureTemplate;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.CategoryDisclosureTemplates;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.DisclosureField;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.DisclosureFieldType;
import com.feige.v2.commerce.domain.trade.SecondhandListing.CategoryDisclosure;
import com.feige.v2.commerce.domain.trade.SecondhandListing.DisclosureAnswer;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.commerce.domain.support.Invariant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Validates operator-defined category disclosure fields at the trusted publish boundary. */
public final class SecondhandListingDisclosurePolicy {

    public CategoryDisclosure validate(CategoryDisclosureTemplates templates, String categoryCode,
                                       int templateVersion, List<DisclosureAnswer> submitted, int mediaCount) {
        Objects.requireNonNull(templates, "templates");
        List<DisclosureAnswer> answers = List.copyOf(submitted == null ? List.of() : submitted);
        Invariant.check(mediaCount >= 0 && mediaCount <= 9, ErrorCode.VALIDATION_FAILED,
                "商品披露图片数量无效");
        if (categoryCode == null || categoryCode.isBlank()) {
            Invariant.check(templateVersion == 0 && answers.isEmpty(), ErrorCode.VALIDATION_FAILED,
                    "未选择类目时不能提交类目披露字段");
            return CategoryDisclosure.empty();
        }
        CategoryDisclosureTemplate template = templates.forCategory(categoryCode.strip());
        if (template == null || !template.enabled()) {
            Invariant.check(templateVersion == 0 && answers.isEmpty(), ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                    "该类目没有已启用的披露模板，请刷新后重试");
            return CategoryDisclosure.empty();
        }
        Invariant.check(templateVersion == template.version(), ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                "品类披露规则已更新，请刷新并重新确认");

        Map<String, DisclosureAnswer> byCode = new HashMap<>();
        for (DisclosureAnswer answer : answers) {
            Invariant.check(byCode.putIfAbsent(answer.code(), answer) == null,
                    ErrorCode.VALIDATION_FAILED, "披露字段重复提交: " + answer.code());
        }
        Map<String, DisclosureField> fields = template.fields().stream()
                .collect(java.util.stream.Collectors.toMap(DisclosureField::code, field -> field));
        Invariant.check(fields.keySet().containsAll(byCode.keySet()), ErrorCode.VALIDATION_FAILED,
                "提交了当前披露模板中不存在的字段");

        List<DisclosureAnswer> normalized = template.fields().stream()
                .map(field -> validateAnswer(field, byCode.get(field.code()), mediaCount))
                .filter(Objects::nonNull)
                .toList();
        return new CategoryDisclosure(template.categoryCode(), template.version(), normalized);
    }

    private static DisclosureAnswer validateAnswer(DisclosureField field, DisclosureAnswer answer, int mediaCount) {
        if (answer == null) {
            Invariant.check(!field.required(), ErrorCode.VALIDATION_FAILED,
                    "请填写必填披露项：" + field.label());
            return null;
        }
        String value = answer.value() == null ? "" : answer.value().strip();
        if (field.required()) {
            Invariant.check(!value.isEmpty(), ErrorCode.VALIDATION_FAILED,
                    "请填写必填披露项：" + field.label());
        }
        if (!value.isEmpty()) validateValue(field, value);
        for (int position : answer.photoPositions()) {
            Invariant.check(position >= 0 && position < mediaCount, ErrorCode.VALIDATION_FAILED,
                    "披露图片位置超出当前商品图片范围：" + field.label());
        }
        if (field.requiresPhoto()) {
            Invariant.check(!answer.photoPositions().isEmpty(), ErrorCode.VALIDATION_FAILED,
                    "请为披露项补充实拍图片：" + field.label());
        }
        if (value.isEmpty() && answer.photoPositions().isEmpty()) return null;
        String displayValue = field.options().stream().filter(option -> option.value().equals(value))
                .map(option -> option.label()).findFirst().orElse(value);
        return new DisclosureAnswer(field.code(), value, answer.photoPositions(), field.label(), displayValue);
    }

    private static void validateValue(DisclosureField field, String value) {
        int length = value.codePointCount(0, value.length());
        Invariant.check(length <= 500, ErrorCode.VALIDATION_FAILED, "披露值最多 500 个字符");
        if (field.type() == DisclosureFieldType.TEXT || field.type() == DisclosureFieldType.TEXTAREA) {
            Invariant.check(field.maxLength() > 0 && length <= field.maxLength(), ErrorCode.VALIDATION_FAILED,
                    field.label() + " 最多 " + field.maxLength() + " 个字符");
        }
        switch (field.type()) {
            case TEXT, TEXTAREA -> { }
            case NUMBER -> Invariant.check(value.matches("(?:0|[1-9][0-9]*)(?:\\.[0-9]{1,2})?"),
                    ErrorCode.VALIDATION_FAILED, field.label() + " 请输入非负数字，最多两位小数");
            case SINGLE_SELECT -> Invariant.check(field.options().stream()
                            .anyMatch(option -> option.value().equals(value)),
                    ErrorCode.VALIDATION_FAILED, field.label() + " 请选择有效选项");
            case BOOLEAN -> Invariant.check(value.equals("true") || value.equals("false"),
                    ErrorCode.VALIDATION_FAILED, field.label() + " 请选择是或否");
        }
    }
}
