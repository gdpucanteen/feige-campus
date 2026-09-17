package com.feige.service.domain.ai.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.ai.entity.AIToken;

/**
 * AI Token服务
 * 管理用户AI积分余额
 */
public interface AITokenService extends IService<AIToken> {

    /**
     * 获取用户AI积分
     */
    AIToken getAITokenByUserId(String userId);

    /**
     * 消耗AI积分
     */
    boolean consumeToken(String userId, int amount);

    /**
     * Bug #222: 带幂等key的扣分方法，防止重试导致重复扣分
     * @param userId 用户ID
     * @param amount 扣分数量
     * @param idempotencyKey 幂等键（如订单号/请求ID）
     * @return 是否扣分成功
     */
    boolean consumeTokenIdempotent(String userId, int amount, String idempotencyKey);

    /**
     * 充值AI积分
     */
    AIToken rechargeToken(String userId, int amount, String orderNum);

    /**
     * D3-04修复: 退款前原子扣回已入账的资源点。
     * 仅扣 tokenNum，不推进 totalConsume（退款扣回不是消费）；
     * CAS 条件 tokenNum >= amount 与 consumeToken 一致，余额不足返回 false，由调用方拒绝退款。
     *
     * @param userId   用户ID
     * @param amount   扣回资源点数
     * @param orderNum 关联退款订单号（审计用）
     * @return true=扣回成功 false=余额不足
     */
    boolean refundDeductTokens(String userId, int amount, String orderNum);

    /**
     * D3-04配套: 退款失败/发起失败时回补已扣回的资源点。
     * 只回补 tokenNum，不推进 totalRecharge（避免虚增充值统计）。
     *
     * @param userId   用户ID
     * @param amount   回补资源点数
     * @param orderNum 关联退款订单号（审计用）
     */
    void refundRestoreTokens(String userId, int amount, String orderNum);

    /**
     * BUG-002/协调点4: 获取AI Token统计数据
     * @return 包含总用户数、总充值、总消耗、活跃用户数等统计信息
     */
    java.util.Map<String, Object> getStats();

    /**
     * 管理端: 按用户分页查询 AI 用量（余额/累计充值/累计消费）
     * bbs_ai_token 无 school_id，学校租户过滤经 User 表解析该校用户集合后 in 查询实现。
     *
     * @param page     页码
     * @param pageSize 页大小
     * @param keyword  可选，模糊匹配 userId 或昵称
     * @param schoolId 可选，学校租户过滤（null=全部，仅超管使用）
     * @return 分页结果，每行: userId/nickname/balance/totalRecharge/totalConsume/updateTime
     */
    Page<java.util.Map<String, Object>> pageUserUsage(int page, int pageSize, String keyword, Integer schoolId);
}
