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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 二手交易聊天Service实现
 * Bug修复: markRead IDOR
 */
@Slf4j
@Service
public class SecondHandChatServiceImpl extends ServiceImpl<SecondHandChatMapper, SecondHandChat> implements SecondHandChatService {

    @Override
    public SecondHandChat sendMessage(SecondHandChat chat, String userId) {
        // Bug#83修复: 对消息内容做基本验证和XSS过滤
        if (chat.getMessageContent() == null || chat.getMessageContent().trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "消息内容不能为空");
        }
        if (chat.getMessageContent().length() > 2000) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "消息内容过长");
        }
        // XSS过滤
        chat.setMessageContent(chat.getMessageContent().replaceAll("<[^>]*>", "").trim());
        chat.setId(IdUtils.generateId());
        chat.setSenderId(userId);
        chat.setState(1);
        chat.setReadState(0);
        chat.setCreateTime(LocalDateTime.now());
        chat.setUpdateTime(LocalDateTime.now());
        save(chat);
        return chat;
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
        // Bug修复: 使用CAS原子UPDATE防止并发重复标记已读，避免read-modify-write竞态
        int affected = baseMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<SecondHandChat>()
                .eq(SecondHandChat::getId, chatId)
                .eq(SecondHandChat::getUserId, userId)
                .eq(SecondHandChat::getReadState, 0)
                .set(SecondHandChat::getReadState, 1)
                .set(SecondHandChat::getState, 2)
                .set(SecondHandChat::getUpdateTime, LocalDateTime.now()));
        
        if (affected == 0) {
            // 可能是：1) 消息不存在 2) 不是该用户的 3) 已经读过了
            SecondHandChat chat = getById(chatId);
            if (chat == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "消息不存在");
            }
            if (!userId.equals(chat.getUserId())) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作");
            }
            // 已读过，直接返回（幂等操作）
        }
    }

    @Override
    public long getUnreadCount(String userId) {
        return count(new LambdaQueryWrapper<SecondHandChat>()
                .eq(SecondHandChat::getUserId, userId)
                .eq(SecondHandChat::getReadState, 0));
    }
}
