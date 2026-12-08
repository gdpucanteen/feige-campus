package com.feige.v2.bootstrap.commerce;

import java.time.Duration;

import com.feige.v2.commerce.config.CommerceConfiguration;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.infrastructure.db.commerce.AesGcmReceiptDisplayCipher;
import com.feige.v2.infrastructure.db.commerce.BcryptReceiptCodeCodec;
import com.feige.v2.infrastructure.db.commerce.JooqCommerceNotifier;
import com.feige.v2.infrastructure.db.commerce.JooqContactDirectory;
import com.feige.v2.infrastructure.db.commerce.JooqErrandDisputeRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandEvidenceMedia;
import com.feige.v2.infrastructure.db.commerce.JooqErrandEvidenceRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandLocationRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandPhoneWindowRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandReceiptCodeRepository;
import com.feige.v2.infrastructure.db.commerce.JooqIdempotentCommandRepository;
import com.feige.v2.infrastructure.db.commerce.JooqOrderNumberAllocator;
import com.feige.v2.infrastructure.db.commerce.JooqPaymentQuery;
import com.feige.v2.infrastructure.db.commerce.JooqReservationRepository;
import com.feige.v2.infrastructure.db.commerce.JooqRiderDocumentRepository;
import com.feige.v2.infrastructure.db.commerce.JooqRiderEligibility;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandGlobalSettingRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandMembershipEntitlementRepository;
import com.feige.v2.infrastructure.db.commerce.JooqRiderProfileRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSettlementCommandQueue;
import com.feige.v2.infrastructure.db.commerce.JooqStateMoveAudit;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.time.TimeProvider;
import org.jooq.DSLContext;

/**
 * IT 专用 PortBundle 工厂：V4 跑腿履约新增的 8 个端口（证据/媒体/定位/收货码/编解码/
 * 展示密文/争议/手机号窗口）与既有 15 个端口的统一接线。
 *
 * <p>五个竖切片 IT 原来各自内联拼 PortBundle，V4 加端口后每处都要同步补 8 个参数——
 * 收敛到这里一处，避免"某个 IT 忘补、CI 编译才炸"的维护陷阱。真实装配基准仍是
 * {@code V2CommerceConfiguration}，本类只服务真库 IT。
 */
final class V4CommercePortBundles {

    private V4CommercePortBundles() {
    }

    /** 与 {@code V2CommerceConfiguration} 同一套适配器映射（测试用预约窗口固定 15 分钟）。 */
    static CommerceConfiguration.PortBundle full(DSLContext dsl, AesGcmCipher cipher, TimeProvider time,
                                                 DomainEventPublisher events) {
        return new CommerceConfiguration.PortBundle(
                new JooqSecondhandOrderRepository(dsl, cipher),
                new JooqSecondhandListingRepository(dsl, cipher),
                new JooqErrandOrderRepository(dsl),
                new JooqErrandEvidenceRepository(dsl),
                new JooqErrandEvidenceMedia(dsl),
                new JooqErrandLocationRepository(dsl, time),
                new JooqErrandReceiptCodeRepository(dsl),
                new BcryptReceiptCodeCodec(),
                new AesGcmReceiptDisplayCipher(cipher),
                new JooqErrandDisputeRepository(dsl),
                new JooqErrandPhoneWindowRepository(dsl),
                new JooqReservationRepository(dsl, time, Duration.ofMinutes(15)),
                new JooqSettlementCommandQueue(dsl, time, Duration.ofSeconds(60), 12),
                new JooqPaymentQuery(dsl),
                new JooqRiderEligibility(dsl, time, 10_000, 5),
                new JooqRiderProfileRepository(dsl),
                new JooqRiderDocumentRepository(dsl),
                new JooqCommerceNotifier(dsl, cipher),
                new JooqIdempotentCommandRepository(dsl),
                events,
                new JooqStateMoveAudit(dsl),
                new JooqOrderNumberAllocator(dsl, time),
                time,
                // 二手闲置端口：设置/权益用真库适配器；认证快照给"任意租户已认证"的
                // IT 存根——交易链 IT 的发布用例本来就在认证放开的前提下构造。
                new JooqSecondhandGlobalSettingRepository(dsl),
                new JooqSecondhandMembershipEntitlementRepository(dsl),
                (accountId, tenantId) -> new com.feige.v2.commerce.port.StudentVerificationSnapshotPort.Snapshot(
                        com.feige.v2.contracts.access.VerificationStatus.VERIFIED, tenantId, true),
                 new com.feige.v2.infrastructure.db.commerce.JooqSecondhandFeeSnapshotRepository(dsl),
                 new com.feige.v2.infrastructure.db.commerce.JooqSecondhandPayoutHoldSettingsRepository(dsl),
                 new com.feige.v2.infrastructure.db.commerce.JooqSecondhandPayoutHoldRepository(dsl),
                 // V177 卖家欠款台账（V179 起不再产生新行；风险准备金已于 V181 拆除）
                 new com.feige.v2.infrastructure.db.commerce.JooqSecondhandSellerDebtRepository(dsl),
                 new com.feige.v2.infrastructure.db.social.JooqConversationListingLinkPort(dsl),
                 new com.feige.v2.infrastructure.storage.JooqMediaAccessAdapter(dsl)::requireAttachableImages);
    }
}
