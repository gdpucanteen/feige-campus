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
public record ContentPartyState(PublicId contentId, PartyFacts facts, int signedUpCount, Instant closedAt,
                                Boolean viewerJoined) {

    /** 历史口径便捷构造（关闭事实引入前的调用方）：报名开放。 */
    public ContentPartyState(PublicId contentId, PartyFacts facts, int signedUpCount, Boolean viewerJoined) {
        this(contentId, facts, signedUpCount, null, viewerJoined);
    }

    /** 满员判定：有效报名数达到人数上限（报名与退出的事实在同一行上，不存在中间态）。 */
    public boolean full() {
        return signedUpCount >= facts.capacity();
    }

    /** 组织者已关闭报名（P0-4/8）：关闭后 join 恒拒绝，quit 与名册不受影响。 */
    public boolean closed() {
        return closedAt != null;
    }

    /** 报名通道的生效口径：关闭优先于截止——两个都算"不再能报名"。 */
    public Instant effectiveDeadline() {
        return facts.effectiveDeadline();
    }
}
