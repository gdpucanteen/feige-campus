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

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.mq.MessageProducer messageProducer;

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
        senderCopy.setId(IdUtils.generateOrderedId());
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
        receiverCopy.setId(IdUtils.generateOrderedId());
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
        // Bug #215修复: getChatList增加分页，原实现返回全部消息，大量消息时内存溢出
        return getChatListPage(userId, chatterId, 1, 200).getRecords();
    }

    @Override
    public com.baomidou.mybatisplus.extension.plugins.pagination.Page<SecondHandChat> getChatListPage(
            String userId, String chatterId, int pageNum, int pageSize) {
        // Bug #215: 分页查询聊天记录，默认每次最多200条
        if (pageSize > 200) {
            pageSize = 200;
        }
        LambdaQueryWrapper<SecondHandChat> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SecondHandChat::getUserId, userId);
        if (chatterId != null) {
            wrapper.eq(SecondHandChat::getChatterId, chatterId);
        }
        wrapper.orderByDesc(SecondHandChat::getCreateTime);
        return page(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(pageNum, pageSize), wrapper);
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
        // 4. Bug #216修复: 发送系统消息通知买家（带消息类型标记）
        SecondHandChat notify = new SecondHandChat();
        notify.setReceiverId(offerMsg.getSenderId());
        notify.setMessageContent("卖家已接受您的出价 ¥" + newPrice.toPlainString() + "，请尽快下单。");
        sendMessage(notify, sellerId);
        // Bug #216: 尝试发送实时通知（WebSocket推送）
        try {
            notifyUser(offerMsg.getSenderId(), "出价被接受", "卖家已接受您的出价，请尽快下单");
        } catch (Exception e) {
            log.warn("发送实时通知失败: userId={}, error={}", offerMsg.getSenderId(), e.getMessage());
        }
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
        senderCopy.setId(IdUtils.generateOrderedId());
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
        receiverCopy.setId(IdUtils.generateOrderedId());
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
        // Bug #217修复: QQ号检测改进
        // 原正则 .*\\b[1-9]\\d{4,11}\\b.* 配合 lower.contains("qq") 条件
        // 问题1: \\b 在数字边界不总是正常工作
        // 问题2: 只要内容中任何位置出现"qq"就触发，过于宽浮
        // 修复: 改为检测"qq"后紧跟数字的模式，或"qq号"后跟数字
        if (content.matches(".*(?:qq|扣扣|q\\s*号).{0,3}[1-9]\\d{4,11}.*")
                || content.matches(".*[1-9]\\d{4,11}.{0,3}(?:qq|扣扣).*")) {
            return "消息包含QQ号，请使用平台担保交易，禁止站外引流";
        }
        return null;
    }

    /**
     * Bug #216: 发送实时通知给用户
     * 通过MQ发送异步通知，由WebSocket消费端推送给在线用户
     */
    private void notifyUser(String userId, String title, String content) {
        if (messageProducer == null) {
            log.debug("MessageProducer未注入，跳过实时通知: userId={}", userId);
            return;
        }
        try {
            messageProducer.sendNotification(
                    com.feige.service.mq.NotificationMessage.builder()
                            .type(com.feige.service.mq.NotificationMessage.NotificationType.ORDER_STATUS)
                            .toUserId(userId)
                            .title(title)
                            .content(content)
                            .build()
            );
        } catch (Exception e) {
            log.warn("发送MQ通知失败: userId={}, error={}", userId, e.getMessage());
        }
    }
}
