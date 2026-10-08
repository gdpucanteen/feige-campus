package com.feige.v2.social.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 用户限制关系（DM 作用域 v1，V68）：单向收件方向过滤——被限制方发出的私信
 * 不进限制方的收件箱（落请求视角）、不自动接受请求态、不产生推送通知。
 *
 * <p>与 V55 拉黑同构：幂等由 {@code (tenant_id, restrictor_id, restricted_id)} 唯一键保证，
 * 解除 = 删除行（可逆关系事实）。限制是<b>单向、静默</b>的：对方全程无感知，
 * 与拉黑（双向禁发、发送被拒）不同。站内全域效果（评论审批、提及拒绝）不在本批建模。
 */
public record UserRestrict(
        PublicId id,
        long tenantId,
        PublicId restrictorId,
        PublicId restrictedId,
        Instant createdAt) {

    public UserRestrict {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(restrictorId, "restrictorId");
        Objects.requireNonNull(restrictedId, "restrictedId");
        Objects.requireNonNull(createdAt, "createdAt");
        if (tenantId <= 0) {
            throw ErrorCode.TENANT_CONTEXT_MISSING.of("限制关系缺少服务端签发的租户");
        }
        if (restrictorId.equals(restrictedId)) {
            throw ErrorCode.VALIDATION_FAILED.of("不能限制自己");
        }
    }

    public static UserRestrict create(PublicId id, long tenantId, PublicId restrictorId, PublicId restrictedId,
                                      Instant createdAt) {
        return new UserRestrict(id, tenantId, restrictorId, restrictedId, createdAt);
    }
}
