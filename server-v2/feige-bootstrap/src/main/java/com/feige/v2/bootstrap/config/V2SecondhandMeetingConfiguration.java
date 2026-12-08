package com.feige.v2.bootstrap.config;

import com.feige.v2.commerce.application.SecondhandMeetingService;
import com.feige.v2.bootstrap.event.SecondhandMeetingAvailabilityWorker;
import com.feige.v2.commerce.application.SecondhandMeetingNegotiationService;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandMeetingRepository;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class V2SecondhandMeetingConfiguration {
    @Bean
    SecondhandMeetingService secondhandMeetingService(DSLContext dsl, SecondhandOrderRepository orders,
            TimeProvider time, NotificationPort notifications, UnitOfWork unitOfWork) {
        return new SecondhandMeetingService(new JooqSecondhandMeetingRepository(dsl), orders, time,
                notifications, unitOfWork);
    }

    @Bean
    SecondhandMeetingAvailabilityWorker secondhandMeetingAvailabilityWorker(SecondhandMeetingService meetings) {
        return new SecondhandMeetingAvailabilityWorker(meetings);
    }

    @Bean
    SecondhandMeetingNegotiationService secondhandMeetingNegotiationService(DSLContext dsl,
            SecondhandOrderRepository orders, SecondhandMeetingService schedule, AesGcmCipher cipher,
            IdempotentCommandRepository idempotency, NotificationPort notifications,
            TimeProvider time, UnitOfWork unitOfWork, JsonMapper mapper) {
        var repository = new JooqSecondhandMeetingRepository(dsl);
        return new SecondhandMeetingNegotiationService(repository, orders, schedule,
                new SecondhandMeetingNegotiationService.IntentCipher() {
                    @Override
                    public byte[] encrypt(SecondhandMeetingNegotiationService.Intent intent, String aad) {
                        try {
                            return cipher.encrypt(mapper.writeValueAsBytes(intent), aad);
                        } catch (Exception error) {
                            throw new IllegalStateException("面交改约加密载荷序列化失败", error);
                        }
                    }

                    @Override
                    public SecondhandMeetingNegotiationService.Intent decrypt(byte[] ciphertext, String aad) {
                        try {
                            return mapper.readValue(cipher.decrypt(ciphertext, aad),
                                    SecondhandMeetingNegotiationService.Intent.class);
                        } catch (Exception error) {
                            throw new IllegalStateException("面交改约加密载荷读取失败", error);
                        }
                    }
                }, idempotency, notifications, time, unitOfWork);
    }
}
