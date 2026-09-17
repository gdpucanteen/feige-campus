package com.feige.service.mq;

import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.operation.entity.Remind;
import com.feige.service.domain.operation.service.RemindService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.social.service.WeChatSubscribeService;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * MQ消息处理综合单元测试
 * 覆盖: MessageProducer + MqIdempotentService + NotificationConsumer + EsIndexConsumer + PaymentCallbackConsumer + DeadLetterConsumer
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class MqTest {

    @Nested
    @DisplayName("MessageProducer 消息生产者")
    class MessageProducerTest {

        @Mock private RabbitTemplate rabbitTemplate;
        @InjectMocks private MessageProducer messageProducer;

        @Test
        @DisplayName("sendNotification-调用rabbitTemplate发送消息")
        void sendNotification_callsRabbitTemplate() {
            NotificationMessage msg = NotificationMessage.builder()
                    .type(NotificationMessage.NotificationType.LIKE)
                    .toUserId("user001")
                    .fromUserId("user002")
                    .title("收到一个赞")
                    .content("用户A赞了你的帖子")
                    .bizId("content-001")
                    .build();

            messageProducer.sendNotification(msg);

            verify(rabbitTemplate).convertAndSend(eq("feige.topic.exchange"), eq("feige.notification.like"), eq(msg));
        }

        @Test
        @DisplayName("sendEsIndexMessage-INDEX操作")
        void sendEsIndexMessage_index_callsRabbitTemplate() {
            messageProducer.sendEsIndexMessage("content-001", "INDEX");

            verify(rabbitTemplate).convertAndSend(eq("feige.topic.exchange"), eq("feige.es.index.index"), any(MessageProducer.EsIndexMessage.class));
        }

        @Test
        @DisplayName("sendEsIndexMessage-DELETE操作")
        void sendEsIndexMessage_delete_callsRabbitTemplate() {
            messageProducer.sendEsIndexMessage("content-001", "DELETE");

            verify(rabbitTemplate).convertAndSend(eq("feige.topic.exchange"), eq("feige.es.index.delete"), any(MessageProducer.EsIndexMessage.class));
        }

        @Test
        @DisplayName("sendPaymentCallbackMessage-PAY_SUCCESS事件")
        void sendPaymentCallbackMessage_paySuccess_callsRabbitTemplate() {
            messageProducer.sendPaymentCallbackMessage("order-001", "PAY_SUCCESS");

            verify(rabbitTemplate).convertAndSend(eq("feige.topic.exchange"), eq("feige.payment.callback.pay_success"), any(MessageProducer.PaymentCallbackMessage.class));
        }

        @Test
        @DisplayName("sendPaymentCallbackMessage-REFUND_SUCCESS事件")
        void sendPaymentCallbackMessage_refundSuccess_callsRabbitTemplate() {
            messageProducer.sendPaymentCallbackMessage("order-002", "REFUND_SUCCESS");

            verify(rabbitTemplate).convertAndSend(eq("feige.topic.exchange"), eq("feige.payment.callback.refund_success"), any(MessageProducer.PaymentCallbackMessage.class));
        }
    }

    @Nested
    @DisplayName("MqIdempotentService 消息幂等性服务")
    class MqIdempotentServiceTest {

        @Mock private StringRedisTemplate redisTemplate;
        @Mock private ValueOperations<String, String> valueOperations;
        private MqIdempotentService idempotentService;

        @BeforeEach
        void setUp() {
            when(redisTemplate.opsForValue()).thenReturn(valueOperations);
            idempotentService = new MqIdempotentService(redisTemplate);
        }

        @Test
        @DisplayName("checkAndMark-首次处理返回true")
        void checkAndMark_firstTime_returnsTrue() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
            assertTrue(idempotentService.checkAndMark("msg-001"));
        }

        @Test
        @DisplayName("checkAndMark-重复消息返回false")
        void checkAndMark_duplicate_returnsFalse() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
            assertFalse(idempotentService.checkAndMark("msg-001"));
        }

        @Test
        @DisplayName("checkAndMark-null messageId返回true(兼容旧消息)")
        void checkAndMark_nullMessageId_returnsTrue() {
            assertTrue(idempotentService.checkAndMark(null));
        }

        @Test
        @DisplayName("checkAndMark-空字符串messageId返回true")
        void checkAndMark_emptyMessageId_returnsTrue() {
            assertTrue(idempotentService.checkAndMark(""));
        }

        @Test
        @DisplayName("checkAndMark critical-Redis故障时返回false(fail-close)")
        void checkAndMark_critical_redisDown_returnsFalse() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                    .thenThrow(new RuntimeException("Redis连接失败"));
            assertFalse(idempotentService.checkAndMark("msg-critical", true));
        }

        @Test
        @DisplayName("checkAndMark non-critical-Redis故障时返回true(fail-open)")
        void checkAndMark_nonCritical_redisDown_returnsTrue() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                    .thenThrow(new RuntimeException("Redis连接失败"));
            assertTrue(idempotentService.checkAndMark("msg-normal", false));
        }

        @Test
        @DisplayName("checkAndMark critical-Redis返回null时返回false")
        void checkAndMark_critical_nullResult_returnsFalse() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(null);
            assertFalse(idempotentService.checkAndMark("msg-null", true));
        }

        @Test
        @DisplayName("clearMark-正常删除标记: 精确删除对应幂等键(含前缀)")
        void clearMark_normal_deletesKey() {
            when(redisTemplate.delete(anyString())).thenReturn(true);
            assertDoesNotThrow(() -> idempotentService.clearMark("msg-001"));
            verify(redisTemplate).delete(argThat((String k) ->
                    k != null && k.startsWith("feige:mq:idempotent:") && k.endsWith("msg-001")));
        }

        @Test
        @DisplayName("clearMark-null不抛出异常")
        void clearMark_null_noException() {
            assertDoesNotThrow(() -> idempotentService.clearMark(null));
        }

        @Test
        @DisplayName("clearMark-空字符串不抛出异常")
        void clearMark_empty_noException() {
            assertDoesNotThrow(() -> idempotentService.clearMark(""));
        }

        @Test
        @DisplayName("clearMark-Redis故障时不抛出异常")
        void clearMark_redisDown_noException() {
            when(redisTemplate.delete(anyString())).thenThrow(new RuntimeException("Redis故障"));
            assertDoesNotThrow(() -> idempotentService.clearMark("msg-001"));
        }

        @Test
