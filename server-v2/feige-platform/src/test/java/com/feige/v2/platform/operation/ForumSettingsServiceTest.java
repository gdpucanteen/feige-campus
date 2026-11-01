package com.feige.v2.platform.operation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 论坛设置中心用例（B5）：默认回落、覆盖合并、CAS/理由校验、fail-closed。 */
class ForumSettingsServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-02T08:00:00Z");

    static final class FakeStore implements ForumSettingStore {
        Map<String, Object> row;
        long version = 0L;
        int loadCalls = 0;

        FakeStore() {
        }

        FakeStore(Map<String, Object> row, long version) {
            this.row = row;
            this.version = version;
        }

        @Override
        public Optional<StoredSettings> load() {
            loadCalls++;
            if (row == null) {
                return Optional.empty();
            }
            return Optional.of(new StoredSettings(Map.copyOf(row), version, NOW));
        }

        @Override
        public long casUpdate(Map<String, Object> values, long expectedVersion, String reason, String updatedBy,
                              Instant at) {
            if (row == null) {
                if (expectedVersion != 0L) {
                    throw com.feige.v2.kernel.error.ErrorCode.CONFLICT.of("尚未初始化");
                }
                row = Map.copyOf(values);
                version = 1L;
                return 1L;
            }
            if (version != expectedVersion) {
                throw com.feige.v2.kernel.error.ErrorCode.CONFLICT.of("并发保存冲突");
            }
            row = Map.copyOf(values);
            version = expectedVersion + 1;
            return version;
        }
    }

    private static ForumSettingsService service(ForumSettingStore store) {
        return new ForumSettingsService(store, () -> NOW);
    }

    @Test
    @DisplayName("无行：回落注册表全默认，version=0")
    void defaultsWhenNoRow() {
        var resolved = service(new FakeStore()).current();
        assertThat(resolved.version()).isZero();
        assertThat(resolved.values()).containsEntry(ForumSettingRegistry.SOCIAL_REPORT_FOLD_THRESHOLD, 5);
        assertThat(resolved.values()).hasSize(ForumSettingRegistry.ENTRIES.size());
    }

    @Test
    @DisplayName("覆盖合并：store 值盖默认，未覆盖键保持默认")
    void overridesMergeOntoDefaults() {
        var resolved = service(new FakeStore(Map.of(
                ForumSettingRegistry.SOCIAL_REPORT_FOLD_THRESHOLD, 8,
                ForumSettingRegistry.CONTENT_CACHE_TTL_MINUTES, 15), 3)).current();
        assertThat(resolved.version()).isEqualTo(3);
        assertThat(resolved.values()).containsEntry(ForumSettingRegistry.SOCIAL_REPORT_FOLD_THRESHOLD, 8)
                .containsEntry(ForumSettingRegistry.CONTENT_CACHE_TTL_MINUTES, 15)
                .containsEntry(ForumSettingRegistry.CONTENT_DEFAULT_PAGE_SIZE, 20);
    }

    @Test
    @DisplayName("update：理由缺失 400、未知键 400、越界 400；成功后缓存失效立即可见新值")
    void updateValidatesAndRefreshes() {
        FakeStore store = new FakeStore();
        ForumSettingsService service = service(store);

        assertThatThrownBy(() -> service.update(Map.of(), 0, "  ", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThatThrownBy(() -> service.update(Map.of("no.such.key", 1), 0, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThatThrownBy(() -> service.update(Map.of(ForumSettingRegistry.SOCIAL_REPORT_FOLD_THRESHOLD, 1),
                0, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);

        long version = service.update(Map.of(ForumSettingRegistry.SOCIAL_REPORT_FOLD_THRESHOLD, 6), 0,
                "开学季提高阈值", "admin");
        assertThat(version).isEqualTo(1);
        assertThat(service.current().values())
                .containsEntry(ForumSettingRegistry.SOCIAL_REPORT_FOLD_THRESHOLD, 6);
        assertThat(store.loadCalls).as("保存后本实例用新鲜缓存应答，不打库").isZero();
    }

    @Test
    @DisplayName("CAS 冲突透传：并发方先行保存时 409")
    void casConflictPropagates() {
        ForumSettingsService service = service(new FakeStore(
                Map.of(ForumSettingRegistry.SOCIAL_REPORT_FOLD_THRESHOLD, 5), 4));

        assertThatThrownBy(() -> service.update(Map.of(ForumSettingRegistry.SOCIAL_REPORT_FOLD_THRESHOLD, 6),
                2, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .extracting(ex -> ((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("表态档位值域（B7-2）：未知档/空集合/主档不在集合内一律 400；合法值归一化保存")
    void reactionKindDomainValidated() {
        ForumSettingsService service = service(new FakeStore());

        // 未知档位（两端值域分叉必须响亮失败，不做静默过滤）
        assertThatThrownBy(() -> service.update(
                Map.of(ForumSettingRegistry.REACTION_PUBLIC_KINDS, "LIKE,CLAP"), 0, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        // 空集合：面板至少保留一档
        assertThatThrownBy(() -> service.update(
                Map.of(ForumSettingRegistry.REACTION_PUBLIC_KINDS, " , "), 0, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        // 主档未知
        assertThatThrownBy(() -> service.update(
                Map.of(ForumSettingRegistry.REACTION_PRIMARY_KIND, "CLAP"), 0, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        // 跨键一致性：可见集合排除主档 → 保存被拒（否则 tap 主按钮点了没反应）
        assertThatThrownBy(() -> service.update(
                Map.of(ForumSettingRegistry.REACTION_PUBLIC_KINDS, "AGREE,INSIGHTFUL"), 0, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .hasMessageContaining("reaction.primaryKind");

        // 合法保存：CSV 去空白 + 去重保序归一化
        long version = service.update(
                Map.of(ForumSettingRegistry.REACTION_PUBLIC_KINDS, " AGREE , LIKE , AGREE ",
                        ForumSettingRegistry.REACTION_PRIMARY_KIND, "AGREE"), 0, "精简档位", "admin");
        assertThat(version).isEqualTo(1);
        assertThat(service.current().values())
                .containsEntry(ForumSettingRegistry.REACTION_PUBLIC_KINDS, "AGREE,LIKE")
                .containsEntry(ForumSettingRegistry.REACTION_PRIMARY_KIND, "AGREE");
    }

    @Test
    @DisplayName("feed.recommendMode：默认 ON(1)；0/1/2 合法，越界 400")
    void feedRecommendModeDomainValidated() {
        ForumSettingsService service = service(new FakeStore());
        assertThat(service.current().values())
                .containsEntry(ForumSettingRegistry.FEED_RECOMMEND_MODE,
                        ForumSettingRegistry.FEED_RECOMMEND_MODE_ON);

        // 越界 3 与 -1 一律 400（注册表 int min=0 max=2 自动约束）
        assertThatThrownBy(() -> service.update(
                Map.of(ForumSettingRegistry.FEED_RECOMMEND_MODE, 3), 0, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThatThrownBy(() -> service.update(
                Map.of(ForumSettingRegistry.FEED_RECOMMEND_MODE, -1), 0, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);

        // 三档合法保存
        long v = service.update(Map.of(ForumSettingRegistry.FEED_RECOMMEND_MODE,
                ForumSettingRegistry.FEED_RECOMMEND_MODE_COLD_START), 0, "新校冷启动", "admin");
        assertThat(v).isEqualTo(1);
        assertThat(service.current().values())
                .containsEntry(ForumSettingRegistry.FEED_RECOMMEND_MODE,
                        ForumSettingRegistry.FEED_RECOMMEND_MODE_COLD_START);
    }

    @Test
    @DisplayName("fail-closed：存储抛异常回落注册表默认，论坛不停摆")
    void storageFailureFallsBackToDefaults() {
        ForumSettingStore broken = new ForumSettingStore() {
            @Override
            public Optional<StoredSettings> load() {
                throw new IllegalStateException("db down");
            }

            @Override
            public long casUpdate(Map<String, Object> values, long expectedVersion, String reason, String updatedBy,
                                  Instant at) {
                throw new IllegalStateException("db down");
            }
        };
        var resolved = service(broken).current();
        assertThat(resolved.values()).isEqualTo(ForumSettingRegistry.DEFAULTS);
    }

    @Test
    @DisplayName("money.payoutReconcileTimeoutMinutes（LED-02）：默认 120；5/10080 合法，4/10081 越界 400")
    void moneyPayoutReconcileTimeoutDomainValidated() {
        ForumSettingsService service = service(new FakeStore());

        // 默认值进入注册表全量默认（出款对账通道缺省就有 120 分钟窗口）
        assertThat(service.current().values())
                .containsEntry(ForumSettingRegistry.MONEY_PAYOUT_RECONCILE_TIMEOUT_MINUTES, 120);
        // 不下发小程序（资金运维参数不是客户端展示项）
        assertThat(ForumSettingRegistry.ENTRIES.stream()
                .filter(entry -> entry.key().equals(ForumSettingRegistry.MONEY_PAYOUT_RECONCILE_TIMEOUT_MINUTES))
                .findFirst().orElseThrow().client()).isFalse();

        // 两个边界值合法
        service.update(Map.of(ForumSettingRegistry.MONEY_PAYOUT_RECONCILE_TIMEOUT_MINUTES, 5), 0,
                "渠道回调可靠性差，尽快转人工", "admin");
        assertThat(service.current().values())
                .containsEntry(ForumSettingRegistry.MONEY_PAYOUT_RECONCILE_TIMEOUT_MINUTES, 5);
        service.update(Map.of(ForumSettingRegistry.MONEY_PAYOUT_RECONCILE_TIMEOUT_MINUTES, 10080), 1,
                "回调通道修复前放宽到 7 天", "admin");
        assertThat(service.current().values())
                .containsEntry(ForumSettingRegistry.MONEY_PAYOUT_RECONCILE_TIMEOUT_MINUTES, 10080);

        // 越界 400：下限 5 防止把在途渠道打款提前判死，上限 10080 防冻结额无限悬置
        assertThatThrownBy(() -> service.update(
                Map.of(ForumSettingRegistry.MONEY_PAYOUT_RECONCILE_TIMEOUT_MINUTES, 4), 2, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThatThrownBy(() -> service.update(
                Map.of(ForumSettingRegistry.MONEY_PAYOUT_RECONCILE_TIMEOUT_MINUTES, 10081), 2, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
    }
}
