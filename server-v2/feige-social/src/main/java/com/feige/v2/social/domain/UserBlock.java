package com.feige.v2.social.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 用户拉黑关系（DM 作用域 v1）：双向静默——任一方拉黑对方，双向 DM 禁发。
 *
 * <p>幂等由 {@code (tenant_id, blocker_id, blocked_id)} 唯一键保证：重复拉黑由
 * 1062 翻译为幂等空操作。解除 = 删除行（拉黑是可逆关系事实，不追加历史）。
 * 内容 feed 的互相不可见不在本批建模（涉及全部列出口候选谓词，单独批次）。
 */
public record UserBlock(
        PublicId id,
        long tenantId,
        PublicId blockerId,
        PublicId blockedId,
        Instant createdAt) {

    public UserBlock {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(blockerId, "blockerId");
        Objects.requireNonNull(blockedId, "blockedId");
        Objects.requireNonNull(createdAt, "createdAt");
        if (tenantId <= 0) {
            throw ErrorCode.TENANT_CONTEXT_MISSING.of("拉黑关系缺少服务端签发的租户");
        }
        if (blockerId.equals(blockedId)) {
            throw ErrorCode.VALIDATION_FAILED.of("不能拉黑自己");
        }
    }

    public static UserBlock create(PublicId id, long tenantId, PublicId blockerId, PublicId blockedId,
                                   Instant createdAt) {
        return new UserBlock(id, tenantId, blockerId, blockedId, createdAt);
    }
}
