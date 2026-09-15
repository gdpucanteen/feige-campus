package com.feige.service.domain.social.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.social.entity.Chat;

/**
 * 私信服务接口
 */
public interface ChatService extends IService<Chat> {

    /** 发送消息 */
    Chat sendMessage(Chat chat);

    /** 分页查询消息列表 */
    Page<Chat> pageMessages(int page, int pageSize, String userId, String chatterId);

    /** 标记消息为已读 */
    void markAsRead(String userId, String chatterId);

    /** 获取会话列表 (P11修复: 添加分页，避免加载全量消息) */
    Page<Chat> getChatList(String userId, int page, int pageSize);

    /** 获取当前用户未读私信条数（接收者副本，state=1）。 */
    long getUnreadCount(String userId);

    /**
     * 收尾修复(AF1/AF2配套): 撤回消息 — 仅消息发送者可撤回，bbs_chat.state 置 3(已撤回)，
     * 与 WS ChatWebSocketHandler 撤回落库语义一致。
     * V2复审修复(V2-1/V2-D2-06): bbs_chat 为双方各存一份副本设计，撤回时同步更新
     * 发送者/接收者两份副本的 state，防止接收者拉历史时消息"复活"。
     *
     * @return 是否撤回成功
     */
    boolean recallMessage(String messageId, String userId);

    /**
     * 收尾修复: 删除会话 — 删除当前用户侧的会话消息副本（对方副本保留，单侧删除语义）。
     * bbs_chat 无软删字段，采用物理删除当前用户 (userId, chatterId) 的消息副本。
     */
    void deleteConversation(String userId, String chatterId);
}
