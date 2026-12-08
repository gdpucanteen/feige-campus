package com.feige.v2.bootstrap.config;

import com.feige.v2.commerce.application.SecondhandHandoffService;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.HandoffPolicy;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.SecondhandCatalogRepository;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandOrderListingSnapshotRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandHandoffRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.security.HmacIndexer;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class V2SecondhandHandoffConfiguration {
    @Bean
    SecondhandHandoffService secondhandHandoff(SecondhandOrderRepository orders, DSLContext dsl,
            AesGcmCipher cipher, TimeProvider time, UnitOfWork unitOfWork, AuditTrailPort audit,
            SecondhandGlobalSettingRepository settings, SecondhandOrderListingSnapshotRepository snapshots,
            SecondhandCatalogRepository catalog, IdempotentCommandRepository idempotency, HmacIndexer indexer) {
        return new SecondhandHandoffService(orders, new JooqSecondhandHandoffRepository(dsl),
                new SecondhandHandoffService.CodeCipher() {
                    @Override
                    public byte[] encrypt(String plain, String aad) {
                        return cipher.encrypt(plain, aad);
                    }

                    @Override
                    public String decrypt(byte[] ciphertext, String aad) {
                        return cipher.decryptToText(ciphertext, aad);
                    }

                    @Override
                    public String codeFingerprint(String scopedCode) {
                        return indexer.index("secondhand-handoff-request:" + scopedCode);
                    }
                }, time, unitOfWork, audit, (order, forWrite) -> {
                    long university = order.tenantId();
                    HandoffPolicy policy = (forWrite ? settings.findForShare(university) : settings.find(university))
                            .map(saved -> saved.settings().handoffPolicy()).orElseGet(HandoffPolicy::disabled);
                    if (!policy.enabled()) return 0L;
                    if (policy.categoryCodes().isEmpty()) return policy.revision();
                    String code = snapshots.findCategory(university, order.orderId())
                            .map(value -> categoryCode(value, catalog)).orElse(null);
                    return policy.allows(code) ? policy.revision() : 0L;
                }, idempotency);
    }

    private static String categoryCode(String value, SecondhandCatalogRepository catalog) {
        var categories = catalog.listCategories(false);
        if (categories.stream().anyMatch(category -> value.equals(category.code()))) return value;
        var matchingCodes = categories.stream().filter(category -> value.equals(category.name()))
                .map(SecondhandCatalogRepository.CategoryRow::code).distinct().limit(2).toList();
        return matchingCodes.size() == 1 ? matchingCodes.getFirst() : null;
    }
}
