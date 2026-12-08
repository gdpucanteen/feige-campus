package com.feige.v2.bootstrap.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import com.feige.v2.identity.application.GrowthApplicationService;
import com.feige.v2.identity.application.GrowthTaskApplicationService;
import com.feige.v2.identity.application.InviteApplicationService;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.identity.JooqAccountRepository;
import com.feige.v2.infrastructure.db.identity.JooqGrowthRepository;
import com.feige.v2.infrastructure.db.identity.JooqGrowthTaskRepository;
import com.feige.v2.infrastructure.db.identity.JooqInviteRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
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
 * 邀请排行榜（V140）的真库竖切片。
 *
 * <p>内存替身已经证明名次算法与窗口解析；只有真库能证明的是另外五件事：
 * <ol>
 *   <li><b>那条 GROUP BY 在 MySQL 8.4 上跑得过</b>：{@code ONLY_FULL_GROUP_BY} 是默认开着的，
 *       选列与分组键的函数依赖关系写在 SQL 里而不是写在替身里；替身永远演不出这个错；</li>
 *   <li><b>租户轴真的进了 SQL</b>：分组查询里少一个 {@code tenant_id} 谓词，替身那套"过滤
 *       再分组"照样对，真库却会把两校的人混进同一组；</li>
 *   <li><b>窗口下界按 UTC 落在 DATETIME(6) 上</b>：写入与比较必须同一时区口径，差 8 小时
 *       就是"7 天零 1 小时的那条到底算不算近 7 天"这种只在真库上才看得见的错；</li>
 *   <li><b>榜单行内的名次与"我的名次"同数</b>：前者是页内推导，后者是另一条派生表 SQL，
 *       两条路只有在真库上才会真的对上或真的对不上；</li>
 *   <li><b>V140 索引落地并且真的服务这条聚合</b>：迁移没跑、列序写反、或优化器根本用不上，
 *       都是"代码对但线上仍全表扫"这一类，只有 EXPLAIN 看得见。</li>
 * </ol>
 *
 * <p>本类 PER_CLASS 且用例间不清数据：每个用例独占一个租户号（8611–8617），
 * 所有计数断言都按租户收口。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("邀请排行榜（V140）真库：分组聚合、租户轴、UTC 窗口、名次对账与索引")
class InviteLeaderboardVerticalSliceIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private org.jooq.DSLContext dsl;
    private JdbcTemplate jdbc;
    private InviteApplicationService invites;
    private GrowthApplicationService growth;

    @BeforeAll
    void wireAgainstRealDatabase() {
        var dataSource = V2TestSchemas.pooledDataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("迁移必须真的执行过（含 V140）").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        dsl = V2TestSchemas.transactionalDsl(dataSource);
        JooqUnitOfWork unitOfWork = new JooqUnitOfWork(dsl);
        growth = new GrowthApplicationService(new JooqGrowthRepository(dsl, unitOfWork));
        invites = new InviteApplicationService(new JooqInviteRepository(dsl), growth,
                new JooqAccountRepository(dsl, new AesGcmCipher(new byte[32])),
                new GrowthTaskApplicationService(new JooqGrowthTaskRepository(dsl), growth, unitOfWork,
                        TimeProvider.system()),
                unitOfWork, TimeProvider.system());
    }

    // ------------------------------------------------------------------ 夹具

    private static byte[] bytes(PublicId id) {
        return UuidBytes.toBytes(id.uuid());
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    /** 种一条兑换事实，created_at 由用例给：窗口过滤要靠真实历史时刻，不能都长在"现在"。 */
    private void seedRedemption(long tenant, PublicId inviter, PublicId invitee, Instant at) {
        jdbc.update("INSERT INTO invite_redemption (id, tenant_id, code_id, inviter_id, invitee_id,"
                        + " inviter_points, invitee_points, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                bytes(PublicId.random()), tenant, bytes(PublicId.random()), bytes(inviter), bytes(invitee),
                30, 10, utc(at));
    }

    /** 一名邀请人邀请 n 人，全部落在 {@code firstAt} 起、每小时一条的位置上。 */
    private void seedInvites(long tenant, PublicId inviter, int n, Instant firstAt) {
        for (int i = 0; i < n; i++) {
            seedRedemption(tenant, inviter, PublicId.random(), firstAt.plus(Duration.ofHours(i)));
        }
    }

    /**
     * 造一个生产形状的账号：只 INSERT account 不够——{@code Account} 聚合把 credentialId
     * 当必取列（{@code findById} 里那列 NULL 就抛），注册路径每个账号都带一条 PASSWORD 凭据行。
     * 夹具必须复刻那个不变式，否则测的是一个线上不存在的行形状。
     */
    private PublicId insertAccount(String displayName, long homeSchool) {
        PublicId id = PublicId.random();
        LocalDateTime now = utc(Instant.now());
        jdbc.update("INSERT INTO account (id, home_school_id, display_name, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?)", bytes(id), homeSchool, displayName, now, now);
        // identifier_hmac 是 CHAR(64) 唯一键：两个 PublicId 的十六进制拼起来（32 + 32）就够长又互不相同。
        jdbc.update("INSERT INTO credential (id, account_id, kind, identifier_ciphertext, identifier_hmac,"
                        + " digest, rotated_at) VALUES (?, ?, 'PASSWORD', ?, ?, ?, ?)",
                bytes(PublicId.random()), bytes(id),
                "leaderboard-fixture-ciphertext".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                (PublicId.random().value() + PublicId.random().value()).replace("-", ""),
                "$2a$10$leaderboard-fixture-digest-not-a-real-bcrypt-hash".getBytes(
                        java.nio.charset.StandardCharsets.UTF_8), now);
        return id;
    }

    private static int rankOf(List<InviteApplicationService.LeaderboardRowView> rows, int index) {
        return rows.get(index).rank();
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }

    /** 积分流水走真实读路径，不在测试里另拼一份 SQL 口径。 */
    private long pointsLogRows(PublicId account) {
        return growth.pointsLog(account, null, 50).rows().size();
    }

    // ------------------------------------------------------------------ 用例

    @Test
    @DisplayName("分组聚合在真库上跑得过：人数倒序、并列同号、同数先达成者前，且掩码昵称来自真实账号行")
    void groupsAndOrdersOnRealDatabase() {
        long tenant = 8611L;
        PublicId heavy = insertAccount("李雷", tenant);
        PublicId tied = insertAccount("韩梅", tenant);
        PublicId middle = insertAccount("王小明", tenant);
        PublicId ghost = PublicId.random();
        Instant base = Instant.now().minus(Duration.ofDays(2));

        seedInvites(tenant, heavy, 3, base);
        seedInvites(tenant, tied, 3, base.plus(Duration.ofDays(1)));
        seedInvites(tenant, middle, 2, base);
        seedInvites(tenant, ghost, 1, base);

        InviteApplicationService.InviteLeaderboardView board = invites.leaderboard(tenant, middle, "MONTH");

        assertThat(board.rows()).as("ONLY_FULL_GROUP_BY 下这条聚合真的能跑，且回 4 行")
                .hasSize(4);
        assertThat(board.rows()).extracting(InviteApplicationService.LeaderboardRowView::invitedCount)
                .containsExactly(3L, 3L, 2L, 1L);
        assertThat(board.rows()).extracting(InviteApplicationService.LeaderboardRowView::nicknameMasked)
                .as("昵称掩码走的是 account.display_name 真实读路径；账号行没有的人回空串")
                .containsExactly("李**", "韩**", "王**", "");
        assertThat(board.rows()).extracting(row -> row.rank())
                .as("竞赛式名次：并列 1、1，下一个号跳过被占用的位次")
                .containsExactly(1, 1, 3, 4);
    }

    @Test
    @DisplayName("租户轴由 SQL 守住：同一名邀请人在两校的成绩绝不合并，外校的人也不进本校榜")
    void aggregateIsTenantScoped() {
        long home = 8612L;
        long away = 8613L;
        PublicId both = PublicId.random();
        Instant base = Instant.now().minus(Duration.ofDays(1));

        seedInvites(home, both, 3, base);
        seedInvites(away, both, 1, base);
        seedInvites(away, PublicId.random(), 9, base);

        assertThat(invites.leaderboard(home, both, "MONTH").rows())
                .as("本校榜只有本校的 3 次：两校合并就会读出 4")
                .singleElement()
                .satisfies(row -> assertThat(row.invitedCount()).isEqualTo(3L));
        assertThat(invites.leaderboard(home, both, "MONTH").myInvitedCount()).isEqualTo(3L);

        InviteApplicationService.InviteLeaderboardView awayBoard = invites.leaderboard(away, both, "MONTH");
        assertThat(awayBoard.rows()).extracting(InviteApplicationService.LeaderboardRowView::invitedCount)
                .containsExactly(9L, 1L);
        assertThat(awayBoard.myInvitedCount()).as("同一账号在 B 校只邀请过 1 人，不跟着 A 校的 3 人走")
                .isEqualTo(1L);
    }

    @Test
    @DisplayName("窗口下界按 UTC 落在 DATETIME(6) 上：7 天零 1 小时那条被 WEEK 滤掉、被 MONTH 收回")
    void windowCutoffIsUtcOnRealDateTimeColumn() {
        long tenant = 8614L;
        PublicId old = PublicId.random();
        PublicId recent = PublicId.random();
        // 若下界被按本地时区（Asia/Shanghai = UTC+8）换算，这条"7 天零 1 小时前"会被当成
        // 6 天 23 小时前而混进周榜——只有真库的 DATETIME 比较能暴露这种错。
        seedRedemption(tenant, old, PublicId.random(),
                Instant.now().minus(Duration.ofDays(7)).minus(Duration.ofHours(1)));
        seedRedemption(tenant, recent, PublicId.random(), Instant.now().minus(Duration.ofDays(6)));

        assertThat(invites.leaderboard(tenant, recent, "WEEK").rows())
                .as("近 7 天只剩 recent")
                .extracting(InviteApplicationService.LeaderboardRowView::invitedCount)
                .containsExactly(1L);
        assertThat(invites.leaderboard(tenant, recent, "MONTH").rows()).as("近 30 天两条都算").hasSize(2);
        assertThat(invites.leaderboard(tenant, recent, "ALL").rows()).hasSize(2);
        assertThat(invites.leaderboard(tenant, old, "WEEK").myRank())
                .as("只有一条 8 天前成绩的邀请人在周榜上没有名次")
                .isZero();
    }

    @Test
    @DisplayName("榜单页内名次与'我的名次'两条路对得上：出榜时同号，没出榜时按全窗口严格大于我的人数加一")
    void myRankAgreesWithTheBoard() {
        long tenant = 8615L;
        Instant base = Instant.now().minus(Duration.ofDays(1));
        PublicId stronger = PublicId.random();
        PublicId me = PublicId.random();
        PublicId weaker = PublicId.random();
        seedInvites(tenant, stronger, 4, base);
        seedInvites(tenant, me, 2, base);
        seedInvites(tenant, weaker, 1, base);

        InviteApplicationService.InviteLeaderboardView onBoard = invites.leaderboard(tenant, me, "MONTH");
        assertThat(onBoard.rows()).hasSize(3);
        assertThat(onBoard.myRank())
                .as("派生表那条 SQL 与页内推导必须给出同一个数")
                .isEqualTo(rankOf(onBoard.rows(), 1));
        assertThat(onBoard.myRank()).isEqualTo(2);

        long crowded = 8616L;
        for (int i = 0; i < 21; i++) {
            seedInvites(crowded, PublicId.random(), 21 - i, base.plus(Duration.ofMinutes(i)));
        }
        seedRedemption(crowded, me, PublicId.random(), base);

        InviteApplicationService.InviteLeaderboardView offBoard = invites.leaderboard(crowded, me, "MONTH");
        assertThat(offBoard.rows()).as("榜单行数由服务端常量封死").hasSize(20);
        assertThat(offBoard.myRank()).as("20 行都严格大于我（最少 2 人）→ 第 21 名").isEqualTo(21);
        assertThat(offBoard.myInvitedCount()).isEqualTo(1L);
    }

    @Test
    @DisplayName("排行榜是纯读：拉一次榜不写兑换、不动码次数、不发积分")
    void boardHasNoWriteSideEffects() {
        long tenant = 8617L;
        PublicId inviter = PublicId.random();
        String code = invites.ensureCode(com.feige.v2.contracts.tenant.ActiveTenant.of(tenant, inviter)).code();
        // 4 次成功邀请直接种事实（不走 redeem）：阶梯达成行只会由兑换路径产生，
        // 于是"读完榜单以后 tier_award 仍是 0 行"这条断言判的真是"没有写副作用"。
        seedInvites(tenant, inviter, 4, Instant.now().minus(Duration.ofDays(1)));

        long redemptionRows = count("SELECT COUNT(*) FROM invite_redemption WHERE tenant_id = ?", tenant);
        long tierRows = count("SELECT COUNT(*) FROM invite_tier_award WHERE tenant_id = ?", tenant);
        long logRows = pointsLogRows(inviter);
        int usedCount = jdbc.queryForObject("SELECT used_count FROM invite_code WHERE code = ?",
                Integer.class, code);
        long codeVersion = jdbc.queryForObject("SELECT version FROM invite_code WHERE code = ?",
                Long.class, code);

        assertThat(invites.leaderboard(tenant, inviter, "MONTH").myInvitedCount())
                .as("先确认这次读确实看见了那 4 条，否则下面三条'没变'是空读数").isEqualTo(4L);
        invites.leaderboard(tenant, inviter, "ALL");

        assertThat(count("SELECT COUNT(*) FROM invite_redemption WHERE tenant_id = ?", tenant))
                .isEqualTo(redemptionRows);
        assertThat(count("SELECT COUNT(*) FROM invite_tier_award WHERE tenant_id = ?", tenant))
                .isEqualTo(tierRows);
        assertThat(pointsLogRows(inviter)).as("读榜单不发积分：流水条数一根不多").isEqualTo(logRows);
        assertThat(jdbc.queryForObject("SELECT used_count FROM invite_code WHERE code = ?", Integer.class, code))
                .isEqualTo(usedCount);
        assertThat(jdbc.queryForObject("SELECT version FROM invite_code WHERE code = ?", Long.class, code))
                .as("连 CAS 版本都不许动").isEqualTo(codeVersion);
    }

    @Test
    @DisplayName("V140 索引按 (tenant_id, inviter_id, created_at) 列序落地，并且真的被这条聚合选中")
    void v140IndexLandedAndIsPickedByTheAggregate() {
        List<Map<String, Object>> index = jdbc.queryForList(
                "SELECT INDEX_NAME, SEQ_IN_INDEX, COLUMN_NAME FROM information_schema.STATISTICS"
                        + " WHERE table_schema = DATABASE() AND table_name = 'invite_redemption'"
                        + " AND INDEX_NAME = 'idx_invite_redemption_rank' ORDER BY SEQ_IN_INDEX");

        assertThat(index).as("迁移没落地就是 0 行——聚合会退化成整表回表").hasSize(3);
        assertThat(index).extracting(row -> row.get("COLUMN_NAME"))
                .as("列序错了就不是这条聚合的索引：租户收敛在前，窗口列在分组键之后")
                .containsExactly("tenant_id", "inviter_id", "created_at");

        // 造 enough rows 让优化器有理由放弃全表扫（小表上它完全可以选别的计划，那条断言就白给了）。
        long tenant = 8610L;
        Instant base = Instant.now().minus(Duration.ofDays(3));
        for (int i = 0; i < 40; i++) {
            seedInvites(tenant, PublicId.random(), 4, base.plus(Duration.ofMinutes(i)));
        }

        Map<String, Object> plan = jdbc.queryForMap(
                "EXPLAIN SELECT inviter_id, COUNT(*), MIN(created_at) FROM invite_redemption"
                        + " WHERE tenant_id = ? AND created_at >= ? GROUP BY inviter_id"
                        + " ORDER BY COUNT(*) DESC, MIN(created_at) ASC LIMIT 20",
                tenant, utc(base));

        assertThat(String.valueOf(plan.get("key")))
                .as("EXPLAIN 现读：%s", plan)
                .isEqualTo("idx_invite_redemption_rank");
    }
}
