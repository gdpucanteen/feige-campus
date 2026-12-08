package com.feige.v2.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.identity.domain.GrowthReward;
import com.feige.v2.identity.domain.RewardRedemption;
import com.feige.v2.identity.domain.TaskClaim;
import com.feige.v2.identity.port.GrowthRepository;
import com.feige.v2.identity.port.RewardRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * V135 积分兑换验收。最值钱的五条：
 * <ol>
 *   <li><b>扣分与占库存必须同生同死</b>——兑换成功只扣一次分、只占一件库存；
 *       幂等重放（同一把 Idempotency-Key）返回首次那张凭证，既不重复扣分也不重复占库存；</li>
 *   <li><b>限购与售罄是真裁决</b>——不是"预读看着像"：fake 完整复刻了生产 SQL 的条件谓词
 *       （状态、窗口、{@code stock_used < stock_total}、锁在前计数在后），
 *       否则用例会变成"替身永远点头、生产永远超发"的假绿；</li>
 *   <li><b>{@code stockTotal = null} 是不限量</b>，不是零库存（与活动 capacity=0 同语义）；</li>
 *   <li><b>撤销必须还库存并退分</b>，已核销的撤不掉（东西已经给出去）；</li>
 *   <li><b>跨校与不存在的码同口径 404</b>——不泄露别校有没有这一行。</li>
 * </ol>
 */
@DisplayName("积分兑换：扣分占库存同事务、限购售罄真裁决、核销与撤销退分")
class RewardRedemptionTest {

    private static final Instant T0 = Instant.parse("2026-10-31T00:00:00Z");
    private static final long SCHOOL = 101L;
    private static final long OTHER_SCHOOL = 202L;
    private static final String KEY = "reward-key-0001";

    private FakeRewards rewards;
    private FakeLedger ledger;
    private RewardApplicationService service;
    private PublicId account;

    @BeforeEach
    void setUp() {
        rewards = new FakeRewards();
        ledger = new FakeLedger();
        // 内存台架：无真实事务边界（passthrough 只允许出现在测试台，生产必须装配 JooqUnitOfWork）
        service = new RewardApplicationService(rewards, new GrowthApplicationService(ledger),
                UnitOfWork.passthrough(), TimeProvider.fixed(T0));
        account = PublicId.random();
    }

    // ------------------------------------------------------------------ 兑换成功形状

    @Test
    @DisplayName("兑换成功：占一件库存、扣一次分、回执带 8 位核销码与兑换后余额")
    void redeemTakesOneUnitAndOneDeduction() {
        PublicId rewardId = givenReward("COFFEE", 300, 10, 1);

        RewardApplicationService.RedeemResult result = service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "coffee", KEY);

