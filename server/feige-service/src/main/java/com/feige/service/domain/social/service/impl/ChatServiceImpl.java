package com.feige.service.domain.social.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.SecurityUtils;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.content.service.BlockRecordService;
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

    // BUG-1修复: 注入拉黑服务，REST发送路径与WebSocket路径(ChatWebSocketHandler INFRA-047)保持一致
    private final BlockRecordService blockRecordService;

    /** 与 NotificationConsumer.WS_PUSH_CHANNEL 同一前缀: feige-web WebSocketPushRelayConfig 订阅并中继 */
    private static final String WS_PUSH_CHANNEL_PREFIX = "feige:ws:push:";

    private final RedisTemplate<String, Object> redisTemplate;

    /** 审计合规修复: 私信接入统一内容审核(接口设计覆盖聊天入口但此前漏接线) */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.content.service.ContentSecurityService contentSecurityService;

    // R10-BUG-9修复: bbs_chat.state 语义扩展 — 1=未读 2=已读 3=已撤回
    private static final int CHAT_STATE_RECALLED = 3;

    // 双副本落库为连续两次 LocalDateTime.now()，间隔毫秒级；取±5秒窗口兜底时钟/调度误差
    private static final long RECALL_COPY_WINDOW_SECONDS = 5;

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

        // 审计合规修复: 私信发送前过统一内容审核(本地敏感词+微信msgSecCheck)——原实现零审核，
        // 私信成为内容安全义务的盲区。checkText fail-closed(审核不可用即拒发，防绕过)。
        if (contentSecurityService != null
                && !contentSecurityService.checkText(chat.getMessageContent(), chat.getSenderId())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "消息内容违反社区规范，无法发送");
        }

        // BUG-1修复: 保存前校验拉黑状态 — isBlocked(receiverId, senderId) 语义为"接收方已拉黑发送方"
        // 原REST路径缺失该校验，被拉黑后可改走HTTP接口绕过拉黑继续骚扰
        if (blockRecordService.isBlocked(chat.getReceiverId(), chat.getSenderId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "对方已将你拉黑，消息无法发送");
        }

        // BUG-17修复: SVC-029 学校隔离 — 发送路径主动获取当前用户schoolId，双方副本均赋值
        // 原实现仅"传播"chat.getSchoolId()(发送路径恒为null)，导致所有bbs_chat新行schoolId为NULL、隔离过滤永不生效
        Long currentSchoolId = SecurityUtils.getCurrentSchoolId();
        Integer schoolIdValue = (currentSchoolId != null && currentSchoolId > 0) ? currentSchoolId.intValue() : null;

        chat.setId(IdUtils.generateOrderedId());
        // P1-2: 类型由Controller白名单决定（1=文本 / 3=图片），服务端兜底非3一律按文本
        chat.setMessageType(chat.getMessageType() == 3 ? 3 : 1);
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
        senderCopy.setMessageType(chat.getMessageType());
        senderCopy.setMessageContent(chat.getMessageContent());
        senderCopy.setState(2); // 发送者已读
        senderCopy.setSchoolId(schoolIdValue); // BUG-17修复: 赋值当前用户schoolId
        senderCopy.setCreateTime(LocalDateTime.now());
        senderCopy.setUpdateTime(LocalDateTime.now());
        save(senderCopy);

        // 接收者一份
        chat.setUserId(chat.getReceiverId());
        chat.setChatterId(chat.getSenderId());
        chat.setSchoolId(schoolIdValue); // BUG-17修复: 接收者副本同样赋值schoolId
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
        // 审计P1-11修复: 分页窗口从最新一端取——原升序分页使 page=1 返回最旧 20 条，
        // 超过一屏的会话永远翻不到最新消息。page=1 即最新一页，翻页向历史走；
        // 返回前反转为时间正序，前端首屏正序渲染、加载更多时前插（前端已按该模型实现）。
        wrapper.orderByDesc(Chat::getCreateTime);
        Page<Chat> p = page(new Page<>(page, pageSize), wrapper);
        java.util.Collections.reverse(p.getRecords());
        // 审计P1-12修复: 已撤回消息(state=3)不下发原文——此前撤回后对端重拉历史时原文"复活"，
        // 撤回仅在持有本地状态的前端实例上生效。置空内容，前端按 state==3 渲染撤回气泡。
        for (Chat c : p.getRecords()) {
            // state 为原生 int，无空值可能，直接比对撤回态
            if (c.getState() == 3) {
                c.setMessageContent("");
            }
        }
        return p;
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

    @Override
    public long getUnreadCount(String userId) {
        if (userId == null || userId.isBlank()) return 0;
        LambdaQueryWrapper<Chat> wrapper = new LambdaQueryWrapper<Chat>()
                .eq(Chat::getUserId, userId)
                .eq(Chat::getState, 1);
        Long schoolId = SecurityUtils.getCurrentSchoolId();
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(Chat::getSchoolId, schoolId.intValue());
        }
        return count(wrapper);
    }

    /**
     * 收尾修复(AF1/AF2配套): 消息撤回（HTTP端点补齐）
     * 语义与 WS ChatWebSocketHandler "recall" 一致:
     * ① 仅消息发送者可撤回（SEC-WS-03 同款归属校验）;
     * ② 撤回落库 bbs_chat.state = 3(已撤回)。
     * V2复审修复(V2-1/V2-D2-06): bbs_chat 为"双方各存一份副本"设计（sendMessage 为发送者副本
     * 与接收者副本分别生成主键，表无 messageId/pair 关联列）。按主键只更新一份副本时，
     * 接收者副本 state 仍为 1/2，接收者拉 pageMessages 历史（对 state 无过滤）时消息会"复活"。
     * 故撤回时同时更新收发两份副本；WS 路径（ChatWebSocketHandler）已统一改调本方法。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean recallMessage(String messageId, String userId) {
        if (messageId == null || messageId.isBlank() || userId == null || userId.isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "撤回参数不能为空");
        }
        Chat msg = getById(messageId);
        if (msg == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "消息不存在");
        }
        // SEC-WS-03同款校验: 只能撤回自己发送的消息
        if (!userId.equals(msg.getSenderId())) {
            log.warn("消息撤回被拒绝(非发送者): userId={}, messageId={}, actualSender={}",
                    userId, messageId, msg.getSenderId());
            throw new BusinessException(ErrorCode.FORBIDDEN, "只能撤回自己发送的消息");
        }
        // R10-BUG-9同款落库: state=3 已撤回
        boolean recalled = update(new LambdaUpdateWrapper<Chat>()
                .eq(Chat::getId, messageId)
                .set(Chat::getState, CHAT_STATE_RECALLED)
                .set(Chat::getUpdateTime, LocalDateTime.now()));
        if (recalled) {
            // V2复审修复: 同步把对方副本置 state=3，防止接收者拉历史时消息"复活"
            recallCounterpartCopy(msg);
            log.info("消息撤回成功(含对方副本): sender={}, messageId={}", userId, messageId);
        }
        return recalled;
    }

    /**
     * V2复审修复(V2-1/V2-D2-06): 撤回对方副本。
     * 双副本共同特征: senderId/receiverId/messageContent 相同、createTime 毫秒级相近
     * （sendMessage 连续落库），持有方互补 — 发送者副本 (userId=senderId, chaterId=receiverId)、
     * 接收者副本 (userId=receiverId, chaterId=senderId)。按此特征匹配另一份副本置 state=3。
     *
     * @param msg 调用方已撤回的那份副本（可能是发送者副本，也可能是 REST 场景下接收者历史里的副本）
     */
    private void recallCounterpartCopy(Chat msg) {
        // 字段缺失时无法可靠匹配另一份副本（历史脏数据防御），保留主副本撤回结果并告警
        if (msg.getSenderId() == null || msg.getReceiverId() == null || msg.getMessageContent() == null) {
            log.warn("消息撤回-副本字段缺失，跳过对方副本撤回: messageId={}, senderId={}, receiverId={}",
                    msg.getId(), msg.getSenderId(), msg.getReceiverId());
            return;
        }
        boolean heldCopyIsSenderSide = msg.getSenderId().equals(msg.getUserId());
        String counterUserId = heldCopyIsSenderSide ? msg.getReceiverId() : msg.getSenderId();
        String counterChaterId = heldCopyIsSenderSide ? msg.getSenderId() : msg.getReceiverId();
        LambdaUpdateWrapper<Chat> wrapper = new LambdaUpdateWrapper<Chat>()
                .eq(Chat::getUserId, counterUserId)
                .eq(Chat::getChatterId, counterChaterId)
                .eq(Chat::getSenderId, msg.getSenderId())
                .eq(Chat::getReceiverId, msg.getReceiverId())
                .eq(Chat::getMessageContent, msg.getMessageContent())
                .ne(Chat::getState, CHAT_STATE_RECALLED)
                .set(Chat::getState, CHAT_STATE_RECALLED)
                .set(Chat::getUpdateTime, LocalDateTime.now());
        if (msg.getCreateTime() != null) {
            wrapper.between(Chat::getCreateTime,
                    msg.getCreateTime().minusSeconds(RECALL_COPY_WINDOW_SECONDS),
                    msg.getCreateTime().plusSeconds(RECALL_COPY_WINDOW_SECONDS));
        }
        boolean counterUpdated = update(wrapper);
        if (!counterUpdated) {
            log.warn("消息撤回-对方副本未命中(可能已被删除或已撤回): messageId={}, counterUserId={}",
                    msg.getId(), counterUserId);
        }
    }

    /**
     * 收尾修复: 删除会话 — 最小语义为删除当前用户侧的会话消息副本
     * （bbs_chat 为双方各存一份副本的设计，删除 (userId, chatterId) 的当前用户副本
     * 即"该用户与会话对象聊天记录清空"；对方副本不受影响）。
     * chatType/orderId 等前端附加参数不参与过滤: bbs_chat 表无类型/订单列，
     * 任务会话与普通会话同按 (userId, chatterId) 组织。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteConversation(String userId, String chatterId) {
        if (userId == null || userId.isBlank() || chatterId == null || chatterId.isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "会话参数不能为空");
        }
        LambdaQueryWrapper<Chat> wrapper = new LambdaQueryWrapper<Chat>()
                .eq(Chat::getUserId, userId)
                .eq(Chat::getChatterId, chatterId);
        // SVC-029: 学校隔离过滤，与 pageMessages 保持一致
        Long schoolId = SecurityUtils.getCurrentSchoolId();
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(Chat::getSchoolId, schoolId.intValue());
        }
        remove(wrapper);
        log.info("会话删除成功(当前用户副本): userId={}, chatterId={}", userId, chatterId);
    }
}
