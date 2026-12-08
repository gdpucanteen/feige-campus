package com.feige.v2.commerce;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.application.ErrandFulfillmentConfigService;
import com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigPayload;
import com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigView;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOperationSettings;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository.ConfigRow;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository.ConfigStatus;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 配置中心版本链（E08）服务级测试：依赖校验、版本分配、SUPERSEDED 退位、回滚生成新版本；
 * V98 补费用区间依赖违规（422）与定时生效（SCHEDULED → 到点切换 / 撤销 / 被立即发布覆盖）。
 */
class ErrandFulfillmentConfigServiceTest {

    @Test
    void deniedQuoteRefusesAValidPublishedTariff() {
        var draft = service.draft(TENANT, validPayload(), "发布报价", AUTHOR, "t");
        service.publish(TENANT, draft.id(), APPROVER, null, "t");
        var actor = new com.feige.v2.contracts.tenant.ActiveTenant(AUTHOR, TENANT, TENANT,
                com.feige.v2.contracts.tenant.ActorRole.STUDENT, 1L, null);
        service.setActionDecisions(request -> {
            assertThat(request.actor()).isEqualTo(actor);
            assertThat(request.action()).isEqualTo(com.feige.v2.contracts.access.BusinessAction.ERRAND_QUOTE);
            return new com.feige.v2.contracts.access.ActionDecision(request.action().key,
                    com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED, request.action().unverified, 1);
        });
        assertThatThrownBy(() -> service.quote(actor, 1000)).isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
    }


    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-09-29T08:00:00Z");
    private static final com.feige.v2.kernel.id.PublicId AUTHOR =
            com.feige.v2.kernel.id.PublicId.parse("018f0000-0000-7000-8000-000000000001");
    private static final com.feige.v2.kernel.id.PublicId APPROVER =
            com.feige.v2.kernel.id.PublicId.parse("018f0000-0000-7000-8000-000000000002");

