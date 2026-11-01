package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 邀请码（V133）：一个邀请人在一所学校同时只有一张有效码。
 *
 * <p>三条不可让渡的规则：
 * <ol>
 *   <li><b>同校唯一有效</b>：生成列 {@code active_inviter} + 唯一键兜底；作废后重新生成。</li>
 *   <li><b>次数与有效期都是硬约束</b>：裁决落在仓储的单行条件 UPDATE（{@code used_count < max_uses}
 *       与 {@code expires_at > now}），应用层预读只用来生成错误消息。</li>
 *   <li><b>一人终身只能被邀请一次</b>：由 {@code invite_redemption.uk_invite_invitee} 兜底，
 *       不靠应用层先查后插。</li>
 * </ol>
 */
public record InviteCode(
        PublicId id,
        long tenantId,
        PublicId inviterId,
        String code,
        String state,
        int maxUses,
        int usedCount,
        Instant expiresAt,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public static final String ACTIVE = "ACTIVE";
    public static final String DISABLED = "DISABLED";
    public static final Set<String> STATES = Set.of(ACTIVE, DISABLED);

    /** 可读字母表：Crockford Base32（去掉 I/L/O/U，输入侧再把 I/L 归一为 1、O 归一为 0）。 */
    public static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    public static final int CODE_LENGTH = 8;
    public static final Pattern CODE_SHAPE = Pattern.compile("[0-9A-HJKMNP-TV-Z]{8}");
    public static final int DEFAULT_MAX_USES = 20;
    public static final int MAX_USES_LIMIT = 1000;

    public InviteCode {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(inviterId, "inviterId");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (tenantId <= 0) {
            throw new IllegalArgumentException("邀请码租户必须为正: " + tenantId);
        }
        if (!STATES.contains(state)) {
            throw new IllegalArgumentException("邀请码状态非法: " + state);
        }
        if (!CODE_SHAPE.matcher(code).matches()) {
            throw new IllegalArgumentException("邀请码必须是 8 位 Crockford Base32: " + code);
        }
        if (maxUses < 1 || maxUses > MAX_USES_LIMIT) {
            throw ErrorCode.VALIDATION_FAILED.of("邀请码可用次数必须在 1~" + MAX_USES_LIMIT);
        }
        if (usedCount < 0 || usedCount > maxUses) {
            throw new IllegalArgumentException("已用次数越界: used=" + usedCount + " max=" + maxUses);
        }
        if (expiresAt != null && !expiresAt.isAfter(createdAt)) {
            throw new IllegalArgumentException("邀请码过期时间必须晚于创建时间");
        }
    }

    public static InviteCode create(PublicId id, long tenantId, PublicId inviterId, String code, int maxUses,
                                    Instant expiresAt, Instant now) {
        return new InviteCode(id, tenantId, inviterId, code, ACTIVE, maxUses, 0, expiresAt, now, now, 1L);
    }

    /** 可兑换：有效、未过期、未用尽。 */
    public boolean usableAt(Instant now) {
        Objects.requireNonNull(now, "now");
        return ACTIVE.equals(state) && (expiresAt == null || now.isBefore(expiresAt)) && usedCount < maxUses;
    }

    /** 校验失败原因（只有可兑换时返回 null）；服务层用它生成 409 的正文。 */
    public String unusableReason(Instant now) {
        if (!ACTIVE.equals(state)) {
            return "邀请码已作废";
        }
        if (expiresAt != null && !now.isBefore(expiresAt)) {
            return "邀请码已过期";
        }
        if (usedCount >= maxUses) {
            return "邀请码可用次数已用完";
        }
        return null;
    }

    /** 本地预读后的增量表达；真裁决是仓储的条件 UPDATE（只有它返回 true 才代表用掉一次）。 */
    public InviteCode withUse(Instant now) {
        if (!usableAt(now)) {
            throw ErrorCode.CONFLICT.of(unusableReason(now));
        }
        return new InviteCode(id, tenantId, inviterId, code, state, maxUses, usedCount + 1, expiresAt,
                createdAt, now, version + 1);
    }

    public InviteCode disabled(Instant now) {
        if (DISABLED.equals(state)) {
            return this;
        }
        return new InviteCode(id, tenantId, inviterId, code, DISABLED, maxUses, usedCount, expiresAt,
                createdAt, now, version + 1);
    }
}
