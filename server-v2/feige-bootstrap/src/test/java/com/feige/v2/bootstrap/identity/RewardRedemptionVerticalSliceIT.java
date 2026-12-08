package com.feige.v2.bootstrap.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import com.feige.v2.identity.application.GrowthApplicationService;
import com.feige.v2.identity.application.RewardApplicationService;
import com.feige.v2.identity.domain.GrowthReward;
import com.feige.v2.identity.domain.RewardRedemption;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.identity.JooqGrowthRepository;
import com.feige.v2.infrastructure.db.identity.JooqRewardRepository;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 积分兑换商城（V135）的真库竖切片。
 *
 * <p>内存替身能证规则，证不了物理事实。这一支要钉的是四件只在 MySQL 上才成立的事：
 * <ol>
 *   <li><b>四步写同事务</b>：占库存、落凭证、扣汇总、写流水要么全落要么全无——
 *       用"动作成功后、提交前抛"的装饰器逼出回滚，任何一张表留下残行都是资金口径事故；</li>
 *   <li><b>库存的裁决是一条条件 UPDATE</b>：8 个账号抢 3 件库存，恰好 3 人成功、
 *       {@code stock_used} 恰好等于 3、扣分总额恰好等于 3×单价。应用层先读后判会超发，
 *       替身演不出来（替身里没有第二个事务）；</li>
 *   <li><b>幂等键与每人限兑都靠唯一键兜底</b>：同一把 {@code Idempotency-Key} 重放只有一张凭证、
 *       只扣一次分；限兑 1 次时第二次必须 QUOTA_EXCEEDED 而不是静默放行；</li>
 *   <li><b>撤销把分和库存都还回去</b>，并且配额随之释放（同一人可再兑）。</li>
 * </ol>
 *
 * <p>跨校兑换（B 校拿 A 校码）在同一支里顺手钉成 404 且零残留。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("积分兑换（V135）真库：同事务、不超卖、幂等、撤销退分")
class RewardRedemptionVerticalSliceIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long SCHOOL = 8401L;
    private static final long OTHER_SCHOOL = 8402L;
    private static final int COST = 400;

    private org.jooq.DSLContext dsl;
    private JdbcTemplate jdbc;
    private JooqUnitOfWork unitOfWork;
    private GrowthApplicationService growth;
    private RewardApplicationService rewards;

    @BeforeAll
    void wireAgainstRealDatabase() {
        var dataSource = V2TestSchemas.pooledDataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("迁移必须真的执行过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        // 与生产装配同构：ThreadLocalTransactionProvider 才把事务连接绑给同一 DSLContext 上的后续语句。
        dsl = V2TestSchemas.transactionalDsl(dataSource);
        // 同一条调用链上必须共用一个 JooqUnitOfWork 实例（它把嵌套深度记在自己的 ThreadLocal 上）：
        // 两个实例各自记账，内层会以为自己是外层，于是撞上 jOOQ 不支持嵌套事务的
        // Cannot commit transaction——生产由 Spring 单例保证，IT 也必须照做，否则测的是装配假象。
        unitOfWork = new JooqUnitOfWork(dsl);
        growth = new GrowthApplicationService(new JooqGrowthRepository(dsl, unitOfWork));
        rewards = new RewardApplicationService(new JooqRewardRepository(dsl), growth, unitOfWork,
                TimeProvider.system());
    }

    /** "提交前崩溃"装饰器：动作已返回成功，但在同一事务内抛出——残行只能由回滚清掉。 */
    private static final class ExplodingBeforeCommit implements UnitOfWork {

        private final UnitOfWork delegate;
        private final IllegalStateException boom =
                new IllegalStateException("模拟提交前崩溃（四步写必须整体回滚）");

        private ExplodingBeforeCommit(UnitOfWork delegate) {
            this.delegate = delegate;
        }

        @Override
        public <T> T inTransaction(Supplier<T> action) {
            return delegate.inTransaction(() -> {
                T result = action.get();
                throw boom;
            });
        }
    }

    // ------------------------------------------------------------------ 夹具

    private PublicId fundedAccount(long balance) {
        PublicId account = PublicId.random();
        growth.awardTaskPoints(account, (int) balance);
        return account;
    }

    private PublicId createReward(String code, Integer stockTotal, int perAccountLimit) {
        return PublicId.parse(rewards.createReward(SCHOOL, code, code + " 杯具", "到店自取", COST,
                stockTotal, perAccountLimit, null, null, GrowthReward.ACTIVE).id());
    }

    /**
     * 凭证行数按奖励码取：本类是 PER_CLASS 生命周期、用例之间不清数据，
     * 租户级 COUNT 会把上一条用例留下的行算进来（那样任何"恰好 N 行"都是假读数）。
     */
    private long redemptionsOf(String rewardCode) {
        Long value = jdbc.queryForObject(
                "SELECT COUNT(*) FROM reward_redemption WHERE tenant_id = ? AND reward_code = ?",
                Long.class, SCHOOL, rewardCode);
        return value == null ? 0L : value;
    }

    /** 余额走真实读路径（user_points 汇总行），不在测试里另拼一份 SQL 口径。 */
    private long balanceOf(PublicId account) {
        return growth.myPoints(account).totalPoints();
    }

    /** 本人的 REDEEM 扣分流水条数（append-only 表按账号读，租户轴由账号本身决定）。 */
    private long redeemLogsOf(PublicId account) {
        return growth.pointsLog(account, null, 50).rows().stream()
                .filter(row -> "REDEEM".equals(row.reason()))
                .count();
    }

    /** 余额一分没动（并发落败方应当恰好是这个形状）。 */
    private boolean stillFull(PublicId account) {
        return balanceOf(account) == 10_000;
    }

    /** 恰好被扣过一次兑换分。 */
    private boolean redeemedOnce(PublicId account) {
        return balanceOf(account) == 10_000 - COST && redeemLogsOf(account) == 1;
    }

    private int stockUsedOf(String code) {
        Integer value = jdbc.queryForObject("SELECT stock_used FROM growth_reward WHERE tenant_id = ? AND code = ?",
                Integer.class, SCHOOL, code);
        return value == null ? -1 : value;
    }

    // ------------------------------------------------------------------ 用例

    @Test
    @DisplayName("兑换成功：凭证、库存、积分汇总与流水四张表同一事务全落")
    void redeemWritesEveryFactOnce() {
        PublicId reward = createReward("MUG1", 10, 3);
        PublicId account = fundedAccount(1_000);
        assertThat(balanceOf(account)).isEqualTo(1_000);

        RewardApplicationService.RedeemResult result = rewards.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "mug1", "idem-ok-0001");

        assertThat(result.replayed()).isFalse();
        assertThat(result.redemption().claimCode()).matches("[0-9A-HJKMNP-TV-Z]{8}");
        assertThat(result.remainingPoints()).isEqualTo(1_000 - COST);
        assertThat(balanceOf(account)).isEqualTo(1_000 - COST);
        assertThat(redemptionsOf("MUG1")).isEqualTo(1);
        assertThat(redeemLogsOf(account)).as("扣分必须有流水行").isEqualTo(1);
        assertThat(stockUsedOf("MUG1")).as("库存自增真实落到 %s 行", reward).isEqualTo(1);
    }

    @Test
    @DisplayName("提交前崩溃：凭证/库存/积分/流水一个都不留（四步写确在同一事务）")
    void midwayFailureRollsBackAllFourWrites() {
        createReward("MUG2", 10, 3);
        PublicId account = fundedAccount(1_000);
        long redemptionBefore = redemptionsOf("MUG2");
        long logBefore = redeemLogsOf(account);
        int stockBefore = stockUsedOf("MUG2");
        long balanceBefore = balanceOf(account);

        // 装饰器包的是同一个共享实例：内层 growth 仍按"加入外层"走，崩溃点落在最外层。
        RewardApplicationService exploding = new RewardApplicationService(new JooqRewardRepository(dsl), growth,
                new ExplodingBeforeCommit(unitOfWork), TimeProvider.system());

        assertThatThrownBy(() -> exploding.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "MUG2", "idem-boom-0001"))
                .as("异常必须原样穿透到调用方")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("提交前崩溃");

        assertThat(redemptionsOf("MUG2") - redemptionBefore).as("凭证行必须回滚").isZero();
        assertThat(redeemLogsOf(account) - logBefore).as("扣分流水必须回滚").isZero();
        assertThat(stockUsedOf("MUG2")).as("库存不得被占住").isEqualTo(stockBefore);
        assertThat(balanceOf(account)).as("积分不得被扣").isEqualTo(balanceBefore);
    }

    @Test
    @DisplayName("8 人抢 3 件：恰好 3 人成功、库存等于 3、扣分总额等于 3×单价（不超卖）")
    void stockArbiterIsTheConditionalUpdateNotTheApplication() throws Exception {
        createReward("MUG3", 3, 5);
        List<PublicId> accounts = java.util.stream.IntStream.range(0, 8)
                .mapToObj(index -> fundedAccount(10_000)).toList();

        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch ready = new CountDownLatch(8);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<String>> futures = new java.util.ArrayList<>();
            for (int index = 0; index < accounts.size(); index++) {
                PublicId account = accounts.get(index);
                String key = "idem-race-" + index;
                futures.add(pool.submit((Callable<String>) () -> {
                    ready.countDown();
                    go.await();
                    try {
                        rewards.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "MUG3", key);
                        return "OK";
                    } catch (V2Exception ex) {
                        return ex.errorCode().name();
                    }
                }));
            }
            ready.await();
            go.countDown();

            List<String> outcomes = new java.util.ArrayList<>();
            for (Future<String> future : futures) {
                outcomes.add(future.get());
            }

            assertThat(outcomes.stream().filter("OK"::equals).count())
                    .as("并发读数：%s", outcomes).isEqualTo(3L);
            assertThat(outcomes).containsOnly("OK", "CONFLICT");
            assertThat(stockUsedOf("MUG3")).isEqualTo(3);
            assertThat(redemptionsOf("MUG3")).isEqualTo(3);
            long totalBalance = accounts.stream().mapToLong(this::balanceOf).sum();
            assertThat(totalBalance).as("三人各扣 400、五人一分未扣：余额总和")
                    .isEqualTo(8L * 10_000L - 3L * COST);
            assertThat(accounts.stream().filter(this::redeemedOnce).count()).isEqualTo(3L);
            assertThat(accounts.stream().filter(this::stillFull).count()).isEqualTo(5L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("幂等键重放只一张凭证一次扣分；限兑 1 次时第二次 QUOTA_EXCEEDED、配额释放后可再兑")
    void idempotencyAndPerAccountQuotaAreDbArbitrated() {
        createReward("MUG4", null, 1);
        PublicId account = fundedAccount(1_000);

        RewardApplicationService.RedeemResult first = rewards.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "MUG4", "idem-dupe-000001");
        RewardApplicationService.RedeemResult replay = rewards.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "MUG4", "idem-dupe-000001");

        assertThat(replay.replayed()).isTrue();
        assertThat(replay.redemption().id()).isEqualTo(first.redemption().id());
        assertThat(balanceOf(account)).as("重放不得二次扣分").isEqualTo(1_000 - COST);
        assertThat(redeemLogsOf(account)).as("重放不得再写一条扣分流水").isEqualTo(1);
        assertThat(redemptionsOf("MUG4")).isEqualTo(1);

        assertThatThrownBy(() -> rewards.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "MUG4", "idem-dupe-000002"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.QUOTA_EXCEEDED);

        PublicId redemption = PublicId.parse(first.redemption().id());
        rewards.cancel(SCHOOL, redemption);
        assertThat(stockUsedOf("MUG4")).as("不限量行没有库存可还，但撤销不得凭空造出库存").isZero();
        assertThat(balanceOf(account)).as("撤销把分还回去").isEqualTo(1_000);
        assertThat(rewards.cancel(SCHOOL, redemption).state()).isEqualTo(RewardRedemption.CANCELLED);

        RewardApplicationService.RedeemResult again = rewards.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "MUG4", "idem-dupe-000003");
        assertThat(again.replayed()).as("撤销后再兑是新的一次兑换，不是重放").isFalse();
        assertThat(again.redemption().state()).isEqualTo(RewardRedemption.REDEEMED);
        assertThat(again.redemption().claimCode()).matches("[0-9A-HJKMNP-TV-Z]{8}");
    }

    @Test
    @DisplayName("核销与跨校：A 校码在 B 校 404 且零残留，核销后状态落到已核销")
    void foreignSchoolCodeIsNotFoundAndFulfillLands() {
        createReward("MUG5", 5, 2);
        PublicId account = fundedAccount(1_000);
        RewardApplicationService.RedeemResult result = rewards.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, account), "MUG5", "idem-cross-00001");

        assertThatThrownBy(() -> rewards.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(OTHER_SCHOOL, PublicId.random()), "MUG5", "idem-cross-00002"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        PublicId operator = PublicId.random();
        RewardApplicationService.RedemptionView fulfilled = rewards.fulfill(SCHOOL, operator,
                result.redemption().claimCode().toLowerCase());
        assertThat(fulfilled.state()).isEqualTo(RewardRedemption.FULFILLED);
        assertThat(fulfilled.fulfilledAt()).isNotNull();

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM reward_redemption WHERE tenant_id = ? AND reward_code = 'MUG5'"
                        + " AND state = 'FULFILLED'",
                Long.class, SCHOOL)).as("核销状态真的落到行上").isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM reward_redemption WHERE tenant_id = ?", Long.class, OTHER_SCHOOL))
                .as("别校的兑换尝试不得留下任何行").isZero();
    }
}
