package com.feige.v2.infrastructure.event;

import java.util.Objects;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.event.OutboxEvent;
import com.feige.v2.platform.port.OutboxRepository;

/**
 * 六个上下文的 {@code DomainEventPublisher} 适配器，共用同一个 {@link OutboxAppender}。
 *
 * <p>每个上下文都声明了自己的发布端口（编译期隔离跨上下文耦合），因此基础设施必须逐端口给出实现；
 * 但真正落 {@code outbox_event} 的代码只有一份——两份发布器迟早会出现"某个上下文的事件走了没有租约、
 * 没有重试、没有死信的旁路"。
 *
 * <p>各端口的默认方法（{@code publishAll}）签名互不兼容，Java 不允许一个类同时实现它们，
 * 所以这里用六个薄壳而不是一个多接口实现类。
 *
 * <p>与业务写同事务由调用方保证：application service 在事务内调用 {@code publish}，
 * Outbox 行与业务事实一起提交或一起回滚。
 */
public final class OutboxAppenders {

    private OutboxAppenders() {
    }

    /** 唯一的落库出口。 */
    public static final class Appender {

        private final OutboxRepository outbox;
        private final JacksonEventCodec codec;
        private final TimeProvider time;

        public Appender(OutboxRepository outbox, JacksonEventCodec codec, TimeProvider time) {
            this.outbox = Objects.requireNonNull(outbox, "outbox");
            this.codec = Objects.requireNonNull(codec, "codec");
            this.time = Objects.requireNonNull(time, "time");
        }

        public String append(DomainEventEnvelope<?> event) {
            if (event == null) {
                throw ErrorCode.INTERNAL_ERROR.of("领域事件不得为 null");
            }
            // 不按 requiresDurableDelivery 分流：所有事件都先落 Outbox，投递失败才谈得上重试与重放。
            outbox.append(OutboxEvent.pending(event, codec.payloadHash(event.payload()), time.now()));
            return event.eventId();
        }
    }

    public static final class ForIdentity implements com.feige.v2.identity.port.DomainEventPublisher {

        private final Appender appender;

        public ForIdentity(Appender appender) {
            this.appender = Objects.requireNonNull(appender, "appender");
        }

        @Override
        public void publish(DomainEventEnvelope<?> event) {
            appender.append(event);
        }
    }

    public static final class ForContent implements com.feige.v2.content.port.DomainEventPublisher {

        private final Appender appender;

        public ForContent(Appender appender) {
            this.appender = Objects.requireNonNull(appender, "appender");
        }

        @Override
        public void publish(DomainEventEnvelope<?> envelope) {
            appender.append(envelope);
        }
    }

    public static final class ForSocial implements com.feige.v2.social.port.DomainEventPublisher {

        private final Appender appender;

        public ForSocial(Appender appender) {
            this.appender = Objects.requireNonNull(appender, "appender");
        }

        @Override
        public void publish(DomainEventEnvelope<?> envelope) {
            appender.append(envelope);
        }
    }

    public static final class ForCommerce implements com.feige.v2.commerce.port.DomainEventPublisher {

        private final Appender appender;

        public ForCommerce(Appender appender) {
            this.appender = Objects.requireNonNull(appender, "appender");
        }

        @Override
        public void publish(DomainEventEnvelope<?> event) {
            appender.append(event);
        }
    }

    public static final class ForMoney implements com.feige.v2.money.port.DomainEventPublisher {

        private final Appender appender;

        public ForMoney(Appender appender) {
            this.appender = Objects.requireNonNull(appender, "appender");
        }

        @Override
        public void publish(DomainEventEnvelope<?> event) {
            appender.append(event);
        }
    }

    /** 平台端口的签名返回事件稳定 ID，其余五个返回 void。 */
    public static final class ForPlatform implements com.feige.v2.platform.port.DomainEventPublisher {

        private final Appender appender;

        public ForPlatform(Appender appender) {
            this.appender = Objects.requireNonNull(appender, "appender");
        }

        @Override
        public String publish(DomainEventEnvelope<?> envelope) {
            return appender.append(envelope);
        }
    }
}
