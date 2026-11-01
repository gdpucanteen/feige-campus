package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 积分奖励目录行（V135，TENANT_OWNED）：学校自配的"多少积分换什么"。
 *
 * <p>三条口径：
 * <ol>
 *   <li><b>{@code stockTotal = null} 是不限量</b>，不是零库存（与活动 capacity=0 同源语义）；
 *       给定库存时 {@code stockUsed} 不得超过它。</li>
 *   <li><b>可售窗口由 startsAt/expiresAt 划定</b>，两者都可省略；下架（CLOSED）优先于时间窗。</li>
 *   <li><b>{@code code} 是校内稳定标识</b>：兑换快照与幂等都以它为准，改名改价不换 code。</li>
 * </ol>
 */
public record GrowthReward(
        PublicId id,
        long tenantId,
        String code,
        String name,
        String description,
        int costPoints,
        Integer stockTotal,
        int stockUsed,
        int perAccountLimit,
        Instant startsAt,
        Instant expiresAt,
        String state,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public static final String ACTIVE = "ACTIVE";
    public static final String CLOSED = "CLOSED";
    public static final Set<String> STATES = Set.of(ACTIVE, CLOSED);

    public static final Pattern CODE_SHAPE = Pattern.compile("[A-Z0-9][A-Z0-9_-]{1,31}");
    public static final int MIN_COST_POINTS = 1;
    public static final int MAX_COST_POINTS = 1_000_000;
    public static final int MAX_PER_ACCOUNT_LIMIT = 100;

    public GrowthReward {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (tenantId <= 0) {
            throw new IllegalArgumentException("奖励目录租户必须为正: " + tenantId);
        }
        if (!CODE_SHAPE.matcher(code).matches()) {
            throw ErrorCode.VALIDATION_FAILED.of("奖励码只能是 2~32 位大写字母/数字/-/_: " + code);
        }
        if (name.isBlank() || name.length() > 64) {
            throw ErrorCode.VALIDATION_FAILED.of("奖励名称长度必须在 1~64");
        }
        if (description != null && (description.isBlank() || description.length() > 255)) {
            throw ErrorCode.VALIDATION_FAILED.of("奖励说明长度必须在 1~255，或不填");
        }
        if (costPoints < MIN_COST_POINTS || costPoints > MAX_COST_POINTS) {
            throw ErrorCode.VALIDATION_FAILED.of("所需积分必须在 " + MIN_COST_POINTS + "~" + MAX_COST_POINTS);
        }
        if (stockTotal != null && stockTotal < 0) {
            throw ErrorCode.VALIDATION_FAILED.of("库存不能为负");
        }
        if (stockTotal != null && stockUsed > stockTotal) {
            throw new IllegalArgumentException("已兑数量超过库存: used=" + stockUsed + " total=" + stockTotal);
        }
        if (stockUsed < 0) {
            throw new IllegalArgumentException("已兑数量不能为负: " + stockUsed);
        }
        if (perAccountLimit < 1 || perAccountLimit > MAX_PER_ACCOUNT_LIMIT) {
            throw ErrorCode.VALIDATION_FAILED.of("每人限兑次数必须在 1~" + MAX_PER_ACCOUNT_LIMIT);
        }
        if (startsAt != null && expiresAt != null && !expiresAt.isAfter(startsAt)) {
            throw ErrorCode.VALIDATION_FAILED.of("截止时间必须晚于开兑时间");
        }
    }

    /** 管理端建档：版本从 1 起，库存从 0 起。 */
    public static GrowthReward create(PublicId id, long tenantId, String code, String name, String description,
                                      int costPoints, Integer stockTotal, int perAccountLimit, Instant startsAt,
                                      Instant expiresAt, String state, Instant now) {
        return new GrowthReward(id, tenantId, code, name, blankToNull(description), costPoints, stockTotal, 0,
                perAccountLimit, startsAt, expiresAt, state, now, now, 1L);
    }

    /** 剩余可售（不限量返回 null，UI 据此显示"不限量"而不是"剩 N 件"）。 */
    public Integer remainingStock() {
        return stockTotal == null ? null : Math.max(0, stockTotal - stockUsed);
    }

    public boolean active() {
        return ACTIVE.equals(state);
    }

    /** 此刻是否可兑（不含库存与限购裁决——那两条是并发裁决，落在 SQL 条件 UPDATE 上）。 */
    public boolean openFor(Instant now) {
        Objects.requireNonNull(now, "now");
        return active() && (startsAt == null || !now.isBefore(startsAt))
                && (expiresAt == null || now.isBefore(expiresAt));
    }

    /** 不可兑的原因（可兑时返回 null）；服务层用它生成 409/404 正文。 */
    public String closedReason(Instant now) {
        if (!active()) {
            return "该奖励已下架";
        }
        if (startsAt != null && now.isBefore(startsAt)) {
            return "该奖励尚未开兑";
        }
        if (expiresAt != null && !now.isBefore(expiresAt)) {
            return "该奖励已过期";
        }
        return null;
    }

    /** 本地预读后的增量表达；真裁决是 {@code claimStock} 的条件 UPDATE。 */
    public GrowthReward withStockClaimed(Instant now) {
        if (!openFor(now)) {
            throw ErrorCode.CONFLICT.of(closedReason(now));
        }
        if (stockTotal != null && stockUsed >= stockTotal) {
            throw ErrorCode.CONFLICT.of("该奖励已兑完");
        }
        return new GrowthReward(id, tenantId, code, name, description, costPoints, stockTotal, stockUsed + 1,
                perAccountLimit, startsAt, expiresAt, state, createdAt, now, version + 1);
    }

    /** 撤销兑换后还库存（下限 0，绝不把行改成负数）。 */
    public GrowthReward withStockReleased(Instant now) {
        int released = Math.max(0, stockUsed - 1);
        return new GrowthReward(id, tenantId, code, name, description, costPoints, stockTotal, released,
                perAccountLimit, startsAt, expiresAt, state, createdAt, now, version + 1);
    }

    public GrowthReward withState(String next, Instant now) {
        return new GrowthReward(id, tenantId, code, name, description, costPoints, stockTotal, stockUsed,
                perAccountLimit, startsAt, expiresAt, next, createdAt, now, version + 1);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
