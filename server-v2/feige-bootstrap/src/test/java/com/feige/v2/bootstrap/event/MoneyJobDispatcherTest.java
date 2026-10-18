package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.config.MerchantRouting;
import com.feige.v2.money.domain.payment.PaymentChannel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 每日账单导入排产的日切口径与失败纪律：
 *
 * <ul>
 *   <li><b>失败不毒化标记</b>：旧实现先置 {@code lastStatementSeedDate} 再逐商户排产且无
 *       try/catch——任一商户抛错 → 循环中断，剩余商户当天永久漏排（第二天才可能补）。新实现
 *       逐商户 catch，全部成功后才推进标记；失败时下一轮补排，库内去重键吸收已成功的商户；</li>
 *   <li><b>日切按渠道口径</b>：渠道 bill_date 是北京时间自然日。UTC 17 日 18:00（北京 18 日
 *       02:00）应排"北京 17 日"账单；旧实现按 UTC 算昨日会排 16 日。</li>
 * </ul>
 */
@DisplayName("资金分发的账单导入排产：失败纪律 + 渠道日切口径")
class MoneyJobDispatcherTest {

    /** UTC 17 日 18:00 == 北京时间 18 日 02:00。 */
    private static final Instant T0 = Instant.parse("2026-10-17T18:00:00Z");
    private static final LocalDate BEIJING_YESTERDAY = LocalDate.of(2026, 10, 17);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final MerchantRouting routing = new MerchantRouting(Map.of(
            11L, Map.of(PaymentChannel.WECHAT, "MCH-TENANT-11"),
            22L, Map.of(PaymentChannel.WECHAT, "MCH-TENANT-22")));

    @Test
    @DisplayName("单商户失败不中断循环、不推进日切标记：下一轮补排，全部成功后同日不再重复")
    void failedMerchantDoesNotPoisonDailyMarker() {
        AtomicInteger failuresLeft = new AtomicInteger(1);
        List<String> attempts = new ArrayList<>();
        MoneyJobDispatcher.StatementImportScheduler scheduler = (tenantId, channel, merchantId, date) -> {
            attempts.add(tenantId + ":" + date);
            if (tenantId == 11L && failuresLeft.getAndDecrement() > 0) {
                throw new IllegalStateException("模拟渠道账单接口超时");
            }
            return true;
        };
        MoneyJobDispatcher.StatementImportSeeder seeder =
                new MoneyJobDispatcher.StatementImportSeeder(true, routing, scheduler, time);

        assertThat(seeder.seedIfDue()).as("有商户失败 → 标记不得推进").isFalse();
        assertThat(attempts).as("失败商户之后的商户仍被尝试（旧实现会中断整个循环）")
                .containsExactlyInAnyOrder("11:" + BEIJING_YESTERDAY, "22:" + BEIJING_YESTERDAY);

        attempts.clear();
        assertThat(seeder.seedIfDue()).as("标记未推进 → 同一日下一轮补排").isTrue();
        assertThat(attempts).as("补排时两个商户都会被重试（已在库中的由去重键吸收）")
                .containsExactlyInAnyOrder("11:" + BEIJING_YESTERDAY, "22:" + BEIJING_YESTERDAY);

        attempts.clear();
        assertThat(seeder.seedIfDue()).isTrue();
        assertThat(attempts).as("全部成功后的同一日不再重复排产").isEmpty();

        time.advance(Duration.ofDays(1));
        assertThat(seeder.seedIfDue()).isTrue();
        assertThat(attempts).as("跨日后按新账单日重排")
                .containsExactlyInAnyOrder("11:" + BEIJING_YESTERDAY.plusDays(1),
                        "22:" + BEIJING_YESTERDAY.plusDays(1));
    }

    @Test
    @DisplayName("日切按北京时间：UTC 17 日 18:00 排的是北京 17 日账单（UTC 口径会排 16 日）")
    void yesterdayFollowsChannelBillingZone() {
        List<LocalDate> dates = new ArrayList<>();
        MoneyJobDispatcher.StatementImportScheduler scheduler = (tenantId, channel, merchantId, date) -> {
            dates.add(date);
            return true;
        };
        MoneyJobDispatcher.StatementImportSeeder seeder =
                new MoneyJobDispatcher.StatementImportSeeder(true, routing, scheduler, time);

        assertThat(seeder.seedIfDue()).isTrue();

        assertThat(dates).isNotEmpty().allMatch(BEIJING_YESTERDAY::equals);
    }

    @Test
    @DisplayName("排产未激活（开关/网关/路由缺一）：一次都不排，也不推进任何状态")
    void inactiveSeedingIsNoOp() {
        List<String> attempts = new ArrayList<>();
        MoneyJobDispatcher.StatementImportScheduler scheduler = (tenantId, channel, merchantId, date) -> {
            attempts.add(tenantId + ":" + date);
            return true;
        };
        MoneyJobDispatcher.StatementImportSeeder seeder =
                new MoneyJobDispatcher.StatementImportSeeder(false, routing, scheduler, time);

        assertThat(seeder.seedIfDue()).isTrue();
        assertThat(attempts).isEmpty();
    }
}
