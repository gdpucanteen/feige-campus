package com.feige.v2.platform.port;

import com.feige.v2.contracts.event.DomainEventEnvelope;

/** 事件投递传输端口（RabbitMQ 实现在 infrastructure）。异常必须区分可重试与致命。 */
public interface EventTransport {

    void send(String queueName, DomainEventEnvelope<?> envelope) throws TransportException;

    /** 传输层异常：{@code retryable=true} 表示同一事件可原样重投。 */
    class TransportException extends Exception {

        private final boolean retryable;

        public TransportException(String message, boolean retryable) {
            super(message);
            this.retryable = retryable;
        }

        public TransportException(String message, Throwable cause, boolean retryable) {
            super(message, cause);
            this.retryable = retryable;
        }

        public boolean retryable() {
            return retryable;
        }
    }
}
