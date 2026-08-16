package com.feige.service.domain.trade.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.trade.entity.SecondHandChat;
import com.feige.service.domain.trade.mapper.SecondHandChatMapper;
import com.feige.service.domain.trade.service.SecondHandChatService;
import com.feige.common.utils.IdUtils;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 二手交易聊天Service实现
 *
 * T4.2修复: sendMessage 写入用 senderId 字段、查询用 userId 字段，字段错位导致消息恒空。
 * 重写为与 ChatServiceImpl 一致的双副本模式：发送者一份(userId=sender, chatterId=receiver)，
 * 接收者一份(userId=receiver, chatterId=sender)，读写统一使用 userId + chaterId 字段。
 */
@Slf4j
@Service
public class SecondHandChatServiceImpl extends ServiceImpl<SecondHandChatMapper, SecondHandChat> implements SecondHandChatService {

    @org.springframework.beans.factory.annotation.Autowired
    private com.feige.service.domain.trade.service.SecondhandService secondhandService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SecondHandChat sendMessage(SecondHandChat chat, String userId) {
        // 自发自收拦截
        if (userId.equals(chat.getReceiverId())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "不能给自己发消息");
        }

        // 内容校验和XSS过滤
        if (chat.getMessageContent() == null || chat.getMessageContent().trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "消息内容不能为空");
        }
        if (chat.getMessageContent().length() > 2000) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "消息内容过长");
        }
        // 安全修复: 使用Jsoup做XSS消毒（与ChatServiceImpl/ChatWebSocketHandler一致），弱正则可被绕过
        String sanitizedContent = Jsoup.clean(chat.getMessageContent(), Safelist.none());
        if (sanitizedContent.isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "消息内容不能为空");
        }
        // H-6修复: 敏感词/诈骗话术过滤 — 检测站外引流和诈骗模式
        String warning = detectSensitiveContent(sanitizedContent);
        if (warning != null) {
            log.warn("二手聊天敏感内容拦截: sender={}, receiver={}, warning={}", userId, chat.getReceiverId(), warning);
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, warning);
        }
        chat.setMessageContent(sanitizedContent);

        LocalDateTime now = LocalDateTime.now();

        // 发送者副本: userId=sender, chatterId=receiver, state=2(已读), readState=1
        SecondHandChat senderCopy = new SecondHandChat();
        senderCopy.setId(IdUtils.generateId());
        senderCopy.setSenderId(userId);
        senderCopy.setReceiverId(chat.getReceiverId());
        senderCopy.setUserId(userId);
        senderCopy.setChatterId(chat.getReceiverId());
        senderCopy.setMessageType(1);
        senderCopy.setMessageContent(chat.getMessageContent());
        senderCopy.setState(2);
        senderCopy.setReadState(1);
        senderCopy.setCreateTime(now);
        senderCopy.setUpdateTime(now);
        save(senderCopy);

        // 接收者副本: userId=receiver, chatterId=sender, state=1(未读), readState=0
        SecondHandChat receiverCopy = new SecondHandChat();
        receiverCopy.setId(IdUtils.generateId());
        receiverCopy.setSenderId(userId);
        receiverCopy.setReceiverId(chat.getReceiverId());
        receiverCopy.setUserId(chat.getReceiverId());
        receiverCopy.setChatterId(userId);
        receiverCopy.setMessageType(1);
        receiverCopy.setMessageContent(chat.getMessageContent());
        receiverCopy.setState(1);
        receiverCopy.setReadState(0);
        receiverCopy.setCreateTime(now);
        receiverCopy.setUpdateTime(now);
        save(receiverCopy);

        log.info("二手聊天发送成功: sender={}, receiver={}", userId, chat.getReceiverId());
        return senderCopy;
    }

    @Override
    public List<SecondHandChat> getChatList(String userId, String chatterId) {
        LambdaQueryWrapper<SecondHandChat> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SecondHandChat::getUserId, userId);
        if (chatterId != null) {
            wrapper.eq(SecondHandChat::getChatterId, chatterId);
        }
        wrapper.orderByDesc(SecondHandChat::getCreateTime);
        return list(wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markRead(String chatId, String userId) {
        // CAS原子UPDATE防止并发重复标记已读
        int affected = baseMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<SecondHandChat>()
                .eq(SecondHandChat::getId, chatId)
                .eq(SecondHandChat::getUserId, userId)
                .eq(SecondHandChat::getReadState, 0)
                .set(SecondHandChat::getReadState, 1)
                .set(SecondHandChat::getState, 2)
                .set(SecondHandChat::getUpdateTime, LocalDateTime.now()));

        if (affected == 0) {
            SecondHandChat chat = getById(chatId);
            if (chat == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "消息不存在");
            }
            if (!userId.equals(chat.getUserId())) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作");
            }
            // 已读过，幂等返回
        }
    }

    @Override
    public long getUnreadCount(String userId) {
        return count(new LambdaQueryWrapper<SecondHandChat>()
                .eq(SecondHandChat::getUserId, userId)
                .eq(SecondHandChat::getReadState, 0));
    }

    /**
     * P2: 卖家接受出价并更新商品价格
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void acceptOfferAndUpdatePrice(String chatId, String sellerId, java.math.BigDecimal newPrice, String itemId) {
        // 1. 查找出价消息
        SecondHandChat offerMsg = getById(chatId);
        if (offerMsg == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "出价消息不存在");
        }
        // 2. 验证卖家身份：接收者=卖家
        if (!sellerId.equals(offerMsg.getReceiverId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只有卖家可以接受出价");
        }
        // 3. 更新商品价格
        com.feige.service.domain.trade.entity.Secondhand item = secondhandService.getById(itemId);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        if (!sellerId.equals(item.getPublisherId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只有商品发布者可以改价");
        }
        // CAS 更新价格
        secondhandService.getBaseMapper().update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<com.feige.service.domain.trade.entity.Secondhand>()
                        .eq(com.feige.service.domain.trade.entity.Secondhand::getId, itemId)
                        .set(com.feige.service.domain.trade.entity.Secondhand::getOrderCost, newPrice));
        // 4. 发送系统消息通知买家
        SecondHandChat notify = new SecondHandChat();
        notify.setReceiverId(offerMsg.getSenderId());
        notify.setMessageContent("卖家已接受您的出价 ¥" + newPrice.toPlainString() + "，请尽快下单。");
        sendMessage(notify, sellerId);
        log.info("卖家接受出价: seller={}, buyer={}, itemId={}, newPrice={}", sellerId, offerMsg.getSenderId(), itemId, newPrice);
    }

    /**
     * P3: 发送商品卡片消息
     * IM统一: messageType=10 表示商品卡片消息
     * 消息内容为商品ID，前端根据ID渲染商品卡片
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public SecondHandChat sendItemCard(String receiverId, String itemId, String senderId) {
        if (senderId.equals(receiverId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "不能给自己发消息");
        }
        // 验证商品存在
        com.feige.service.domain.trade.entity.Secondhand item = secondhandService.getById(itemId);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在");
        }

        LocalDateTime now = LocalDateTime.now();
        // 发送者副本
        SecondHandChat senderCopy = new SecondHandChat();
        senderCopy.setId(IdUtils.generateId());
        senderCopy.setSenderId(senderId);
        senderCopy.setReceiverId(receiverId);
        senderCopy.setUserId(senderId);
        senderCopy.setChatterId(receiverId);
        senderCopy.setMessageType(10); // 商品卡片消息
        senderCopy.setMessageContent(itemId); // 内容为商品ID
        senderCopy.setState(2);
        senderCopy.setReadState(1);
        senderCopy.setCreateTime(now);
        senderCopy.setUpdateTime(now);
        save(senderCopy);

        // 接收者副本
        SecondHandChat receiverCopy = new SecondHandChat();
        receiverCopy.setId(IdUtils.generateId());
        receiverCopy.setSenderId(senderId);
        receiverCopy.setReceiverId(receiverId);
        receiverCopy.setUserId(receiverId);
        receiverCopy.setChatterId(senderId);
        receiverCopy.setMessageType(10);
        receiverCopy.setMessageContent(itemId);
        receiverCopy.setState(1);
        receiverCopy.setReadState(0);
        receiverCopy.setCreateTime(now);
        receiverCopy.setUpdateTime(now);
        save(receiverCopy);

        log.info("二手商品卡片消息发送: sender={}, receiver={}, itemId={}", senderId, receiverId, itemId);
        return senderCopy;
    }

    /**
     * H-6修复: 敏感词/诈骗话术检测
     * 检测站外引流（加微信/QQ/电话）和诈骗话术（线下转账/先款后货等）
     * @return 拦截原因，null 表示通过
     */
    private String detectSensitiveContent(String content) {
        if (content == null) return null;
        String lower = content.toLowerCase();
        // 站外引流/诈骗话术模式
        String[] scamPatterns = {
            "加微信", "加q", "加qq", "微信号", "qq号", "v信", "vx", "加v",
            "扫码", "二维码付款", "线下转账", "银行转账", "支付宝转账",
            "先付款", "先打款", "先交钱", "定金", "预付款",
            "假客服", "退款理赔", "刷单", "兼职刷",
        };
        for (String pattern : scamPatterns) {
            if (lower.contains(pattern.toLowerCase())) {
                return "消息包含敏感内容（禁止站外引流/线下交易），请使用平台担保交易";
            }
        }
        // 电话号码检测（11位手机号）
        if (content.matches(".*1[3-9]\\d{9}.*")) {
            return "消息包含手机号，请使用平台担保交易，禁止站外引流";
        }
        // QQ号检测（5-12位纯数字）
        if (content.matches(".*\\b[1-9]\\d{4,11}\\b.*") && lower.contains("qq")) {
            return "消息包含QQ号，请使用平台担保交易，禁止站外引流";
        }
        return null;
    }
}
