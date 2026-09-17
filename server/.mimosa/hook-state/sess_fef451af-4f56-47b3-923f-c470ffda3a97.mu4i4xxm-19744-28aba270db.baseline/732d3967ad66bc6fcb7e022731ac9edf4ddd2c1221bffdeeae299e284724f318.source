package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.operation.entity.Feedback;
import com.feige.service.domain.operation.mapper.FeedbackMapper;
import com.feige.service.domain.operation.mapper.OperationRecordMapper;
import com.feige.service.domain.operation.entity.OperationRecord;
import com.feige.service.domain.operation.service.impl.FeedbackServiceImpl;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.lang.reflect.Field;

class FeedbackServiceImplTest extends MybatisPlusTestBase {
    @Mock private FeedbackMapper mapper;
    @Mock private MessageProducer messageProducer;
    @Mock private OperationRecordMapper operationRecordMapper;
    private FeedbackServiceImpl service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new FeedbackServiceImpl(mapper);
    }

    @Test
    void submit_createsPendingFeedbackWithNormalizedInput() {
        when(mapper.insert(any(Feedback.class))).thenAnswer(invocation -> {
            invocation.<Feedback>getArgument(0).setId("f1");
            return 1;
        });
        Feedback result = service.submit("u1", 1, "bug", "  页面打不开  ", "  wx  ");
        assertEquals("f1", result.getId());
        assertEquals("pending", result.getStatus());
        assertEquals("页面打不开", result.getContent());
        assertEquals("wx", result.getContact());
    }

    @Test
    void listMine_requiresAuthenticatedUser() {
        assertThrows(BusinessException.class, () -> service.listMine(null, 1, 20));
    }

    @Test
    void listAdmin_appliesStatusFilter() {
        when(mapper.selectPage(any(Page.class), any(LambdaQueryWrapper.class))).thenReturn(new Page<>(1, 20));
        service.listAdmin(1, "pending", 1, 20);
        ArgumentCaptor<LambdaQueryWrapper<Feedback>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper).selectPage(any(Page.class), captor.capture());
        assertTrue(captor.getValue().getSqlSegment().contains("status"));
    }

    @Test
    void reply_notifiesUserWhenFeedbackIsUpdated() throws Exception {
        Feedback current = new Feedback()
                .setId("f1")
                .setUserId("u1")
                .setSchoolId(1)
                .setStatus("pending");
        when(mapper.selectById("f1")).thenReturn(current);
        when(mapper.update(isNull(), any())).thenReturn(1);

        Field producerField = FeedbackServiceImpl.class.getDeclaredField("messageProducer");
        producerField.setAccessible(true);
        producerField.set(service, messageProducer);

        service.reply("f1", 1, "resolved", "问题已处理");

        verify(messageProducer).sendNotification(argThat(message ->
                message.getType() == NotificationMessage.NotificationType.SYSTEM
                        && "u1".equals(message.getToUserId())
                        && "f1".equals(message.getBizId())
                        && message.getContent().contains("已解决")));
    }

    @Test
    void reply_writesOperationAuditWhenFeedbackIsUpdated() throws Exception {
        Feedback current = new Feedback().setId("f1").setUserId("u1").setSchoolId(1).setStatus("pending");
        when(mapper.selectById("f1")).thenReturn(current);
        when(mapper.update(isNull(), any())).thenReturn(1);
        Field auditField = FeedbackServiceImpl.class.getDeclaredField("operationRecordMapper");
        auditField.setAccessible(true);
        auditField.set(service, operationRecordMapper);

        service.reply("f1", 1, "resolved", "fixed", "admin-1");

        ArgumentCaptor<OperationRecord> captor = ArgumentCaptor.forClass(OperationRecord.class);
        verify(operationRecordMapper).insert(captor.capture());
        OperationRecord record = captor.getValue();
        assertEquals(90, record.getTargetKind());
        assertEquals(1, record.getSchoolId());
        assertEquals("f1", record.getTargetId());
        assertEquals("admin-1", record.getOperator());
        assertTrue(record.getChangeInfo().contains("pending"));
        assertTrue(record.getChangeInfo().contains("resolved"));
    }

    @Test
    void reply_rejectsMissingStatusAsValidationError() {
        BusinessException error = assertThrows(BusinessException.class,
                () -> service.reply("f1", 1, null, "reply"));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), error.getCode());
    }
}
