package com.feige.service.domain.operation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.operation.entity.Feedback;
import com.feige.service.domain.operation.mapper.FeedbackMapper;
import com.feige.service.domain.operation.entity.OperationRecord;
import com.feige.service.domain.operation.mapper.OperationRecordMapper;
import com.feige.service.domain.operation.service.FeedbackService;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.slf4j.MDC;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
public class FeedbackServiceImpl implements FeedbackService {
    private static final Set<String> TYPES = Set.of("bug", "suggestion", "complaint", "other");
    private static final Set<String> STATUSES = Set.of("pending", "processing", "resolved", "closed");
    private final FeedbackMapper mapper;
    @Autowired(required = false)
    private OperationRecordMapper operationRecordMapper;
    @Autowired(required = false)
    private MessageProducer messageProducer;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Feedback submit(String userId, Integer schoolId, String type, String content, String contact) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(content)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "反馈内容不能为空");
        }
        String normalizedType = TYPES.contains(type) ? type : "other";
        String normalizedContent = content.trim();
        if (normalizedContent.length() > 500) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "反馈内容不能超过500字");
        }
        Feedback feedback = new Feedback()
                .setUserId(userId)
                .setSchoolId(schoolId)
                .setType(normalizedType)
                .setContent(normalizedContent)
                .setContact(StringUtils.hasText(contact) ? contact.trim().substring(0, Math.min(contact.trim().length(), 50)) : null)
                .setStatus("pending")
                .setCreatedAt(LocalDateTime.now())
                .setUpdatedAt(LocalDateTime.now());
        mapper.insert(feedback);
        return feedback;
    }

    @Override
    public Page<Feedback> listMine(String userId, int page, int pageSize) {
        if (!StringUtils.hasText(userId)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "请先登录");
        }
        return mapper.selectPage(new Page<>(Math.max(1, page), Math.min(100, Math.max(1, pageSize))),
                new LambdaQueryWrapper<Feedback>()
                        .eq(Feedback::getUserId, userId)
                        .select(Feedback::getId, Feedback::getType, Feedback::getContent,
                                Feedback::getStatus, Feedback::getReply, Feedback::getCreatedAt)
                        .orderByDesc(Feedback::getCreatedAt));
    }

    @Override
    public Page<Feedback> listAdmin(Integer schoolId, String status, int page, int pageSize) {
        LambdaQueryWrapper<Feedback> wrapper = new LambdaQueryWrapper<Feedback>()
                .eq(schoolId != null, Feedback::getSchoolId, schoolId)
                .eq(StringUtils.hasText(status) && STATUSES.contains(status), Feedback::getStatus, status)
                .orderByDesc(Feedback::getCreatedAt);
        return mapper.selectPage(new Page<>(Math.max(1, page), Math.min(100, Math.max(1, pageSize))), wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reply(String id, Integer schoolId, String status, String reply) {
        reply(id, schoolId, status, reply, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reply(String id, Integer schoolId, String status, String reply, String operator) {
        if (!StringUtils.hasText(id) || !StringUtils.hasText(status) || !STATUSES.contains(status)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "反馈状态不合法");
        }
        Feedback existing = mapper.selectById(id);
        if (existing == null || (schoolId != null && !Objects.equals(existing.getSchoolId(), schoolId))) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "反馈不存在");
        }
        String normalizedReply = reply == null ? null : reply.trim().substring(0, Math.min(reply.trim().length(), 500));
        boolean changed = !Objects.equals(existing.getStatus(), status)
                || (reply != null && !Objects.equals(existing.getReply(), normalizedReply));
        LambdaUpdateWrapper<Feedback> wrapper = new LambdaUpdateWrapper<Feedback>()
                .eq(Feedback::getId, id)
                .set(Feedback::getStatus, status)
                .set(Feedback::getUpdatedAt, LocalDateTime.now());
        if (schoolId != null) wrapper.eq(Feedback::getSchoolId, schoolId);
        if (reply != null) wrapper.set(Feedback::getReply, normalizedReply);
        if (mapper.update(null, wrapper) == 0) throw new BusinessException(ErrorCode.NOT_FOUND, "反馈不存在");
        if (changed) {
            writeAudit(existing, schoolId, status, normalizedReply, operator);
            notifyAfterCommit(existing, status, normalizedReply);
        }
    }

    private void writeAudit(Feedback existing, Integer schoolId, String status, String reply, String operator) {
        if (operationRecordMapper == null) return;
        try {
            String requestId = MDC.get("requestId");
            String changeInfo = "feedback status: " + existing.getStatus() + " -> " + status
                    + "; replyChanged=" + (reply != null && !Objects.equals(existing.getReply(), reply))
                    + (StringUtils.hasText(requestId) ? "; requestId=" + requestId : "");
            operationRecordMapper.insert(new OperationRecord()
                    .setSchoolId(schoolId == null
                            ? (existing.getSchoolId() == null ? 0 : existing.getSchoolId())
                            : schoolId)
                    .setRecordState(1)
                    .setOperator(StringUtils.hasText(operator) ? operator.trim() : "system")
                    .setTargetKind(90)
                    .setTargetId(existing.getId())
                    .setChangeInfo(changeInfo)
                    .setNote("feedback workflow")
                    .setOperateTime(LocalDateTime.now()));
        } catch (Exception e) {
            log.error("反馈操作审计写入失败: feedbackId={}, status={}, err={}", existing.getId(), status, e.getMessage(), e);
        }
    }

    private void notifyAfterCommit(Feedback feedback, String status, String reply) {
        if (messageProducer == null || !StringUtils.hasText(feedback.getUserId())) return;
        Runnable send = () -> {
            try {
                String detail = StringUtils.hasText(reply) ? "，管理员回复：" + reply : "";
                messageProducer.sendNotification(NotificationMessage.builder()
                        .type(NotificationMessage.NotificationType.SYSTEM)
                        .toUserId(feedback.getUserId())
                        .title("您的反馈有新进展")
                        .content("反馈状态已更新为：" + statusLabel(status) + detail)
                        .bizId(feedback.getId())
                        .build());
            } catch (Exception e) {
                log.warn("反馈处理通知发送失败: feedbackId={}, userId={}, err={}",
                        feedback.getId(), feedback.getUserId(), e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }

    private static String statusLabel(String status) {
        return switch (status) {
            case "pending" -> "待处理";
            case "processing" -> "处理中";
            case "resolved" -> "已解决";
            case "closed" -> "已关闭";
            default -> status;
        };
    }
}
