package com.feige.v2.bootstrap.config;

import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.infrastructure.db.platform.JooqFeedbackFollowUpRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.FeedbackFollowUpService;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.platform.port.FeedbackFollowUpRepository;
import com.feige.v2.platform.port.FeedbackTicketRepository;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class V2FeedbackFollowUpConfiguration {
    @Bean
    FeedbackFollowUpRepository feedbackFollowUpRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqFeedbackFollowUpRepository(dsl, cipher);
    }

    @Bean
    FeedbackFollowUpService feedbackFollowUpService(OperationApplicationService operations,
            FeedbackTicketRepository tickets, FeedbackFollowUpRepository followUps, UnitOfWork transactions,
            TimeProvider time, SecondhandListingApplicationService listings, SecondhandOrderRepository orders) {
        return new FeedbackFollowUpService(operations, tickets, followUps, (actor, source) -> {
            switch (source.type()) {
                case SECONDHAND_LISTING -> listings.detail(actor, source.id());
                case SECONDHAND_ORDER -> orders.findByIdInTenant(source.id(), actor.tenantId())
                        .filter(order -> actor.actorId().equals(order.buyerId()) || actor.actorId().equals(order.sellerId()))
                        .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("二手订单不存在"));
            }
        }, transactions, time);
    }
}
