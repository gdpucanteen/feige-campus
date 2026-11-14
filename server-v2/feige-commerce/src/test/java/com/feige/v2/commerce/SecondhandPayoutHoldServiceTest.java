package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import com.feige.v2.commerce.application.SecondhandPayoutHoldService;
import com.feige.v2.commerce.domain.policy.SecondhandPayoutHoldSettings;
import com.feige.v2.commerce.fakes.PayoutHoldFakes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 售后冻结：天数配置 / 入冻 / 到期解冻 / 提现可用额四条行为。 */
class SecondhandPayoutHoldServiceTest {

    private static final long TENANT = 7L;
    private static final Instant CONFIRMED = Instant.parse("2026-11-10T02:00:00Z");

    private PayoutHoldFakes.Settings settings;
    private PayoutHoldFakes.Holds holds;
    private OpenCases openCases;
    private SecondhandPayoutHoldService service;

    @BeforeEach
    void setUp() {
        settings = new PayoutHoldFakes.Settings();
        holds = new PayoutHoldFakes.Holds();
        openCases = new OpenCases();
        service = new SecondhandPayoutHoldService(settings, holds, openCases);
    }

    /** "这单还有没有未结仲裁"的可控替身：只认显式登记的单。 */
    private static final class OpenCases implements com.feige.v2.commerce.port.SecondhandOrderOpenCasePort {
        private final java.util.Set<PublicId> open = new java.util.HashSet<>();

        @Override
        public boolean hasOpenCase(long tenantId, PublicId orderId) {
            return open.contains(orderId);
        }
    }

    @Test
    @DisplayName("到账期默认与上限钉住：1 天 / 30 天（行业对照结论见 §12.10，改数字必须走产品拍板）")
    void defaultsArePinnedUntilProductSignOff() {
        // 行业原文：闲鱼 3/15 天是"风险单定向冻结"，非风险单不冻；转转/闲鱼确认期 10 天。
        // 所以我们保留"无条件冻 1 天"（比闲鱼默认更保守但不拖款），抬到 3 天属另一个产品决定。
        assertThat(SecondhandPayoutHoldSettings.DEFAULT_DAYS).isEqualTo(1);
        assertThat(SecondhandPayoutHoldSettings.MAX_DAYS).isEqualTo(30);
        // 上限 30 天的意义：配置手滑也不能把卖家回款冻一个月以上（后台范围 0..30 同源）
        assertThat(SecondhandPayoutHoldSettings.of(30).holdDays()).isEqualTo(30);
    }

    @Test
    @DisplayName("没配过 = 默认 1 天；配置保存后立刻生效")
    void defaultsToOneDayAndSavedValueWins() {
        assertThat(service.settings(TENANT).holdDays()).isEqualTo(SecondhandPayoutHoldSettings.DEFAULT_DAYS);

        service.saveSettings(TENANT, 3, PublicId.random(), CONFIRMED);
        assertThat(service.settings(TENANT).holdDays()).isEqualTo(3);
    }

