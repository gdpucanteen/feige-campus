package com.feige.service.domain.trade.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.trade.entity.SecondHandChat;

import java.util.List;

/**
 * 二手交易聊天Service接口
 */
public interface SecondHandChatService extends IService<SecondHandChat> {

    SecondHandChat sendMessage(SecondHandChat chat, String userId);

    List<SecondHandChat> getChatList(String userId, String chatterId);

    void markRead(String chatId, String userId);

    long getUnreadCount(String userId);
}
