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
}
