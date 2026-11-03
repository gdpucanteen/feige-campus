package com.feige.v2.platform.operation;

/**
 * 审批到达提醒端口：把"有一张审批单等你复核"写进复核人的平台收件箱。
 *
 * <p><b>为什么这是个端口而不是审批服务自己发通知</b>：收件人解析要读 {@code tenant_membership}
 * （身份上下文的租户成员表），而 {@code feige-platform} 只依赖 kernel/contracts，看不见身份层的端口。
 * 与 V91 的登录安全告警同一形状：领域侧只声明"该提醒了"，实现落在 bootstrap 装配层
 * （{@code event.ApprovalReviewNotifier}），那里同时看得见通知应用服务与成员仓储。
 *
 * <p><b>这条链的读者是谁</b>：管理端控制台的平台通知收件箱（{@code GET /api/v2/notifications/platform}）
 * 与小程序本人收件箱。在此之前，审批单只有"管理员主动打开审批中心"这一条发现路径，
 * 侧栏角标也只在已经登录控制台时才起作用——24 小时有效期因此实际上被用来等人开门。
 *
 * <p><b>失败语义</b>：提醒是旁路。实现不得抛出异常打断审批写入；调用方
 * （{@link ApprovalApplicationService}）也一律按"投递失败只留 WARN"处理。
 * 真正的待复核事实源是 {@code ApprovalRepository.countPending}，不是这里落的通知行。
 */
public interface ApprovalReminderPort {

    /**
     * 提醒的两种触发，各自决定幂等键里的 action 段：
     * <ul>
     *   <li>{@code ARRIVAL}：审批单刚创建（PENDING），请有权限的人来复核；</li>
     *   <li>{@code SECOND_VOTE}：双人复核的单子已经收到一票且未被驳回，还差一票——
     *       这一票只能由<b>另一个人</b>投（申请人和首票人都不能重复投），所以提醒照发，
     *       由服务端的状态机去拒绝不合格的那一票，而不是在提醒这一层猜谁会投。</li>
     * </ul>
     * 两段 action 不同键，因此同一张单的"到达"与"缺一票"各自只落一条事实，互不覆盖。
     */
    enum Reason {
        ARRIVAL,
        SECOND_VOTE
    }

    /**
     * 通知本租户里**还能推动这张单**的管理员。
     *
     * <p>收件人集合 = 生效中的租户成员 ∩ {@code ActorRole.canOperateMoney()}（与审批控制器
     * {@code V2AdminRequests.moneyOperator} 同一枚谓词，被提醒的人必须真有复核入口）
     * − 申请人（不得自审）− {@code alreadyReviewed}（已经投过票的人）。
     * 把 {@code alreadyReviewed} 显式传进来而不是让实现去反查：首票人刚投完就被催"还差一票"
     * 是一条谎话，而这一格事实在调用方手上就有（{@code ApprovalView.decisions()}）。
     *
     * <p>实现必须是<b>至多一次</b>语义：同一 {@code (收件人, 审批单, 触发原因)} 重复调用只应
     * 落一条通知事实（靠 {@code uk_notification_dedupe}，不是靠内存去重）。
     */
    void notifyReviewers(ApprovalRequest request, Reason reason, java.util.List<com.feige.v2.kernel.id.PublicId> alreadyReviewed);
}
