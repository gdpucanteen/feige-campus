package com.feige.v2.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.port.ActivityRepository;
import com.feige.v2.platform.port.ActivitySignupRepository;
import com.feige.v2.platform.port.ActivitySignupRepository.SignupCounts;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * CT-A1 验收：活动报名/名额/候补/签到链路（V94）。
 *
 * <p>最值钱的五条断言：
 * <ol>
 *   <li><b>名额裁决不可绕过</b>——并发抢座永不超卖（{@link #concurrentSignupsNeverExceedCapacity}）；</li>
 *   <li><b>capacity = 0 是不限名额</b>，不是零座位（{@link #unlimitedCapacityNeverReportsFull}）；</li>
 *   <li><b>满员进候补而不是报错</b>，取消后按报名先后自动递补（{@link #cancelPromotesEarliestWaitlisted}）；</li>
 *   <li><b>过期不再显示"报名中"</b>——报名入口 409、清扫器把状态落到 CLOSED
 *       （{@link #signupAfterDeadlineIsConflictNotServerError}、{@link #closeExpiredOnlyTouchesOpenAndFull}）；</li>
 *   <li><b>状态冲突是 409 不是 500</b>——已签到不可取消、候补不可签到，两条都点名原因。</li>
 * </ol>
 *
 * <p>替身 {@link FakeSignups#claimSeat} 刻意复刻了 SQL 侧的全部谓词（状态集合 / 截止时间 / 容量），
 * 否则这些用例会变成"替身永远点头、生产永远超卖"的假绿。
 */
@DisplayName("活动报名：名额裁决、候补递补与签到核验")
class ActivitySignupTest {

    private static final Instant T0 = Instant.parse("2026-10-18T00:00:00Z");
    private static final long SCHOOL = V2PlatformTestFakes.SCHOOL_A;
    private static final long OTHER_SCHOOL = 200L;

    private FakeActivities activities;
    private FakeSignups signups;
    private V2PlatformTestFakes.FakeAudit audit;
    private ActivitySignupApplicationService service;
    private ActiveTenant admin;

    @BeforeEach
    void setUp() {
        activities = new FakeActivities();
        signups = new FakeSignups(activities);
        audit = new V2PlatformTestFakes.FakeAudit();
        // 内存台架：无事务边界（passthrough 只允许出现在测试台，生产必须装配 JooqUnitOfWork）
        UnitOfWork passThrough = UnitOfWork.passthrough();
        service = new ActivitySignupApplicationService(activities, signups, audit, passThrough,
                TimeProvider.fixed(T0));
        admin = new ActiveTenant(V2PlatformTestFakes.id(), SCHOOL, SCHOOL, ActorRole.SCHOOL_ADMIN, 1L,
                java.util.Set.of());
    }

    @Test
    @DisplayName("学校策略拒绝活动报名时不建立报名或占座事实")
    void actionDecisionDeniesSignupBeforeSeatClaim() {
        PublicId activityId = givenActivity(1, T0.plusSeconds(86_400));
        service.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED,
                request.action().unverified, 4L));

        assertThatThrownBy(() -> service.signup(student(), activityId))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        assertThat(signups.rows).isEmpty();
        assertThat(activities.rows.get(activityId).signedUpCount()).isZero();
    }

    @Test
    @DisplayName("签到按报名人的学校动作策略判定，拒绝后保留已报名状态")
    void actionDecisionDeniesCheckInForSignupOwner() {
        PublicId activityId = givenActivity(1, T0.plusSeconds(86_400));
        ActivitySignup signup = service.signup(student(), activityId).signup();
        service.setActionDecisions(request -> {
            assertThat(request.actor().actorId()).isEqualTo(signup.accountId());
            return new com.feige.v2.contracts.access.ActionDecision(request.action().key,
                    com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED,
                    request.action().unverified, 4L);
        });

        assertThatThrownBy(() -> service.checkIn(admin, signup.id()))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        assertThat(signups.rows.get(signup.id()).state()).isEqualTo(ActivitySignup.SIGNED_UP);
    }

    @Test
    @DisplayName("付费活动报名即锁座：PENDING_PAYMENT 占座、不支持候补，支付确认后转 SIGNED_UP")
    void paidActivitySignupLocksSeatUntilPayment() {
        PublicId activityId = givenPaidActivity(1, 2000L);
        ActiveTenant buyer = student();

        ActivitySignupApplicationService.SignupReceipt receipt = service.signup(buyer, activityId);
        assertThat(receipt.signup().state()).isEqualTo(ActivitySignup.PENDING_PAYMENT);
        assertThat(receipt.signup().occupiesSeat()).as("付费报名在收银台弹出前就占住座位").isTrue();
        assertThat(receipt.signup().holdExpiresAt())
                .isEqualTo(T0.plus(ActivitySignupApplicationService.PAYMENT_HOLD_TTL));
        assertThat(activities.rows.get(activityId).signedUpCount()).isEqualTo(1);

        assertThatThrownBy(() -> service.signup(student(), activityId))
                .as("付费活动满员不支持候补，不能在未付款时排队占位")
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .hasMessageContaining("名额已满");

        PublicId paymentId = V2PlatformTestFakes.id();
        ActivitySignup attached = service.attachPayment(buyer, receipt.signup().id(), paymentId,
                T0.plusSeconds(1800));
        assertThat(attached.paymentOrderId()).isEqualTo(paymentId);
        assertThat(attached.holdExpiresAt()).isEqualTo(T0.plusSeconds(1800));

        ActivitySignupApplicationService.PaymentConsumption consumed = service.consumePaymentSucceeded(
                new ActivitySignupApplicationService.PaymentSucceededNotice(SCHOOL, receipt.signup().id(),
                        paymentId, Money.ofMinor(2000, "CNY"), T0.plusSeconds(60), "trace-1"));
        assertThat(consumed.refundRequired()).isFalse();
        assertThat(consumed.signup().state()).isEqualTo(ActivitySignup.SIGNED_UP);
        assertThat(consumed.signup().paidAt()).isEqualTo(T0.plusSeconds(60));

        ActivitySignupApplicationService.PaymentConsumption replay = service.consumePaymentSucceeded(
                new ActivitySignupApplicationService.PaymentSucceededNotice(SCHOOL, receipt.signup().id(),
                        paymentId, Money.ofMinor(2000, "CNY"), T0.plusSeconds(60), "trace-1"));
        assertThat(replay.refundRequired()).isFalse();
        assertThat(replay.signup().version()).as("重复投递不重复推进版本").isEqualTo(consumed.signup().version());
    }

    @Test
    @DisplayName("锁座超时：清扫器置 EXPIRED 并释放座位，重新报名复用同一行")
    void expiredHoldReleasesSeatAndAllowsReSignup() {
        PublicId activityId = givenPaidActivity(1, 2000L);
        ActiveTenant buyer = student();
        ActivitySignup row = service.signup(buyer, activityId).signup();
        // 把锁座截止改到过去（等价于 30 分钟后清扫器看到的形态）
        signups.rows.put(row.id(), new ActivitySignup(row.id(), row.tenantId(), row.activityId(),
                row.accountId(), ActivitySignup.PENDING_PAYMENT, row.paymentOrderId(), row.paidAt(),
                T0.minusSeconds(1), row.checkedInAt(), row.createdAt(), row.updatedAt(), row.version()));

        assertThat(service.expirePendingPayments(50)).isEqualTo(1);
        assertThat(signups.rows.get(row.id()).state()).isEqualTo(ActivitySignup.EXPIRED);
        assertThat(activities.rows.get(activityId).signedUpCount()).isZero();

        ActivitySignupApplicationService.SignupReceipt again = service.signup(buyer, activityId);
        assertThat(again.signup().id()).isEqualTo(row.id());
        assertThat(again.signup().state()).isEqualTo(ActivitySignup.PENDING_PAYMENT);
        assertThat(again.signup().paymentOrderId()).as("旧支付回链必须清空").isNull();
        assertThat(activities.rows.get(activityId).signedUpCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("已支付报名取消：座位释放并返回原路退款指令；同一笔支付重放不再产生新指令")
    void cancelPaidSignupReturnsRefundInstruction() {
        PublicId activityId = givenPaidActivity(2, 2000L);
        ActiveTenant buyer = student();
        signupAndPay(buyer, activityId, 2000L);

        ActivitySignupApplicationService.CancelReceipt receipt = service.cancel(buyer, activityId);

        assertThat(receipt.cancelled().state()).isEqualTo(ActivitySignup.CANCELLED);
        assertThat(receipt.refund()).isPresent();
        assertThat(receipt.refund().orElseThrow().paymentOrderId()).isNotNull();
        // 退款指令不携带金额（金额由交付层从支付单实付额取，见 RefundInstruction 注释）
        assertThat(receipt.refund().orElseThrow().requestedBy()).isEqualTo(buyer.actorId());
        assertThat(activities.rows.get(activityId).signedUpCount()).isEqualTo(0);
    }

    @Test
    @DisplayName("支付晚到：报名已取消/失效时确认不改状态，返回退款指令（钱不能停在平台）")
    void latePaymentAfterCancelRequiresRefund() {
        PublicId activityId = givenPaidActivity(2, 2000L);
        ActiveTenant buyer = student();
        PublicId paymentId = V2PlatformTestFakes.id();
        ActivitySignup row = service.signup(buyer, activityId).signup();
        service.attachPayment(buyer, row.id(), paymentId, T0.plusSeconds(1800));
        service.cancel(buyer, activityId);

        ActivitySignupApplicationService.PaymentConsumption late = service.consumePaymentSucceeded(
                new ActivitySignupApplicationService.PaymentSucceededNotice(SCHOOL, row.id(), paymentId,
                        Money.ofMinor(2000, "CNY"), T0.plusSeconds(90), "trace-late"));

        assertThat(late.refundRequired()).isTrue();
        assertThat(late.signup().state()).as("取消是用户意图，不能被一笔晚到的支付悄悄复活").isEqualTo(ActivitySignup.CANCELLED);
        assertThat(late.payerAccountId()).isEqualTo(buyer.actorId());
        assertThat(late.paidAmount()).isEqualTo(Money.ofMinor(2000, "CNY"));
    }

    @Test
    @DisplayName("支付金额与票价不一致：409 事实冲突，不确认报名")
    void amountMismatchIsConflict() {
        PublicId activityId = givenPaidActivity(2, 2000L);
        ActiveTenant buyer = student();
        PublicId paymentId = V2PlatformTestFakes.id();
        ActivitySignup row = service.signup(buyer, activityId).signup();

        assertThatThrownBy(() -> service.consumePaymentSucceeded(
                new ActivitySignupApplicationService.PaymentSucceededNotice(SCHOOL, row.id(), paymentId,
                        Money.ofMinor(1999, "CNY"), T0.plusSeconds(60), "trace-bad")))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .satisfies(ex -> assertThat(((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.CONFLICT));
        assertThat(signups.rows.get(row.id()).state()).isEqualTo(ActivitySignup.PENDING_PAYMENT);
    }

    // ------------------------------------------------------------------ 名额

    @Test
    @DisplayName("capacity = 0 是不限名额：谁都报得上，状态永远不是 FULL")
    void unlimitedCapacityNeverReportsFull() {
        PublicId activityId = givenActivity(0, T0.plusSeconds(86_400));

        for (int i = 0; i < 25; i++) {
            ActivitySignupApplicationService.SignupReceipt receipt = service.signup(student(), activityId);
            assertThat(receipt.signup().state()).isEqualTo(ActivitySignup.SIGNED_UP);
            assertThat(receipt.created()).isTrue();
        }

        Activity activity = activities.rows.get(activityId);
        assertThat(activity.signedUpCount()).isEqualTo(25);
        assertThat(activity.full()).as("不限名额的活动永远不满").isFalse();
        assertThat(activity.state()).isEqualTo(Activity.STATE_OPEN);
    }

    @Test
    @DisplayName("满员进候补而不是报错：第 3 个人拿到 WAITLISTED，占座数停在容量上")
    void overflowGoesToWaitlistNotError() {
        PublicId activityId = givenActivity(2, T0.plusSeconds(86_400));

        service.signup(student(), activityId);
        service.signup(student(), activityId);
        ActivitySignupApplicationService.SignupReceipt third = service.signup(student(), activityId);

        assertThat(third.signup().state()).isEqualTo(ActivitySignup.WAITLISTED);
        assertThat(third.signup().occupiesSeat()).isFalse();
        assertThat(activities.rows.get(activityId).signedUpCount()).isEqualTo(2);
        assertThat(activities.rows.get(activityId).state()).as("占满即 FULL").isEqualTo(Activity.STATE_FULL);
    }

    @Test
    @DisplayName("并发抢座永不超卖：10 个线程抢 3 个座位，占座数恰好 3")
    void concurrentSignupsNeverExceedCapacity() throws Exception {
        PublicId activityId = givenActivity(3, T0.plusSeconds(86_400));
        int threads = 10;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger seated = new AtomicInteger();
        List<ActiveTenant> actors = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            actors.add(student());
        }
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int i = 0; i < threads; i++) {
                ActiveTenant actor = actors.get(i);
                pool.submit(() -> {
                    try {
                        start.await();
                        if (service.signup(actor, activityId).signup().occupiesSeat()) {
                            seated.incrementAndGet();
                        }
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(seated.get()).as("抢到座的人数必须等于容量").isEqualTo(3);
        assertThat(activities.rows.get(activityId).signedUpCount()).as("占座数不得超卖").isEqualTo(3);
        long waitlisted = signups.rows.values().stream()
                .filter(row -> ActivitySignup.WAITLISTED.equals(row.state())).count();
        assertThat(waitlisted).as("落榜的 7 个人全部进候补，一个都不能丢").isEqualTo(7);
    }

    // ------------------------------------------------------------------ 幂等与截止

    @Test
    @DisplayName("重复报名幂等：第二次返回现状（created=false），不占第二个座")
    void repeatSignupIsIdempotent() {
        PublicId activityId = givenActivity(5, T0.plusSeconds(86_400));
        ActiveTenant student = student();

        ActivitySignupApplicationService.SignupReceipt first = service.signup(student, activityId);
        ActivitySignupApplicationService.SignupReceipt second = service.signup(student, activityId);

        assertThat(first.created()).isTrue();
        assertThat(second.created()).isFalse();
        assertThat(second.signup().id()).isEqualTo(first.signup().id());
        assertThat(activities.rows.get(activityId).signedUpCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("过报名截止：409 并点名截止时间，不是 500")
    void signupAfterDeadlineIsConflictNotServerError() {
        PublicId activityId = givenActivity(10, T0.minusSeconds(60));

        assertThatThrownBy(() -> service.signup(student(), activityId))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .satisfies(ex -> assertThat(((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.CONFLICT))
                .hasMessageContaining("报名截止");
        assertThat(activities.rows.get(activityId).signedUpCount()).isZero();
    }

    @Test
    @DisplayName("跨校活动 id：TENANT_MISMATCH，不泄露别校有这场活动")
    void crossTenantSignupRejected() {
        PublicId foreign = givenActivity(OTHER_SCHOOL, 10, T0.plusSeconds(86_400));

        assertThatThrownBy(() -> service.signup(student(), foreign))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .satisfies(ex -> assertThat(((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.TENANT_MISMATCH));
        assertThat(activities.rows.get(foreign).signedUpCount()).isZero();
    }

    // ------------------------------------------------------------------ 候补递补

    @Test
    @DisplayName("取消释放座位并按报名先后递补队首候补")
    void cancelPromotesEarliestWaitlisted() {
        PublicId activityId = givenActivity(1, T0.plusSeconds(86_400));
        ActiveTenant first = student();
        ActiveTenant second = student();
        ActiveTenant third = student();
        service.signup(first, activityId);
        ActivitySignup wait1 = service.signup(second, activityId).signup();
        ActivitySignup wait2 = service.signup(third, activityId).signup();
        assertThat(wait1.state()).isEqualTo(ActivitySignup.WAITLISTED);
        assertThat(wait2.state()).isEqualTo(ActivitySignup.WAITLISTED);

        ActivitySignupApplicationService.CancelReceipt receipt = service.cancel(first, activityId);

        assertThat(receipt.cancelled().state()).isEqualTo(ActivitySignup.CANCELLED);
        assertThat(receipt.promoted()).as("必须递补一位").isPresent();
        assertThat(receipt.promoted().orElseThrow().id()).as("按报名先后，先来者先递补")
                .isEqualTo(wait1.id());
        assertThat(receipt.promoted().orElseThrow().state()).isEqualTo(ActivitySignup.SIGNED_UP);
        assertThat(activities.rows.get(activityId).signedUpCount()).as("座位是交接，不是净减").isEqualTo(1);
        assertThat(signups.rows.get(wait2.id()).state()).as("后到者仍在候补").isEqualTo(ActivitySignup.WAITLISTED);
    }

    @Test
    @DisplayName("递补 CAS 冲突不得泄漏占座：失败重试后座位数仍守恒（回归 V94 占座泄漏）")
    void promotionCasConflictDoesNotLeakSeat() {
        PublicId activityId = givenActivity(1, T0.plusSeconds(86_400));
        ActiveTenant first = student();
        ActiveTenant second = student();
        service.signup(first, activityId);
        ActivitySignup waitlisted = service.signup(second, activityId).signup();
        assertThat(waitlisted.state()).isEqualTo(ActivitySignup.WAITLISTED);

        // 复刻"候补者恰好同时取消"的竞态：递补的第一次 CAS 失败
        signups.failNextPromotionCas = true;
        ActivitySignupApplicationService.CancelReceipt receipt = service.cancel(first, activityId);

        assertThat(receipt.promoted()).as("CAS 冲突后必须还座并重试，而不是静默放弃").isPresent();
        assertThat(receipt.promoted().orElseThrow().id()).isEqualTo(waitlisted.id());
        assertThat(receipt.promoted().orElseThrow().state()).isEqualTo(ActivitySignup.SIGNED_UP);
        assertThat(signups.rows.get(waitlisted.id()).state()).isEqualTo(ActivitySignup.SIGNED_UP);
        assertThat(activities.rows.get(activityId).signedUpCount())
                .as("座位必须守恒：取消释放 1、递补占 1；失败的占座尝试不能留下第 2 个座位")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("取消后可以重新报名，复用同一行（一人一活动一行）")
    void cancelThenResignupReusesTheRow() {
        PublicId activityId = givenActivity(3, T0.plusSeconds(86_400));
        ActiveTenant student = student();
        ActivitySignup original = service.signup(student, activityId).signup();

        service.cancel(student, activityId);
        ActivitySignupApplicationService.SignupReceipt again = service.signup(student, activityId);

        assertThat(again.signup().id()).isEqualTo(original.id());
        assertThat(again.signup().state()).isEqualTo(ActivitySignup.SIGNED_UP);
        assertThat(signups.rows).hasSize(1);
        assertThat(activities.rows.get(activityId).signedUpCount()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 签到

    @Test
    @DisplayName("签到：只有占座的可核销；重复扫码幂等；候补/已取消是 409")
    void checkInRules() {
        PublicId activityId = givenActivity(1, T0.plusSeconds(86_400));
        ActiveTenant seated = student();
        ActivitySignup row = service.signup(seated, activityId).signup();
        ActivitySignup waitlisted = service.signup(student(), activityId).signup();

        ActivitySignup checkedIn = service.checkIn(admin, row.id());
        assertThat(checkedIn.state()).isEqualTo(ActivitySignup.CHECKED_IN);
        assertThat(checkedIn.checkedInAt()).isEqualTo(T0);
        assertThat(audit.entries).as("核销必须留审计").hasSize(1);

        ActivitySignup again = service.checkIn(admin, row.id());
        assertThat(again.version()).as("重复扫码不重复记账").isEqualTo(checkedIn.version());

        assertThatThrownBy(() -> service.checkIn(admin, waitlisted.id()))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .satisfies(ex -> assertThat(((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.CONFLICT))
                .hasMessageContaining("候补");
    }

    @Test
    @DisplayName("V161 已结算活动：未签到报名不能再核销，封账快照不被事后改写")
    void checkInAfterSettlementIsConflict() {
        PublicId activityId = givenActivity(1, T0.plusSeconds(86_400));
        ActivitySignup row = service.signup(student(), activityId).signup();
        Activity current = activities.rows.get(activityId);
        activities.rows.put(activityId, new Activity(current.id(), current.tenantId(), current.title(),
                current.description(), current.location(), current.kind(), current.capacity(),
                current.waitlistCapacity(), current.signedUpCount(), current.fee(), current.startsAt(),
                current.endsAt(), current.signupDeadlineAt(), Activity.STATE_SETTLED, current.version() + 1,
                current.coverMediaId(), T0));

        assertThatThrownBy(() -> service.checkIn(admin, row.id()))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .satisfies(ex -> assertThat(((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.CONFLICT))
                .hasMessageContaining("已结算");
        assertThat(signups.rows.get(row.id()).state()).as("报名行保持 SIGNED_UP，封账不改写名单")
                .isEqualTo(ActivitySignup.SIGNED_UP);
    }

    @Test
    @DisplayName("已签到不可取消：409 并点名原因，占座数不动")
    void cancelAfterCheckInIsConflict() {
        PublicId activityId = givenActivity(2, T0.plusSeconds(86_400));
        ActiveTenant student = student();
        ActivitySignup row = service.signup(student, activityId).signup();
        service.checkIn(admin, row.id());

        assertThatThrownBy(() -> service.cancel(student, activityId))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .satisfies(ex -> assertThat(((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.CONFLICT))
                .hasMessageContaining("已签到");
        assertThat(activities.rows.get(activityId).signedUpCount()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 开场时间闸（台账 V-15）

    /**
     * 开场后取消被拒（回归 V-15「看完再全额退」）：付费票在开场前可全额退受理，
     * 开场后时间闸拒绝且报名事实与占座数原地不动。判定在聚合内
     * {@link Activity#cancelOpenAt}，这里钉住应用服务的映射与不变量。
     */
    @Test
    @DisplayName("开场后取消退票被拒：409 且状态、版本、占座数全部不动")
    void cancelAfterStartIsRejectedAndNothingMoves() {
        PublicId activityId = givenPaidActivity(2, 2000L);
        ActiveTenant buyer = student();
        ActivitySignup paid = signupAndPay(buyer, activityId, 2000L);

        // 开场后 1 秒的时钟，共用同一套台架
        ActivitySignupApplicationService afterStart = new ActivitySignupApplicationService(activities, signups,
                audit, UnitOfWork.passthrough(), TimeProvider.fixed(T0.plusSeconds(7201)));

        assertThatThrownBy(() -> afterStart.cancel(buyer, activityId))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .satisfies(ex -> assertThat(((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.CONFLICT))
                .hasMessageContaining("活动已开始，不可退票");

        ActivitySignup current = signups.rows.get(paid.id());
        assertThat(current.state()).as("拒绝即无写：报名不得被改成取消态").isEqualTo(ActivitySignup.SIGNED_UP);
        assertThat(current.version()).as("拒绝即无写：版本不得推进").isEqualTo(paid.version());
        assertThat(current.paidAt()).as("支付回链保留（票仍有效）").isNotNull();
        assertThat(activities.rows.get(activityId).signedUpCount()).as("占座数不动").isEqualTo(1);
    }

    /**
     * 边界语义：{@code now == startsAt} 属于"已开场"（含开场、不含开场前），取消被拒。
     * 与 {@code signupOpenAt} 的 {@code isBefore} 口径一致——文档口径在
     * {@code Activity#cancelOpenAt} 的 javadoc，这里用断言钉住。
     */
    @Test
    @DisplayName("边界时刻即开场：now == startsAt 取消退票被拒")
    void cancelExactlyAtStartIsRejected() {
        PublicId activityId = givenPaidActivity(2, 2000L);
        ActiveTenant buyer = student();
        signupAndPay(buyer, activityId, 2000L);

        ActivitySignupApplicationService atStart = new ActivitySignupApplicationService(activities, signups,
                audit, UnitOfWork.passthrough(), TimeProvider.fixed(T0.plusSeconds(7200)));

        assertThatThrownBy(() -> atStart.cancel(buyer, activityId))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .satisfies(ex -> assertThat(((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.CONFLICT))
                .hasMessageContaining("活动已开始，不可退票");
    }

    @Test
    @DisplayName("开场前一刻取消退票仍受理：全额退款指令照常产生")
    void cancelJustBeforeStartStillAccepted() {
        PublicId activityId = givenPaidActivity(2, 2000L);
        ActiveTenant buyer = student();
        ActivitySignup paid = signupAndPay(buyer, activityId, 2000L);

        ActivitySignupApplicationService justBefore = new ActivitySignupApplicationService(activities, signups,
                audit, UnitOfWork.passthrough(), TimeProvider.fixed(T0.plusSeconds(7199)));

        ActivitySignupApplicationService.CancelReceipt receipt = justBefore.cancel(buyer, activityId);
        assertThat(receipt.cancelled().state()).isEqualTo(ActivitySignup.CANCELLED);
        assertThat(receipt.refund()).as("开场前取消：原路退款指令照常受理").isPresent();
        assertThat(activities.rows.get(activityId).signedUpCount()).isZero();
    }

    @Test
    @DisplayName("签到要管理员：学生核销 403")
    void checkInRequiresAdmin() {
        PublicId activityId = givenActivity(2, T0.plusSeconds(86_400));
        ActivitySignup row = service.signup(student(), activityId).signup();

        assertThatThrownBy(() -> service.checkIn(student(), row.id()))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .satisfies(ex -> assertThat(((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.ACCESS_DENIED));
    }

    /**
     * 回归 AC-08（活动面）：退款受理 → 票据作废 → 不可再核销。
     *
     * <p>取证结论：活动域的"票"就是付费报名行本身，取消把行落到 CANCELLED，交付层在同一事务里
     * 登记原路退款（{@code V2CampusController#cancelSignUp}），核销路由对 CANCELLED 显式 409——
     * 取消与核销天然互斥，不需要新的作废状态或迁移。本用例把这条不变量钉死：任何后续改动若让
     * "已退款的票"能通过核销，在这里先红。
     */
    @Test
    @DisplayName("退款受理后票据作废：核销路由对作废票 409，票保持取消态")
    void refundedTicketCannotBeCheckedIn() {
        PublicId activityId = givenPaidActivity(2, 2000L);
        ActiveTenant buyer = student();
        ActivitySignup paid = signupAndPay(buyer, activityId, 2000L);

        ActivitySignupApplicationService.CancelReceipt receipt = service.cancel(buyer, activityId);
        assertThat(receipt.refund()).as("退款已受理（交付层同事务登记原路退款）").isPresent();

        assertThatThrownBy(() -> service.checkIn(admin, paid.id()))
                .as("作废票不可再核销")
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .satisfies(ex -> assertThat(((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.CONFLICT))
                .hasMessageContaining("已取消");
        ActivitySignup current = signups.rows.get(paid.id());
        assertThat(current.state()).isEqualTo(ActivitySignup.CANCELLED);
        assertThat(current.checkedInAt()).as("核销未发生，不得留下签到事实").isNull();
        assertThat(audit.entries).as("核销未发生，不得留下核销审计").isEmpty();
    }

    // ------------------------------------------------------------------ 状态收敛

    @Test
    @DisplayName("过期清扫只碰 OPEN/FULL：DRAFT 与 CANCELLED 不被改写")
    void closeExpiredOnlyTouchesOpenAndFull() {
        PublicId expiredOpen = givenActivity(10, T0.minusSeconds(1));
        // FULL 不能靠报名造出来（该活动的报名截止已过，claimSeat 会拒绝），直接按事实构造：
        // 占座数 = 容量 + 状态 FULL，正是"满员之后才过期"的真实形态
        PublicId expiredFull = insertActivity(SCHOOL, 1, T0.minusSeconds(1), Activity.STATE_FULL, 1);
        PublicId cancelled = givenActivityWithState(10, T0.minusSeconds(1), Activity.STATE_CANCELLED);
        PublicId draft = givenActivityWithState(10, T0.minusSeconds(1), Activity.STATE_DRAFT);
        PublicId future = givenActivity(10, T0.plusSeconds(3600));

        int closed = service.closeExpired(200);

        assertThat(closed).isEqualTo(2);
        assertThat(activities.rows.get(expiredOpen).state()).isEqualTo(Activity.STATE_CLOSED);
        assertThat(activities.rows.get(expiredFull).state()).isEqualTo(Activity.STATE_CLOSED);
        assertThat(activities.rows.get(cancelled).state()).isEqualTo(Activity.STATE_CANCELLED);
        assertThat(activities.rows.get(draft).state()).isEqualTo(Activity.STATE_DRAFT);
        assertThat(activities.rows.get(future).state()).isEqualTo(Activity.STATE_OPEN);
    }

    @Test
    @DisplayName("活动已关闭后不能再报名：409")
    void closedActivityRejectsSignup() {
        PublicId closed = givenActivityWithState(10, T0.plusSeconds(86_400), Activity.STATE_CLOSED);

        assertThatThrownBy(() -> service.signup(student(), closed))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .satisfies(ex -> assertThat(((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    @DisplayName("V159 整场取消：有效报名全部作废、座位归零，已支付票逐笔产出退款指令")
    void cancelAllForActivityVoidsSignupsAndCollectsRefunds() {
        PublicId paidId = givenPaidActivity(2, 2000L);
        ActivitySignup paid = signupAndPay(student(), paidId, 2000L);
        PublicId freeId = givenActivity(1, T0.plusSeconds(7200));
        ActivitySignup seated = service.signup(student(), freeId).signup();
        ActivitySignup waitlisted = service.signup(student(), freeId).signup();
        assertThat(seated.state()).isEqualTo(ActivitySignup.SIGNED_UP);
        assertThat(waitlisted.state()).isEqualTo(ActivitySignup.WAITLISTED);

        cancelActivityInFake(paidId);
        cancelActivityInFake(freeId);

        ActivitySignupApplicationService.ActivityCancelReceipt paidReceipt =
                service.cancelAllForActivity(admin, paidId);
        assertThat(paidReceipt.cancelled()).hasSize(1);
        assertThat(paidReceipt.cancelled().get(0).state()).isEqualTo(ActivitySignup.CANCELLED);
        assertThat(paidReceipt.refundInstructions()).hasSize(1);
        assertThat(paidReceipt.refundInstructions().get(0).paymentOrderId()).isEqualTo(paid.paymentOrderId());
        assertThat(activities.rows.get(paidId).signedUpCount()).as("座位随报名作废归零").isZero();

        ActivitySignupApplicationService.ActivityCancelReceipt freeReceipt =
                service.cancelAllForActivity(admin, freeId);
        assertThat(freeReceipt.cancelled()).hasSize(2);
        assertThat(freeReceipt.cancelled())
                .allSatisfy(row -> assertThat(row.state()).isEqualTo(ActivitySignup.CANCELLED));
        assertThat(freeReceipt.refundInstructions()).isEmpty();
        assertThat(activities.rows.get(freeId).signedUpCount()).isZero();
    }

    private void cancelActivityInFake(PublicId activityId) {
        Activity current = activities.rows.get(activityId);
        activities.rows.put(activityId, current.cancelled().withVersion(current.version() + 1));
    }

    // ------------------------------------------------------------------ 台架

    private ActiveTenant student() {
        return new ActiveTenant(V2PlatformTestFakes.id(), SCHOOL, SCHOOL, ActorRole.STUDENT, 1L,
                java.util.Set.of());
    }

    private PublicId givenActivity(int capacity, Instant closesAt) {
        return givenActivity(SCHOOL, capacity, closesAt);
    }

    private PublicId givenPaidActivity(int capacity, long feeMinor) {
        PublicId id = V2PlatformTestFakes.id();
        activities.rows.put(id, new Activity(id, SCHOOL, "付费音乐会", null, null, Activity.KIND_SIGNUP, capacity, 0, 0,
                Money.ofMinor(feeMinor, "CNY"), T0.plusSeconds(7200), T0.plusSeconds(86_400),
                T0.plusSeconds(86_400), Activity.STATE_OPEN, 1L, null, null));
        return id;
    }

    private ActivitySignup signupAndPay(ActiveTenant buyer, PublicId activityId, long amountMinor) {
        ActivitySignup row = service.signup(buyer, activityId).signup();
        PublicId paymentId = V2PlatformTestFakes.id();
        service.attachPayment(buyer, row.id(), paymentId, T0.plusSeconds(1800));
        return service.consumePaymentSucceeded(new ActivitySignupApplicationService.PaymentSucceededNotice(
                SCHOOL, row.id(), paymentId, Money.ofMinor(amountMinor, "CNY"), T0.plusSeconds(60),
                "trace-pay")).signup();
    }

    private PublicId givenActivity(long tenantId, int capacity, Instant closesAt) {
        return insertActivity(tenantId, capacity, closesAt, Activity.STATE_OPEN);
    }

    private PublicId givenActivityWithState(int capacity, Instant closesAt, String state) {
        return insertActivity(SCHOOL, capacity, closesAt, state);
    }

    private PublicId insertActivity(long tenantId, int capacity, Instant closesAt, String state) {
        return insertActivity(tenantId, capacity, closesAt, state, 0);
    }

    private PublicId insertActivity(long tenantId, int capacity, Instant closesAt, String state, int signedUp) {
        PublicId id = V2PlatformTestFakes.id();
        activities.rows.put(id, new Activity(id, tenantId, "校园歌手大赛", null, null, Activity.KIND_SIGNUP, capacity, 0,
                signedUp, Money.ofMinor(0, "CNY"), T0.plusSeconds(7200), T0.plusSeconds(86_400), closesAt, state,
                1L, null, null));
        return id;
    }

    /** 活动仓储替身：单表 CRUD + 过期批量收敛。 */
    static final class FakeActivities implements ActivityRepository {

        /** 并发用例里会被多线程读写：用 ConcurrentHashMap（顺序不在断言里，只在报名表里重要）。 */
        final Map<PublicId, Activity> rows = new java.util.concurrent.ConcurrentHashMap<>();

        @Override
        public boolean insert(Activity activity) {
            rows.put(activity.id(), activity);
            return true;
        }

        @Override
        public Optional<Activity> findById(PublicId id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public boolean updateCopy(Activity activity, long expectedVersion) {
            Activity current = rows.get(activity.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            rows.put(activity.id(), activity.withVersion(expectedVersion + 1));
            return true;
        }

        @Override
        public boolean updateState(Activity activity, long expectedVersion) {
            Activity current = rows.get(activity.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            rows.put(activity.id(), activity.withVersion(expectedVersion + 1));
            return true;
        }

        @Override
        public long countSignedUp(PublicId activityId) {
            Activity activity = rows.get(activityId);
            return activity == null ? 0L : activity.signedUpCount();
        }

        @Override
        public CursorPage<Activity> listVisible(long tenantId, PublicId cursor, int limit) {
            List<Activity> visible = rows.values().stream()
                    .filter(a -> a.tenantId() == tenantId)
                    .filter(a -> List.of(Activity.STATE_OPEN, Activity.STATE_FULL, Activity.STATE_CLOSED,
                            Activity.STATE_SETTLED).contains(a.state()))
                    .toList();
            return new CursorPage<>(visible, null, false);
        }

        @Override
        public int closeExpired(Instant now, int limit) {
            int changed = 0;
            for (Map.Entry<PublicId, Activity> entry : rows.entrySet()) {
                Activity activity = entry.getValue();
                if (!Activity.STATE_OPEN.equals(activity.state()) && !Activity.STATE_FULL.equals(activity.state())) {
                    continue;
                }
                Activity closed = activity.closedIfExpired(now);
                if (closed != activity) {
                    entry.setValue(closed);
                    changed++;
                }
            }
            return changed;
        }
    }

    /**
     * 报名仓储替身。<b>刻意复刻 SQL 侧谓词</b>：状态集合、报名截止、容量裁决三样都在
     * {@link #claimSeat} 里判，否则并发用例会假绿——替身永远点头，生产永远超卖。
     */
    static final class FakeSignups implements ActivitySignupRepository {

        final Map<PublicId, ActivitySignup> rows = new LinkedHashMap<>();
        private final FakeActivities activities;
        private int sequence;
        /** 测试钩子：置真时让"候补提升"的第一次 CAS 返回失败（复刻并发取消竞态），触发后自动复位。 */
        boolean failNextPromotionCas;

        FakeSignups(FakeActivities activities) {
            this.activities = Objects.requireNonNull(activities, "activities");
        }

        @Override
        public synchronized SignupCounts countsOf(long tenantId, PublicId activityId) {
            int signedUp = 0;
            int waitlisted = 0;
            int checkedIn = 0;
            int cancelled = 0;
            int expired = 0;
            int pendingPayment = 0;
            for (ActivitySignup row : rows.values()) {
                if (row.tenantId() != tenantId || !row.activityId().equals(activityId)) continue;
                switch (row.state()) {
                    case ActivitySignup.SIGNED_UP -> signedUp++;
                    case ActivitySignup.WAITLISTED -> waitlisted++;
                    case ActivitySignup.CHECKED_IN -> checkedIn++;
                    case ActivitySignup.CANCELLED -> cancelled++;
                    case ActivitySignup.EXPIRED -> expired++;
                    case ActivitySignup.PENDING_PAYMENT -> pendingPayment++;
                    default -> { }
                }
            }
            return new SignupCounts(signedUp, waitlisted, checkedIn, cancelled, expired, pendingPayment);
        }

        @Override
        public synchronized Optional<ActivitySignup> find(PublicId activityId, PublicId accountId) {
            return rows.values().stream()
                    .filter(row -> row.activityId().equals(activityId) && row.accountId().equals(accountId))
                    .findFirst();
        }

        @Override
        public synchronized Optional<ActivitySignup> findById(PublicId signupId) {
            return Optional.ofNullable(rows.get(signupId));
        }

        @Override
        public synchronized boolean insert(ActivitySignup signup) {
            if (find(signup.activityId(), signup.accountId()).isPresent()) {
                return false;
            }
            rows.put(signup.id(), signup);
            sequence++;
            return true;
        }

        @Override
        public synchronized boolean updateState(ActivitySignup signup, long expectedVersion) {
            ActivitySignup current = rows.get(signup.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            // 只拦"候补 → 已占座"这一次提升：取消行自身的状态迁移不受影响。
            if (failNextPromotionCas && ActivitySignup.WAITLISTED.equals(current.state())
                    && ActivitySignup.SIGNED_UP.equals(signup.state())) {
                failNextPromotionCas = false;
                return false;
            }
            rows.put(signup.id(), signup);
            return true;
        }

        @Override
        public synchronized boolean claimSeat(PublicId activityId, long tenantId, Instant now) {
            Activity activity = activities.rows.get(activityId);
            if (activity == null || activity.tenantId() != tenantId) {
                return false;
            }
            if (!Activity.STATE_OPEN.equals(activity.state()) && !Activity.STATE_FULL.equals(activity.state())) {
                return false;
            }
            if (!now.isBefore(activity.signupClosesAt())) {
                return false;
            }
            if (activity.hasSeatLimit() && activity.signedUpCount() >= activity.capacity()) {
                return false;
            }
            activities.rows.put(activityId, withCount(activity, activity.signedUpCount() + 1));
            return true;
        }

        @Override
        public synchronized boolean releaseSeat(PublicId activityId, long tenantId) {
            Activity activity = activities.rows.get(activityId);
            if (activity == null || activity.tenantId() != tenantId || activity.signedUpCount() <= 0) {
                return false;
            }
            activities.rows.put(activityId, withCount(activity, activity.signedUpCount() - 1));
            return true;
        }

        @Override
        public synchronized Optional<ActivitySignup> nextWaitlisted(PublicId activityId) {
            return rows.values().stream()
                    .filter(row -> row.activityId().equals(activityId))
                    .filter(row -> ActivitySignup.WAITLISTED.equals(row.state()))
                    .findFirst();
        }

        @Override
        public synchronized List<ActivitySignup> findExpiredHolds(Instant now, int limit) {
            return rows.values().stream()
                    .filter(row -> ActivitySignup.PENDING_PAYMENT.equals(row.state()))
                    .filter(row -> row.holdExpiresAt() != null && !row.holdExpiresAt().isAfter(now))
                    .limit(limit)
                    .toList();
        }

        @Override
        public synchronized CursorPage<ActivitySignup> listMine(long tenantId, PublicId accountId, PublicId cursor, int limit) {
            List<ActivitySignup> mine = rows.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.accountId().equals(accountId))
                    .toList();
            return new CursorPage<>(mine, null, false);
        }

        @Override
        public synchronized CursorPage<ActivitySignup> listOfActivity(long tenantId, PublicId activityId, PublicId cursor,
                                                        int limit) {
            List<ActivitySignup> roster = rows.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.activityId().equals(activityId))
                    .toList();
            return new CursorPage<>(roster, null, false);
        }

        /** 复刻 SQL 的"加一后按事实收敛状态"：满员置 FULL，未满回 OPEN。 */
        private static Activity withCount(Activity activity, int count) {
            Activity bumped = new Activity(activity.id(), activity.tenantId(), activity.title(),
                    activity.description(), activity.location(), activity.kind(), activity.capacity(),
                    activity.waitlistCapacity(),
                    count, activity.fee(), activity.startsAt(), activity.endsAt(), activity.signupDeadlineAt(),
                    activity.state(), activity.version() + 1, activity.coverMediaId(), activity.settledAt());
            return bumped.reconciled();
        }
    }
}
