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
}
