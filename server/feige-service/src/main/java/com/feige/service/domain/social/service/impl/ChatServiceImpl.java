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
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 私信服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatServiceImpl extends ServiceImpl<ChatMapper, Chat> implements ChatService {

    /** 与 NotificationConsumer.WS_PUSH_CHANNEL 同一前缀: feige-web WebSocketPushRelayConfig 订阅并中继 */
    private static final String WS_PUSH_CHANNEL_PREFIX = "feige:ws:push:";

    private final RedisTemplate<String, Object> redisTemplate;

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

        chat.setId(IdUtils.generateId());
        chat.setMessageType(1); // 普通消息
        chat.setState(1); // 未读
        chat.setCreateTime(LocalDateTime.now());
        chat.setUpdateTime(LocalDateTime.now());

        // 双方各保存一份
        // SVC-029修复: 传播schoolId到双方消息副本
        Chat senderCopy = new Chat();
        senderCopy.setId(IdUtils.generateId());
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
        // P0修复(审计V9-R0-4②): REST 落库后经 Redis pub/sub 通知 feige-web 实时推送——此前 REST
        // 路径只落库不推送，聊天页保持打开也收不到新消息。事务提交后才发布，防止回滚消息被推出。
        publishRealtimePush(chat);
        // 修复Bug#5: 返回发送者副本而非接收者副本，前端需要显示自己发出的消息
        return senderCopy;
    }

    /**
     * 审计V9-R0-4②: 把新私信以与 ChatWebSocketHandler 直投一致的平铺协议
     * {"type":"message",messageId,senderId,receiverId,content,timestamp} 发布到
     * feige:ws:push:{receiverId}，由 feige-web 的 WebSocketPushRelayConfig 中继到聊天连接。
     * 发布失败仅告警——落库是事实源，实时性丢失可由轮询/重连补偿。
     */
    private void publishRealtimePush(Chat chat) {
        try {
            Map<String, Object> payload = new HashMap<>();
            payload.put("type", "message");
            payload.put("messageId", chat.getId());
            payload.put("senderId", chat.getSenderId());
            payload.put("receiverId", chat.getReceiverId());
            payload.put("content", chat.getMessageContent());
            payload.put("timestamp", chat.getCreateTime() != null ? chat.getCreateTime().toString() : LocalDateTime.now().toString());
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        try {
                            redisTemplate.convertAndSend(WS_PUSH_CHANNEL_PREFIX + chat.getReceiverId(), payload);
                        } catch (Exception e) {
                            log.warn("私信实时推送发布失败(不影响落库): receiver={}, err={}", chat.getReceiverId(), e.getMessage());
                        }
                    }
                });
            } else {
                redisTemplate.convertAndSend(WS_PUSH_CHANNEL_PREFIX + chat.getReceiverId(), payload);
            }
        } catch (Exception e) {
            log.warn("私信实时推送构建失败: err={}", e.getMessage());
        }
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
