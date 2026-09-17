package com.feige.service.domain.user.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.user.entity.Vip;

/**
 * 会员服务接口
 * vipType: 1=月卡 2=季卡 3=年卡
 * state: 0=未生效 1=生效中 2=已过期 3=已退款(V8-R1/A-1 退款回收权益, 终态)
 */
public interface VipService extends IService<Vip> {

    /** state=1 生效中 */
    int STATE_ACTIVE = 1;
    /** state=2 已过期 */
    int STATE_EXPIRED = 2;
    /** V8-R1修复(A-1): state=3 已退款 — 退款管线吊销权益的终态，不参与过期扫描(expireAllExpiredVips 只扫 state=1) */
    int STATE_REFUNDED = 3;

    /** 获取用户当前会员信息 */
    Vip getMyVip(String userId);

    /** BUG-P2-47修复: VIP 过期状态更新 — 由定时任务调用 */
    void expireVipIfNeeded(String userId);

    /**
     * BUG-2修复: 全量过期扫描 — 将所有已到期但仍为 state=1 的记录 CAS 置 2，由定时任务兜底调用
     * @return 过期状态被更新的记录数
     */
    int expireAllExpiredVips();

    /** 检查用户是否为会员 */
    boolean isVip(String userId);

    /** 激活会员 — 需要验证支付订单 */
    Vip activateVip(String userId, int vipType, String orderNum);

    /**
     * V8-R1修复(dim-offensive A-1, P0): 退款管线权益回收 — 立即失效该用户当前有效会员。
     * <p>
     * 仅当存在 <b>state=1 且未到 expireTime</b> 的会员时执行 CAS 吊销（state 1→3 已退款）；
     * 无有效会员或 CAS 未命中（并发变动/已被定时任务过期）时返回 false，调用方必须拒绝退款，
     * 防"付费激活→原路退款→永久保留 VIP"无限循环，也防"VIP 已过期消费完→仍退款"反向套利。
     *
     * @param orderVipId 退款订单激活时关联的会员ID（payRecord.relatedId）；空值走原行为。
     *                    若与当前生效会员不一致（用户已用后续订单续费），跳过吊销并返回 true——
     *                    退款仅退该笔资金，不回收由其他订单支撑的现有权益。
     * @return true=已吊销或无需吊销(退款放行)；false=无有效VIP或并发冲突(调用方拒绝退款)
     */
    boolean revokeVipForRefund(String userId, String orderVipId);

    /**
     * V8-R1配套: 退款异步失败回调时恢复被 {@link #revokeVipForRefund} 吊销的会员（CAS state 3→1/2）。
     * <ul>
     *   <li>若退款在途期间用户已用新支付单重新激活（存在其他 state=1 记录），本记录仅落已过期(state=2)，避免双活；</li>
     *   <li>若 expireTime 已过，落已过期(state=2)；否则恢复生效(state=1)。</li>
     * </ul>
     *
     * @param vipId 被吊销的会员记录ID（PayRecord.relatedId）
     * @return true=已恢复/无需恢复(幂等)；false=恢复失败(调用方落人工补偿)
     */
    boolean restoreVipRevokedForRefund(String vipId);
}