@DisplayName("generateMessageId-null返回UUID格式")
void generateMessageId_null_returnsUuid() {
String id = MqIdempotentService.generateMessageId(null);
assertNotNull(id);
// null/empty 时返回随机 UUID，无 msg- 前缀
assertTrue(id.length() > 0);
}

        @Test
@DisplayName("generateMessageId-空字符串返回UUID格式")
void generateMessageId_empty_returnsUuid() {
String id = MqIdempotentService.generateMessageId("");
assertNotNull(id);
// null/empty 时返回随机 UUID，无 msg- 前缀
assertTrue(id.length() > 0);
}

        @Test
        @DisplayName("generateMessageId-相同内容生成相同ID")
        void generateMessageId_sameContent_sameId() {
            String id1 = MqIdempotentService.generateMessageId("test-content");
            String id2 = MqIdempotentService.generateMessageId("test-content");
            assertEquals(id1, id2);
        }

        @Test
        @DisplayName("generateMessageId-不同内容生成不同ID")
        void generateMessageId_differentContent_differentId() {
            String id1 = MqIdempotentService.generateMessageId("content-A");
            String id2 = MqIdempotentService.generateMessageId("content-B");
            assertNotEquals(id1, id2);
        }

        @Test
        @DisplayName("generateMessageId-返回以msg-为前缀")
        void generateMessageId_hasPrefix() {
            String id = MqIdempotentService.generateMessageId("test");
            assertTrue(id.startsWith("msg-"));
        }
    }

    @Nested
    @DisplayName("NotificationMessage 通知消息模型")
    class NotificationMessageTest {

        @Test
        @DisplayName("Builder-正确设置所有字段")
        void builder_setsAllFields() {
            NotificationMessage msg = NotificationMessage.builder()
                    .type(NotificationMessage.NotificationType.CHAT)
                    .toUserId("user001")
                    .fromUserId("user002")
                    .title("新私信")
                    .content("你好")
                    .bizId("chat-001")
                    .build();

            assertEquals(NotificationMessage.NotificationType.CHAT, msg.getType());
            assertEquals("user001", msg.getToUserId());
            assertEquals("user002", msg.getFromUserId());
            assertEquals("新私信", msg.getTitle());
            assertEquals("你好", msg.getContent());
            assertEquals("chat-001", msg.getBizId());
        }

        @Test
        @DisplayName("无参构造-创建空对象")
        void noArgsConstructor_createsEmpty() {
            NotificationMessage msg = new NotificationMessage();
            assertNotNull(msg);
            assertNull(msg.getType());
        }

        @Test
        @DisplayName("全参构造-正确设置字段")
        void allArgsConstructor_setsFields() {
            NotificationMessage msg = new NotificationMessage(
                    NotificationMessage.NotificationType.SYSTEM, "u1", "u2", "title", "content", "biz1");
            assertEquals(NotificationMessage.NotificationType.SYSTEM, msg.getType());
            assertEquals("u1", msg.getToUserId());
        }

        @Test
        @DisplayName("NotificationType-包含9种类型")
        void notificationType_8types() {
            assertEquals(9, NotificationMessage.NotificationType.values().length);
            assertNotNull(NotificationMessage.NotificationType.valueOf("CHAT"));
            assertNotNull(NotificationMessage.NotificationType.valueOf("LIKE"));
            assertNotNull(NotificationMessage.NotificationType.valueOf("COMMENT"));
            assertNotNull(NotificationMessage.NotificationType.valueOf("FOLLOW"));
            assertNotNull(NotificationMessage.NotificationType.valueOf("ORDER_STATUS"));
            assertNotNull(NotificationMessage.NotificationType.valueOf("PAYMENT"));
            assertNotNull(NotificationMessage.NotificationType.valueOf("SYSTEM"));
            assertNotNull(NotificationMessage.NotificationType.valueOf("ERRAND"));
            assertNotNull(NotificationMessage.NotificationType.valueOf("MENTION"));
        }
    }

    @Nested
    @DisplayName("DeadLetterConsumer 死信消费者")
    class DeadLetterConsumerTest {

        @InjectMocks private DeadLetterConsumer deadLetterConsumer;
        @Mock private Channel channel;

        @Test
        @DisplayName("handleDeadLetterMessage-正常处理并ACK")
        void handleDeadLetterMessage_normal_acks() throws Exception {
            org.springframework.amqp.core.Message message = new org.springframework.amqp.core.Message(
                "test dead letter body".getBytes());
            message.getMessageProperties().setReceivedRoutingKey("test.routing.key");
            message.getMessageProperties().setConsumerQueue("feige.test.queue");
            message.getMessageProperties().setCorrelationId("corr-001");

            deadLetterConsumer.handleDeadLetterMessage(message, channel, 1L);

            verify(channel).basicAck(1L, false);
        }

        @Test
        @DisplayName("handleDeadLetterMessage-Channel异常仍ACK")
        void handleDeadLetterMessage_channelException_stillAcks() throws Exception {
            org.springframework.amqp.core.Message message = new org.springframework.amqp.core.Message(
                "body".getBytes());
            doThrow(new RuntimeException("Channel closed")).when(channel).basicAck(anyLong(), anyBoolean());

            assertDoesNotThrow(() -> deadLetterConsumer.handleDeadLetterMessage(message, channel, 2L));
        }
    }

    @Nested
    @DisplayName("EsIndexConsumer ES索引消费者")
    class EsIndexConsumerTest {

        @Mock private ContentService contentService;
        @Mock private EsSearchService esSearchService;
        @Mock private MqIdempotentService idempotentService;
        @Mock private Channel channel;
        @InjectMocks private EsIndexConsumer esIndexConsumer;

        @Test
        @DisplayName("handleEsIndexMessage-INDEX操作正常执行并ACK")
        void handleEsIndexMessage_index_acks() throws Exception {
            MessageProducer.EsIndexMessage msg = new MessageProducer.EsIndexMessage("content-001", "INDEX");
            when(idempotentService.checkAndMark(anyString(), anyBoolean())).thenReturn(true);
            when(idempotentService.checkAndMark(anyString(), anyBoolean())).thenReturn(true);
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);
            Content content = new Content();
            content.setContentId("content-001");
            when(contentService.getContentDetail("content-001")).thenReturn(content);

            esIndexConsumer.handleEsIndexMessage(msg, channel, 10L);

            verify(channel).basicAck(10L, false);
            verify(esSearchService).indexContent(content);
        }

        @Test
        @DisplayName("handleEsIndexMessage-重复消息跳过并ACK")
        void handleEsIndexMessage_duplicate_skipsAndAcks() throws Exception {
            MessageProducer.EsIndexMessage msg = new MessageProducer.EsIndexMessage("content-002", "INDEX");
            when(idempotentService.checkAndMark(anyString())).thenReturn(false);

            esIndexConsumer.handleEsIndexMessage(msg, channel, 11L);

            verify(channel).basicAck(11L, false);
            verify(contentService, never()).getContentDetail(anyString());
        }

        @Test
        @DisplayName("handleEsIndexMessage-DELETE操作正常执行并ACK")
        void handleEsIndexMessage_delete_acks() throws Exception {
            MessageProducer.EsIndexMessage msg = new MessageProducer.EsIndexMessage("content-003", "DELETE");
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);

            esIndexConsumer.handleEsIndexMessage(msg, channel, 12L);

            verify(channel).basicAck(12L, false);
            verify(esSearchService).deleteContent("content-003");
        }

        @Test
        @DisplayName("handleEsIndexMessage-未知操作ACK")
        void handleEsIndexMessage_unknownAction_acks() throws Exception {
            MessageProducer.EsIndexMessage msg = new MessageProducer.EsIndexMessage("content-004", "UNKNOWN");
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);

            esIndexConsumer.handleEsIndexMessage(msg, channel, 13L);

            verify(channel).basicAck(13L, false);
        }

        @Test
        @DisplayName("handleEsIndexMessage-处理异常时NACK并清除幂等标记")
        void handleEsIndexMessage_exception_nacks() throws Exception {
            MessageProducer.EsIndexMessage msg = new MessageProducer.EsIndexMessage("content-005", "INDEX");
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);
            when(contentService.getContentDetail("content-005")).thenThrow(new RuntimeException("DB error"));

            esIndexConsumer.handleEsIndexMessage(msg, channel, 14L);

            verify(idempotentService).clearMark(anyString());
            verify(channel).basicNack(14L, false, false);
        }

        @Test
        @DisplayName("INDEX 查询不到帖子时只确认消息")
        void handleEsIndexMessage_missingContent_acksWithoutIndex() throws Exception {
            MessageProducer.EsIndexMessage msg = new MessageProducer.EsIndexMessage("content-missing", "INDEX");
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);
            when(contentService.getContentDetail("content-missing")).thenReturn(null);

            esIndexConsumer.handleEsIndexMessage(msg, channel, 15L);

            verify(channel).basicAck(15L, false);
            verify(esSearchService, never()).indexContent(any());
        }

        @Test
        @DisplayName("ES 索引失败进入死信并清理幂等标记")
        void handleEsIndexMessage_indexFailure_nacks() throws Exception {
            MessageProducer.EsIndexMessage msg = new MessageProducer.EsIndexMessage("content-fail", "INDEX");
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);
            Content content = new Content();
            content.setContentId("content-fail");
            when(contentService.getContentDetail("content-fail")).thenReturn(content);
            doThrow(new IllegalStateException("es unavailable")).when(esSearchService).indexContent(content);

            esIndexConsumer.handleEsIndexMessage(msg, channel, 16L);

            verify(idempotentService).clearMark("es-index-content-fail-INDEX");
            verify(channel).basicNack(16L, false, false);
        }

        @Test
        @DisplayName("DELETE 失败进入死信")
        void handleEsIndexMessage_deleteFailure_nacks() throws Exception {
            MessageProducer.EsIndexMessage msg = new MessageProducer.EsIndexMessage("content-delete-fail", "DELETE");
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);
            doThrow(new IllegalStateException("es unavailable")).when(esSearchService).deleteContent("content-delete-fail");

            esIndexConsumer.handleEsIndexMessage(msg, channel, 17L);

            verify(channel).basicNack(17L, false, false);
            verify(idempotentService).clearMark("es-index-content-delete-fail-DELETE");
        }

        @Test
        @DisplayName("NACK 本身失败也不向外抛异常")
        void handleEsIndexMessage_nackFailure_isolated() throws Exception {
            MessageProducer.EsIndexMessage msg = new MessageProducer.EsIndexMessage("content-nack", "INDEX");
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);
            when(contentService.getContentDetail("content-nack")).thenThrow(new IllegalStateException("db unavailable"));
            doThrow(new RuntimeException("channel closed")).when(channel).basicNack(18L, false, false);

            assertDoesNotThrow(() -> esIndexConsumer.handleEsIndexMessage(msg, channel, 18L));
            verify(idempotentService).clearMark("es-index-content-nack-INDEX");
        }
    }

    @Nested
    @DisplayName("NotificationConsumer 通知消费者")
    class NotificationConsumerTest {

        @Mock private RemindService remindService;
        @Mock private RedisTemplate<String, Object> redisTemplate;
        @Mock private WeChatSubscribeService weChatSubscribeService;
        @Mock private MqIdempotentService idempotentService;
        @Mock private Channel channel;
        @InjectMocks private NotificationConsumer notificationConsumer;

        @Test
        @DisplayName("handleNotification-LIKE通知正常处理并ACK")
        void handleNotification_like_acks() throws Exception {
            NotificationMessage msg = NotificationMessage.builder()
                .type(NotificationMessage.NotificationType.LIKE)
                .toUserId("user001").fromUserId("user002")
                .title("赞").content("赞了你的帖子").bizId("content-001")
                .build();
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);

            notificationConsumer.handleNotification(msg, channel, 20L);

            verify(channel).basicAck(20L, false);
            verify(remindService).createRemind(any());
        }

        @Test
        @DisplayName("handleNotification-重复消息跳过并ACK")
        void handleNotification_duplicate_skipsAndAcks() throws Exception {
            NotificationMessage msg = NotificationMessage.builder()
                .type(NotificationMessage.NotificationType.CHAT)
                .toUserId("user001").bizId("chat-001")
                .build();
            when(idempotentService.checkAndMark(anyString())).thenReturn(false);

            notificationConsumer.handleNotification(msg, channel, 21L);

            verify(channel).basicAck(21L, false);
            verify(remindService, never()).createRemind(any());
        }

        @Test
        @DisplayName("handleNotification-ORDER_STATUS触发微信订阅消息")
        void handleNotification_orderStatus_triggersWeChat() throws Exception {
            NotificationMessage msg = NotificationMessage.builder()
                .type(NotificationMessage.NotificationType.ORDER_STATUS)
                .toUserId("user001").fromUserId("sys")
                .title("订单状态更新").content("您的订单已送达").bizId("order-001")
                .build();
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);

            notificationConsumer.handleNotification(msg, channel, 22L);

            verify(weChatSubscribeService).sendSubscribeMessage(eq("user001"), eq(1), any());
        }

        @Test
        @DisplayName("handleNotification-SYSTEM广播不写入消息表")
        void handleNotification_systemBroadcast_noPersist() throws Exception {
            NotificationMessage msg = NotificationMessage.builder()
                .type(NotificationMessage.NotificationType.SYSTEM)
                .toUserId(null)
                .title("系统公告").content("维护通知")
                .build();
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);

            notificationConsumer.handleNotification(msg, channel, 23L);

            verify(remindService, never()).createRemind(any());
            verify(channel).basicAck(23L, false);
        }

        @Test
        @DisplayName("handleNotification-DB异常不影响ACK(persistAndPush内部catch)")
        void handleNotification_exception_nacks() throws Exception {
            NotificationMessage msg = NotificationMessage.builder()
                .type(NotificationMessage.NotificationType.COMMENT)
                .toUserId("user001").bizId("content-001")
                .title("评论").content("评论了你的帖子")
                .build();
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);
            doThrow(new RuntimeException("DB error")).when(remindService).createRemind(any());

            notificationConsumer.handleNotification(msg, channel, 24L);

            // persistAndPush内部catch了DB异常, 不传播到外层, 所以仍然ACK
            verify(channel).basicAck(24L, false);
            verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
        }

        @Test
        @DisplayName("handleNotification-覆盖评论关注支付跑腿和空收件人分支")
        void handleNotification_coversRemainingTypesAndNullRecipient() throws Exception {
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);
            for (NotificationMessage.NotificationType type : new NotificationMessage.NotificationType[]{
                    NotificationMessage.NotificationType.COMMENT,
                    NotificationMessage.NotificationType.FOLLOW,
                    NotificationMessage.NotificationType.PAYMENT}) {
                NotificationMessage msg = NotificationMessage.builder()
                        .type(type).toUserId("user-1").fromUserId("from-1")
                        .title("title").content("content").bizId(type.name()).build();
                notificationConsumer.handleNotification(msg, channel, type.ordinal() + 30L);
            }
            NotificationMessage errand = NotificationMessage.builder()
                    .type(NotificationMessage.NotificationType.ERRAND).toUserId("user-1")
                    .title("task").content("😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀").bizId("errand-1").build();
            notificationConsumer.handleNotification(errand, channel, 40L);
            NotificationMessage nullRecipient = NotificationMessage.builder()
                    .type(NotificationMessage.NotificationType.LIKE).toUserId(null)
                    .title("broadcast").content("content").bizId("like-1").build();
            notificationConsumer.handleNotification(nullRecipient, channel, 41L);

            verify(remindService, atLeast(4)).createRemind(any());
            verify(weChatSubscribeService).sendSubscribeMessage(eq("user-1"), eq(1), any());
            verify(channel, atLeast(5)).basicAck(anyLong(), eq(false));
        }

        @Test
        @DisplayName("handleNotification-幂等标记异常会清理并进入死信")
        void handleNotification_idempotencyFailureNacksAndClears() throws Exception {
            NotificationMessage msg = NotificationMessage.builder()
                    .type(NotificationMessage.NotificationType.CHAT).toUserId("user-1")
                    .bizId("chat-failure").title("chat").content("content").build();
            when(idempotentService.checkAndMark(anyString())).thenThrow(new IllegalStateException("redis down"));

            notificationConsumer.handleNotification(msg, channel, 42L);

            verify(idempotentService).clearMark(anyString());
            verify(channel).basicNack(42L, false, false);
        }

        @Test
        @DisplayName("handleNotification-Redis推送失败仍ACK并保留提醒")
        void handleNotification_redisPushFailure_isolated() throws Exception {
            NotificationMessage msg = NotificationMessage.builder()
                    .type(NotificationMessage.NotificationType.LIKE).toUserId("user-redis")
                    .title("like").content("content").bizId("like-redis").build();
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);
            doThrow(new IllegalStateException("redis unavailable"))
                    .when(redisTemplate).convertAndSend(anyString(), any());

            notificationConsumer.handleNotification(msg, channel, 45L);

            verify(remindService).createRemind(any(Remind.class));
            verify(channel).basicAck(45L, false);
            verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
        }

        @Test
        @DisplayName("handleNotification-微信内容为空时使用占位符")
        void handleNotification_emptyWeChatContent_usesPlaceholder() throws Exception {
            NotificationMessage msg = NotificationMessage.builder()
                    .type(NotificationMessage.NotificationType.ORDER_STATUS).toUserId("user-wechat")
                    .title(null).content("").bizId("order-empty").build();
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);

            notificationConsumer.handleNotification(msg, channel, 46L);

            verify(weChatSubscribeService).sendSubscribeMessage(eq("user-wechat"), eq(1),
                    argThat(data -> " ".equals(data.get("thing2")) && "新消息".equals(data.get("thing1"))));
            verify(channel).basicAck(46L, false);
        }

        @Test
        @DisplayName("handleNotification-微信内容为空引用时隔离异常")
        void handleNotification_nullWeChatContent_isolated() throws Exception {
            NotificationMessage msg = NotificationMessage.builder()
                    .type(NotificationMessage.NotificationType.ORDER_STATUS).toUserId("user-wechat-null")
                    .title("order").content(null).bizId("order-null").build();
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);

            notificationConsumer.handleNotification(msg, channel, 47L);

            verify(weChatSubscribeService, never()).sendSubscribeMessage(anyString(), anyInt(), anyMap());
            verify(channel).basicAck(47L, false);
        }

        @Test
        @DisplayName("handleNotification-NACK失败不向外抛出")
        void handleNotification_nackFailure_isolated() throws Exception {
            NotificationMessage msg = NotificationMessage.builder()
                    .type(NotificationMessage.NotificationType.CHAT).toUserId("user-nack")
                    .title("chat").content("content").bizId("chat-nack").build();
            when(idempotentService.checkAndMark(anyString())).thenThrow(new IllegalStateException("redis down"));
            doThrow(new RuntimeException("channel closed")).when(channel).basicNack(48L, false, false);

            assertDoesNotThrow(() -> notificationConsumer.handleNotification(msg, channel, 48L));
            verify(idempotentService).clearMark(anyString());
        }

        @Test
        @DisplayName("handleNotification-MENTION落库为提及提醒并推送")
        void handleNotification_mention_persistsMentionReminder() throws Exception {
            NotificationMessage msg = NotificationMessage.builder()
                    .type(NotificationMessage.NotificationType.MENTION).toUserId("mentioned-user")
                    .fromUserId("author-user").title("mention").content("@ you").bizId("content-mention")
                    .build();
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);

            notificationConsumer.handleNotification(msg, channel, 49L);

            verify(remindService).createRemind(argThat(remind -> "mentioned-user".equals(remind.getUserId())
                    && "author-user".equals(remind.getFromUserId())
                    && remind.getType() == 7
                    && "content-mention".equals(remind.getRelateId())));
            verify(redisTemplate).convertAndSend(eq("feige:ws:push:mentioned-user"), anyMap());
            verify(channel).basicAck(49L, false);
        }
    }

    @Nested
    @DisplayName("PaymentCallbackConsumer 支付回调消费者")
    class PaymentCallbackConsumerTest {

        @Mock private PaymentService paymentService;
        @Mock private RemindService remindService;
        @Mock private RedisTemplate<String, Object> redisTemplate;
        @Mock private ScoreRecordService scoreRecordService;
        @Mock private WalletService walletService;
        @Mock private ErrandOrderService errandOrderService;
        @Mock private MqIdempotentService idempotentService;
        @Mock private Channel channel;
        @InjectMocks private PaymentCallbackConsumer paymentCallbackConsumer;

        @Test
        @DisplayName("handlePaymentCallback-PAY_SUCCESS正常处理并ACK")
        void handlePaymentCallback_paySuccess_acks() throws Exception {
            MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("order-001", "PAY_SUCCESS");
            when(idempotentService.checkAndMark(anyString(), anyBoolean())).thenReturn(true);
            PayRecord payRecord = new PayRecord();
            payRecord.setUserId("user001");
            payRecord.setOrderNum("order-001");
            payRecord.setAmount(new BigDecimal("10.00"));
            payRecord.setOrderType("RECHARGE");
            when(paymentService.getOne(any(), anyBoolean())).thenReturn(payRecord);

            paymentCallbackConsumer.handlePaymentCallback(msg, channel, 30L);

            verify(channel).basicAck(30L, false);
            verify(scoreRecordService).addScore(eq("user001"), eq(8), eq("order-001"), anyInt());
        }

        @Test
        @DisplayName("handlePaymentCallback-重复消息跳过并ACK")
        void handlePaymentCallback_duplicate_skipsAndAcks() throws Exception {
            MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("order-002", "PAY_SUCCESS");
            // BUG-11修复: 幂等检查改为三态 checkAndMarkStatus，重复消息返回 DUPLICATE
            when(idempotentService.checkAndMarkStatus(anyString(), anyBoolean()))
                    .thenReturn(MqIdempotentService.CheckResult.DUPLICATE);

            paymentCallbackConsumer.handlePaymentCallback(msg, channel, 31L);

            verify(channel).basicAck(31L, false);
            verify(paymentService, never()).getOne(any(), anyBoolean());
        }

        @Test
        @DisplayName("handlePaymentCallback-REFUND_SUCCESS正常处理并ACK")
        void handlePaymentCallback_refundSuccess_acks() throws Exception {
            MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("order-003", "REFUND_SUCCESS");
            when(idempotentService.checkAndMark(anyString(), anyBoolean())).thenReturn(true);
            PayRecord payRecord = new PayRecord();
            payRecord.setUserId("user003");
            payRecord.setOrderNum("order-003");
            payRecord.setAmount(new BigDecimal("20.00"));
            when(paymentService.getOne(any(), anyBoolean())).thenReturn(payRecord);

            paymentCallbackConsumer.handlePaymentCallback(msg, channel, 32L);

            verify(channel).basicAck(32L, false);
            verify(remindService).createRemind(any());
        }

        @Test
        @DisplayName("handlePaymentCallback-TRANSFER_SUCCESS处理提现通知")
        void handlePaymentCallback_transferSuccess_acksAndNotifies() throws Exception {
            MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("withdraw-001", "TRANSFER_SUCCESS");
            when(idempotentService.checkAndMark(anyString(), anyBoolean())).thenReturn(true);
            PayRecord record = new PayRecord().setUserId("rider-1").setOrderNum("withdraw-001")
                    .setAmount(new BigDecimal("12.50"));
            when(paymentService.getOne(any(), anyBoolean())).thenReturn(record);

            paymentCallbackConsumer.handlePaymentCallback(msg, channel, 35L);

            verify(channel).basicAck(35L, false);
            verify(remindService).createRemind(argThat(remind -> "rider-1".equals(remind.getUserId())
                    && "withdraw-001".equals(remind.getRelateId())));
        }

        @Test
        @DisplayName("handlePaymentCallback-订单不存在仍确认消息")
        void handlePaymentCallback_missingRecord_acksWithoutSideEffects() throws Exception {
            MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("missing", "PAY_SUCCESS");
            when(idempotentService.checkAndMark(anyString(), anyBoolean())).thenReturn(true);
            when(paymentService.getOne(any(), anyBoolean())).thenReturn(null);

            paymentCallbackConsumer.handlePaymentCallback(msg, channel, 36L);

            verify(channel).basicAck(36L, false);
            verifyNoInteractions(remindService, scoreRecordService, redisTemplate);
        }

        @Test
        @DisplayName("handlePaymentCallback-骑手补偿订单不存在时确认")
        void handlePaymentCallback_riderCompensationMissingOrder_acks() throws Exception {
            MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("order-missing", "RIDER_INCOME_COMPENSATE");
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);
            when(idempotentService.checkAndMark(anyString(), anyBoolean())).thenReturn(true);
            when(errandOrderService.getById("order-missing")).thenReturn(null);

            paymentCallbackConsumer.handlePaymentCallback(msg, channel, 44L);

            verify(channel).basicAck(44L, false);
            verify(walletService, never()).addIncome(anyString(), anyString(), any(), anyString());
        }

        @Test
        @DisplayName("handlePaymentCallback-未知事件ACK")
        void handlePaymentCallback_unknownEvent_acks() throws Exception {
            MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("order-004", "UNKNOWN_EVENT");
            when(idempotentService.checkAndMark(anyString(), anyBoolean())).thenReturn(true);

            paymentCallbackConsumer.handlePaymentCallback(msg, channel, 33L);

            verify(channel).basicAck(33L, false);
        }

        @Test
        @DisplayName("handlePaymentCallback-处理异常NACK并清除幂等标记")
        void handlePaymentCallback_exception_nacks() throws Exception {
            MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("order-005", "FULFILL_RETRY");
            when(idempotentService.checkAndMark(anyString(), anyBoolean())).thenReturn(true);
            doThrow(new RuntimeException("Fulfill failed")).when(paymentService).retryFulfillOrder("order-005");

            paymentCallbackConsumer.handlePaymentCallback(msg, channel, 34L);

            verify(idempotentService).clearMark(anyString());
            verify(channel).basicNack(34L, false, false);
        }

        // Bug #106 回归测试: 骑手打款补偿金额校验
        @Test
        @DisplayName("handlePaymentCallback-RIDER_INCOME_COMPENSATE正常打款并ACK")
        void handlePaymentCallback_riderIncomeCompensate_normal_acks() throws Exception {
            MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("order-100", "RIDER_INCOME_COMPENSATE");
            when(idempotentService.checkAndMark(anyString(), anyBoolean())).thenReturn(true);
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);
            ErrandOrder order = new ErrandOrder();
            order.setId("order-100");
            order.setApplicantId("rider001");
            order.setOrderCost(new BigDecimal("50.00"));
            order.setOrderTitle("代取快递");
            order.setOrderState(com.feige.common.enums.ErrandOrderState.FINISHED.getCode());
            when(errandOrderService.getById("order-100")).thenReturn(order);

            paymentCallbackConsumer.handlePaymentCallback(msg, channel, 40L);

            verify(channel).basicAck(40L, false);
            verify(walletService).addIncome(eq("rider001"), eq("order-100"), eq(new BigDecimal("50.00")), anyString());
        }

        @Test
        @DisplayName("handlePaymentCallback-RIDER_INCOME_COMPENSATE金额<=0跳过打款")
        void handlePaymentCallback_riderIncomeCompensate_zeroAmount_skips() throws Exception {
            MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("order-101", "RIDER_INCOME_COMPENSATE");
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);
            ErrandOrder order = new ErrandOrder();
            order.setId("order-101");
            order.setApplicantId("rider001");
            order.setOrderCost(BigDecimal.ZERO);
            order.setOrderState(com.feige.common.enums.ErrandOrderState.FINISHED.getCode());
            when(errandOrderService.getById("order-101")).thenReturn(order);

            paymentCallbackConsumer.handlePaymentCallback(msg, channel, 41L);

            verify(channel).basicAck(41L, false);
            verify(walletService, never()).addIncome(anyString(), anyString(), any(BigDecimal.class), anyString());
        }

        @Test
        @DisplayName("handlePaymentCallback-RIDER_INCOME_COMPENSATE金额超限跳过打款")
        void handlePaymentCallback_riderIncomeCompensate_overLimit_skips() throws Exception {
            MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("order-102", "RIDER_INCOME_COMPENSATE");
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);
            ErrandOrder order = new ErrandOrder();
            order.setId("order-102");
            order.setApplicantId("rider001");
            order.setOrderCost(new BigDecimal("99999.99"));
            order.setOrderTitle("异常大额订单");
            order.setOrderState(com.feige.common.enums.ErrandOrderState.FINISHED.getCode());
            when(errandOrderService.getById("order-102")).thenReturn(order);

            paymentCallbackConsumer.handlePaymentCallback(msg, channel, 42L);

            verify(channel).basicAck(42L, false);
            verify(walletService, never()).addIncome(anyString(), anyString(), any(BigDecimal.class), anyString());
        }

        @Test
        @DisplayName("handlePaymentCallback-RIDER_INCOME_COMPENSATE订单非FINISHED跳过打款")
        void handlePaymentCallback_riderIncomeCompensate_notFinished_skips() throws Exception {
            MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("order-103", "RIDER_INCOME_COMPENSATE");
            when(idempotentService.checkAndMark(anyString())).thenReturn(true);
            ErrandOrder order = new ErrandOrder();
            order.setId("order-103");
            order.setApplicantId("rider001");
            order.setOrderCost(new BigDecimal("50.00"));
            order.setOrderState(com.feige.common.enums.ErrandOrderState.CANCELLED.getCode());
            when(errandOrderService.getById("order-103")).thenReturn(order);

            paymentCallbackConsumer.handlePaymentCallback(msg, channel, 43L);

            verify(channel).basicAck(43L, false);
            verify(walletService, never()).addIncome(anyString(), anyString(), any(BigDecimal.class), anyString());
        }
    }
}
