package com.feige.service.domain.payment.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.payment.entity.UserWallet;

import java.math.BigDecimal;

/**
 * 用户通用钱包服务接口 — P1-T1.5 替代骑手钱包寄生写法
 * 每个用户都有独立钱包，不依赖骑手身份
 */
public interface UserWalletService extends IService<UserWallet> {

    /**
     * 获取用户钱包余额
     */
    BigDecimal getBalance(String userId);

    /**
     * 入账（充值/二手放款/赞赏结算/退款退回等）
     * @param userId 用户ID
     * @param amount 金额（正数）
     * @param changeType 变动类型: 1=充值 2=二手放款 3=赞赏结算 8=退款退回
     * @param relatedId 关联业务ID
     * @param description 描述
     */
    void addBalance(String userId, BigDecimal amount, int changeType, String relatedId, String description);

    /**
     * 冻结余额（提现阶段1: balance扣减 + frozen增加）
     * @return true=冻结成功, false=余额不足
     */
    boolean freezeBalance(String userId, BigDecimal amount);

    /**
     * 解冻余额（提现失败: frozen扣减 + balance恢复）
     */
    void unfreezeBalance(String userId, BigDecimal amount);

    /**
     * 确认冻结出账（提现成功: frozen扣减，不恢复balance）
     */
    void confirmFrozenOut(String userId, BigDecimal amount, String relatedId, String description);

    /**
     * BUG-1修复: 原子扣减钱包余额（退款回收已入账资金专用）。
     * CAS 语义: UPDATE bbs_user_wallet SET balance = balance - amount
     *           WHERE user_id = ? AND balance >= amount
     * 余额不足时 affected=0，返回 false，不产生任何写入与流水。
     *
     * @param userId 钱包属主
     * @param amount 扣减金额（正数）
     * @param changeType 流水变动类型: 7=退款扣回
     * @param relatedId 关联业务ID（原支付单号）
     * @param description 流水描述
     * @return true=扣减成功, false=余额不足（钱包不存在同样视为不足）
     */
    boolean deductBalance(String userId, BigDecimal amount, int changeType, String relatedId, String description);
}
