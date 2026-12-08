package com.feige.v2.commerce.domain.policy;

import java.text.Normalizer;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;

/** A school may map an exact search term to one title phrase or category. */
public record SecondhandSearchAliases(boolean enabled, List<Rule> rules) {
    public static final int MAX_RULES = 100;
    public static final int MAX_TERM_LENGTH = 64;
    private static final Pattern SPACES = Pattern.compile(" +");

    public SecondhandSearchAliases {
        Invariant.check(rules != null && rules.size() <= MAX_RULES && rules.stream().allMatch(Objects::nonNull),
                ErrorCode.VALIDATION_FAILED, "每校最多配置 100 条搜索词规则");
        Invariant.check(rules.stream().map(Rule::alias).distinct().count() == rules.size(),
                ErrorCode.VALIDATION_FAILED, "搜索词规则中的简称不能重复");
        rules = List.copyOf(rules);
    }

    public static SecondhandSearchAliases defaults() {
        return new SecondhandSearchAliases(false, List.of());
    }

    public enum Kind { TITLE, CATEGORY }

    public record Rule(String alias, Kind kind, String value, Instant expiresAt) {
        public Rule {
            alias = normalizeAlias(alias);
            value = value == null ? "" : value.strip();
            Invariant.check(validTerm(alias), ErrorCode.VALIDATION_FAILED, "搜索简称须为 1～64 字符，且不能包含控制字符");
            Invariant.check(kind != null && validTerm(value), ErrorCode.VALIDATION_FAILED, "请填写有效的搜索匹配目标");
            if (kind == Kind.CATEGORY) {
                value = value.toUpperCase(Locale.ROOT);
                Invariant.check(value.matches("[A-Z][A-Z0-9_]{0,31}"),
                        ErrorCode.VALIDATION_FAILED, "搜索匹配类目的编码无效");
            }
        }

        public boolean activeAt(Instant now) {
            return expiresAt == null || expiresAt.isAfter(now);
        }
    }

    public static String normalizeAlias(String text) {
        if (text == null) return "";
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
        return SPACES.matcher(normalized).replaceAll(" ");
    }

    public static boolean validTerm(String text) {
        return !text.isBlank() && text.length() <= MAX_TERM_LENGTH
                && text.codePoints().noneMatch(Character::isISOControl);
    }
}
