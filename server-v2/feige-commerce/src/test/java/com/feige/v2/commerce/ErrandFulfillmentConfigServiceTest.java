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
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository.ConfigRow;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository.ConfigStatus;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 配置中心版本链（E08）服务级测试：依赖校验、版本分配、SUPERSEDED 退位、回滚生成新版本。
 */
class ErrandFulfillmentConfigServiceTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-09-29T08:00:00Z");
    private static final com.feige.v2.kernel.id.PublicId AUTHOR =
            com.feige.v2.kernel.id.PublicId.parse("018f0000-0000-7000-8000-000000000001");
    private static final com.feige.v2.kernel.id.PublicId APPROVER =
            com.feige.v2.kernel.id.PublicId.parse("018f0000-0000-7000-8000-000000000002");

    private static ConfigPayload validPayload() {
        return new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3, 30, 48, 5, 180, 7, false);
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

    @Test
    void draftRejectsIllegalPayloadsAndReasons() {
        // DISABLED + minCount>0：ErrandEvidencePolicy 构造拒绝
        assertThatThrownBy(() -> service.draft(TENANT, new ConfigPayload("DISABLED", 1, 3, "REQUIRED", 1, 3,
                30, 48, 5, 180, 7, false), "收紧策略", AUTHOR, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ERRAND_EVIDENCE_POLICY_VIOLATED"));
        // autoCompleteHours 越界（>720）
        assertThatThrownBy(() -> service.draft(TENANT, new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3,
                30, 721, 5, 180, 7, false), "时长越界", AUTHOR, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ERRAND_EVIDENCE_POLICY_VIOLATED"));
        // receiptCodeMaxAttempts 越界（2 < 3）
        assertThatThrownBy(() -> service.draft(TENANT, new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3,
                30, 48, 2, 180, 7, false), "次数越界", AUTHOR, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ERRAND_EVIDENCE_POLICY_VIOLATED"));
        // 证据保留短于售后窗口
        assertThatThrownBy(() -> service.draft(TENANT, new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3,
                30, 48, 5, 3, 7, false), "保留不足", AUTHOR, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ERRAND_EVIDENCE_POLICY_VIOLATED"));
        // 理由过短
        assertThatThrownBy(() -> service.draft(TENANT, validPayload(), "x", AUTHOR, "t"))
                .isInstanceOf(V2Exception.class);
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
        ConfigView published1 = service.publish(TENANT, draft1.id(), APPROVER, "t");
        assertThat(published1.version()).isEqualTo(1);
        assertThat(published1.status()).isEqualTo(ConfigStatus.PUBLISHED);
        assertThat(published1.approvedBy()).isEqualTo(APPROVER);

        ConfigView draft2 = service.draft(TENANT,
                new ConfigPayload("REQUIRED", 2, 3, "REQUIRED", 1, 3, 30, 24, 5, 180, 7, false),
                "缩短自动完结", AUTHOR, "t");
        ConfigView published2 = service.publish(TENANT, draft2.id(), APPROVER, "t");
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
        assertThatThrownBy(() -> service.publish(TENANT, draft1.id(), APPROVER, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
    }

    @Test
    void rollbackPublishesNewVersionFromHistoricalPayload() {
        ConfigView draft1 = service.draft(TENANT, validPayload(), "v1", AUTHOR, "t");
        service.publish(TENANT, draft1.id(), APPROVER, "t");
        ConfigView draft2 = service.draft(TENANT,
                new ConfigPayload("REQUIRED", 2, 3, "REQUIRED", 1, 3, 60, 24, 3, 180, 7, false),
                "v2 更严", AUTHOR, "t");
        service.publish(TENANT, draft2.id(), APPROVER, "t");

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
        service.publish(TENANT, draft.id(), APPROVER, "t");
        assertThat(service.publishedPolicy(TENANT)).map(policy -> {
            assertThat(policy.policyVersion()).isEqualTo(1);
            assertThat(policy.evidenceFor(com.feige.v2.commerce.domain.errand.ErrandEvidenceStage.PICKUP)
                    .requirement()).isEqualTo(ErrandEvidenceRequirement.REQUIRED);
            assertThat(policy.autoCompleteHours()).isEqualTo(48);
            return policy;
        }).isPresent();
    }
}
