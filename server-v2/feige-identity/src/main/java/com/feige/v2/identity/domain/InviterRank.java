package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * 一名邀请人在某个窗口内的邀请成绩（V140，排行榜的行形状）。
 *
 * <p>它是 {@code invite_redemption} 上一组 {@code GROUP BY inviter_id} 的直接投影，
 * 不是聚合根：没有状态、没有版本、不参与任何裁决，因此 {@code firstInvitedAt} 只服务于一件事——
 * 并列时的先后（同一名次内先达成者排前），不代表这名邀请人第一次拿到阶梯奖励的时刻。
 *
 * <p>名次不在这里算。同一窗口里"人数严格大于我的人数"才是名次，那是查询级的事实，
 * 任何单行都无权自带，否则榜单第 3 名和"我的名次"会各算各的、对不上账。
 */
public record InviterRank(PublicId inviterId, long invitedCount, Instant firstInvitedAt) {

    public InviterRank {
        Objects.requireNonNull(inviterId, "inviterId");
        Objects.requireNonNull(firstInvitedAt, "firstInvitedAt");
        if (invitedCount <= 0) {
            throw new IllegalArgumentException("排行榜行至少要有 1 次成功邀请，得到 " + invitedCount);
        }
    }
}
