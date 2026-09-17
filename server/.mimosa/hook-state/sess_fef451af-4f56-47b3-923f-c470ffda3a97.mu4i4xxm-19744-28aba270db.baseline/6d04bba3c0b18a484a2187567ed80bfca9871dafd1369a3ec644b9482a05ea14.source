package com.feige.service;

import com.feige.service.domain.operation.entity.Remind;
import com.feige.service.domain.operation.service.RemindService;
import com.feige.service.domain.social.service.WeChatSubscribeService;
import com.feige.service.mq.MqIdempotentService;
import com.feige.service.mq.NotificationConsumer;
import com.feige.service.mq.NotificationMessage;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * NotificationConsumer：幂等/去重、9 种通知类型、广播、失败补偿 NACK 全分支
 */
class NotificationConsumerCoverage2Test {

    @Mock private RemindService remindService;
    @Mock private RedisTemplate<String, Object> redisTemplate;
    @Mock private WeChatSubscribeService weChatSubscribeService;
    @Mock private MqIdempotentService idempotentService;
    @Mock private Channel channel;

    private NotificationConsumer consumer;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        consumer = new NotificationConsumer();
        ReflectionTestUtils.setField(consumer, "remindService", remindService);
        ReflectionTestUtils.setField(consumer, "redisTemplate", redisTemplate);
        ReflectionTestUtils.setField(consumer, "weChatSubscribeService", weChatSubscribeService);
        ReflectionTestUtils.setField(consumer, "idempotentService", idempotentService);
    }

    private NotificationMessage msg(NotificationMessage.NotificationType type, String toUserId, String content) {
        return NotificationMessage.builder().type(type).toUserId(toUserId).fromUserId("f1")
                .title("标题").content(content).bizId("b1").build();
    }

    @Test
    void duplicateMessage_ackAndSkip() throws Exception {
        when(idempotentService.checkAndMark(anyString())).thenReturn(false);
        consumer.handleNotification(msg(NotificationMessage.NotificationType.CHAT, "u1", "hi"), channel, 7L);
        verify(channel).basicAck(7L, false);
        verify(remindService, never()).createRemind(any());
        verify(redisTemplate, never()).convertAndSend(anyString(), any());
    }

    @Test
    void chatLikeCommentFollow_remindTypes() throws Exception {
        when(idempotentService.checkAndMark(anyString())).thenReturn(true);
        ArgumentCaptor<Remind> captor = ArgumentCaptor.forClass(Remind.class);
        for (int i = 1; i <= 4; i++) {
            NotificationMessage.NotificationType t = switch (i) {
                case 1 -> NotificationMessage.NotificationType.CHAT;
                case 2 -> NotificationMessage.NotificationType.LIKE;
                case 3 -> NotificationMessage.NotificationType.COMMENT;
                default -> NotificationMessage.NotificationType.FOLLOW;
            };
            consumer.handleNotification(msg(t, "u1", "c" + i), channel, i);
        }
        verify(remindService, times(4)).createRemind(captor.capture());
        assertEquals(1, captor.getAllValues().get(0).getType());
        assertEquals(2, captor.getAllValues().get(1).getType());
        assertEquals(3, captor.getAllValues().get(2).getType());
        assertEquals(4, captor.getAllValues().get(3).getType());
        verify(redisTemplate, times(4)).convertAndSend(startsWith("feige:ws:push:u1"), anyMap());
        verify(channel, times(4)).basicAck(anyLong(), eq(false));
        // ORDER_STATUS 与 ERRAND 额外发订阅
        verify(weChatSubscribeService, never()).sendSubscribeMessage(anyString(), anyInt(), anyMap());
    }

    @Test
    void orderStatus_sendsWeChatSubscribe() throws Exception {
        when(idempotentService.checkAndMark(anyString())).thenReturn(true);
        consumer.handleNotification(msg(NotificationMessage.NotificationType.ORDER_STATUS, "u1", "content"), channel, 1L);
        verify(weChatSubscribeService).sendSubscribeMessage(eq("u1"), eq(1), anyMap());
        verify(channel).basicAck(1L, false);
    }

    @Test
    void payment_remindType6() throws Exception {
        when(idempotentService.checkAndMark(anyString())).thenReturn(true);
        consumer.handleNotification(msg(NotificationMessage.NotificationType.PAYMENT, "u1", "pay"), channel, 1L);
        ArgumentCaptor<Remind> c = ArgumentCaptor.forClass(Remind.class);
        verify(remindService).createRemind(c.capture());
        assertEquals(6, c.getValue().getType());
    }

    @Test
    void system_broadcastAndTargeted() throws Exception {
        when(idempotentService.checkAndMark(anyString())).thenReturn(true);
        // 广播
        NotificationMessage broadcast = NotificationMessage.builder().type(NotificationMessage.NotificationType.SYSTEM)
                .toUserId(null).title("公告").content("内容").build();
        consumer.handleNotification(broadcast, channel, 1L);
        verify(redisTemplate).convertAndSend(eq("feige:ws:push:broadcast"), anyMap());
        verify(remindService, never()).createRemind(any());
        // 定向
        consumer.handleNotification(msg(NotificationMessage.NotificationType.SYSTEM, "u1", "sys"), channel, 2L);
        ArgumentCaptor<Remind> c = ArgumentCaptor.forClass(Remind.class);
        verify(remindService).createRemind(c.capture());
        assertEquals(7, c.getValue().getType());
    }

    @Test
    void errandAndMention() throws Exception {
        when(idempotentService.checkAndMark(anyString())).thenReturn(true);
        consumer.handleNotification(msg(NotificationMessage.NotificationType.ERRAND, "u1", "e"), channel, 1L);
        consumer.handleNotification(msg(NotificationMessage.NotificationType.MENTION, "u1", "m"), channel, 2L);
        ArgumentCaptor<Remind> c = ArgumentCaptor.forClass(Remind.class);
        verify(remindService, times(2)).createRemind(c.capture());
        assertEquals(8, c.getAllValues().get(0).getType());
        assertEquals(7, c.getAllValues().get(1).getType());
        verify(weChatSubscribeService, times(1)).sendSubscribeMessage(anyString(), anyInt(), anyMap());
    }

    @Test
    void persistAndPush_nullToUser_skipped() throws Exception {
        when(idempotentService.checkAndMark(anyString())).thenReturn(true);
        NotificationMessage m = msg(NotificationMessage.NotificationType.CHAT, null, "hi");
        consumer.handleNotification(m, channel, 1L);
        verify(remindService, never()).createRemind(any());
        verify(redisTemplate, never()).convertAndSend(anyString(), any());
        verify(channel).basicAck(1L, false);
    }

    @Test
    void persistAndPush_dbAndRedisErrors_swallowed() throws Exception {
        when(idempotentService.checkAndMark(anyString())).thenReturn(true);
        doThrow(new RuntimeException("db")).when(remindService).createRemind(any());
        consumer.handleNotification(msg(NotificationMessage.NotificationType.CHAT, "u1", "hi"), channel, 1L);
        verify(redisTemplate).convertAndSend(anyString(), anyMap());

        doThrow(new RuntimeException("redis")).when(redisTemplate).convertAndSend(anyString(), anyMap());
        consumer.handleNotification(msg(NotificationMessage.NotificationType.CHAT, "u1", "hi"), channel, 2L);
        verify(channel, times(2)).basicAck(anyLong(), eq(false));
    }

    @Test
    void sendWeChatSubscribe_contentEdgeCases() throws Exception {
        when(idempotentService.checkAndMark(anyString())).thenReturn(true);
        // 空内容 → " "
        NotificationMessage m1 = msg(NotificationMessage.NotificationType.ORDER_STATUS, "u1", "");
        consumer.handleNotification(m1, channel, 1L);
        // 超 20 码点截断
        NotificationMessage m2 = msg(NotificationMessage.NotificationType.ORDER_STATUS, "u1", "这".repeat(30));
        consumer.handleNotification(m2, channel, 2L);
        ArgumentCaptor<Map<String, String>> dataCaptor = ArgumentCaptor.forClass(Map.class);
        verify(weChatSubscribeService, times(2)).sendSubscribeMessage(eq("u1"), eq(1), dataCaptor.capture());
        assertEquals(" ", dataCaptor.getAllValues().get(0).get("thing2"));
        assertEquals(20, dataCaptor.getAllValues().get(1).get("thing2").codePointCount(0, dataCaptor.getAllValues().get(1).get("thing2").length()));
        // 订阅发送异常被吞
        doThrow(new RuntimeException("wx")).when(weChatSubscribeService).sendSubscribeMessage(anyString(), anyInt(), anyMap());
        consumer.handleNotification(msg(NotificationMessage.NotificationType.ORDER_STATUS, "u1", "c"), channel, 3L);
        verify(channel, times(3)).basicAck(anyLong(), eq(false));
    }

    @Test
    void sendWeChatSubscribe_nullService_skipped() throws Exception {
        ReflectionTestUtils.setField(consumer, "weChatSubscribeService", null);
        when(idempotentService.checkAndMark(anyString())).thenReturn(true);
        consumer.handleNotification(msg(NotificationMessage.NotificationType.ORDER_STATUS, "u1", "c"), channel, 1L);
        verify(redisTemplate).convertAndSend(anyString(), anyMap());
        verify(channel).basicAck(1L, false);
    }

    @Test
    void processingFailure_clearMarkAndNack() throws Exception {
        when(idempotentService.checkAndMark(anyString())).thenThrow(new RuntimeException("idem down"));
        consumer.handleNotification(msg(NotificationMessage.NotificationType.CHAT, "u1", "hi"), channel, 5L);
        verify(idempotentService).clearMark(anyString());
        verify(channel).basicNack(5L, false, false);
        // nack 抛异常被吞
        doThrow(new RuntimeException("nack fail")).when(channel).basicNack(anyLong(), anyBoolean(), anyBoolean());
        consumer.handleNotification(msg(NotificationMessage.NotificationType.CHAT, "u1", "hi"), channel, 6L);
        verify(channel, times(2)).basicNack(anyLong(), anyBoolean(), anyBoolean());
    }
}
