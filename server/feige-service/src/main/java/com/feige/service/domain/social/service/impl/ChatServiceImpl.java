package com.feige.service.domain.social.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.SecurityUtils;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.social.entity.Chat;
import com.feige.service.domain.social.mapper.ChatMapper;
import com.feige.service.domain.social.service.ChatService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 私信服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatServiceImpl extends ServiceImpl<ChatMapper, Chat> implements ChatService {

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Chat sendMessage(Chat chat) {
        // 修复Bug#4: 增加消息内容校验+XSS过滤
        if (chat.getMessageContent() == null || chat.getMessageContent().trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "消息内容不能为空");
        }
        if (chat.getMessageContent().length() > 5000) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "消息内容过长");
        }
        // XSS过滤
        chat.setMessageContent(
            org.jsoup.Jsoup.clean(chat.getMessageContent(), org.jsoup.safety.Safelist.relaxed())
        );

        chat.setId(IdUtils.generateOrderedId());
        chat.setMessageType(1); // 普通消息
        chat.setState(1); // 未读
        chat.setCreateTime(LocalDateTime.now());
        chat.setUpdateTime(LocalDateTime.now());

        // 双方各保存一份
        // SVC-029修复: 传播schoolId到双方消息副本
        Chat senderCopy = new Chat();
        senderCopy.setId(IdUtils.generateOrderedId());
        senderCopy.setSenderId(chat.getSenderId());
        senderCopy.setReceiverId(chat.getReceiverId());
        senderCopy.setUserId(chat.getSenderId());
        senderCopy.setChatterId(chat.getReceiverId());
        senderCopy.setMessageType(1);
        senderCopy.setMessageContent(chat.getMessageContent());
        senderCopy.setState(2); // 发送者已读
        senderCopy.setSchoolId(chat.getSchoolId()); // SVC-029: 传播schoolId
        senderCopy.setCreateTime(LocalDateTime.now());
        senderCopy.setUpdateTime(LocalDateTime.now());
        save(senderCopy);

        // 接收者一份
        chat.setUserId(chat.getReceiverId());
        chat.setChatterId(chat.getSenderId());
        save(chat);

        log.info("私信发送成功: sender={}, receiver={}", chat.getSenderId(), chat.getReceiverId());
        // 修复Bug#5: 返回发送者副本而非接收者副本，前端需要显示自己发出的消息
        return senderCopy;
    }

    @Override
    public Page<Chat> pageMessages(int page, int pageSize, String userId, String chatterId) {
        LambdaQueryWrapper<Chat> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Chat::getUserId, userId)
               .eq(Chat::getChatterId, chatterId);
        // SVC-029: 私信学校隔离 — schoolId>0 时过滤
        Long schoolId = SecurityUtils.getCurrentSchoolId();
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(Chat::getSchoolId, schoolId.intValue());
        }
        wrapper.orderByAsc(Chat::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markAsRead(String userId, String chatterId) {
        // 修复Bug#6: 改为单条UPDATE SQL，避免逐条更新效率低
        LambdaUpdateWrapper<Chat> wrapper = new LambdaUpdateWrapper<Chat>()
                .eq(Chat::getUserId, userId)
                .eq(Chat::getChatterId, chatterId)
                .eq(Chat::getState, 1);
        // SVC-029: 私信学校隔离 — schoolId>0 时过滤
        Long schoolId = SecurityUtils.getCurrentSchoolId();
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(Chat::getSchoolId, schoolId.intValue());
        }
        wrapper.set(Chat::getState, 2)
               .set(Chat::getUpdateTime, LocalDateTime.now());
        update(wrapper);
    }

    @Override
    public Page<Chat> getChatList(String userId, int page, int pageSize) {
        // P11修复: 使用子查询获取每个会话的最新消息，避免加载全量消息到内存
        // SVC-029: 传入 schoolId 进行学校隔离过滤
        Page<Chat> p = new Page<>(page, pageSize);
        Long schoolId = SecurityUtils.getCurrentSchoolId();
        baseMapper.selectChatListPage(p, userId, schoolId);
        return p;
    }
}
