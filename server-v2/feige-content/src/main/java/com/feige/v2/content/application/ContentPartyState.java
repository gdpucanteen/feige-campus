package com.feige.v2.content.application;

import java.time.Instant;

import com.feige.v2.content.domain.PartyFacts;
import com.feige.v2.kernel.id.PublicId;

/**
 * 组局的读出口状态（详情与报名/退出回执共用同一形状）。
 *
 * <p>{@code viewerJoined} 是<b>读者维度</b>事实：只在详情出口按请求现算（缓存只存共享投影，
 * 绝不落 viewerJoined）；未登录为 null（缺席而不是 false——匿名访客没有"是否已报名"）。
 * 列表轻量摘要复用本类型但恒不带 viewerJoined/full（契约把这两格定义为详情专属）。
 */
public record ContentPartyState(PublicId contentId, PartyFacts facts, int signedUpCount, Boolean viewerJoined) {

    /** 满员判定：有效报名数达到人数上限（报名与退出的事实在同一行上，不存在中间态）。 */
    public boolean full() {
        return signedUpCount >= facts.capacity();
    }

    /** 报名截止的生效口径（未显式设置即组局时间），详情页"已截止"态用它判定。 */
    public Instant effectiveDeadline() {
        return facts.effectiveDeadline();
    }
}