        assertThat(result.replayed()).isFalse();
        assertThat(result.redemption().costPoints()).isEqualTo(300);
        assertThat(result.redemption().claimCode()).matches("[0-9A-HJKMNP-TV-Z]{8}");
        assertThat(result.redemption().state()).isEqualTo(RewardRedemption.REDEEMED);
        assertThat(result.remainingPoints()).isEqualTo(700L);
        assertThat(ledger.balanceOf(account)).as("只扣一次分").isEqualTo(700L);
        assertThat(ledger.awards).hasSize(1);
        assertThat(ledger.awards.get(0)).containsExactly("REDEEM", "-300", account.value());
        assertThat(rewards.catalog.get(rewardId).stockUsed()).as("只占一件").isEqualTo(1);
        assertThat(rewards.catalog.get(rewardId).remainingStock()).isEqualTo(9);
    }

    @Test
    @DisplayName("幂等重放：同一把键第二次返回首次那张凭证，不重复扣分也不重复占库存")
    void sameIdempotencyKeyReplaysFirstRedemption() {
        PublicId rewardId = givenReward("COFFEE", 300, 10, 5);

        RewardApplicationService.RedeemResult first = service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "COFFEE", KEY);
        RewardApplicationService.RedeemResult second = service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "COFFEE", KEY);

        assertThat(second.replayed()).isTrue();
        assertThat(second.redemption().id()).isEqualTo(first.redemption().id());
        assertThat(ledger.balanceOf(account)).as("两次调用只扣一次分").isEqualTo(700L);
        assertThat(rewards.catalog.get(rewardId).stockUsed()).as("两次调用只占一件库存").isEqualTo(1);
    }

    @Test
    @DisplayName("换一把键是新的兑换：受每人限兑裁决，不受幂等键保护")
    void anotherKeyIsANewRedemptionUpToTheLimit() {
        PublicId rewardId = givenReward("COFFEE", 300, 10, 2);

        service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "COFFEE", "reward-key-0001");
        service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "COFFEE", "reward-key-0002");

        assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "COFFEE", "reward-key-0003"))
                .isInstanceOf(V2Exception.class)
                .extracting(RewardRedemptionTest::codeOf)
                .isEqualTo(ErrorCode.QUOTA_EXCEEDED);
        assertThat(rewards.catalog.get(rewardId).stockUsed()).isEqualTo(2);
    }

    @Test
    @DisplayName("不限量（stockTotal=null）不是零库存：不限次时人人都兑得到")
    void unlimitedStockNeverReportsSoldOut() {
        PublicId rewardId = givenReward("STICKER", 50, null, 50);

        for (int i = 1; i <= 30; i++) {
            service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), "STICKER", "sticker-key-" + i);
        }

        assertThat(rewards.catalog.get(rewardId).stockUsed()).isEqualTo(30);
        assertThat(rewards.catalog.get(rewardId).remainingStock()).as("不限量没有「剩余」概念").isNull();
    }

    // ------------------------------------------------------------------ 拒绝口径

    @Test
    @DisplayName("库存卖完：409 且不落凭证、不扣分")
    void soldOutRejectsBeforeAnyRedemptionRow() {
        PublicId rewardId = givenReward("LASTBAG", 300, 1, 5);
        service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), "LASTBAG", "bag-key-00000001");

        assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "LASTBAG", KEY))
                .isInstanceOf(V2Exception.class)
                .extracting(RewardRedemptionTest::codeOf)
                .isEqualTo(ErrorCode.CONFLICT);
        assertThat(rewards.catalog.get(rewardId).stockUsed()).as("抢不到就不占").isEqualTo(1);
        assertThat(ledger.balanceOf(account)).as("抢不到就不扣分").isEqualTo(1_000L);
        assertThat(rewards.redemptions).hasSize(1);
    }

    @Test
    @DisplayName("积分不足：409 点名还差多少分，不占库存")
    void insufficientPointsNamesTheGap() {
        PublicId rewardId = givenReward("BICYCLE", 5_000, 3, 1);
        ledger.seed = 1_200;

        assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "BICYCLE", KEY))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("还差 3800 分");
        assertThat(rewards.catalog.get(rewardId).stockUsed()).isZero();
    }

    @Test
    @DisplayName("下架/未开兑/已过期各自 409 并点名原因；未知码与别校码同口径 404")
    void closedWindowAndForeignTenantAreDistinct() {
        PublicId closed = givenReward("CLOSED", 10, 5, 1, GrowthReward.CLOSED);
        PublicId notStarted = insert(new GrowthReward(PublicId.random(), SCHOOL, "FUTURE", "还没开兑", null, 10,
                5, 0, 1, T0.plusSeconds(3600), null, GrowthReward.ACTIVE, T0, T0, 1L));
        PublicId expired = insert(new GrowthReward(PublicId.random(), SCHOOL, "OVER", "已过期", null, 10,
                5, 0, 1, null, T0.minusSeconds(1), GrowthReward.ACTIVE, T0, T0, 1L));
        PublicId foreign = insert(new GrowthReward(PublicId.random(), OTHER_SCHOOL, "OTHERS", "别校的奖励", null,
                10, 5, 0, 1, null, null, GrowthReward.ACTIVE, T0, T0, 1L));

        assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "CLOSED", KEY))
                .hasMessageContaining("已下架");
        assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "FUTURE", KEY))
                .hasMessageContaining("尚未开兑");
        assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "OVER", KEY))
                .hasMessageContaining("已过期");
        for (String code : List.of("NOSUCH", "OTHERS")) {
            assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), code, KEY))
                    .isInstanceOf(V2Exception.class)
                    .extracting(RewardRedemptionTest::codeOf)
                    .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        }
        assertThat(rewards.catalog.get(closed).stockUsed()).isZero();
        assertThat(rewards.catalog.get(notStarted).stockUsed()).isZero();
        assertThat(rewards.catalog.get(expired).stockUsed()).isZero();
        assertThat(rewards.catalog.get(foreign).stockUsed()).isZero();
    }

    @Test
    @DisplayName("缺幂等键 / 幂等键形态非法：400，不产生任何写")
    void missingOrMalformedIdempotencyKeyIsRejected() {
        givenReward("COFFEE", 300, 10, 1);

        assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "COFFEE", null))
                .isInstanceOf(V2Exception.class)
                .extracting(RewardRedemptionTest::codeOf)
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "COFFEE", "短"))
                .isInstanceOf(V2Exception.class)
                .extracting(RewardRedemptionTest::codeOf)
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(rewards.redemptions).isEmpty();
    }

    // ------------------------------------------------------------------ 核销与撤销

    @Test
    @DisplayName("按核销码核销：只有本人这张单变成 FULFILLED 并记操作人；重复核销幂等")
    void fulfillMarksVoucherAndIsIdempotent() {
        givenReward("COFFEE", 300, 10, 1);
        PublicId operator = PublicId.random();
        RewardApplicationService.RedeemResult result = service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "COFFEE", KEY);
        String claim = result.redemption().claimCode();

        RewardApplicationService.RedemptionView fulfilled = service.fulfill(SCHOOL, operator, claim);

        assertThat(fulfilled.state()).isEqualTo(RewardRedemption.FULFILLED);
        assertThat(fulfilled.fulfilledAt()).isEqualTo(T0);
        RewardApplicationService.RedemptionView again = service.fulfill(SCHOOL, operator, claim);
        assertThat(again.id()).isEqualTo(fulfilled.id());

        assertThatThrownBy(() -> service.fulfill(SCHOOL, operator, "ZZZZZZZZ"))
                .isInstanceOf(V2Exception.class)
                .extracting(RewardRedemptionTest::codeOf)
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("核销码输入归一：小写与易混字符（I/L→1、O→0）都指向同一张单")
    void claimCodeInputIsNormalized() {
        givenReward("COFFEE", 300, 10, 1);
        String claim = service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "COFFEE", KEY).redemption().claimCode();
        String sloppy = ("  " + claim + "  ").replace('1', 'I').replace('0', 'O').toLowerCase();

        assertThat(service.fulfill(SCHOOL, PublicId.random(), sloppy).claimCode()).isEqualTo(claim);
    }

    @Test
    @DisplayName("撤销：还一件库存并退分；重复撤销幂等；已核销撤不掉")
    void cancelReturnsStockAndPoints() {
        PublicId rewardId = givenReward("COFFEE", 300, 10, 1);
        RewardApplicationService.RedeemResult result = service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "COFFEE", KEY);
        PublicId redemptionId = PublicId.parse(result.redemption().id());

        RewardApplicationService.RedemptionView cancelled = service.cancel(SCHOOL, redemptionId);

        assertThat(cancelled.state()).isEqualTo(RewardRedemption.CANCELLED);
        assertThat(rewards.catalog.get(rewardId).stockUsed()).as("库存还回去").isZero();
        assertThat(ledger.balanceOf(account)).as("积分退回来").isEqualTo(1_000L);
        assertThat(ledger.awards).hasSize(2);
        assertThat(ledger.awards.get(1)).containsExactly("REDEEM_REFUND", "300", account.value());
        assertThat(service.cancel(SCHOOL, redemptionId).state()).isEqualTo(RewardRedemption.CANCELLED);

        PublicId second = PublicId.parse(
                service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "COFFEE", "reward-key-0009").redemption().id());
        service.fulfill(SCHOOL, PublicId.random(), claimCodeOf(second));
        assertThatThrownBy(() -> service.cancel(SCHOOL, second))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("已核销");
    }

    @Test
    @DisplayName("撤销后额度让出来：同一人可再兑一次（未撤销行才占额度）")
    void cancelledRedemptionFreesTheQuota() {
        PublicId rewardId = givenReward("COFFEE", 300, 10, 1);
        PublicId first = PublicId.parse(service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "COFFEE", KEY).redemption().id());
        service.cancel(SCHOOL, first);

        PublicId again = PublicId.parse(service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "COFFEE", "reward-key-0002")
                .redemption().id());

        assertThat(rewards.catalog.get(rewardId).stockUsed()).isEqualTo(1);
        assertThat(again).isNotEqualTo(first);
    }

    // ------------------------------------------------------------------ 目录视图

    @Test
    @DisplayName("目录只出此刻可兑的行，并带我的余额/已兑次数/买不买得起")
    void catalogIsMyViewNotTheWholeTable() {
        insert(new GrowthReward(PublicId.random(), SCHOOL, "MUG", "马克杯", "到店自取", 400,
                5, 0, 1, null, null, GrowthReward.ACTIVE, T0, T0, 1L));
        PublicId unlimitedId = insert(new GrowthReward(PublicId.random(), SCHOOL, "LIMITED", "不限量贴纸", null, 50,
                null, 0, 3, null, null, GrowthReward.ACTIVE, T0, T0, 1L));
        insert(new GrowthReward(PublicId.random(), SCHOOL, "PRICEY", "自行车", null, 9_999,
                1, 0, 1, null, null, GrowthReward.ACTIVE, T0, T0, 1L));
        insert(new GrowthReward(PublicId.random(), SCHOOL, "GONE", "已下架", null, 10,
                1, 1, 1, null, null, GrowthReward.CLOSED, T0, T0, 1L));
        insert(new GrowthReward(PublicId.random(), OTHER_SCHOOL, "OTHERS", "别校的", null, 10,
                1, 0, 1, null, null, GrowthReward.ACTIVE, T0, T0, 1L));
        service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "MUG", KEY);

        RewardApplicationService.CatalogView view = service.catalog(SCHOOL, account);

        assertThat(view.availablePoints()).isEqualTo(600L);
        assertThat(view.rewards()).extracting(RewardApplicationService.RewardView::code)
                .containsExactly("MUG", "LIMITED", "PRICEY");
        RewardApplicationService.RewardView mug = view.rewards().get(0);
        assertThat(mug.stockRemaining()).isEqualTo(4);
        assertThat(mug.usedByMe()).isEqualTo(1);
        assertThat(mug.affordable()).isTrue();
        assertThat(view.rewards().get(1).stockRemaining())
                .as("不限量下发 null，页面据此显示「不限量」而不是「剩 0 件」").isNull();
        assertThat(view.rewards().get(2).affordable()).as("余额不够的行如实标不可兑").isFalse();
        assertThat(rewards.catalog.get(unlimitedId).stockUsed()).isZero();
    }

    @Test
    @DisplayName("我的兑换：游标翻页不重复不漏，且只出本人本校的行")
    void minePagesWithoutDuplicatesOrLeaks() {
        ledger.seed = 10_000;
        givenReward("COFFEE", 300, 10, 10);
        List<String> mine = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            mine.add(service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "COFFEE", "mine-key-" + i).redemption().id());
        }
        String foreign = service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), "COFFEE", "mine-key-others")
                .redemption().id();

        List<String> read = new ArrayList<>();
        RewardApplicationService.RedemptionPage first = service.mine(SCHOOL, account, null, 2);
        assertThat(first.hasMore()).isTrue();
        first.items().forEach(row -> read.add(row.id()));
        RewardApplicationService.RedemptionPage second =
                service.mine(SCHOOL, account, PublicId.parse(first.nextCursor()), 2);
        second.items().forEach(row -> read.add(row.id()));

        assertThat(read).hasSize(3).containsExactlyInAnyOrderElementsOf(mine);
        assertThat(read).doesNotContain(foreign);
        assertThat(second.hasMore()).isFalse();
    }

    // ------------------------------------------------------------------ 管理端

    @Test
    @DisplayName("建目录：同校同码唯一（重复 409）；跨校同码互不干涉")
    void catalogCodeIsUniquePerSchool() {
        service.createReward(SCHOOL, "mug", "马克杯", null, 400, 5, 1, null, null, null);

        assertThatThrownBy(() -> service.createReward(SCHOOL, "MUG", "再来一个", null, 400, 5, 1, null, null, null))
                .isInstanceOf(V2Exception.class)
                .extracting(RewardRedemptionTest::codeOf)
                .isEqualTo(ErrorCode.CONFLICT);
        service.createReward(OTHER_SCHOOL, "MUG", "别校的马克杯", null, 400, 5, 1, null, null, null);
        assertThat(rewards.catalog).hasSize(2);
    }

    @Test
    @DisplayName("改目录：库存不能降到已兑数量以下；不限量要显式表态；缺席=不改")
    void updateRespectsSoldUnitsAndExplicitUnlimited() {
        PublicId rewardId = givenReward("COFFEE", 300, 3, 1);
        service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "COFFEE", KEY);

        assertThatThrownBy(() -> service.updateReward(SCHOOL, rewardId, null, null, null, 0, null, null, null, null, null))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("已兑 1 件");

        RewardApplicationService.RewardAdminView kept =
                service.updateReward(SCHOOL, rewardId, null, null, null, null, null, null, null, null, null);
        assertThat(kept.stockTotal()).as("缺席不改库存").isEqualTo(3);
        assertThat(kept.costPoints()).isEqualTo(300);

        RewardApplicationService.RewardAdminView unlimited =
                service.updateReward(SCHOOL, rewardId, null, null, null, null, Boolean.TRUE, null, null, null, null);
        assertThat(unlimited.stockTotal()).as("显式 stockUnlimited 才清库存").isNull();

        RewardApplicationService.RewardAdminView offShelf =
                service.updateReward(SCHOOL, rewardId, null, null, null, null, null, null, null, null,
                        GrowthReward.CLOSED);
        assertThat(offShelf.state()).isEqualTo(GrowthReward.CLOSED);
        assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "COFFEE", "reward-key-0002"))
                .hasMessageContaining("已下架");
    }

    @Test
    @DisplayName("管理端兑换队列：全校可见、按状态收窄，且不改写快照")
    void adminRedemptionsFilterByState() {
        ledger.seed = 5_000;
        givenReward("COFFEE", 300, 10, 10);
        givenReward("MUG", 400, 10, 10);
        PublicId coffeeAccount = PublicId.random();
        RewardApplicationService.RedemptionView pending =
                service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, coffeeAccount), "COFFEE", "adm-key-0001").redemption();
        service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, coffeeAccount), "MUG", "adm-key-0002");
        service.fulfill(SCHOOL, PublicId.random(), pending.claimCode());

        assertThat(service.adminRedemptions(SCHOOL, null, 20, null).items()).hasSize(2);
        assertThat(service.adminRedemptions(SCHOOL, null, 20, RewardRedemption.FULFILLED).items())
                .extracting(RewardApplicationService.RedemptionView::rewardCode)
                .containsExactly("COFFEE");
        assertThatThrownBy(() -> service.adminRedemptions(SCHOOL, null, 20, "NOPE"))
                .isInstanceOf(V2Exception.class)
                .extracting(RewardRedemptionTest::codeOf)
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        // 已撤销的凭证核不掉：柜台不能凭一张已经退分的单子发货
        PublicId cancelled = PublicId.parse(
                service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "MUG", "adm-key-0003").redemption().id());
        String cancelledClaim = rewards.redemptions.get(cancelled).claimCode();
        service.cancel(SCHOOL, cancelled);
        assertThatThrownBy(() -> service.fulfill(SCHOOL, PublicId.random(), cancelledClaim))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("已撤销");
    }

    // ------------------------------------------------------------------ 台架

    private String claimCodeOf(PublicId redemptionId) {
        return rewards.redemptions.get(redemptionId).claimCode();
    }

    private PublicId givenReward(String code, int costPoints, Integer stockTotal, int perAccountLimit) {
        return givenReward(code, costPoints, stockTotal, perAccountLimit, GrowthReward.ACTIVE);
    }

    private PublicId givenReward(String code, int costPoints, Integer stockTotal, int perAccountLimit, String state) {
        PublicId id = PublicId.random();
        rewards.catalog.put(id, new GrowthReward(id, SCHOOL, code, "奖励 " + code, null, costPoints,
                stockTotal, 0, perAccountLimit, null, null, state, T0, T0, 1L));
        return id;
    }

    private PublicId insert(GrowthReward reward) {
        rewards.catalog.put(reward.id(), reward);
        return reward.id();
    }

    /** 把 V2Exception 的错误码抽出来，让断言点名字码而不是只比文案。 */
    private static ErrorCode codeOf(Throwable throwable) {
        return ((V2Exception) throwable).errorCode();
    }

    /**
     * 目录 + 兑换事实的内存台架。
     *
     * <p>刻意复刻生产的谓词：库存自增带"状态 + 窗口 + {@code stock_used < stock_total}"三重条件，
     * 限购计数必须在 {@link #lockForRedeem} 之后调用（否则本 fake 直接抛），
     * 唯一键（同校同码 / 同人同键 / 核销码）撞键返回 false。
     */
    static final class FakeRewards implements RewardRepository {

        final Map<PublicId, GrowthReward> catalog = new LinkedHashMap<>();
        final Map<PublicId, RewardRedemption> redemptions = new LinkedHashMap<>();
        final AtomicInteger locks = new AtomicInteger();
        private boolean lockHeld;

        @Override
        public Optional<GrowthReward> findByCode(long tenantId, String code) {
            return catalog.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.code().equals(code))
                    .findFirst();
        }

        @Override
        public Optional<GrowthReward> findById(long tenantId, PublicId id) {
            GrowthReward row = catalog.get(id);
            return row != null && row.tenantId() == tenantId ? Optional.of(row) : Optional.empty();
        }

        @Override
        public List<GrowthReward> listOpenFor(long tenantId, Instant now, int limit) {
            return catalog.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.openFor(now))
                    .limit(limit)
                    .toList();
        }

        @Override
        public CursorPage<GrowthReward> pageCatalog(long tenantId, String state, PublicId cursor, int limit) {
            List<GrowthReward> rows = catalog.values().stream()
                    .filter(row -> row.tenantId() == tenantId)
                    .filter(row -> state == null || row.state().equals(state))
                    .sorted((left, right) -> right.id().value().compareTo(left.id().value()))
                    .filter(row -> cursor == null || row.id().value().compareTo(cursor.value()) < 0)
                    .limit(limit)
                    .toList();
            return new CursorPage<>(rows, null, false);
        }

        @Override
        public boolean insertReward(GrowthReward reward) {
            boolean clash = catalog.values().stream()
                    .anyMatch(row -> row.tenantId() == reward.tenantId() && row.code().equals(reward.code()));
            if (clash) {
                return false;
            }
            catalog.put(reward.id(), reward);
            return true;
        }

        @Override
        public boolean updateReward(GrowthReward reward, long expectedVersion) {
            GrowthReward current = catalog.get(reward.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            catalog.put(reward.id(), reward);
            return true;
        }

        @Override
        public boolean lockForRedeem(long tenantId, PublicId rewardId) {
            if (!findById(tenantId, rewardId).isPresent()) {
                return false;
            }
            lockHeld = true;
            locks.incrementAndGet();
            return true;
        }

        @Override
        public int countQuotaUsed(long tenantId, PublicId accountId, PublicId rewardId) {
            requireLock();
            return (int) redemptions.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.accountId().equals(accountId)
                            && row.rewardId().equals(rewardId) && row.occupiesQuota())
                    .count();
        }

        @Override
        public boolean claimStock(PublicId rewardId, long tenantId, Instant now) {
            requireLock();
            GrowthReward row = catalog.get(rewardId);
            if (row == null || row.tenantId() != tenantId || !row.openFor(now)) {
                return false;
            }
            if (row.stockTotal() != null && row.stockUsed() >= row.stockTotal()) {
                return false;
            }
            catalog.put(rewardId, row.withStockClaimed(now));
            return true;
        }

        @Override
        public boolean releaseStock(PublicId rewardId, long tenantId, Instant now) {
            GrowthReward row = catalog.get(rewardId);
            if (row == null || row.tenantId() != tenantId || row.stockUsed() <= 0) {
                return false;
            }
            catalog.put(rewardId, row.withStockReleased(now));
            return true;
        }

        @Override
        public boolean insertRedemption(RewardRedemption redemption) {
            boolean idemClash = redemptions.values().stream().anyMatch(row ->
                    row.accountId().equals(redemption.accountId()) && row.idemKey().equals(redemption.idemKey()));
            boolean claimClash = redemptions.values().stream()
                    .anyMatch(row -> row.claimCode().equals(redemption.claimCode()));
            if (idemClash || claimClash) {
                return false;
            }
            redemptions.put(redemption.id(), redemption);
            return true;
        }

        @Override
        public boolean updateRedemption(RewardRedemption redemption, long expectedVersion) {
            RewardRedemption current = redemptions.get(redemption.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            redemptions.put(redemption.id(), redemption);
            return true;
        }

        @Override
        public Optional<RewardRedemption> findRedemptionByIdem(long tenantId, PublicId accountId, String idemKey) {
            return redemptions.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.accountId().equals(accountId)
                            && row.idemKey().equals(idemKey))
                    .findFirst();
        }

        @Override
        public Optional<RewardRedemption> findRedemptionById(long tenantId, PublicId id) {
            RewardRedemption row = redemptions.get(id);
            return row != null && row.tenantId() == tenantId ? Optional.of(row) : Optional.empty();
        }

        @Override
        public Optional<RewardRedemption> findRedemptionByClaimCode(long tenantId, String claimCode) {
            return redemptions.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.claimCode().equals(claimCode))
                    .findFirst();
        }

        @Override
        public CursorPage<RewardRedemption> pageRedemptions(long tenantId, PublicId accountId, String state,
                                                            PublicId cursor, int limit) {
            List<RewardRedemption> matched = redemptions.values().stream()
                    .filter(row -> row.tenantId() == tenantId)
                    .filter(row -> accountId == null || row.accountId().equals(accountId))
                    .filter(row -> state == null || row.state().equals(state))
                    .sorted((left, right) -> right.id().value().compareTo(left.id().value()))
                    .toList();
            List<RewardRedemption> window = matched.stream()
                    .filter(row -> cursor == null || row.id().value().compareTo(cursor.value()) < 0)
                    .limit(limit + 1)
                    .toList();
            boolean hasMore = window.size() > limit;
            List<RewardRedemption> items = hasMore ? window.subList(0, limit) : window;
            String next = hasMore ? items.get(items.size() - 1).id().value().toString() : null;
            return new CursorPage<>(items, next, hasMore);
        }

        @Override
        public Map<PublicId, Integer> quotaUsedBy(long tenantId, PublicId accountId) {
            Map<PublicId, Integer> used = new LinkedHashMap<>();
            redemptions.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.accountId().equals(accountId)
                            && row.occupiesQuota())
                    .forEach(row -> used.merge(row.rewardId(), 1, Integer::sum));
            return used;
        }

        private void requireLock() {
            if (!lockHeld) {
                throw new IllegalStateException("限购计数与库存裁决必须在行锁之后（与生产 FOR UPDATE 同序）");
            }
        }
    }

    /** 积分账本台架：余额按账号分（积分是账号级事实）、流水、以及"余额足够才扣"的那条谓词。 */
    static final class FakeLedger implements GrowthRepository {

        /** 新账号的起始余额（每个账号第一次被读到时按此入账）。 */
        long seed = 1_000;
        final Map<PublicId, Long> balances = new LinkedHashMap<>();
        final List<String[]> awards = new ArrayList<>();

        long balanceOf(PublicId accountId) {
            return balances.getOrDefault(accountId, seed);
        }

        @Override
        public PointsView findPoints(PublicId accountId) {
            return new PointsView(balanceOf(accountId), LocalDateTime.ofInstant(T0, ZoneOffset.UTC));
        }

        @Override
        public void applyPointsDelta(PublicId accountId, long delta, String reason, String refType) {
            balances.put(accountId, balanceOf(accountId) + delta);
            awards.add(new String[]{reason, String.valueOf(delta), accountId.value()});
        }

        @Override
        public boolean deductPointsIfSufficient(PublicId accountId, long cost, String reason, String refType) {
            if (balanceOf(accountId) < cost) {
                return false;
            }
            balances.put(accountId, balanceOf(accountId) - cost);
            awards.add(new String[]{reason, String.valueOf(-cost), accountId.value()});
            return true;
        }

        @Override
        public PointsLogPage listPointsLog(PublicId accountId, UUID cursor, int limit) {
            return new PointsLogPage(List.of(), null, false);
        }

        @Override
        public long countPointsLog(PublicId accountId, List<String> reasons, Instant fromInclusive,
                                   Instant toExclusive) {
            return 0L;
        }

        @Override
        public long countByRef(PublicId accountId, String reason, String refType) {
            return 0L;
        }

        public Optional<SignInRow> latestSignIn(PublicId accountId) {
            return Optional.empty();
        }

        @Override
        public boolean insertSignIn(PublicId accountId, LocalDate signDate, int streakDays, int pointsEarned) {
            return false;
        }

        @Override
        public List<SignInRow> recentSignIns(PublicId accountId, int limit) {
            return List.of();
        }

        /** 未被本用例使用，仅为满足端口形状。 */
        @SuppressWarnings("unused")
        private static TaskClaim unusedClaim() {
            return null;
        }
    }
}
