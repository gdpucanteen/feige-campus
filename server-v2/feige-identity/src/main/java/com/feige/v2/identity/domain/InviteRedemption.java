package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 邀请兑换事实（V133，append-only）：谁用哪张码邀请了谁、双方各得多少积分。
 *
 * <p>唯一性回收敛在库上：{@code uk_invite_invitee (invitee_id)} 保证一个账号终身只被邀请一次；
 * 重复提交/并发双击由它裁决，不靠应用层先查后插。
 */
public record InviteRedemption(
        PublicId id,
        long tenantId,
        PublicId codeId,
        PublicId inviterId,
        PublicId inviteeId,
        int inviterPoints,
        int inviteePoints,
        Instant createdAt) {

    public InviteRedemption {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(codeId, "codeId");
        Objects.requireNonNull(inviterId, "inviterId");
        Objects.requireNonNull(inviteeId, "inviteeId");
        Objects.requireNonNull(createdAt, "createdAt");
        if (tenantId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("邀请兑换缺少租户归属");
        }
        if (inviterId.equals(inviteeId)) {
            throw ErrorCode.VALIDATION_FAILED.of("不能邀请自己");
        }
        if (inviterPoints < 0 || inviteePoints < 0) {
            throw ErrorCode.VALIDATION_FAILED.of("邀请奖励积分不得为负");
        }
    }
}
