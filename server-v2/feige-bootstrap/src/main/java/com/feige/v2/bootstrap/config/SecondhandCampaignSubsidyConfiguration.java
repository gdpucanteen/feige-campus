package com.feige.v2.bootstrap.config;

import com.feige.v2.commerce.application.SecondhandCampaignSubsidyService;
import com.feige.v2.commerce.port.SecondhandCampaignSubsidyAccountingPort;
import com.feige.v2.commerce.port.SecondhandCampaignSubsidyRepository;
import com.feige.v2.bootstrap.event.SecondhandCampaignSubsidyRestorationWorker;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandCampaignSubsidyRepository;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;

@Configuration
public class SecondhandCampaignSubsidyConfiguration {
    @Bean
    SecondhandCampaignSubsidyRepository secondhandCampaignSubsidyRepository(DSLContext dsl) {
        return new JooqSecondhandCampaignSubsidyRepository(dsl);
    }

    @Bean
    SecondhandCampaignSubsidyService secondhandCampaignSubsidyService(
            SecondhandCampaignSubsidyRepository repository,
            SecondhandCampaignSubsidyAccountingPort accounting, UnitOfWork unitOfWork, TimeProvider time) {
        return new SecondhandCampaignSubsidyService(repository, accounting, unitOfWork, time);
    }

    @Bean
    SecondhandCampaignSubsidyRestorationWorker secondhandCampaignSubsidyRestorationWorker(
            SecondhandCampaignSubsidyService subsidies,
            @Value("${feige.v2.commerce.subsidy-restoration.batch-size:20}") int batchSize) {
        return new SecondhandCampaignSubsidyRestorationWorker(subsidies, batchSize);
    }
}
