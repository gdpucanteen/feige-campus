package com.feige.v2.content.config;

import java.time.Duration;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 内容上下文的可调运行参数（纯值对象，由 feige-web 装配时注入）。
 *
 * <p>单独建 config 包而不依赖 Spring：这两个模块的 pom 只有 kernel + contracts，
 * 出现 {@code @Configuration} 就会破坏"领域/应用层零框架"的门禁。
 */
public record ContentPolicyConfiguration(int defaultPageSize, int maxPageSize, Duration cacheTtl,
                                         Duration listCacheTtl, int searchExcerptCodePoints,
                                         Duration defaultShareTtl, int commentPageSize,
                                         int machineReviewEnabled, String recommendMode,
                                         int postingEnabled, int anonymousPostingEnabled,
                                         Duration reviewSla) {

    /** 兼容旧十一参构造（既有测试/调用方）：审核 SLA 按出厂默认 4 小时补齐。 */
    public ContentPolicyConfiguration(int defaultPageSize, int maxPageSize, Duration cacheTtl,
                                      Duration listCacheTtl, int searchExcerptCodePoints,
                                      Duration defaultShareTtl, int commentPageSize,
                                      int machineReviewEnabled, String recommendMode,
                                      int postingEnabled, int anonymousPostingEnabled) {
        this(defaultPageSize, maxPageSize, cacheTtl, listCacheTtl, searchExcerptCodePoints,
                defaultShareTtl, commentPageSize, machineReviewEnabled, recommendMode, postingEnabled,
                anonymousPostingEnabled, Duration.ofHours(4));
    }

    /** 兼容旧十参构造（既有测试/调用方）：匿名发布开关按出厂默认"开"补齐。 */
    public ContentPolicyConfiguration(int defaultPageSize, int maxPageSize, Duration cacheTtl,
                                      Duration listCacheTtl, int searchExcerptCodePoints,
                                      Duration defaultShareTtl, int commentPageSize, int machineReviewEnabled,
                                      String recommendMode, int postingEnabled) {
        this(defaultPageSize, maxPageSize, cacheTtl, listCacheTtl, searchExcerptCodePoints,
                defaultShareTtl, commentPageSize, machineReviewEnabled, recommendMode, postingEnabled, 1);
    }

    /** 兼容旧九参构造（既有测试/调用方）：发帖开关按出厂默认"开"补齐。 */
    public ContentPolicyConfiguration(int defaultPageSize, int maxPageSize, Duration cacheTtl,
                                      Duration listCacheTtl, int searchExcerptCodePoints,
                                      Duration defaultShareTtl, int commentPageSize, int machineReviewEnabled,
                                      String recommendMode) {
        this(defaultPageSize, maxPageSize, cacheTtl, listCacheTtl, searchExcerptCodePoints,
                defaultShareTtl, commentPageSize, machineReviewEnabled, recommendMode, 1);
    }

    /** 兼容旧八参构造（既有测试/调用方）：推荐模式按出厂默认"ON"补齐。 */
    public ContentPolicyConfiguration(int defaultPageSize, int maxPageSize, Duration cacheTtl,
                                      Duration listCacheTtl, int searchExcerptCodePoints,
                                      Duration defaultShareTtl, int commentPageSize, int machineReviewEnabled) {
        this(defaultPageSize, maxPageSize, cacheTtl, listCacheTtl, searchExcerptCodePoints,
                defaultShareTtl, commentPageSize, machineReviewEnabled, "ON", 1);
    }

    /** 兼容旧七参构造（既有测试/调用方）：微信机审开关按出厂默认"开"补齐。 */
    public ContentPolicyConfiguration(int defaultPageSize, int maxPageSize, Duration cacheTtl,
                                      Duration listCacheTtl, int searchExcerptCodePoints,
                                      Duration defaultShareTtl, int commentPageSize) {
        this(defaultPageSize, maxPageSize, cacheTtl, listCacheTtl, searchExcerptCodePoints,
                defaultShareTtl, commentPageSize, 1, "ON", 1);
    }

    public ContentPolicyConfiguration {
        Objects.requireNonNull(cacheTtl, "cacheTtl");
        Objects.requireNonNull(listCacheTtl, "listCacheTtl");
        Objects.requireNonNull(defaultShareTtl, "defaultShareTtl");
        if (defaultPageSize < 1 || defaultPageSize > maxPageSize) {
            throw ErrorCode.VALIDATION_FAILED.of("默认页大小必须落在 1~maxPageSize");
        }
        if (maxPageSize > 100) {
            throw ErrorCode.VALIDATION_FAILED.of("单页上限不得大于 100，避免绕过限流的超大批量读取");
        }
        if (searchExcerptCodePoints < 16 || searchExcerptCodePoints > 500) {
            throw ErrorCode.VALIDATION_FAILED.of("搜索摘要长度非法");
        }
        if (cacheTtl.isZero() || cacheTtl.isNegative() || listCacheTtl.isZero() || listCacheTtl.isNegative()) {
            throw ErrorCode.VALIDATION_FAILED.of("缓存 TTL 必须为正");
        }
        if (machineReviewEnabled != 0 && machineReviewEnabled != 1) {
            throw ErrorCode.VALIDATION_FAILED.of("发帖机审开关只能取 0 或 1");
        }
        recommendMode = recommendMode == null ? "ON" : recommendMode.trim();
        if (!java.util.Set.of("ON", "OFF", "COLD_START").contains(recommendMode)) {
            throw ErrorCode.VALIDATION_FAILED.of("推荐模式只能取 ON/OFF/COLD_START");
        }
        if (postingEnabled != 0 && postingEnabled != 1) {
            throw ErrorCode.VALIDATION_FAILED.of("发帖开关只能取 0 或 1");
        }
        // P2（2026-11-07）：此前漏校验——判断是 != 1，配置脏值（如 2）会静默开启匿名发布。
        if (anonymousPostingEnabled != 0 && anonymousPostingEnabled != 1) {
            throw ErrorCode.VALIDATION_FAILED.of("匿名发布开关只能取 0 或 1");
        }
        Objects.requireNonNull(reviewSla, "reviewSla");
        if (reviewSla.isZero() || reviewSla.isNegative()) {
            throw ErrorCode.VALIDATION_FAILED.of("审核 SLA 必须为正时长");
        }
    }

    public static ContentPolicyConfiguration productionDefaults() {
        return new ContentPolicyConfiguration(20, 50, Duration.ofMinutes(5), Duration.ofMinutes(2),
                120, Duration.ofDays(7), 20, 1, "ON", 1);
    }

    public int clampPageSize(int requested) {
        if (requested <= 0) {
            return defaultPageSize;
        }
        return Math.min(requested, maxPageSize);
    }
}
