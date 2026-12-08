package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import com.feige.v2.commerce.application.SecondhandTradeTimingService;
import com.feige.v2.commerce.domain.policy.SecondhandTradeTiming;
import com.feige.v2.commerce.port.SecondhandTradeTimingRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 议价时限的租户配置：默认回落 / 保存校验 / 租户隔离 / 读失败 fail-closed。 */
class SecondhandTradeTimingServiceTest {

    private static final long TENANT = 7L;
    private static final long OTHER_TENANT = 8L;
    private static final Instant AT = Instant.parse("2026-11-12T03:00:00Z");

    /** 可控替身：能读到就返回，读不到返回空；置 failReads 时模拟库故障。 */
    private static final class Rows implements SecondhandTradeTimingRepository {
        private final Map<Long, SecondhandTradeTiming> rows = new HashMap<>();
        private boolean failReads;
        private int saves;

        @Override
        public Optional<SecondhandTradeTiming> find(long tenantId) {
            if (failReads) {
                throw new IllegalStateException("db down");
            }
            return Optional.ofNullable(rows.get(tenantId));
        }

        @Override
        public void save(long tenantId, SecondhandTradeTiming timing, PublicId updatedBy, Instant at) {
            rows.put(tenantId, timing);
            saves++;
        }
    }

    private Rows rows;
    private SecondhandTradeTimingService service;

    @BeforeEach
    void setUp() {
        rows = new Rows();
        service = new SecondhandTradeTimingService(rows);
    }

    @Test
    @DisplayName("没配过 = 默认 24/2，且 configured=false（后台要能区分系统默认与自己设的）")
    void defaultsWhenNeverConfigured() {
        assertThat(service.settings(TENANT)).isEqualTo(SecondhandTradeTiming.DEFAULTS);
        assertThat(service.configured(TENANT)).isFalse();
    }

    @Test
    @DisplayName("保存 48/6 立刻生效、configured=true，且只落在本租户")
    void savedValuesWinAndStayPerTenant() {
        service.saveSettings(TENANT, 48, 6, PublicId.random(), AT, 0L);

        assertThat(service.settings(TENANT).offerTtlHours()).isEqualTo(48);
        assertThat(service.settings(TENANT).acceptedTtlHours()).isEqualTo(6);
        assertThat(service.configured(TENANT)).isTrue();
        assertThat(rows.saves).isEqualTo(1);

        assertThat(service.settings(OTHER_TENANT)).as("别的租户不该被顺带改掉")
                .isEqualTo(SecondhandTradeTiming.DEFAULTS);
        assertThat(service.configured(OTHER_TENANT)).isFalse();
    }

    @Test
    @DisplayName("越界配置不落库：还价 0/73、接受后 0/25 都被拒，仍是默认")
    void rejectsOutOfRangeWithoutPersisting() {
        for (int[] pair : new int[][] {{0, 2}, {73, 2}, {24, 0}, {24, 25}}) {
            assertThatThrownBy(() -> service.saveSettings(TENANT, pair[0], pair[1], PublicId.random(), AT, 0L))
                    .as("offer=%d accepted=%d", pair[0], pair[1])
                    .isInstanceOf(V2Exception.class)
                    .extracting(ex -> ((V2Exception) ex).errorCode())
                    .isEqualTo(ErrorCode.VALIDATION_FAILED);
        }
        assertThat(rows.saves).as("被拒的配置不能落库").isZero();
        assertThat(service.settings(TENANT)).isEqualTo(SecondhandTradeTiming.DEFAULTS);
    }

    @Test
    @DisplayName("读失败必须抛（fail-closed）：不能把库故障悄悄回落成 24/2")
    void readFailurePropagates() {
        rows.failReads = true;

        assertThatThrownBy(() -> service.settings(TENANT))
                .as("reading settings must not swallow the failure")
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.configured(TENANT))
                .isInstanceOf(IllegalStateException.class);
    }
}
