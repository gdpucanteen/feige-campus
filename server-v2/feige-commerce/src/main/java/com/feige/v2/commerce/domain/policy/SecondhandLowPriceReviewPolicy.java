package com.feige.v2.commerce.domain.policy;

import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;

/** Read-only low-price review hints configured by each school. */
public record SecondhandLowPriceReviewPolicy(Rule defaults, List<CategoryOverride> categoryOverrides) {
    public static final int MAX_CATEGORY_OVERRIDES = 50;
    public static final long MAX_THRESHOLD_MINOR = 100_000_000L;
    public static final SecondhandLowPriceReviewPolicy DEFAULT = new SecondhandLowPriceReviewPolicy(
            new Rule(false, 1_000, List.of(), com.feige.v2.kernel.money.Money.CNY), List.of());

    public SecondhandLowPriceReviewPolicy {
        Objects.requireNonNull(defaults, "defaults");
        categoryOverrides = List.copyOf(categoryOverrides);
        Invariant.check(categoryOverrides.size() <= MAX_CATEGORY_OVERRIDES,
                ErrorCode.VALIDATION_FAILED, "低价审核类目覆盖最多配置 50 个类目");
        Invariant.check(categoryOverrides.stream().map(CategoryOverride::categoryCode).distinct().count()
                        == categoryOverrides.size(),
                ErrorCode.VALIDATION_FAILED, "低价审核类目编码不得重复");
    }

    public Rule overrideFor(String categoryCode) {
        return categoryOverrides.stream().filter(row -> row.categoryCode().equals(categoryCode))
                .findFirst().map(CategoryOverride::rule).orElse(null);
    }

    public record CategoryOverride(String categoryCode, Rule rule) {
        public CategoryOverride {
            Invariant.check(categoryCode != null && categoryCode.matches("[A-Z][A-Z0-9_]{0,31}"),
                    ErrorCode.VALIDATION_FAILED, "低价审核类目编码无效");
            Objects.requireNonNull(rule, "rule");
        }
    }

    public record Rule(boolean lowPriceEnabled, long thresholdMinor, List<String> fullSetPhrases, String currency) {
        public Rule {
            Invariant.check(thresholdMinor >= 1 && thresholdMinor <= MAX_THRESHOLD_MINOR,
                    ErrorCode.VALIDATION_FAILED, "低价审核阈值须为 1～100000000 分");
            fullSetPhrases = List.copyOf(fullSetPhrases);
            Invariant.check(fullSetPhrases.size() <= 10, ErrorCode.VALIDATION_FAILED,
                    "全套文案线索最多配置 10 条");
            Invariant.check(fullSetPhrases.stream().allMatch(phrase -> phrase != null
                            && phrase.equals(phrase.strip()) && !phrase.isBlank() && phrase.length() <= 20),
                    ErrorCode.VALIDATION_FAILED, "全套文案线索须为 1～20 字且不能含首尾空格");
            Invariant.check(fullSetPhrases.stream().map(String::toLowerCase).distinct().count()
                            == fullSetPhrases.size(),
                    ErrorCode.VALIDATION_FAILED, "全套文案线索不得重复");
            Invariant.check(com.feige.v2.kernel.money.Money.CNY.equals(currency), ErrorCode.VALIDATION_FAILED,
                    "低价审核规则仅支持 CNY");
        }

        public Rule(boolean lowPriceEnabled, long thresholdMinor, List<String> fullSetPhrases) {
            this(lowPriceEnabled, thresholdMinor, fullSetPhrases, com.feige.v2.kernel.money.Money.CNY);
        }

        public Rule(boolean lowPriceEnabled, long thresholdMinor) {
            this(lowPriceEnabled, thresholdMinor, List.of());
        }
    }
}
