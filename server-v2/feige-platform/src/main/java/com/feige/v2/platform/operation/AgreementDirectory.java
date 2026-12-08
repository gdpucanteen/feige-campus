package com.feige.v2.platform.operation;

import com.feige.v2.kernel.error.ErrorCode;

/** The plain-text directory fields published alongside a rule's rich-text revision. */
public record AgreementDirectory(String summary, String category, int displayOrder, boolean pinned, boolean listed) {
    public static final AgreementDirectory DEFAULT = new AgreementDirectory("", "", 1000, false, true);

    public AgreementDirectory {
        summary = normalize(summary, 280);
        category = normalize(category, 48);
        if (displayOrder < 0 || displayOrder > 9999) {
            throw ErrorCode.VALIDATION_FAILED.of("目录顺序须在 0 到 9999 之间");
        }
    }

    private static String normalize(String value, int maxLength) {
        String text = value == null ? "" : value.strip();
        if (text.length() > maxLength) {
            throw ErrorCode.VALIDATION_FAILED.of("规则目录文本不能超过 " + maxLength + " 个字符");
        }
        return text;
    }
}
