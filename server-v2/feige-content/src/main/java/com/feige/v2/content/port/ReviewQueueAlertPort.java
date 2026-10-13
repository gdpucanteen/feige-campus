package com.feige.v2.content.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * 人工审核队列推送端口（V82 人工审核推送）：内容落入人工队列后的旁路通知。
 *
 * <p>动机：机审 RISKY/ERROR、本地敏感词命中或微信扫描未配置时内容会停在 UNDER_REVIEW，
 * 但管理端此前只能靠轮询才发现"队列里来了新东西"。本端口把"有人该来看了"这个事实
 * 推给管理端（实现方经 SSE 扇出给在线管理员，前端收到后重拉概况队列计数）。
 *
 * <p>约定：
 * <ul>
 *   <li>实现方<b>尽力而为</b>：扇出失败、无订阅者、执行器饱和都由实现方自行消化，
 *       绝不向上抛——推送是锦上添花的信号，管理端还有轮询兜底，
 *       它的故障不允许打断发布主链路（调用方亦有 try/catch 双保险）；</li>
 *   <li>负载刻意轻：只带 {@code tenantId + contentId}，不带正文与作者——
 *       在线管理员的浏览器标签不是受控审计面，队列明细始终以审核台接口为准；</li>
 *   <li>多副本部署下扇出按副本内存订阅者计：事件在处理副本上发出，
 *       连在别的副本的管理员收不到即时推送（等下一次轮询）——staging 单副本基线下成立，
 *       已知限制写在实现方。</li>
 * </ul>
 */
public interface ReviewQueueAlertPort {

    /** 通知："本租户有一条内容进入人工审核队列"。 */
    void contentEnteredHumanReview(long tenantId, PublicId contentId);
}
