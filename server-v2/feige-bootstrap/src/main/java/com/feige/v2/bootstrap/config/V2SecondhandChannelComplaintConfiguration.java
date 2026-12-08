package com.feige.v2.bootstrap.config;

import com.feige.v2.commerce.application.SecondhandChannelComplaintService;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.identity.application.AdminPermissionService;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandChannelComplaintRepository;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class V2SecondhandChannelComplaintConfiguration {
    @Bean
    SecondhandChannelComplaintService secondhandChannelComplaints(DSLContext dsl, SecondhandOrderRepository orders,
            IdempotentCommandRepository claims, TimeProvider time, UnitOfWork unitOfWork,
            AdminPermissionService permissions) {
        return new SecondhandChannelComplaintService(new JooqSecondhandChannelComplaintRepository(dsl), orders,
                claims, time, unitOfWork, (school, account) -> !permissions.eligibleMembers(school,
                        "secondhand.complaints", "", null, account, 1).isEmpty());
    }
}
