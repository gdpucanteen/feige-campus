package com.feige.v2.commerce.domain.policy;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;

/** Limits the read-only duplicate photo sample for a school and its category overrides. */
public record SecondhandPhotoReviewPolicy(Rule defaults, List<CategoryOverride> categoryOverrides) {
    public static final int MAX_WINDOW_HOURS = 168;
    public static final int MAX_SAMPLE_LIMIT = 100;
    public static final int MAX_CATEGORY_OVERRIDES = 50;
    public static final SecondhandPhotoReviewPolicy DEFAULT = new SecondhandPhotoReviewPolicy(
            new Rule(true, 24, MAX_SAMPLE_LIMIT), List.of());

    public SecondhandPhotoReviewPolicy {
        Objects.requireNonNull(defaults, "defaults");
        categoryOverrides = List.copyOf(categoryOverrides);
        Invariant.check(categoryOverrides.size() <= MAX_CATEGORY_OVERRIDES,
                ErrorCode.VALIDATION_FAILED, "同图组复核最多配置 50 个类目");
        Invariant.check(categoryOverrides.stream().map(CategoryOverride::categoryCode).distinct().count()
                        == categoryOverrides.size(),
                ErrorCode.VALIDATION_FAILED, "同图组复核类目编码不得重复");
    }

    public Rule overrideFor(String categoryCode) {
        return categoryOverrides.stream().filter(row -> row.categoryCode().equals(categoryCode))
                .findFirst().map(CategoryOverride::rule).orElse(null);
    }

    public record CategoryOverride(String categoryCode, Rule rule) {
        public CategoryOverride {
            Invariant.check(categoryCode != null && categoryCode.matches("[A-Z][A-Z0-9_]{0,31}"),
                    ErrorCode.VALIDATION_FAILED, "同图组复核类目编码无效");
            Objects.requireNonNull(rule, "rule");
        }
    }

    public record Rule(boolean enabled, int windowHours, int sampleLimit, int minimumMatches,
                       List<String> bundleExclusionPhrases) {
        public Rule(boolean enabled, int windowHours, int sampleLimit) {
            this(enabled, windowHours, sampleLimit, 1, List.of());
        }

        public Rule {
            Invariant.check(windowHours >= 1 && windowHours <= MAX_WINDOW_HOURS,
                    ErrorCode.VALIDATION_FAILED, "同图组复核回看时长须为 1～168 小时");
            Invariant.check(sampleLimit >= 1 && sampleLimit <= MAX_SAMPLE_LIMIT,
                    ErrorCode.VALIDATION_FAILED, "同图组复核样本上限须为 1～100 件");
            Invariant.check(minimumMatches >= 1 && minimumMatches <= sampleLimit,
                    ErrorCode.VALIDATION_FAILED, "触发复核的匹配件数须在样本上限内");
            Invariant.check(bundleExclusionPhrases.size() <= 10 && bundleExclusionPhrases.stream()
                            .allMatch(phrase -> phrase != null && !phrase.isBlank() && phrase.length() <= 20
                                    && phrase.equals(phrase.strip()) && phrase.codePoints().noneMatch(Character::isISOControl)),
                    ErrorCode.VALIDATION_FAILED, "合售排除词最多 10 条，每条 1～20 字");
            bundleExclusionPhrases = List.copyOf(bundleExclusionPhrases);
            Invariant.check(bundleExclusionPhrases.stream().map(phrase -> phrase.toLowerCase(Locale.ROOT)).distinct()
                            .count() == bundleExclusionPhrases.size(), ErrorCode.VALIDATION_FAILED, "合售排除词不得重复");
        }

        public boolean excludesTitle(String title) {
            if (bundleExclusionPhrases.isEmpty()) return false;
            String lowerTitle = title.toLowerCase(Locale.ROOT);
            return bundleExclusionPhrases.stream().anyMatch(phrase -> lowerTitle.contains(phrase.toLowerCase(Locale.ROOT)));
        }
    }
}
