package com.feige.v2.social.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * 跨副本 WS 连接上限端口（IM 打磨 2026-10-24 R-1）：交付层（WS 接入侧）的实例级每用户
 * 上限之外的第二层——多副本部署下实例级上限会放大成 3×N，全局计数把"3 连接/用户"
 * 还原为跨副本事实。实现方（infrastructure，Redis 计数器）必须 fail-open——限流器自身
 * 故障不得阻断接入——且 {@code tryAcquire}/{@code release} 严格配对（acquire 成功的连接
 * 在关闭时必须 release，以会话属性登记为准）。未装配（单副本部署）时交付层只走
 * 实例级上限，行为与历史版本一致。
 */
public interface ChatConnectionLimiter {

    /** @return true = 已计入额度、允许接入；false = 超出全局上限（调用方须关闭连接） */
    boolean tryAcquire(PublicId userId);

    /** 释放一个已计入的额度（连接关闭时调用；未 acquire 过的 release 被实现方容忍）。 */
    void release(PublicId userId);
}
