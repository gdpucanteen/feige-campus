package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code announcement} 行（V7）。
 *
 * <p>列对应：{@code id / tenant_id / title / body_ciphertext / audience / state / publish_at /
 * expire_at / policy_version / created_by / version / created_at}。
 *
 * <p>{@code policyVersion} 在发布时固化：公告正文按"发布当时的策略"登记，
 * 策略变更后由重算任务判断是否需要撤回或重新发布 —— 不允许悄悄改历史。
 *
 * <p>{@code audience} 是读者侧过滤的真实口径：
 * <ul>
 *   <li>{@code ALL}：全校可见；</li>
 *   <li>{@code VERIFIED_ONLY}：仅已认证学生可见，读路径按 {@code ViewerAccess.verified()} 过滤。</li>
 * </ul>
 * 没有 board 级成员关系事实，因此不提供 {@code BOARD_ONLY}（不给没有落点的选项）。
 */
public record Announcement(
        PublicId id,
        long tenantId,
        String title,
        String body,
        String audience,
        String state,
        Instant publishAt,
        Instant expireAt,
        long policyVersion,
        PublicId createdBy,
        long version,
        Instant createdAt) {

    public static final String DRAFT = "DRAFT";
    public static final String PUBLISHED = "PUBLISHED";
    public static final String EXPIRED = "EXPIRED";
    public static final String WITHDRAWN = "WITHDRAWN";

    public static final String AUDIENCE_ALL = "ALL";
    public static final String AUDIENCE_VERIFIED_ONLY = "VERIFIED_ONLY";

    public Announcement {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(state, "state");
        audience = audience == null || audience.isBlank() ? AUDIENCE_ALL : audience;
        if (!AUDIENCE_ALL.equals(audience) && !AUDIENCE_VERIFIED_ONLY.equals(audience)) {
            throw new IllegalArgumentException("公告受众必须是 ALL 或 VERIFIED_ONLY，收到 " + audience);
        }
        if (title == null || title.isBlank() || title.length() > 200) {
            throw new IllegalArgumentException("公告标题缺失或超过 200 字符");
        }
        if (expireAt != null && publishAt != null && !expireAt.isAfter(publishAt)) {
            throw new IllegalArgumentException("公告过期时间必须晚于发布时间");
        }
    }

    public static Announcement draft(PublicId id, long tenantId, String title, String body, PublicId createdBy,
                                     Instant createdAt) {
        return draft(id, tenantId, title, body, AUDIENCE_ALL, createdBy, createdAt);
    }

    public static Announcement draft(PublicId id, long tenantId, String title, String body, String audience,
                                     PublicId createdBy, Instant createdAt) {
        return new Announcement(id, tenantId, title, body, audience, DRAFT, null, null, 1L, createdBy, 1L,
                createdAt);
    }

    public boolean liveAt(Instant now) {
        return PUBLISHED.equals(state)
                && (publishAt == null || !publishAt.isAfter(now))
                && (expireAt == null || now.isBefore(expireAt));
    }

    public Announcement published(Instant publishAt, Instant expireAt, long policyVersion) {
        return new Announcement(id, tenantId, title, body, audience, PUBLISHED, publishAt, expireAt, policyVersion,
                createdBy, version + 1, createdAt);
    }

    /**
     * 编辑草稿/已撤回公告的标题与正文：已发布内容不能悄悄改历史，必须先撤回。
     * 版本 +1，发布时刻/策略版本保持原值（编辑不改变"曾经发布过"的事实）。
     */
    public Announcement edited(String newTitle, String newBody) {
        if (!DRAFT.equals(state) && !WITHDRAWN.equals(state)) {
            throw com.feige.v2.kernel.error.ErrorCode.CONTENT_STATE_TRANSITION_DENIED
                    .of("公告状态 " + state + " 不可编辑，请先撤回");
        }
        return new Announcement(id, tenantId, newTitle, newBody, audience, state, publishAt, expireAt,
                policyVersion, createdBy, version + 1, createdAt);
    }

    public Announcement withdrawn() {
        return new Announcement(id, tenantId, title, body, audience, WITHDRAWN, publishAt, expireAt, policyVersion,
                createdBy, version + 1, createdAt);
    }

    public Announcement expired() {
        return new Announcement(id, tenantId, title, body, audience, EXPIRED, publishAt, expireAt, policyVersion,
                createdBy, version + 1, createdAt);
    }

    /** 受众是否允许该读者看到：ALL 对全校开放，VERIFIED_ONLY 只对已认证读者开放。 */
    public boolean visibleTo(boolean verifiedViewer) {
        return AUDIENCE_ALL.equals(audience) || verifiedViewer;
    }
}
