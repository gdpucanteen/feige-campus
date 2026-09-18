package com.feige.v2.commerce.port;

import java.time.Instant;

import com.feige.v2.kernel.id.PublicId;

/**
 * 对外订单号生成：数据库自增主键不得出现在契约里，因此订单号是需要单独生成的可读编号。
 *
 * <p>实现必须保证全局唯一（分布式序列或号段），并在同一租户内可前缀检索。
 */
public interface OrderNumberGenerator {

    String nextOrderNo(long tenantId, Channel channel, Instant at);

    enum Channel {
        SECONDHAND, ERRAND
    }

    /** 事件 ID 与仲裁案号等标识同样由端口提供，便于测试注入确定性 ID 以及崩溃后按同一 ID 重放。 */
    PublicId nextPublicId();
}
