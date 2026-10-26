package com.feige.v2.web.ws;

import com.feige.v2.kernel.id.PublicId;

/**
 * WS 会话注册端口：交付层持有连接（{@link ChatWebSocketHandler}），路由/投递语义在
 * {@code RealtimeDeliveryPort} 适配器（infrastructure，含跨实例转发与离线补发）。
 *
 * <p>为什么要单独一个端口：{@code RealtimeDeliveryPort} 面向的是"发消息的人"，
 * 本端口面向的是"连上来的人"——握手成功后，连接侧要把<b>会话代次 + 投递出口</b>登记进
 * 路由层，之后投递才能命中本实例。注册与注销的配对语义（同一收件人最新代次为准、
 * 陈旧代次的注销被忽略）由实现方保证。装配：bootstrap 把本端口桥到
 * {@code InMemoryRealtimeDelivery#registerSession}（一行适配，归基础设施轮）。
 */
public interface ChatSessionGateway {

    /**
     * 连接建立：登记路由令牌与投递出口。
     *
     * @return 会话代次（断开时配对注销的唯一凭据）
     */
    long registerSession(PublicId recipientId, ChatFrameSink sink);

    /** 连接关闭：按会话代次注销；代次不匹配（陈旧连接的迟到注销）被忽略。 */
    void unregisterSession(PublicId recipientId, long sessionGeneration);

    /**
     * 路由续期（IM 打磨 2026-10-24 E2）：客户端 ping 即连接活性证明——网关实现方顺延
     * 该代次令牌的过期点，长连接不再因令牌先过期而掉进离线补发。代次不匹配/无路由为
     * 幂等空操作；实现不得抛出（续期失败只损失"活连接续命"，下次 ping 再试）。
     */
    void renewSession(PublicId recipientId, long sessionGeneration);

    /** 投递出口：{@code payloadText} 已过访问判定，原样写入该收件人的连接。 */
    interface ChatFrameSink {

        /** @return false 表示连接已不可写（调用方按离线路径处理） */
        boolean push(String payloadText, String eventId);
    }
}
