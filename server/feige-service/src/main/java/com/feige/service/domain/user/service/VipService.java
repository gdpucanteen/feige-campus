package com.feige.service.domain.user.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.user.entity.Vip;

/**
 * 会员服务接口
 * vipType: 1=月卡 2=季卡 3=年卡
 * state: 0=未生效 1=生效中 2=已过期
 */
public interface VipService extends IService<Vip> {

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
}