    private static ConfigPayload validPayload() {
        return new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3, 30, 48, 5, 180, 7, false, 200, 10_000_000L, 300, 100, 30);
    }

    private final Map<String, ConfigRow> store = new LinkedHashMap<>();

    private final ErrandFulfillmentConfigRepository configs = new ErrandFulfillmentConfigRepository() {
        @Override
        public boolean insert(ConfigRow row) {
            // (tenant, version) 唯一裁决在 fake 里同样生效：DRAFT 行 version=0 不参与
            if (row.version() > 0 && store.values().stream().anyMatch(existing ->
                    existing.tenantId() == row.tenantId() && existing.version() == row.version())) {
                return false;
            }
            store.put(row.id().value(), row);
            return true;
        }

        @Override
        public boolean compareAndSet(ConfigRow next, long expectRowVersion) {
            ConfigRow current = store.get(next.id().value());
            if (current == null || current.rowVersion() != expectRowVersion) {
                return false;
            }
            store.put(next.id().value(), next);
            return true;
        }

        @Override
        public Optional<ConfigRow> find(long tenantId, com.feige.v2.kernel.id.PublicId id) {
            return Optional.ofNullable(store.get(id.value())).filter(row -> row.tenantId() == tenantId);
        }

        @Override
        public Optional<ConfigRow> findPublished(long tenantId) {
            return store.values().stream().filter(row -> row.tenantId() == tenantId
                    && row.status() == ConfigStatus.PUBLISHED).findFirst();
        }

        @Override
        public List<ConfigRow> findByStatus(long tenantId, ConfigStatus status) {
            return store.values().stream().filter(row -> row.tenantId() == tenantId && row.status() == status)
                    .toList();
        }

        @Override
        public List<ConfigRow> findDueScheduled(Instant now) {
            return store.values().stream()
                    .filter(row -> row.status() == ConfigStatus.SCHEDULED)
                    .filter(row -> row.effectiveAt() != null && !row.effectiveAt().isAfter(now))
                    .sorted(Comparator.comparing(ConfigRow::effectiveAt))
                    .toList();
        }

        @Override
        public List<ConfigRow> history(long tenantId, int limit) {
            List<ConfigRow> rows = new ArrayList<>(store.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.status() != ConfigStatus.DRAFT).toList());
            rows.sort(Comparator.comparingInt(ConfigRow::version).reversed());
            return rows.stream().limit(limit).toList();
        }

        @Override
        public int maxPublishedVersion(long tenantId) {
            return store.values().stream().filter(row -> row.tenantId() == tenantId
                    && row.status() != ConfigStatus.DRAFT).mapToInt(ConfigRow::version).max().orElse(0);
        }
    };

    private final ErrandFulfillmentConfigService service =
            new ErrandFulfillmentConfigService(configs, TimeProvider.mutable(T0), UnitOfWork.passthrough());

    /** V147 运营参数：每一格都偏离上线缺省，往返时任何一格被吞或串位都会被断言抓到。 */
    private static final ErrandOperationSettings TUNED = new ErrandOperationSettings(
            90, 45, 180, 500, 200, false, 8, 3000, 15, 60, 5, 300, 3, 200_000L);

    private static ConfigPayload tunedPayload() {
        return new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3, 30, 48, 5, 180, 7, false, 200, 10_000_000L,
                300, 100, 30, TUNED);
    }

    @Test
    @DisplayName("V147 运营参数十四格：草稿 → 发布后原样读回；下单冻结的五格进快照，关闭违约扣款时快照比例记 0")
    void operationsRoundTripThroughPublishAndFreezeIntoSnapshot() {
        ConfigView draft = service.draft(TENANT, tunedPayload(), "调运营参数", AUTHOR, "t");
        assertThat(draft.payload().operations()).isEqualTo(TUNED);
        service.publish(TENANT, draft.id(), APPROVER, null, "t");

        assertThat(service.operationsOf(TENANT)).isEqualTo(TUNED);
        ErrandFulfillmentPolicy snapshot = service.publishedPolicy(TENANT).orElseThrow();
        assertThat(snapshot.acceptWindowMinutes()).isEqualTo(90);
        assertThat(snapshot.pickupWindowMinutes()).isEqualTo(45);
        assertThat(snapshot.deliveryWindowMinutes()).isEqualTo(180);
        assertThat(snapshot.platformCommissionBps()).isEqualTo(500);
        assertThat(snapshot.riderDefaultBps()).as("关闭违约扣款：比例 200 不进快照").isZero();
        assertThat(service.quote(TENANT, 1_000).orElseThrow().itemValueCeilingMinor()).isEqualTo(200_000L);
    }

    @Test
    @DisplayName("V147 未发布配置的校区：动作时闸门回落上线缺省（不额外拒绝），与改造前行为一致")
    void operationsFallBackToDefaultsWithoutPublishedConfig() {
        assertThat(service.operationsOf(TENANT)).isEqualTo(ErrandOperationSettings.DEFAULTS);
    }

    @Test
    @DisplayName("V147 只改运营参数也会换 checksum：对账能看出两版配置不同")
    void checksumCoversOperations() {
        ConfigView base = service.draft(TENANT, validPayload(), "缺省口径", AUTHOR, "t");
        ConfigView tuned = service.draft(TENANT, tunedPayload(), "调运营参数", AUTHOR, "t");
        assertThat(tuned.checksum()).isNotEqualTo(base.checksum());
    }

    @Test
    void draftRejectsIllegalPayloadsAndReasons() {
        // DISABLED + minCount>0：ErrandEvidencePolicy 构造拒绝
        assertThatThrownBy(() -> service.draft(TENANT, new ConfigPayload("DISABLED", 1, 3, "REQUIRED", 1, 3,
                30, 48, 5, 180, 7, false, 200, 10_000_000L, 300, 100, 30), "收紧策略", AUTHOR, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ERRAND_EVIDENCE_POLICY_VIOLATED"));
        // autoCompleteHours 越界（>720）
        assertThatThrownBy(() -> service.draft(TENANT, new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3,
                30, 721, 5, 180, 7, false, 200, 10_000_000L, 300, 100, 30), "时长越界", AUTHOR, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ERRAND_EVIDENCE_POLICY_VIOLATED"));
        // receiptCodeMaxAttempts 越界（2 < 3）
        assertThatThrownBy(() -> service.draft(TENANT, new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3,
                30, 48, 2, 180, 7, false, 200, 10_000_000L, 300, 100, 30), "次数越界", AUTHOR, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ERRAND_EVIDENCE_POLICY_VIOLATED"));
        // 证据保留短于售后窗口
        assertThatThrownBy(() -> service.draft(TENANT, new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3,
                30, 48, 5, 3, 7, false, 200, 10_000_000L, 300, 100, 30), "保留不足", AUTHOR, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ERRAND_EVIDENCE_POLICY_VIOLATED"));
        // 理由过短
        assertThatThrownBy(() -> service.draft(TENANT, validPayload(), "x", AUTHOR, "t"))
                .isInstanceOf(V2Exception.class);
        assertThat(store).isEmpty();
    }

    @Test
    void draftRejectsIllegalFeeBounds() {
        // 起送价 > 上限
        assertThatThrownBy(() -> service.draft(TENANT, new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3,
                30, 48, 5, 180, 7, false, 500, 300, 300, 100, 30), "费用区间倒挂", AUTHOR, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ERRAND_FEE_POLICY_VIOLATED"));
        // 起送价 < 1
        assertThatThrownBy(() -> service.draft(TENANT, new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3,
                30, 48, 5, 180, 7, false, 0, 10_000_000L, 300, 100, 30), "起送价为零", AUTHOR, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ERRAND_FEE_POLICY_VIOLATED"));
        // 上限越过平台口径（契约 feeAmountMinor.maximum）
        assertThatThrownBy(() -> service.draft(TENANT, new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3,
                30, 48, 5, 180, 7, false, 200, 10_000_001L, 300, 100, 30), "上限越平台口径", AUTHOR, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ERRAND_FEE_POLICY_VIOLATED"));
        assertThat(store).isEmpty();
    }

    @Test
    void draftDoesNotConsumePublishedVersion() {
        ConfigView draft = service.draft(TENANT, validPayload(), "初版草稿", AUTHOR, "t");
        assertThat(draft.version()).isZero();
        assertThat(draft.status()).isEqualTo(ConfigStatus.DRAFT);
        assertThat(service.drafts(TENANT)).hasSize(1);
        // 草稿之后没有发布行：published empty
        assertThat(service.published(TENANT)).isEmpty();
    }

    @Test
    void publishAssignsIncrementingVersionAndSupersedesOldRow() {
        ConfigView draft1 = service.draft(TENANT, validPayload(), "v1 草稿", AUTHOR, "t");
        ConfigView published1 = service.publish(TENANT, draft1.id(), APPROVER, null, "t");
        assertThat(published1.version()).isEqualTo(1);
        assertThat(published1.status()).isEqualTo(ConfigStatus.PUBLISHED);
        assertThat(published1.approvedBy()).isEqualTo(APPROVER);
        assertThat(published1.effectiveAt()).isNull();

        ConfigView draft2 = service.draft(TENANT,
                new ConfigPayload("REQUIRED", 2, 3, "REQUIRED", 1, 3, 30, 24, 5, 180, 7, false, 200, 10_000_000L, 300, 100, 30),
                "缩短自动完结", AUTHOR, "t");
        ConfigView published2 = service.publish(TENANT, draft2.id(), APPROVER, null, "t");
        assertThat(published2.version()).isEqualTo(2);

        // 旧行退位但不改 payload/version
        ConfigRow oldRow = store.get(draft1.id().value());
        assertThat(oldRow.status()).isEqualTo(ConfigStatus.SUPERSEDED);
        assertThat(oldRow.version()).isEqualTo(1);
        // 当前发布 = v2
        assertThat(service.published(TENANT)).map(ConfigView::version).contains(2);
        // 历史两条且降序
        assertThat(service.history(TENANT)).extracting(ConfigView::version).containsExactly(2, 1);
        // 重复发布同一草稿 → CONFLICT（状态已是 PUBLISHED）
        assertThatThrownBy(() -> service.publish(TENANT, draft1.id(), APPROVER, null, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
    }

    @Test
    void publishedFeeBoundsTrackPublishedRow() {
        assertThat(service.publishedFeeBounds(TENANT)).isEmpty();
        ConfigView draft = service.draft(TENANT, validPayload(), "费用区间来源", AUTHOR, "t");
        service.publish(TENANT, draft.id(), APPROVER, null, "t");
        assertThat(service.publishedFeeBounds(TENANT))
                .contains(new ErrandFulfillmentConfigService.FeeBounds(200, 10_000_000L));
    }

    @Test
    void quoteFollowsStaticFormulaAndClampsToBounds() {
        // 无发布行：empty（调用方 503 fail-closed）
        assertThat(service.quote(TENANT, 800)).isEmpty();

        // validPayload: base=300 分（含首公里），perKm=100 分；区间 [200, 10_000_000]
        ConfigView draft = service.draft(TENANT, validPayload(), "报价来源", AUTHOR, "t");
        service.publish(TENANT, draft.id(), APPROVER, null, "t");

        // 800m → 计费 1km → 起步价 300
        assertThat(service.quote(TENANT, 800)).map(q -> {
            assertThat(q.suggestedFeeMinor()).isEqualTo(300);
            assertThat(q.distanceKmBilled()).isEqualTo(1);
            assertThat(q.formulaVersion()).isEqualTo("V1");
            return q;
        }).isPresent();
        // 3600m → 计费 4km → 300 + 3*100 = 600
        assertThat(service.quote(TENANT, 3600)).map(q -> {
            assertThat(q.suggestedFeeMinor()).isEqualTo(600);
            assertThat(q.distanceKmBilled()).isEqualTo(4);
            return q;
        }).isPresent();
        // 超长距离：结果夹在费用区间上限（300 + 1,999,999*100 = 2 亿分 > 1000 万分上限）
        assertThat(service.quote(TENANT, 2_000_000_000)).map(q -> {
            assertThat(q.suggestedFeeMinor()).isEqualTo(10_000_000L);
            return q;
        }).isPresent();
    }

    @Test
    void quoteClampsToCustomLowerBound() {
        ConfigView draft = service.draft(TENANT, new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3,
                30, 48, 5, 180, 7, false, 500, 10_000_000L, 300, 100, 30), "起送价 5 元", AUTHOR, "t");
        service.publish(TENANT, draft.id(), APPROVER, null, "t");
        // 500m 建议价 300 < 起送价 500 → 夹到 500
        assertThat(service.quote(TENANT, 500)).map(q -> q.suggestedFeeMinor()).contains(500L);
    }

    @Test
    void scheduledPublishKeepsCurrentPublishedUntilDue() {
        ConfigView draft1 = service.draft(TENANT, validPayload(), "v1 立即", AUTHOR, "t");
        service.publish(TENANT, draft1.id(), APPROVER, null, "t");

        // 定时发布：未来时刻 → SCHEDULED，当前 PUBLISHED 不受影响
        Instant due = T0.plus(java.time.Duration.ofHours(2));
        ConfigView draft2 = service.draft(TENANT,
                new ConfigPayload("REQUIRED", 2, 3, "REQUIRED", 1, 3, 30, 24, 5, 180, 7, false, 300, 10_000_000L, 300, 100, 30),
                "v2 定时收紧", AUTHOR, "t");
        ConfigView scheduled = service.publish(TENANT, draft2.id(), APPROVER, due, "t");
        assertThat(scheduled.status()).isEqualTo(ConfigStatus.SCHEDULED);
        assertThat(scheduled.effectiveAt()).isEqualTo(due);
        assertThat(scheduled.version()).isEqualTo(2);
        assertThat(service.published(TENANT)).map(ConfigView::version).contains(1);
        assertThat(service.scheduled(TENANT)).extracting(ConfigView::version).containsExactly(2);

        // 未到点：切换不动它
        assertThat(service.activateDueConfigs(due.minusSeconds(1))).isZero();
        assertThat(service.published(TENANT)).map(ConfigView::version).contains(1);

        // 到点：SCHEDULED → PUBLISHED，旧 PUBLISHED 同步退位
        assertThat(service.activateDueConfigs(due)).isEqualTo(1);
        assertThat(service.published(TENANT)).map(ConfigView::version).contains(2);
        assertThat(store.get(draft1.id().value()).status()).isEqualTo(ConfigStatus.SUPERSEDED);
        assertThat(service.scheduled(TENANT)).isEmpty();
    }

    @Test
    void immediatePublishCancelsPendingScheduledRow() {
        ConfigView draft1 = service.draft(TENANT, validPayload(), "v1", AUTHOR, "t");
        service.publish(TENANT, draft1.id(), APPROVER, null, "t");
        Instant due = T0.plus(java.time.Duration.ofHours(2));
        ConfigView draft2 = service.draft(TENANT,
                new ConfigPayload("REQUIRED", 2, 3, "REQUIRED", 1, 3, 30, 24, 5, 180, 7, false, 300, 10_000_000L, 300, 100, 30),
                "v2 定时（将被立即发布覆盖）", AUTHOR, "t");
        service.publish(TENANT, draft2.id(), APPROVER, due, "t");

        // 立即发布 v3：把 PUBLISHED 与 SCHEDULED 一起退位——新发布覆盖待生效
        ConfigView draft3 = service.draft(TENANT,
                new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3, 60, 24, 5, 180, 7, false, 200, 10_000_000L, 300, 100, 30),
                "v3 立即覆盖", AUTHOR, "t");
        ConfigView published3 = service.publish(TENANT, draft3.id(), APPROVER, null, "t");
        assertThat(published3.version()).isEqualTo(3);
        assertThat(service.published(TENANT)).map(ConfigView::version).contains(3);
        assertThat(service.scheduled(TENANT)).isEmpty();
        assertThat(store.get(draft2.id().value()).status()).isEqualTo(ConfigStatus.SUPERSEDED);
        // 到点扫描不再有可切换行
        assertThat(service.activateDueConfigs(due)).isZero();
    }

    @Test
    void scheduledPublishRejectsPastMomentAndCancelWorks() {
        ConfigView draft = service.draft(TENANT, validPayload(), "待定时草稿", AUTHOR, "t");
        // 过去时刻 → 422
        assertThatThrownBy(() -> service.publish(TENANT, draft.id(), APPROVER, T0.minusSeconds(1), "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));

        Instant due = T0.plus(java.time.Duration.ofHours(2));
        ConfigView scheduled = service.publish(TENANT, draft.id(), APPROVER, due, "t");
        assertThat(service.published(TENANT)).isEmpty();

        // 撤销：SCHEDULED → SUPERSEDED；重复撤销与撤销他租/不存在行 → false
        assertThat(service.cancelScheduled(TENANT, scheduled.id(), APPROVER)).isTrue();
        assertThat(service.scheduled(TENANT)).isEmpty();
        assertThat(store.get(scheduled.id().value()).status()).isEqualTo(ConfigStatus.SUPERSEDED);
        assertThat(service.cancelScheduled(TENANT, scheduled.id(), APPROVER)).isFalse();
    }

    @Test
    void rollbackPublishesNewVersionFromHistoricalPayload() {
        ConfigView draft1 = service.draft(TENANT, validPayload(), "v1", AUTHOR, "t");
        service.publish(TENANT, draft1.id(), APPROVER, null, "t");
        ConfigView draft2 = service.draft(TENANT,
                new ConfigPayload("REQUIRED", 2, 3, "REQUIRED", 1, 3, 60, 24, 3, 180, 7, false, 200, 10_000_000L, 300, 100, 30),
                "v2 更严", AUTHOR, "t");
        service.publish(TENANT, draft2.id(), APPROVER, null, "t");

        ConfigView rolled = service.rollback(TENANT, 1, "回滚到 v1 口径", APPROVER, "t");
        assertThat(rolled.version()).isEqualTo(3);
        assertThat(rolled.status()).isEqualTo(ConfigStatus.PUBLISHED);
        // payload 与 v1 一致
        assertThat(rolled.payload().phoneVisibleMinutes()).isEqualTo(30);
        assertThat(rolled.payload().autoCompleteHours()).isEqualTo(48);
        // v1/v2 原行未被改写为 PUBLISHED 之外的状态外任何变化
        assertThat(store.get(draft1.id().value()).status()).isEqualTo(ConfigStatus.SUPERSEDED);
        assertThat(store.get(draft1.id().value()).version()).isEqualTo(1);
        assertThat(store.get(draft2.id().value()).status()).isEqualTo(ConfigStatus.SUPERSEDED);
        // 当前发布 = v3（v1 的 payload）
        assertThat(service.published(TENANT)).map(ConfigView::version).contains(3);
        // 回滚到不存在的版本 → 404
        assertThatThrownBy(() -> service.rollback(TENANT, 9, "回滚空版本", APPROVER, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("RESOURCE_NOT_FOUND"));
    }

    @Test
    void publishedPolicyCarriesRowVersionAsPolicyVersion() {
        assertThat(service.publishedPolicy(TENANT)).isEmpty();
        ConfigView draft = service.draft(TENANT, validPayload(), "快照来源", AUTHOR, "t");
        service.publish(TENANT, draft.id(), APPROVER, null, "t");
        assertThat(service.publishedPolicy(TENANT)).map(policy -> {
            assertThat(policy.policyVersion()).isEqualTo(1);
            assertThat(policy.evidenceFor(com.feige.v2.commerce.domain.errand.ErrandEvidenceStage.PICKUP)
                    .requirement()).isEqualTo(ErrandEvidenceRequirement.REQUIRED);
            assertThat(policy.autoCompleteHours()).isEqualTo(48);
            return policy;
        }).isPresent();
    }
}
