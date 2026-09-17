package com.feige.service.domain.trade.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.trade.entity.SecondHandChat;

import java.util.List;

/**
 * 二手交易聊天Service接口
 */
public interface SecondHandChatService extends IService<SecondHandChat> {

    /**
     * V4-R1-5: 出价单笔上限（元）— /offer 发送侧与 acceptOfferAndUpdatePrice 接受侧共用同一金额域，
     * 杜绝"可发送但永不可被接受"的死路出价（与提现单笔限额同量级）
     */
    java.math.BigDecimal MAX_OFFER_PRICE = new java.math.BigDecimal("10000");

    SecondHandChat sendMessage(SecondHandChat chat, String userId);

    List<SecondHandChat> getChatList(String userId, String chatterId);

    /**
     * Bug #215: 分页查询聊天记录
     */
    com.baomidou.mybatisplus.extension.plugins.pagination.Page<SecondHandChat> getChatListPage(
            String userId, String chatterId, int pageNum, int pageSize);

    void markRead(String chatId, String userId);

    long getUnreadCount(String userId);

    /**
     * P2: 卖家接受出价并更新商品价格
     * @param chatId 出价消息ID
     * @param sellerId 卖家ID（必须验证）
     * @param newPrice 新价格
     * @param itemId 商品ID
     */
    void acceptOfferAndUpdatePrice(String chatId, String sellerId, java.math.BigDecimal newPrice, String itemId);

    /**
     * P3: 发送商品卡片消息（IM统一 — 支持商品卡片类型）
     * @param receiverId 接收者ID
     * @param itemId 商品ID
     * @param senderId 发送者ID
     * @return 消息实体
     */
    SecondHandChat sendItemCard(String receiverId, String itemId, String senderId);
}
