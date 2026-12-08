package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import com.feige.v2.commerce.application.SecondhandTradeNodeSettingsService;
import com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings;
import com.feige.v2.commerce.port.SecondhandTradeNodeSettingsRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 交易节点时限的租户配置（V183）：默认回落 / 保存校验 / 租户隔离 / 读失败 fail-closed。 */
class SecondhandTradeNodeSettingsServiceTest {

    private static final long TENANT = 7L;
    private static final long OTHER_TENANT = 8L;
    private static final Instant AT = Instant.parse("2026-11-12T03:00:00Z");

    /** 可控替身：能读到就返回，读不到返回空；置 failReads 时模拟库故障。 */
    private static final class Rows implements SecondhandTradeNodeSettingsRepository {
        private final Map<Long, SecondhandTradeNodeSettings> rows = new HashMap<>();
        private boolean failReads;
        private int saves;

        @Override
        public Optional<SecondhandTradeNodeSettings> find(long tenantId) {
            if (failReads) {
                throw new IllegalStateException("db down");
            }
            return Optional.ofNullable(rows.get(tenantId));
        }

        @Override
        public void save(long tenantId, SecondhandTradeNodeSettings settings, PublicId updatedBy, Instant at) {
            rows.put(tenantId, settings);
            saves++;
        }
    }

    private Rows rows;
    private SecondhandTradeNodeSettingsService service;

    @BeforeEach
    void setUp() {
        rows = new Rows();
        service = new SecondhandTradeNodeSettingsService(rows);
    }

    @Test
    @DisplayName("没配过 = 默认 7 天 / 48 小时，且 configured=false（后台要能区分系统默认与自己设的）")
    void defaultsWhenNeverConfigured() {
        assertThat(service.settings(TENANT)).isEqualTo(SecondhandTradeNodeSettings.DEFAULTS);
        assertThat(service.configured(TENANT)).isFalse();
    }

    @Test
    @DisplayName("保存 15 天 / 72 小时立刻生效、configured=true，且只落在本租户")
    void savedValuesWinAndStayPerTenant() {
        service.saveSettings(TENANT, 15, 72, PublicId.random(), AT, 0L);

        assertThat(service.settings(TENANT).autoReleaseGraceDays()).isEqualTo(15);
        assertThat(service.settings(TENANT).evidenceHours()).isEqualTo(72);
        assertThat(service.configured(TENANT)).isTrue();
        assertThat(rows.saves).isEqualTo(1);

        assertThat(service.settings(OTHER_TENANT)).as("别的租户不该被顺带改掉")
                .isEqualTo(SecondhandTradeNodeSettings.DEFAULTS);
        assertThat(service.configured(OTHER_TENANT)).isFalse();
    }

    @Test
    @DisplayName("越界配置不落库：兜底 0/31 天、举证 0/169 小时都被拒，仍是默认")
    void rejectsOutOfRangeWithoutPersisting() {
        for (int[] pair : new int[][] {{0, 48}, {31, 48}, {7, 0}, {7, 169}}) {
            assertThatThrownBy(() -> service.saveSettings(TENANT, pair[0], pair[1], PublicId.random(), AT, 0L))
                    .as("grace=%d evidence=%d", pair[0], pair[1])
                    .isInstanceOf(V2Exception.class)
                    .extracting(ex -> ((V2Exception) ex).errorCode())
                    .isEqualTo(ErrorCode.VALIDATION_FAILED);
        }
        assertThat(rows.saves).as("被拒的配置不能落库").isZero();
        assertThat(service.settings(TENANT)).isEqualTo(SecondhandTradeNodeSettings.DEFAULTS);
    }

    @Test
    @DisplayName("读失败必须抛（fail-closed）：不能把库故障悄悄回落成 7 天 / 48 小时")
    void readFailurePropagates() {
        rows.failReads = true;

        assertThatThrownBy(() -> service.settings(TENANT))
                .as("reading settings must not swallow the failure")
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.configured(TENANT))
                .isInstanceOf(IllegalStateException.class);
    }
}
