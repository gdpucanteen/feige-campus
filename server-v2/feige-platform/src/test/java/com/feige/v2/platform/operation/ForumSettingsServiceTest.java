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
    @DisplayName("历史行里残留已下线的键：读时忽略并回落默认，不让一次删键把整张设置表读挂")
    void staleRemovedKeyInStoredRowIsIgnored() {
        var resolved = service(new FakeStore(Map.of(
                "money.payoutCycleDays", 7,
                "commerce.trade.sellerAutoConfirmHours", 999,
                ForumSettingRegistry.CONTENT_CACHE_TTL_MINUTES, 15), 9)).current();
        assertThat(resolved.version()).as("版本号照旧来自存储行").isEqualTo(9);
        assertThat(resolved.values())
                .as("已下线键不进生效值")
                .doesNotContainKeys("money.payoutCycleDays", "commerce.trade.sellerAutoConfirmHours")
                .as("同时在行里的活键仍按存储值生效")
                .containsEntry(ForumSettingRegistry.CONTENT_CACHE_TTL_MINUTES, 15);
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
        // P1-10 merge：update 以当前生效值为底（缓存未命中打库一次）；保存后 current() 仍由新鲜缓存应答
        assertThat(store.loadCalls).as("update 需一次当前值读取；保存后本实例用新鲜缓存应答").isEqualTo(1);
    }

    @Test
    @DisplayName("P1-10 回归：补丁保存不得重置未提交键——改 feed.recommendMode 不得丢 money.withdrawalEnabled=0")
    void updateKeepsUncommittedKeysInsteadOfResettingToDefaults() {
        ForumSettingsService service = service(new FakeStore());

        // 第一次保存（另一页/前一天）：关闭提现风控闸
        service.update(Map.of(ForumSettingRegistry.MONEY_WITHDRAWAL_ENABLED, 0), 0, "风控关闸", "admin");
        // 第二次保存（本页）：只提交 feed.recommendMode 一个键
        service.update(Map.of(ForumSettingRegistry.FEED_RECOMMEND_MODE,
                ForumSettingRegistry.FEED_RECOMMEND_MODE_COLD_START), 1, "冷启动切换", "admin");

        // 旧行为（全量替换语义）：第二次保存以 DEFAULTS+{feed.recommendMode} 落库，
        // money.withdrawalEnabled=0 被静默重置回默认 1——风控开关被无意重开。
        assertThat(service.current().values())
                .containsEntry(ForumSettingRegistry.MONEY_WITHDRAWAL_ENABLED, 0)
                .containsEntry(ForumSettingRegistry.FEED_RECOMMEND_MODE,
                        ForumSettingRegistry.FEED_RECOMMEND_MODE_COLD_START);

        // 同页先后两次改不同键也不丢前一次
        service.update(Map.of(ForumSettingRegistry.SOCIAL_REPORT_FOLD_THRESHOLD, 10), 2, "提高阈值", "admin");
        assertThat(service.current().values())
                .containsEntry(ForumSettingRegistry.MONEY_WITHDRAWAL_ENABLED, 0)
                .containsEntry(ForumSettingRegistry.SOCIAL_REPORT_FOLD_THRESHOLD, 10);
    }

    @Test
    @DisplayName("整数键拒绝小数、溢出与布尔：不得 intValue 静默截断")
    void integerSettingsRejectNonIntegralNumbers() {
        String key = ForumSettingRegistry.SOCIAL_COMMENT_PAGE_SIZE;
        for (Object bad : java.util.List.of(20.5, 1e20, true, java.math.BigDecimal.valueOf(20.1))) {
            assertThatThrownBy(() -> ForumSettingRegistry.validated(Map.of(key, bad)))
                    .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                    .extracting(ex -> ((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                    .isEqualTo(com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED);
        }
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
    @DisplayName("整数键类型闸门：数字字符串按整数收下并归一成 Integer；非数字字符串响亮 400 而不是 500")
    void integerKeysRejectNonNumericStrings() {
        ForumSettingsService service = service(new FakeStore());

        // 数字字符串（JSON 线格式里常见）：解析后落库仍是 Integer，客户端读数口径不变
        service.update(Map.of(ForumSettingRegistry.SOCIAL_COMMENT_PAGE_SIZE, "30"), 0, "调整页大小", "admin");
        assertThat(service.current().values())
                .containsEntry(ForumSettingRegistry.SOCIAL_COMMENT_PAGE_SIZE, 30);

        // 非数字：以前 ((Number) value) 强转会抛 ClassCastException → 500；现在必须是 400
        assertThatThrownBy(() -> service.update(
                Map.of(ForumSettingRegistry.SOCIAL_COMMENT_PAGE_SIZE, "abc"), 0, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .extracting(ex -> ((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED);

        // 越界仍是 400（与类型闸门分开判定）
        assertThatThrownBy(() -> service.update(
                Map.of(ForumSettingRegistry.SOCIAL_COMMENT_PAGE_SIZE, 101), 0, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .extracting(ex -> ((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED);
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

    @Test
    @DisplayName("退款自动审核窗口（V187）必须在注册表里：登记进 ENTRIES 才能保存，0/2880 合法、-1/2881 越界 400")
    void refundApproveWindowIsRegisteredAndSaveable() {
        ForumSettingsService service = service(new FakeStore());

        // 关键回归：只加常量 + 策略方法、忘了登记 ENTRIES 时，admin 保存会以"未知设置键"400 拒绝——
        // 运营看到输入框却永远存不进去（V187 首版就是这个状态，本用例把它钉住）。
        ForumSettingRegistry.Entry meta = ForumSettingRegistry.ENTRIES.stream()
                .filter(entry -> entry.key().equals(ForumSettingRegistry.COMMERCE_TRADE_REFUND_APPROVE_WINDOW_MINUTES))
                .findFirst().orElseThrow();
        assertThat(meta.defaultValue()).isEqualTo(120);
        assertThat(meta.min().intValue()).as("0 = 不自动通过，必须允许").isEqualTo(0);
        assertThat(meta.max().intValue()).as("上限 48 小时").isEqualTo(2880);

        assertThat(service.current().values())
                .containsEntry(ForumSettingRegistry.COMMERCE_TRADE_REFUND_APPROVE_WINDOW_MINUTES, 120);

        service.update(Map.of(ForumSettingRegistry.COMMERCE_TRADE_REFUND_APPROVE_WINDOW_MINUTES, 0), 0,
                "先关掉自动通过，改人工逐单审", "admin");
        assertThat(service.current().values())
                .containsEntry(ForumSettingRegistry.COMMERCE_TRADE_REFUND_APPROVE_WINDOW_MINUTES, 0);

        service.update(Map.of(ForumSettingRegistry.COMMERCE_TRADE_REFUND_APPROVE_WINDOW_MINUTES, 2880), 1,
                "卖家反馈来不及处理，放宽到 48 小时", "admin");
        assertThat(service.current().values())
                .containsEntry(ForumSettingRegistry.COMMERCE_TRADE_REFUND_APPROVE_WINDOW_MINUTES, 2880);

        assertThatThrownBy(() -> service.update(
                Map.of(ForumSettingRegistry.COMMERCE_TRADE_REFUND_APPROVE_WINDOW_MINUTES, -1), 2, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThatThrownBy(() -> service.update(
                Map.of(ForumSettingRegistry.COMMERCE_TRADE_REFUND_APPROVE_WINDOW_MINUTES, 2881), 2, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
    }

    @Test
    @DisplayName("二手评价窗口必须登记进 ENTRIES 且可保存：15 天默认、0（不设限）与 90 天都能存，-1/91 报错")
    void ratingWindowIsRegisteredAndSaveable() {
        ForumSettingsService service = service(new FakeStore());

        ForumSettingRegistry.Entry meta = ForumSettingRegistry.ENTRIES.stream()
                .filter(entry -> entry.key().equals(ForumSettingRegistry.COMMERCE_TRADE_RATING_WINDOW_DAYS))
                .findFirst().orElseThrow(() -> new AssertionError("评价窗口键未登记进 ENTRIES，admin 保存会 400"));
        assertThat(meta.defaultValue()).isEqualTo(15);
        assertThat(meta.min().intValue()).as("0 = 不设限，必须允许").isEqualTo(0);
        assertThat(meta.max().intValue()).as("上限 90 天").isEqualTo(90);
        assertThat(service.current().values())
                .containsEntry(ForumSettingRegistry.COMMERCE_TRADE_RATING_WINDOW_DAYS, 15);

        service.update(Map.of(ForumSettingRegistry.COMMERCE_TRADE_RATING_WINDOW_DAYS, 0), 0,
                "评价不再设截止", "admin");
        assertThat(service.current().values())
                .containsEntry(ForumSettingRegistry.COMMERCE_TRADE_RATING_WINDOW_DAYS, 0);

        service.update(Map.of(ForumSettingRegistry.COMMERCE_TRADE_RATING_WINDOW_DAYS, 90), 1,
                "学期末放宽到 90 天", "admin");
        assertThat(service.current().values())
                .containsEntry(ForumSettingRegistry.COMMERCE_TRADE_RATING_WINDOW_DAYS, 90);

        assertThatThrownBy(() -> service.update(
                Map.of(ForumSettingRegistry.COMMERCE_TRADE_RATING_WINDOW_DAYS, -1), 2, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThatThrownBy(() -> service.update(
                Map.of(ForumSettingRegistry.COMMERCE_TRADE_RATING_WINDOW_DAYS, 91), 2, "理由", "admin"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
    }

    @Test
    @DisplayName("profile.menuItems：登记进 ENTRIES 且下发客户端；空串/合法 JSON 可存，坏结构一律 400")
    void profileMenuItemsIsRegisteredAndValidated() {
        ForumSettingsService service = service(new FakeStore());

        ForumSettingRegistry.Entry meta = ForumSettingRegistry.ENTRIES.stream()
                .filter(entry -> entry.key().equals(ForumSettingRegistry.PROFILE_MENU_ITEMS))
                .findFirst().orElseThrow(() -> new AssertionError("我的页入口编排键未登记，admin 保存会 400"));
        assertThat(meta.defaultValue()).isEqualTo("");
        assertThat(meta.client()).as("小程序需要读取入口编排").isTrue();
        assertThat(ForumSettingRegistry.clientView(ForumSettingRegistry.DEFAULTS))
                .containsEntry(ForumSettingRegistry.PROFILE_MENU_ITEMS, "");

        // 空串 = 回落内置默认菜单，必须允许运营一键清空编排
        service.update(Map.of(ForumSettingRegistry.PROFILE_MENU_ITEMS, ""), 0, "恢复默认菜单", "admin");
        assertThat(service.current().values()).containsEntry(ForumSettingRegistry.PROFILE_MENU_ITEMS, "");

        String valid = """
                [{"key":"settings","group":"account","label":"账号设置","path":"/v2/pages/help/index"},
                 {"key":"notifications","group":"content","label":"","path":"/v2/pages-trade/notifications/index"}]
                """;
        service.update(Map.of(ForumSettingRegistry.PROFILE_MENU_ITEMS, valid), 1, "按运营要求调整", "admin");
        String saved = ForumSettingRegistry.stringValue(service.current().values(),
                ForumSettingRegistry.PROFILE_MENU_ITEMS);
        assertThat(saved).contains("\"key\":\"settings\"").contains("\"label\":\"账号设置\"")
                .doesNotContain("\n");
        assertThat(service.current().version()).isEqualTo(2);

        // 坏 JSON / 空数组 / 重复 key / 非法分组 / 非站内目标 / 超长文案 / 超量条目
        assertThatThrownBy(() -> service.update(Map.of(ForumSettingRegistry.PROFILE_MENU_ITEMS, "{oops"),
                2, "坏 JSON", "admin")).isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThatThrownBy(() -> service.update(Map.of(ForumSettingRegistry.PROFILE_MENU_ITEMS, "[]"),
                2, "空数组", "admin")).isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThatThrownBy(() -> service.update(Map.of(ForumSettingRegistry.PROFILE_MENU_ITEMS,
                "[{\"key\":\"settings\",\"group\":\"account\",\"path\":\"/v2/a\"},"
                        + "{\"key\":\"settings\",\"group\":\"account\",\"path\":\"/v2/b\"}]"),
                2, "重复 key", "admin")).isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThatThrownBy(() -> service.update(Map.of(ForumSettingRegistry.PROFILE_MENU_ITEMS,
                "[{\"key\":\"settings\",\"group\":\"ads\",\"path\":\"/v2/a\"}]"),
                2, "非法分组", "admin")).isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThatThrownBy(() -> service.update(Map.of(ForumSettingRegistry.PROFILE_MENU_ITEMS,
                "[{\"key\":\"settings\",\"group\":\"account\",\"path\":\"https://evil.example/x\"}]"),
                2, "外链目标", "admin")).isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThatThrownBy(() -> service.update(Map.of(ForumSettingRegistry.PROFILE_MENU_ITEMS,
                "[{\"key\":\"settings\",\"group\":\"account\",\"label\":\"" + "长".repeat(25)
                        + "\",\"path\":\"/v2/a\"}]"),
                2, "文案超长", "admin")).isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
    }

    @Test
    @DisplayName("P2 回归：存储故障时有旧缓存沿用旧值（关掉的风控开关不被'全默认'无声重开）")
    void storageFailureKeepsStaleCache() {
        class BreakableStore implements ForumSettingStore {
            boolean broken = false;
            Map<String, Object> row = null;
            long version = 0;

            @Override
            public Optional<StoredSettings> load() {
                if (broken) {
                    throw new IllegalStateException("db down");
                }
                return row == null ? Optional.empty() : Optional.of(new StoredSettings(Map.copyOf(row), version, NOW));
            }

            @Override
            public long casUpdate(Map<String, Object> values, long expectedVersion, String reason, String updatedBy,
                                  Instant at) {
                if (broken) {
                    throw new IllegalStateException("db down");
                }
                row = Map.copyOf(values);
                version = expectedVersion + 1;
                return version;
            }
        }
        BreakableStore store = new BreakableStore();
        // 可变时钟：current() 的 TTL 判定需要时间前进才能走到"缓存过期→打库"路径
        java.util.concurrent.atomic.AtomicReference<Instant> clock =
                new java.util.concurrent.atomic.AtomicReference<>(NOW);
        ForumSettingsService service = new ForumSettingsService(store, clock::get);

        // 常态：关掉提现风控并让缓存新鲜度过去（TTL 60s），下次读会打库
        service.update(Map.of(ForumSettingRegistry.MONEY_WITHDRAWAL_ENABLED, 0), 0, "风控关闸", "admin");
        clock.set(NOW.plusSeconds(61)); // 缓存过期
        store.broken = true;

        // TTL 外 + 存储故障：沿用旧缓存（withdrawal=0），而不是回落全默认（=1）
        assertThat(service.current().values())
                .as("降级守旧值：fail-open 只允许发生在没有任何旧值可守的时候")
                .containsEntry(ForumSettingRegistry.MONEY_WITHDRAWAL_ENABLED, 0);

        // 无缓存可守的场景：回落注册表默认（论坛不停摆），但不落缓存
        ForumSettingsService cold = service(new BreakableStore() {
            { broken = true; }
        });
        assertThat(cold.current().values()).isEqualTo(ForumSettingRegistry.DEFAULTS);
    }
}
