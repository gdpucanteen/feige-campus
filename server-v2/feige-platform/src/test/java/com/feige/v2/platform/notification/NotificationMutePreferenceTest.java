package com.feige.v2.platform.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.TestDoubles;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 退订偏好（论坛 B9）：值域判定、顺序投影、全量替换语义。
 * 关键红线：不可退订的类型（REPORT/DIRECT_MESSAGE/SYSTEM）必须响亮 400，
 * 不允许"过滤掉不认识的然后保存成功"——那是两端值域分叉后伪装成功的静默降级。
 */
@DisplayName("通知退订偏好")
class NotificationMutePreferenceTest {

    private V2PlatformTestFakes.FakePreferences preferences;
    private NotificationApplicationService service;
    private PublicId account;

    @BeforeEach
    void setUp() {
        preferences = new V2PlatformTestFakes.FakePreferences();
        service = new NotificationApplicationService(
                new V2PlatformTestFakes.FakeNotificationFacts(), preferences,
                new V2PlatformTestFakes.FakeAccessGateway(), new TestDoubles.InMemoryJobs(),
                TimeProvider.mutable(Instant.parse("2026-06-01T02:00:00Z")), List.of());
        account = PublicId.random();
    }

    @Test
    @DisplayName("缺失行读出空集（= 全部接收），顺序投影为空数组")
    void missingRowReadsEmpty() {
        assertThat(service.mutedKindsOf(account)).isEmpty();
    }

    @Test
    @DisplayName("全量替换后按固定顺序读出子集")
    void upsertThenReadInCanonicalOrder() {
        service.updateMutedKinds(account, List.of("MENTION", "LIKE"));
        // 顺序不由提交顺序决定：按 MUTEABLE_KIND_ORDER 投影
        assertThat(service.mutedKindsOf(account)).containsExactly("LIKE", "MENTION");
    }

    @Test
    @DisplayName("重复 PUT 全量覆盖：新集合整体替换旧集合（不是累加）")
    void secondPutReplacesEntireSet() {
        service.updateMutedKinds(account, List.of("LIKE", "COLLECT"));
        service.updateMutedKinds(account, List.of("FOLLOW"));
        assertThat(service.mutedKindsOf(account)).containsExactly("FOLLOW");
    }

    @Test
    @DisplayName("不可退订类型（SYSTEM/REPORT/DIRECT_MESSAGE）400 拒绝，不做静默过滤")
    void unmuteableKindRejected() {
        assertThatThrownBy(() -> service.updateMutedKinds(account, List.of("LIKE", "SYSTEM")))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("SYSTEM");
        // 拒绝后不得有半提交：偏好保持原样
        assertThat(service.mutedKindsOf(account)).isEmpty();
    }

    @Test
    @DisplayName("空集合 = 恢复全部接收")
    void emptySetRestoresAll() {
        service.updateMutedKinds(account, List.of("LIKE"));
        service.updateMutedKinds(account, List.of());
        assertThat(service.mutedKindsOf(account)).isEmpty();
    }
}
