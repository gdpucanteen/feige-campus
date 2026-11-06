package com.feige.v2.content.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * 组局报名通知端口（组局生命周期 P0-8，2026-11-06）。
 *
 * <p>内容域只发布"有人报名/退出了组织者的组局"这件事，收件人解析、退订检查、模板渲染、
 * 实时推送全部留在社交通知域——内容域不依赖 feige-social（模块依赖方向不可逆），
 * 由 bootstrap 装配层把端口桥到 {@code NotificationApplicationService.issue}。
 *
 * <p>实现方必须幂等（弱网重试不产生第二条通知），通知失败不得阻断报名主链路
 * （报名事实已落库；实现侧吞异常或调用方兜底，两处都在）。
 */
public interface PartyNotificationPort {

    /** 有人报名：收件人=组织者（content.authorId），操作者=报名人。 */
    void onMemberJoined(long tenantId, PublicId contentId, PublicId organizerId, PublicId memberId);

    /** 有人退出：收件人=组织者。 */
    void onMemberQuit(long tenantId, PublicId contentId, PublicId organizerId, PublicId memberId);
}
