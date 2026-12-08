package com.feige.v2.bootstrap.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import com.feige.v2.identity.application.GrowthApplicationService;
import com.feige.v2.identity.application.GrowthTaskApplicationService;
import com.feige.v2.identity.application.InviteApplicationService;
import com.feige.v2.identity.domain.InviteTier;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.identity.JooqAccountRepository;
import com.feige.v2.infrastructure.db.identity.JooqGrowthRepository;
import com.feige.v2.infrastructure.db.identity.JooqGrowthTaskRepository;
import com.feige.v2.infrastructure.db.identity.JooqInviteRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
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
 * 邀请阶梯奖励（V136）的真库竖切片。
 *
 * <p>内存替身能证明"够几档发几档"的规则，证不了三件只在 MySQL 上才成立的事实：
 * <ol>
 *   <li><b>一档只发一次</b>：8 个同学并发兑同一张码，达成行必须恰好是门槛够得着的那两档
 *       （{@code uk_tier_award} 是唯一裁决，不是应用层的 if）；替身里没有第二个事务，演不出这一条；</li>
 *   <li><b>阶梯与兑换同事务</b>：兑换行、邀请码次数自增、双方奖励、阶梯达成行与阶梯流水
 *       用"提交前抛"逼出回滚——任何一张表留残行都是积分口径事故；</li>
 *   <li><b>按校判档</b>：同一账号在两所学校各自邀请满 3 人，两校各发一次第一档；
 *       跨校拿别人的码仍是 404 且零残留。</li>
 * </ol>
 *
 * <p>期望分值一律从系统自己的回执里取（{@code inviterRewardPoints()}），不在测试里复刻常量：
 * 常量改了这些断言要跟着红，而不是跟着改测试。
 *
 * <p>本类是 PER_CLASS 生命周期且用例之间不清数据，所以每条断言都按夹具维度收口
 * （租户号逐用例独占），租户级 COUNT 会把上一条用例的行算进来。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("邀请阶梯奖励（V136）真库：一档一次、与兑换同事务、按校判档")
class InviteTierVerticalSliceIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private org.jooq.DSLContext dsl;
    private JdbcTemplate jdbc;
    private JooqUnitOfWork unitOfWork;
    private GrowthApplicationService growth;
    private InviteApplicationService invites;
    private AccountRepository accounts;
    private GrowthTaskApplicationService tasks;

    @BeforeAll
    void wireAgainstRealDatabase() {
        var dataSource = V2TestSchemas.pooledDataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("迁移必须真的执行过（含 V136）").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        // 与生产装配同构：事务连接由 ThreadLocal 绑给同一 DSLContext 上的后续语句。
        dsl = V2TestSchemas.transactionalDsl(dataSource);
        // 一条调用链共用同一个 JooqUnitOfWork 实例：它把嵌套深度记在自己实例的 ThreadLocal 上，
        // 两个实例会各自记账，内层以为自己是外层，撞上 jOOQ 不支持嵌套事务的 Cannot commit transaction。
        unitOfWork = new JooqUnitOfWork(dsl);
        growth = new GrowthApplicationService(new JooqGrowthRepository(dsl, unitOfWork));
        // V137 起邀请用例多带两个协作者（账号昵称掩码 / 每日任务进度）。本支只走兑换与成绩读路径，
        // 但装配必须照生产补齐：构造参数不一致就是在测一个生产里不存在的形状。
        accounts = new JooqAccountRepository(dsl, new AesGcmCipher(new byte[32]));
        tasks = new GrowthTaskApplicationService(new JooqGrowthTaskRepository(dsl), growth, unitOfWork,
                TimeProvider.system());
        invites = new InviteApplicationService(new JooqInviteRepository(dsl), growth, accounts, tasks,
                unitOfWork, TimeProvider.system());
    }

    /** "提交前崩溃"装饰器：动作已返回成功，但在同一事务内抛出——残行只能由回滚清掉。 */
    private static final class ExplodingBeforeCommit implements UnitOfWork {

        private final UnitOfWork delegate;
        private final IllegalStateException boom =
                new IllegalStateException("模拟提交前崩溃（阶梯与兑换必须整体回滚）");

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

    private String newCode(long tenant, PublicId inviter) {
        return invites.ensureCode(com.feige.v2.contracts.tenant.ActiveTenant.of(tenant, inviter)).code();
    }

    private InviteApplicationService.RedeemResult redeemWithFriend(long tenant, String code) {
        return invites.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(tenant, PublicId.random()), code);
    }

    /** 达成行：直读库里的档位编号（升序），不走被测代码的读路径。 */
    private List<Integer> tiersOf(long tenant, PublicId account) {
        return jdbc.queryForList("SELECT tier FROM invite_tier_award WHERE tenant_id = ? AND account_id = ?"
                        + " ORDER BY tier", Integer.class, tenant, UuidBytes.toBytes(account.uuid()));
    }

    private long tierRowsOf(long tenant, PublicId account) {
        Long value = jdbc.queryForObject("SELECT COUNT(*) FROM invite_tier_award WHERE tenant_id = ?"
                        + " AND account_id = ?", Long.class, tenant, UuidBytes.toBytes(account.uuid()));
        return value == null ? 0L : value;
    }

    private long redemptionRowsOf(long tenant, PublicId inviter) {
        Long value = jdbc.queryForObject("SELECT COUNT(*) FROM invite_redemption WHERE tenant_id = ?"
                        + " AND inviter_id = ?", Long.class, tenant, UuidBytes.toBytes(inviter.uuid()));
        return value == null ? 0L : value;
    }

    /** 阶梯积分流水条数（走真实读路径，不在测试里另拼一份 SQL 口径）。 */
    private long tierBonusLogsOf(PublicId account) {
        return growth.pointsLog(account, null, 50).rows().stream()
                .filter(row -> "INVITE_TIER_BONUS".equals(row.reason()))
                .count();
    }

    private long balanceOf(PublicId account) {
        return growth.myPoints(account).totalPoints();
    }

    private static int bonusOf(InviteTier... tiers) {
        return Arrays.stream(tiers).mapToInt(InviteTier::bonusPoints).sum();
    }

    // ------------------------------------------------------------------ 用例

    @Test
    @DisplayName("第 3 位同学达成第一档：达成行 1 条、流水 1 条、分账一致；第 4 位不再发")
    void firstTierFiresExactlyOnThirdInvite() {
        long tenant = 8601L;
        PublicId inviter = PublicId.random();
        String code = newCode(tenant, inviter);
        int perInvite = redeemWithFriend(tenant, code).inviterRewardPoints();

        assertThat(redeemWithFriend(tenant, code).tierBonusPoints()).as("第 2 位不够门槛").isZero();

        InviteApplicationService.RedeemResult third = redeemWithFriend(tenant, code);

        assertThat(third.tierBonusPoints()).isEqualTo(InviteTier.TIER_1.bonusPoints());
        assertThat(third.tiersAchieved()).containsExactly(InviteTier.TIER_1.tier());
        assertThat(tiersOf(tenant, inviter)).containsExactly(InviteTier.TIER_1.tier());
        assertThat(tierBonusLogsOf(inviter)).as("达成行与流水一一对应").isEqualTo(1);
        assertThat(balanceOf(inviter)).isEqualTo(3L * perInvite + InviteTier.TIER_1.bonusPoints());

        assertThat(redeemWithFriend(tenant, code).tierBonusPoints())
                .as("第 4 位：唯一键挡住第一档重发").isZero();
        assertThat(tierRowsOf(tenant, inviter)).isEqualTo(1);
        assertThat(tierBonusLogsOf(inviter)).isEqualTo(1);
    }

    @Test
    @DisplayName("第 5 位跨第二档：只补发第二档，历史档不再动")
    void secondTierAddsOnlyItself() {
        long tenant = 8602L;
        PublicId inviter = PublicId.random();
        String code = newCode(tenant, inviter);
        int perInvite = 0;
        for (int i = 0; i < 4; i++) {
            perInvite = redeemWithFriend(tenant, code).inviterRewardPoints();
        }

        InviteApplicationService.RedeemResult fifth = redeemWithFriend(tenant, code);

        assertThat(fifth.tiersAchieved()).containsExactly(InviteTier.TIER_2.tier());
        assertThat(fifth.tierBonusPoints()).isEqualTo(InviteTier.TIER_2.bonusPoints());
        assertThat(tiersOf(tenant, inviter))
                .containsExactly(InviteTier.TIER_1.tier(), InviteTier.TIER_2.tier());
        assertThat(tierBonusLogsOf(inviter)).isEqualTo(2);
        assertThat(balanceOf(inviter)).isEqualTo(5L * perInvite
                + bonusOf(InviteTier.TIER_1, InviteTier.TIER_2));
    }

    @Test
    @DisplayName("提交前崩溃：兑换行/码次数/双方积分/阶梯行与流水全部回滚")
    void midwayFailureRollsBackRedemptionAndTierTogether() {
        long tenant = 8603L;
        PublicId inviter = PublicId.random();
        String code = newCode(tenant, inviter);
        redeemWithFriend(tenant, code);
        redeemWithFriend(tenant, code);
        assertThat(tierRowsOf(tenant, inviter)).as("前两位还没跨档").isZero();

        long balanceBefore = balanceOf(inviter);
        long logsBefore = tierBonusLogsOf(inviter);
        PublicId thirdInvitee = PublicId.random();

        // 装饰器包的是同一个共享实例：内层 growth 仍按"加入外层"走，崩溃点落在最外层。
        InviteApplicationService exploding = new InviteApplicationService(new JooqInviteRepository(dsl), growth,
                accounts, tasks, new ExplodingBeforeCommit(unitOfWork), TimeProvider.system());

        assertThatThrownBy(() -> exploding.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(tenant, thirdInvitee), code))
                .as("异常必须原样穿透到调用方")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("提交前崩溃");

        assertThat(redemptionRowsOf(tenant, inviter)).as("兑换行必须回滚").isEqualTo(2);
        assertThat(tierRowsOf(tenant, inviter)).as("阶梯达成行必须回滚").isZero();
        assertThat(tierBonusLogsOf(inviter) - logsBefore).as("阶梯流水不得留下").isZero();
        assertThat(balanceOf(inviter)).as("阶梯分与邀请分都不得到账").isEqualTo(balanceBefore);
        assertThat(jdbc.queryForObject("SELECT used_count FROM invite_code WHERE code = ?", Integer.class, code))
                .as("码的次数要还回去").isEqualTo(2);

        // 回滚后这位同学还能正常兑换：说明没有留下半个兑换事实挡住唯一键
        invites.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(tenant, thirdInvitee), code);
        assertThat(tiersOf(tenant, inviter)).containsExactly(InviteTier.TIER_1.tier());
    }

    @Test
    @DisplayName("8 人并发兑同一张码：达成行恰好两档、流水恰好两条、总分不含重复发")
    void concurrentRedemptionsNeverDoubleAwardATier() throws Exception {
        long tenant = 8604L;
        PublicId inviter = PublicId.random();
        String code = newCode(tenant, inviter);
        List<PublicId> invitees = IntStream.range(0, 8).mapToObj(index -> PublicId.random()).toList();

        List<InviteApplicationService.RedeemResult> results = runConcurrently(invitees.stream()
                .map(invitee -> (Callable<InviteApplicationService.RedeemResult>) () -> {
                    try {
                        return invites.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(tenant, invitee), code);
                    } catch (V2Exception failure) {
                        throw new IllegalStateException("并发兑换失败: " + failure.getMessage(), failure);
                    }
                })
                .toList());

        int perInvite = results.get(0).inviterRewardPoints();
        assertThat(results).as("8 个账号各兑一次都成功").hasSize(8);
        assertThat(redemptionRowsOf(tenant, inviter)).isEqualTo(8);
        assertThat(tiersOf(tenant, inviter)).as("8 人只够跨过 3 与 5 两档")
                .containsExactly(InviteTier.TIER_1.tier(), InviteTier.TIER_2.tier());
        assertThat(tierBonusLogsOf(inviter)).as("一条达成行对应一条流水，没有双发").isEqualTo(2);
        assertThat(balanceOf(inviter)).as("总分 = 8×头奖 + 两档额外分，多一分都是重发")
                .isEqualTo(8L * perInvite + bonusOf(InviteTier.TIER_1, InviteTier.TIER_2));
    }

    @Test
    @DisplayName("按校判档：同账号在两校各邀满 3 人各发一次；跨校拿码 404 且零残留")
    void tiersAreScopedPerSchool() {
        long home = 8605L;
        long away = 8606L;
        PublicId inviter = PublicId.random();
        String homeCode = newCode(home, inviter);
        String awayCode = newCode(away, inviter);

        redeemWithFriend(home, homeCode);
        redeemWithFriend(home, homeCode);
        redeemWithFriend(away, awayCode);
        redeemWithFriend(away, awayCode);
        assertThat(tierRowsOf(home, inviter)).as("两校各只 2 人，都没跨档").isZero();

        redeemWithFriend(home, homeCode);

        assertThat(tiersOf(home, inviter)).containsExactly(InviteTier.TIER_1.tier());
        assertThat(tiersOf(away, inviter)).as("B 校只 2 人，不该跟着发档").isEmpty();

        redeemWithFriend(away, awayCode);

        assertThat(tiersOf(away, inviter)).as("B 校满 3 人后独立发一次第一档")
                .containsExactly(InviteTier.TIER_1.tier());
        assertThat(tiersOf(home, inviter)).hasSize(1);

        // 外校同学拿 A 校码：按"不存在"处理，既不加分也不改动阶梯
        PublicId outsider = PublicId.random();
        assertThatThrownBy(() -> invites.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(away, outsider), homeCode))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThat(tierRowsOf(home, inviter)).isEqualTo(1);
        assertThat(tierRowsOf(away, inviter)).isEqualTo(1);
    }

    @Test
    @DisplayName("成绩视图的档位：达成读快照、未达成读策略，重复 GET 不写库")
    void summaryShowsAwardedSnapshotsWithoutWriting() {
        long tenant = 8607L;
        PublicId inviter = PublicId.random();
        String code = newCode(tenant, inviter);

        InviteApplicationService.InviteSummaryView before = invites.summary(tenant, inviter);
        assertThat(before.tiers()).hasSameSizeAs(InviteTier.values());
        assertThat(before.tiers()).allSatisfy(row -> assertThat(row.achieved()).isFalse());
        assertThat(before.tiers()).extracting("tier").containsExactly(1, 2, 3, 4);

        for (int i = 0; i < 3; i++) {
            redeemWithFriend(tenant, code);
        }
        InviteApplicationService.InviteSummaryView after = invites.summary(tenant, inviter);
        invites.summary(tenant, inviter);

        assertThat(after.invitedCount()).isEqualTo(3);
        assertThat(after.tiers().get(0).achieved()).isTrue();
        assertThat(after.tiers().get(0).achievedAt()).isNotNull();
        assertThat(after.tiers().get(0).threshold()).isEqualTo(InviteTier.TIER_1.threshold());
        assertThat(after.tiers().get(1).achieved()).isFalse();
        assertThat(after.tiers().get(1).achievedAt()).isNull();
        assertThat(tierRowsOf(tenant, inviter)).as("读视图不写库：再查一次仍是 1 行").isEqualTo(1);
    }

    // ------------------------------------------------------------------ 并发台架

    private static <T> List<T> runConcurrently(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = tasks.stream().map(task -> pool.submit(() -> {
                ready.countDown();
                start.await();
                return task.call();
            })).toList();
            ready.await();
            start.countDown();
            return futures.stream().map(future -> {
                try {
                    return future.get();
                } catch (java.util.concurrent.ExecutionException failure) {
                    throw new IllegalStateException(failure.getCause());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            }).toList();
        } finally {
            pool.shutdownNow();
        }
    }
}