    @Test
    @DisplayName("天数合法区间 0..30，越界直接拒（配置手滑不能把卖家回款冻一个月）")
    void rejectsOutOfRangeDays() {
        assertThatThrownBy(() -> SecondhandPayoutHoldSettings.of(-1))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> service.saveSettings(TENANT, 31, PublicId.random(), CONFIRMED))
                .isInstanceOf(V2Exception.class);
        assertThat(service.settings(TENANT).holdDays())
                .as("被拒的配置不能落库，仍是默认").isEqualTo(SecondhandPayoutHoldSettings.DEFAULT_DAYS);
    }

    @Test
    @DisplayName("放款即冻结：解冻时刻 = 确认收货 + 配置天数，金额与账户都落对")
    void holdFreezesPayoutUntilConfiguredDays() {
        service.saveSettings(TENANT, 2, PublicId.random(), CONFIRMED);
        PublicId order = PublicId.random();
        PublicId wallet = PublicId.random();

        Instant until = service.hold(TENANT, order, PublicId.random(), wallet, Money.ofCnyMinor(4_850L), CONFIRMED);

        assertThat(until).isEqualTo(CONFIRMED.plus(Duration.ofDays(2)));
        assertThat(holds.find(TENANT, order)).hasValueSatisfying(record -> {
            assertThat(record.amount()).isEqualTo(Money.ofCnyMinor(4_850L));
            assertThat(record.walletAccountId()).isEqualTo(wallet);
            assertThat(record.holdUntil()).isEqualTo(until);
        });
        assertThat(service.heldFor(TENANT, wallet))
                .isEqualTo(Money.ofCnyMinor(4_850L));
    }

    @Test
    @DisplayName("入冻即定死：改配置不回改已冻结的单（防'改小天数把已冻的钱提前放出去'）")
    void changingSettingsDoesNotShortenExistingHold() {
        PublicId wallet = PublicId.random();
        service.hold(TENANT, PublicId.random(), PublicId.random(), wallet, Money.ofCnyMinor(1_000L), CONFIRMED);

        // 窗口中途把天数改成 0（等于关闭），已经冻着的这笔仍按 1 天走完。
        service.saveSettings(TENANT, 0, PublicId.random(), CONFIRMED.plusSeconds(60));

        assertThat(service.heldFor(TENANT, wallet))
                .as("原 1 天窗口未到点，钱还在冻结里").isEqualTo(Money.ofCnyMinor(1_000L));
        assertThat(service.releaseDue(CONFIRMED.plus(Duration.ofHours(23))))
                .as("未到点不能解冻").isZero();
        assertThat(service.releaseDue(CONFIRMED.plus(Duration.ofDays(1)))).isEqualTo(1);
        assertThat(service.heldFor(TENANT, wallet))
                .as("到点解冻后可提现").isEqualTo(Money.ZERO_CNY);
    }

    @Test
    @DisplayName("到账期对外展示：只回还没解冻的单；解冻后与空入参都回空表（不对外说一个已过去的期限）")
    void holdUntilOfOnlyReturnsStillHeld() {
        PublicId first = PublicId.random();
        PublicId second = PublicId.random();
        service.hold(TENANT, first, PublicId.random(), PublicId.random(), Money.ofCnyMinor(100L), CONFIRMED);
        service.hold(TENANT, second, PublicId.random(), PublicId.random(), Money.ofCnyMinor(100L), CONFIRMED);

        assertThat(service.holdUntilOf(TENANT, java.util.List.of(first, second)))
                .as("两笔都还冻着，各回各的到账期").hasSize(2)
                .allSatisfy((id, until) -> assertThat(until).isEqualTo(CONFIRMED.plus(Duration.ofDays(1))));

        assertThat(service.releaseDue(CONFIRMED.plus(Duration.ofDays(1)))).isEqualTo(2);
        assertThat(service.holdUntilOf(TENANT, java.util.List.of(first, second)))
                .as("已解冻 = 可提现，不再有到账期").isEmpty();
        assertThat(service.holdUntilOf(TENANT, java.util.List.of())).isEmpty();
    }

    @Test
    @DisplayName("0 天 = 关闭冻结：不记账、冻结额为零，放款即时可提")
    void zeroDaysDisablesHold() {
        service.saveSettings(TENANT, 0, PublicId.random(), CONFIRMED);
        PublicId wallet = PublicId.random();

        Instant until = service.hold(TENANT, PublicId.random(), PublicId.random(), wallet,
                Money.ofCnyMinor(2_000L), CONFIRMED);

        assertThat(until).isEqualTo(CONFIRMED);
        assertThat(holds.size()).isZero();
        assertThat(service.heldFor(TENANT, wallet)).isEqualTo(Money.ZERO_CNY);
    }

    @Test
    @DisplayName("到期逐笔解冻，冻结额随之递减到零；重复调用无副作用")
    void dueHoldsReleaseAndStopCounting() {
        PublicId wallet = PublicId.random();
        service.hold(TENANT, PublicId.random(), PublicId.random(), wallet, Money.ofCnyMinor(1_200L), CONFIRMED);
        service.hold(TENANT, PublicId.random(), PublicId.random(), wallet, Money.ofCnyMinor(800L),
                CONFIRMED.plus(Duration.ofHours(5)));

        Instant afterFirstWindow = CONFIRMED.plus(Duration.ofDays(1));
        assertThat(service.releaseDue(afterFirstWindow)).isEqualTo(1);
        assertThat(service.releaseDue(afterFirstWindow)).as("重复跑不改数").isZero();
        assertThat(service.heldFor(TENANT, wallet)).isEqualTo(Money.ofCnyMinor(800L));

        assertThat(service.releaseDue(CONFIRMED.plus(Duration.ofDays(2)))).isEqualTo(1);
        assertThat(service.heldFor(TENANT, wallet)).isEqualTo(Money.ZERO_CNY);
    }

    @Test
    @DisplayName("还有未结仲裁：天数到了也不解冻，结案后的下一轮立刻解冻（owner「彻底完结前不放款」）")
    void openArbitrationExtendsHoldPastConfiguredDays() {
        PublicId order = PublicId.random();
        PublicId wallet = PublicId.random();
        service.hold(TENANT, order, PublicId.random(), wallet, Money.ofCnyMinor(2_600L), CONFIRMED);
        openCases.open.add(order);

        Instant dueTime = CONFIRMED.plus(Duration.ofDays(1)).plusSeconds(1);
        assertThat(service.releaseDue(dueTime))
                .as("有未结仲裁 → 本轮跳过").isZero();
        assertThat(service.heldFor(TENANT, wallet))
                .as("钱继续冻着，卖家提不走（闸门只认'还没解冻'）").isEqualTo(Money.ofCnyMinor(2_600L));

        // 结案：下一轮调度立刻放行，不需要再等满天数
        openCases.open.remove(order);
        assertThat(service.releaseDue(dueTime.plusSeconds(60))).isEqualTo(1);
        assertThat(service.heldFor(TENANT, wallet)).isEqualTo(Money.ZERO_CNY);
    }

    @Test
    @DisplayName("同单重复放款重投只留一条核销，不会把冻结额翻倍")
    void redeliveredReleaseDoesNotDoubleHold() {
        PublicId order = PublicId.random();
        PublicId wallet = PublicId.random();
        Money payout = Money.ofCnyMinor(3_300L);

        service.hold(TENANT, order, PublicId.random(), wallet, payout, CONFIRMED);
        service.hold(TENANT, order, PublicId.random(), wallet, payout, CONFIRMED);

        assertThat(holds.size()).isEqualTo(1);
        assertThat(service.heldFor(TENANT, wallet)).isEqualTo(payout);
    }
}
