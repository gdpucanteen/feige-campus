package com.feige.common.event;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 领域事件综合单元测试
 * 覆盖: DomainEvent基类 + 7个子事件 + DomainEventPublisher + DomainEventHandler
 */
@Tag("unit")
class DomainEventTest {

    @Nested
    @DisplayName("DomainEvent 基类")
    class DomainEventBaseTest {

        @Test
        @DisplayName("ContentPublishedEvent-字段正确初始化")
        void contentPublishedEvent_fieldsCorrect() {
            ContentPublishedEvent event = new ContentPublishedEvent("c1", "u1", 1, "title");
            assertNotNull(event.getEventId());
            assertNotNull(event.getOccurredOn());
            assertEquals("ContentPublishedEvent", event.getEventType());
            assertEquals("c1", event.getContentId());
            assertEquals("u1", event.getUserId());
            assertEquals(1, event.getSchoolId());
            assertEquals("title", event.getTitle());
        }

        @Test
        @DisplayName("UserRegisteredEvent-字段正确初始化")
        void userRegisteredEvent_fieldsCorrect() {
            UserRegisteredEvent event = new UserRegisteredEvent("u1", 2, "wechat");
            assertNotNull(event.getEventId());
            assertEquals("UserRegisteredEvent", event.getEventType());
            assertEquals("u1", event.getUserId());
            assertEquals(2, event.getSchoolId());
            assertEquals("wechat", event.getRegisterType());
        }

        @Test
        @DisplayName("PaymentCompletedEvent-字段正确初始化")
        void paymentCompletedEvent_fieldsCorrect() {
            PaymentCompletedEvent event = new PaymentCompletedEvent("ord1", "u1", new BigDecimal("99.50"), "errand");
            assertNotNull(event.getEventId());
            assertEquals("PaymentCompletedEvent", event.getEventType());
            assertEquals("ord1", event.getOrderNum());
            assertEquals("u1", event.getUserId());
            assertEquals(new BigDecimal("99.50"), event.getAmount());
            assertEquals("errand", event.getOrderType());
        }

        @Test
        @DisplayName("ClockInPaymentEvent-字段正确初始化")
        void clockInPaymentEvent_fieldsCorrect() {
            ClockInPaymentEvent event = new ClockInPaymentEvent("ord1", "u1", new BigDecimal("10"), "clockId1");
            assertNotNull(event.getEventId());
            assertEquals("ClockInPaymentEvent", event.getEventType());
            assertEquals("ord1", event.getOrderNum());
            assertEquals("u1", event.getUserId());
            assertEquals(new BigDecimal("10"), event.getAmount());
            assertEquals("clockId1", event.getClockInId());
        }

        @Test
        @DisplayName("ErrandOrderCreatedEvent-字段正确初始化")
        void errandOrderCreatedEvent_fieldsCorrect() {
            ErrandOrderCreatedEvent event = new ErrandOrderCreatedEvent("ord1", "u1", 1, "address");
            assertNotNull(event.getEventId());
            assertEquals("ErrandOrderCreatedEvent", event.getEventType());
            assertEquals("ord1", event.getOrderId());
            assertEquals("u1", event.getUserId());
            assertEquals(1, event.getSchoolId());
            assertEquals("address", event.getDeliveryAddress());
        }

        @Test
        @DisplayName("ScoreRedeemEvent-字段正确初始化")
        void scoreRedeemEvent_fieldsCorrect() {
            ScoreRedeemEvent event = new ScoreRedeemEvent("u1", 100, "兑换", "item1", "EXCHANGE");
            assertNotNull(event.getEventId());
            assertEquals("ScoreRedeemEvent", event.getEventType());
            assertEquals("u1", event.getUserId());
            assertEquals(100, event.getPoints());
            assertEquals("兑换", event.getReason());
            assertEquals("item1", event.getSourceId());
            assertEquals("EXCHANGE", event.getSourceType());
        }
    }

    @Nested
    @DisplayName("DomainEvent toString")
    class DomainEventToStringTest {

        @Test
        @DisplayName("toString-包含eventId和eventType")
        void toString_containsFields() {
            ContentPublishedEvent event = new ContentPublishedEvent("c1", "u1", 1, "title");
            String str = event.toString();
            assertTrue(str.contains("eventId="));
            assertTrue(str.contains("eventType='ContentPublishedEvent'"));
            assertTrue(str.contains("occurredOn="));
        }
    }

    @Nested
    @DisplayName("DomainEventPublisher 事件发布器")
    class DomainEventPublisherTest {

        @Test
        @DisplayName("publish-调用ApplicationEventPublisher发布事件")
        void publish_callsDelegate() {
            ApplicationEventPublisher mockPublisher = mock(ApplicationEventPublisher.class);
            DomainEventPublisher publisher = new DomainEventPublisher(mockPublisher);

            ContentPublishedEvent event = new ContentPublishedEvent("c1", "u1", 1, "title");
            publisher.publish(event);

            verify(mockPublisher, times(1)).publishEvent(event);
        }

        @Test
        @DisplayName("publish-带source参数调用ApplicationEventPublisher发布事件")
        void publish_withSource_callsDelegate() {
            ApplicationEventPublisher mockPublisher = mock(ApplicationEventPublisher.class);
            DomainEventPublisher publisher = new DomainEventPublisher(mockPublisher);

            ContentPublishedEvent event = new ContentPublishedEvent("c1", "u1", 1, "title");
            Object source = new Object();
            publisher.publish(source, event);

            verify(mockPublisher, times(1)).publishEvent(event);
        }

        @Test
        @DisplayName("publish-null事件触发NPE(读取eventType时)")
        void publish_nullEvent_delegates() {
            ApplicationEventPublisher mockPublisher = mock(ApplicationEventPublisher.class);
            DomainEventPublisher publisher = new DomainEventPublisher(mockPublisher);

            // publish(null) 会抛NPE因为event.getEventType()会NPE
            assertThrows(NullPointerException.class, () -> publisher.publish(null));
        }
    }

    @Nested
    @DisplayName("DomainEventHandler 事件处理器接口")
    class DomainEventHandlerTest {

        @Test
        @DisplayName("实现接口-可以正确实现handle方法")
        void implement_handler() {
            DomainEventHandler<ContentPublishedEvent> handler = event -> {
                assertNotNull(event.getContentId());
            };
            ContentPublishedEvent event = new ContentPublishedEvent("c1", "u1", 1, "title");
            assertDoesNotThrow(() -> handler.handle(event));
        }
    }
}
