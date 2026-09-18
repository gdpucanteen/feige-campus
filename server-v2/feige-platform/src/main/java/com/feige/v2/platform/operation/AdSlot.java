package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code ad_slot} 行（V7）。
 *
 * <p>广告位列对应：{@code id / tenant_id / placement / creative_ciphertext / target_url / start_at /
 * end_at / impressions_cap / state / version}。
 *
 * <p>{@code targetUrl} 只允许 http/https 且不得为可执行域：运营配的外链是钓鱼入口，
 * 判定在应用层完成（纯 Java，不依赖网络库）。
 */
public record AdSlot(
        PublicId id,
        long tenantId,
        String placement,
        String creative,
        String targetUrl,
        Instant startAt,
        Instant endAt,
        Long impressionsCap,
        String state,
        long version) {

    public static final String DRAFT = "DRAFT";
    public static final String ACTIVE = "ACTIVE";
    public static final String PAUSED = "PAUSED";
    public static final String FINISHED = "FINISHED";

    public AdSlot {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(placement, "placement");
        Objects.requireNonNull(state, "state");
        if (startAt == null || endAt == null || !endAt.isAfter(startAt)) {
            throw new IllegalArgumentException("投放起止时间非法");
        }
        if (impressionsCap != null && impressionsCap < 0) {
            throw new IllegalArgumentException("曝光上限不得为负");
        }
    }

    public static AdSlot draft(PublicId id, long tenantId, String placement, String creative, String targetUrl,
                               Instant startAt, Instant endAt, Long impressionsCap) {
        return new AdSlot(id, tenantId, placement, creative, targetUrl, startAt, endAt, impressionsCap, DRAFT, 1L);
    }

    public AdSlot activate() {
        return new AdSlot(id, tenantId, placement, creative, targetUrl, startAt, endAt, impressionsCap, ACTIVE,
                version + 1);
    }

    public AdSlot pause() {
        return new AdSlot(id, tenantId, placement, creative, targetUrl, startAt, endAt, impressionsCap, PAUSED,
                version + 1);
    }

    public AdSlot finish() {
        return new AdSlot(id, tenantId, placement, creative, targetUrl, startAt, endAt, impressionsCap, FINISHED,
                version + 1);
    }

    /** 在投判定：时间窗内 + 状态 ACTIVE。 */
    public boolean liveAt(Instant now) {
        return ACTIVE.equals(state) && !now.isBefore(startAt) && now.isBefore(endAt);
    }

    /** 是否还能曝光（未达上限）。 */
    public boolean withinCap(long impressions) {
        return impressionsCap == null || impressions < impressionsCap;
    }

    /** 外链白名单判定：只允许 http/https，禁止 javascript/data/file 等可执行或本地协议。 */
    public Optional<String> invalidTargetUrlReason() {
        if (targetUrl == null || targetUrl.isBlank()) {
            return Optional.empty();
        }
        String lowered = targetUrl.trim().toLowerCase();
        if (!(lowered.startsWith("https://") || lowered.startsWith("http://"))) {
            return Optional.of("仅允许 http/https 跳转链接");
        }
        if (lowered.startsWith("javascript:") || lowered.startsWith("data:") || lowered.startsWith("file:")) {
            return Optional.of("禁止可执行或本地协议");
        }
        if (lowered.contains("@") || lowered.contains("..")) {
            return Optional.of("链接包含可疑字符");
        }
        return Optional.empty();
    }
}
