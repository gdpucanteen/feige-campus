package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOperationSettings;
import com.feige.v2.kernel.error.V2Exception;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * V147 运营参数值对象：缺省口径必须逐格等于上线前的硬编码值（否则迁移回填会悄悄改变线上行为），
 * 每一格的取值域在领域构造里兜底。
 */
class ErrandOperationSettingsTest {

    @Test
    @DisplayName("缺省 = 上线前硬编码口径：接单 2h / 取货 2h / 送达 4h、抽成 3%、违约 1%、配额 20、距离 5km、"
            + "锁定 30min、重生成冷却 2min、失联 3min、跳点 150m、催单不限次、价值声明 ¥5000")
    void defaultsMatchPreviouslyHardcodedValues() {
        ErrandOperationSettings defaults = ErrandOperationSettings.DEFAULTS;

        assertThat(defaults.acceptWindowMinutes()).isEqualTo(120);
        assertThat(defaults.pickupWindowMinutes()).isEqualTo(120);
        assertThat(defaults.deliveryWindowMinutes()).isEqualTo(240);
        assertThat(defaults.platformCommissionBps()).isEqualTo(300);
        assertThat(defaults.riderDefaultBps()).isEqualTo(100);
        assertThat(defaults.riderDefaultEnabled()).isTrue();
        assertThat(defaults.riderDailyQuota()).isEqualTo(20);
        assertThat(defaults.riderMaxDistanceMeters()).isEqualTo(5000);
        assertThat(defaults.receiptCodeLockMinutes()).isEqualTo(30);
        assertThat(defaults.receiptRegenerateCooldownSeconds()).isEqualTo(120);
        assertThat(defaults.locationStaleMinutes()).isEqualTo(3);
        assertThat(defaults.locationJumpMeters()).isEqualTo(150);
        assertThat(defaults.urgeMaxPerOrder()).isZero();
        assertThat(defaults.itemValueCeilingMinor()).isEqualTo(500_000L);
    }

    @Test
    @DisplayName("不声明运营参数的快照取缺省：存量订单读回的期限与费率不变")
    void legacySnapshotConstructorUsesDefaults() {
        ErrandFulfillmentPolicy legacy = new ErrandFulfillmentPolicy(1,
                new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
                new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
                30, 48, 5, 180, 7, false);

        assertThat(legacy.acceptWindow()).isEqualTo(Duration.ofHours(2));
        assertThat(legacy.pickupWindow()).isEqualTo(Duration.ofHours(2));
        assertThat(legacy.deliveryWindow()).isEqualTo(Duration.ofHours(4));
        assertThat(legacy.platformCommissionBps()).isEqualTo(300);
        assertThat(legacy.riderDefaultBps()).isEqualTo(100);
    }

    @Test
    @DisplayName("关闭违约扣款：进快照的比例记 0，配置里的比例原样保留（再打开时不用重填）")
    void disabledRiderDefaultFreezesZero() {
        ErrandOperationSettings off = new ErrandOperationSettings(120, 120, 240, 300, 250, false, 20, 5000, 30, 120,
                3, 150, 0, 500_000L);

        assertThat(off.effectiveRiderDefaultBps()).isZero();
        assertThat(off.riderDefaultBps()).isEqualTo(250);
    }

    @Test
    @DisplayName("取值域在领域构造兜底：窗口过短、抽成超 10%、配额为 0、跳点过小、价值上限越过平台上限均拒绝")
    void rejectsOutOfRangeValues() {
        assertRejected(() -> new ErrandOperationSettings(29, 120, 240, 300, 100, true, 20, 5000, 30, 120, 3, 150, 0,
                500_000L));
        assertRejected(() -> new ErrandOperationSettings(120, 14, 240, 300, 100, true, 20, 5000, 30, 120, 3, 150, 0,
                500_000L));
        assertRejected(() -> new ErrandOperationSettings(120, 120, 240, 1001, 100, true, 20, 5000, 30, 120, 3, 150,
                0, 500_000L));
        assertRejected(() -> new ErrandOperationSettings(120, 120, 240, 300, 100, true, 0, 5000, 30, 120, 3, 150, 0,
                500_000L));
        assertRejected(() -> new ErrandOperationSettings(120, 120, 240, 300, 100, true, 20, 5000, 30, 120, 3, 49, 0,
                500_000L));
        assertRejected(() -> new ErrandOperationSettings(120, 120, 240, 300, 100, true, 20, 5000, 30, 120, 3, 150,
                21, 500_000L));
        assertRejected(() -> new ErrandOperationSettings(120, 120, 240, 300, 100, true, 20, 5000, 30, 120, 3, 150, 0,
                ErrandOperationSettings.ITEM_VALUE_PLATFORM_MAX_MINOR + 1));
    }

    private static void assertRejected(org.assertj.core.api.ThrowableAssert.ThrowingCallable construct) {
        assertThatThrownBy(construct).isInstanceOfSatisfying(V2Exception.class,
                ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
    }
}
