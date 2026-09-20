package com.feige.v2.bootstrap.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.platform.JooqAdminReadGateway;
import com.feige.v2.infrastructure.db.platform.JooqOperationAuditGateway;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.port.AdminReadGateway;
import com.feige.v2.platform.port.AdminReadGateway.AdminRow;
import com.feige.v2.platform.port.OperationAuditGateway.AuditFilter;
import com.feige.v2.platform.port.OperationAuditGateway.OperationAuditEntry;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 管理端读模型与操作审计在真实 MySQL 上的验证（Task 11 的"能被查到"这一半）。
 *
 * <p>三条列表路由（users / contents / orders）与审计表各有内存替身照不见的形状：
 * <ol>
 *   <li><b>{@code user} 的 role 是关联事实而不是列</b>：一行账号要带出"本校有效成员关系里的哪个角色"，
 *       靠的是标量子查询（本校 + 未撤销 + 最早授予）。子查询条件写错不会报错，只会**给出另一个人的角色**
 *       或把已撤销的授权继续当成现役——这是权限判定，不是显示问题；</li>
 *   <li><b>租户收窄对 {@code account} 用的是 {@code home_school_id}</b>：其它 subject 用
 *       {@code tenant_id}，这张表没有那一列。收窄列选错时 MySQL 直接报"列不存在"，
 *       但如果哪天有人把它换成 {@code NULL} 允许的列，他校账号就会成批出现在本校队列里；</li>
 *   <li><b>{@code order} 是两张表的 UNION 派生表</b>：通用行机制只认"一张表 + 一组列"，
 *       派生表要能正常投影、游标翻页与租户收窄，且二手的 {@code seller_id} 与跑腿的
 *       {@code rider_id} 不得互相串台；</li>
 *   <li><b>{@code submitted_at}（V22）是"读侧字段名 ↔ 列名"的对照点</b>：管理端送审时刻为空
 *       必须区分"历史行没有这个事实"和"时间就是 0"，所以列可空且读回 null；</li>
 *   <li><b>{@code operation_audit} 是密文 + PII 前缀 + 可空租户三件事同时成立的那张表</b>：摘要必须真的以密文落库
 *       （列里出现明文就是加密没生效）；平台级动作以 {@code tenant_id IS NULL} 表达，而平台管理员的
 *       普通强操作记在<b>他自己的工作租户</b>下——所以他的可见集是"本人租户行 ∪ 平台级行"，
 *       按"只读 IS NULL 那一行集"查会把资金动作整批漏掉（本轮就是这么抓出来的）。</li>
 * </ol>
 *
 * <p>时间一律按 UTC 挂钟种进 {@code DATETIME(6)}（与适配器同一口径）：用 {@code java.sql.Timestamp}
 * 会被驱动按 JVM 默认时区换算一次，东八度机器上"绿"、UTC 机器上"红"。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("管理端读模型与审计（真库）：role 子查询 / 送审时刻 / 双表 UNION / 审计密文与平台级行")
class AdminReadModelIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 7301L;
    private static final long OTHER_TENANT = 7302L;
    private static final PublicId OPERATOR = PublicId.random();
    private static final Instant T0 = Instant.parse("2026-03-01T08:30:00Z");
    private static final byte[] CIPHER_KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);

    private static JdbcTemplate jdbc;
    private static AdminReadGateway read;
    private static AdminAuditService audit;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过（含 V22 submitted_at）").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        DSLContext dsl = DSL.using(dataSource, SQLDialect.MYSQL);
        read = new JooqAdminReadGateway(dsl);
        audit = new AdminAuditService(new JooqOperationAuditGateway(dsl, new AesGcmCipher(CIPHER_KEY)),
                TimeProvider.fixed(T0));
    }

    // ------------------------------------------------------------------ users：role 子查询与租户收窄

    @Test
    @DisplayName("role 取本校未撤销成员关系里最早授予的那一条：撤销与别校的授权都不算")
    void roleComesFromEarliestActiveMembershipOfThisSchool() {
        PublicId account = insertAccount("现役管理员", TENANT);
        // 最早的一条已被撤销：如果子查询漏掉 revoked_at is null，这一行会赢
        insertMembership(account, TENANT, "FINANCE_OPERATOR", T0.minusSeconds(7200), T0.minusSeconds(3600));
        insertMembership(account, TENANT, "SCHOOL_ADMIN", T0.minusSeconds(3600), null);
        insertMembership(account, TENANT, "MODERATOR", T0.minusSeconds(1800), null);
        // 他校角色：漏掉 tenant_id 谓词就会串校
        insertMembership(account, OTHER_TENANT, "PLATFORM_ADMIN", T0.minusSeconds(86400), null);

        AdminRow row = onlyRow(read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "user", null, 50)
                .items(), account);

        assertThat(field(row, "role")).as("取最早授予的现役角色，而不是最新一次授权")
                .isEqualTo("SCHOOL_ADMIN");
        assertThat(row.state()).isEqualTo("ACTIVE");
        assertThat(row.tenantId()).as("账号 subject 的租户列是 home_school_id").isEqualTo(TENANT);
    }

    @Test
    @DisplayName("脱敏列以 masked 登记且值是占位符：phone_hmac_index 的原文不得出现在字段里")
    void maskedPhoneFieldNeverCarriesTheIndexValue() {
        PublicId account = insertAccount("待脱敏", TENANT);
        jdbc.update("UPDATE account SET phone_hmac_index = ? WHERE id = ?",
                "a".repeat(64), bytes(account));

        AdminRow row = onlyRow(read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "user", null, 50)
                .items(), account);

        assertThat(row.maskedFieldNames()).containsExactly("phone");
        assertThat(field(row, "phone")).as("导出门禁按 masked=true 核对，字段值必须是不可逆占位")
                .isEqualTo("[MASKED]");
    }

    @Test
    @DisplayName("他校账号不出现在本校队列：没有 home_school_id 的行同样不可见（不报错也不放行）")
    void userSubjectIsNarrowedByHomeSchool() {
        PublicId mine = insertAccount("本校学生", TENANT);
        PublicId theirs = insertAccount("他校学生", OTHER_TENANT);
        PublicId unbound = PublicId.random();
        jdbc.update("INSERT INTO account (id, home_school_id, display_name, created_at, updated_at)"
                + " VALUES (?, NULL, '未绑校', ?, ?)", bytes(unbound), utc(T0), utc(T0));

        List<AdminRow> rows = read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "user", null, 50)
                .items();

        assertThat(rows).extracting(row -> row.recordId()).contains(mine).doesNotContain(theirs, unbound);
    }

    // ------------------------------------------------------------------ contents：送审时刻

    @Test
    @DisplayName("submitted_at 读回是 UTC 挂钟字符串：交付层按它转契约时刻，历史行则是 null")
    void contentRowCarriesSubmittedAtAndAuthor() {
        PublicId withFact = insertContent(true);
        PublicId legacy = insertContent(false);

        AdminRow row = onlyRow(read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "content",
                null, 50).items(), withFact);
        assertThat(field(row, "submittedAt"))
                .as("通用行的时刻字段是 UTC 挂钟的 LocalDateTime 字符串（契约 DateTimeRfc3339 由交付层加 Z）")
                .isEqualTo(LocalDateTime.ofInstant(T0.plusSeconds(600), ZoneOffset.UTC).toString());
        assertThat(field(row, "kind")).isEqualTo("POST");
        assertThat(row.state()).as("审核队列读的是 content.state，送审中的行必须还在队列里").isEqualTo("UNDER_REVIEW");
        assertThat(field(row, "authorId"))
                .as("BINARY(16) 作者列投影为 UUID 字符串而不是 JDBC 字节串")
                .isEqualTo(authorOf(withFact));
        assertThat(field(row, "boardId")).as("无板块的行读回 null，交付层省略字段").isNull();

        AdminRow legacyRow = onlyRow(read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "content",
                null, 50).items(), legacy);
        assertThat(field(legacyRow, "submittedAt"))
                .as("V22 之前的历史行没有送审事实：读回 null，交付层据此省略字段而不是补一个假时间")
                .isNull();
    }

    // ------------------------------------------------------------------ orders：双表 UNION

    @Test
    @DisplayName("订单队列把二手与跑腿并成一行集：bizType 分得开，买卖双方与骑手不串台")
    void orderSubjectUnionsBothTables() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId rider = PublicId.random();
        PublicId publisher = PublicId.random();
        PublicId secondhand = insertSecondhandOrder(buyer, seller);
        PublicId errand = insertErrandOrder(rider, publisher);

        List<AdminRow> rows = read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "order", null, 20)
                .items();

        assertThat(rows).extracting(AdminRow::recordId).contains(secondhand, errand);

        AdminRow trade = onlyRow(rows, secondhand);
        assertThat(field(trade, "bizType")).isEqualTo("SECONDHAND");
        assertThat(field(trade, "amountMinor")).isEqualTo("1000");
        assertThat(field(trade, "buyerUserId")).isEqualTo(toUuid(buyer).toString());
        assertThat(field(trade, "sellerUserId")).isEqualTo(toUuid(seller).toString());
        assertThat(field(trade, "riderUserId")).as("二手没有骑手，占位列必须是 null 而不是别人的 id")
                .isNull();

        AdminRow delivery = onlyRow(rows, errand);
        assertThat(field(delivery, "bizType")).isEqualTo("ERRAND");
        assertThat(field(delivery, "amountMinor")).as("跑腿金额列叫 fee_minor，投影要对上").isEqualTo("1200");
        assertThat(field(delivery, "buyerUserId")).isEqualTo(toUuid(publisher).toString());
        assertThat(field(delivery, "riderUserId")).isEqualTo(toUuid(rider).toString());
        assertThat(field(delivery, "sellerUserId")).isNull();
    }

    @Test
    @DisplayName("UNION 派生表上的游标翻页：按 id 升序 keyset，limit+1 决定 hasMore")
    void orderSubjectPagesOverTheDerivedTable() {
        PublicId first = insertSecondhandOrder(PublicId.random(), PublicId.random());
        PublicId second = insertSecondhandOrder(PublicId.random(), PublicId.random());
        insertErrandOrder(PublicId.random(), PublicId.random());

        CursorPage<AdminRow> page = read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "order",
                null, 1);
        assertThat(page.items()).hasSize(1);
        assertThat(page.hasMore()).as("库里至少还有第二行：limit+1 的探查必须生效").isTrue();
        assertThat(page.nextCursor()).isEqualTo(page.items().get(0).recordId().value());

        List<AdminRow> ordered = read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "order", null, 50)
                .items();
        assertThat(ordered).extracting(row -> row.recordId().value()).as("keyset 的排序方向必须与游标谓词同向")
                .isSorted();
        PublicId earliest = ordered.get(0).recordId();
        List<AdminRow> afterCursor = read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "order",
                earliest, 50).items();
        assertThat(afterCursor).extracting(AdminRow::recordId).doesNotContain(earliest).contains(first, second);
    }

    @Test
    @DisplayName("他校订单不出现在本校队列（UNION 的两侧都受租户谓词约束）")
    void orderUnionIsNarrowedByTenant() {
        PublicId mine = insertSecondhandOrder(PublicId.random(), PublicId.random());
        PublicId theirs = insertSecondhandOrder(OTHER_TENANT, PublicId.random(), PublicId.random());

        assertThat(read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "order", null, 50).items())
                .extracting(AdminRow::recordId).contains(mine).doesNotContain(theirs);
    }

    @Test
    @DisplayName("未登记的 subjectType 响亮失败：不返回空页（空页看起来像\"这所学校没有数据\"）")
    void unknownSubjectFailsLoudly() {
        assertThatThrownBy(() -> read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "secrets",
                null, 10))
                .isInstanceOf(V2Exception.class)
                .extracting(failure -> ((V2Exception) failure).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    // ------------------------------------------------------------------ 审计：真表往返

    @Test
    @DisplayName("审计行落库后原样读回：摘要真的以密文存储，IP 只留 /24 前缀，target_id 是 UUID 字符串")
    void auditEntryRoundTripsThroughTheRealTable() {
        PublicId orderId = PublicId.random();
        OperationAuditEntry recorded = audit.record(schoolAdmin(),
                AdminAuditService.SensitiveAction.FORCE_REFUND, "secondhand_order", orderId,
                "争议判定成立需强制退款", "APPROVAL-2026-0001", "退款额 0", "退款额 1000", "203.0.113.77",
                "trace-admin-1");

        OperationAuditEntry stored = audit.entryOf(recorded.id()).orElseThrow();
        assertThat(stored.id()).isEqualTo(recorded.id());
        assertThat(stored.tenantId()).isEqualTo(TENANT);
        assertThat(stored.actorId()).isEqualTo(OPERATOR);
        assertThat(stored.actorRole()).isEqualTo(ActorRole.SCHOOL_ADMIN);
        assertThat(stored.action()).isEqualTo("FORCE_REFUND");
        assertThat(stored.targetType()).isEqualTo("secondhand_order");
        assertThat(stored.targetId()).as("target_id 列是 VARCHAR，PublicId 形态必须原样回放").isEqualTo(orderId);
        assertThat(stored.reason()).isEqualTo("争议判定成立需强制退款");
        assertThat(stored.approvalRef()).isEqualTo("APPROVAL-2026-0001");
        assertThat(stored.traceId()).isEqualTo("trace-admin-1");
        assertThat(stored.ipPrefix()).as("完整 IP 是 PII，入表的只能是 /24 前缀").isEqualTo("203.0.113.0/24");
        assertThat(stored.occurredAt()).isEqualTo(T0);
        assertThat(stored.beforeSummary()).as("摘要按端口契约加密封存，读回才明文").isEqualTo("退款额 0");
        assertThat(stored.afterSummary()).isEqualTo("退款额 1000");

        byte[] rawCiphertext = jdbc.queryForObject(
                "SELECT after_summary_ciphertext FROM operation_audit WHERE id = ?", byte[].class,
                bytes(recorded.id()));
        assertThat(new String(rawCiphertext, StandardCharsets.ISO_8859_1))
                .as("列里存的必须是密文：出现明文等于加密没生效")
                .doesNotContain("退款额 1000");
        assertThat(jdbc.queryForObject("SELECT reason FROM operation_audit WHERE id = ?", String.class,
                bytes(recorded.id())))
                .as("理由按原文入表，审计查询要能直接读到")
                .isEqualTo("争议判定成立需强制退款");
    }

    @Test
    @DisplayName("审计可见集：校级只看本校（平台级行读不到），平台级看\"本人租户行 + 平台级行\"且不串到别人的行")
    void auditQueriesRespectTenantAndPlatformLevel() {
        PublicId mineRow = audit.record(schoolAdmin(), AdminAuditService.SensitiveAction.ACCOUNT_BAN, "account",
                PublicId.random(), "多次骚扰他人已核实", null, null, "status=DISABLED", "10.20.30.40", null).id();
        PublicId otherSchoolRow = audit.record(new ActiveTenant(PublicId.random(), OTHER_TENANT, OTHER_TENANT,
                ActorRole.SCHOOL_ADMIN, 1L, Set.of()), AdminAuditService.SensitiveAction.ACCOUNT_BAN, "account",
                PublicId.random(), "他校封禁", null, null, null, "10.20.30.41", null).id();
        PublicId platformRow = audit.record(platformAdmin(),
                AdminAuditService.SensitiveAction.CROSS_TENANT_READ, "cross_tenant_analytics_view", null,
                "跨校统计读取", null, null, "schools=[7301] metric=dau", null, null).id();

        List<OperationAuditEntry> mine = audit.listForActor(schoolAdmin(), OPERATOR, null, 50, AuditFilter.NONE).items();
        assertThat(mine).extracting(OperationAuditEntry::id).contains(mineRow)
                .doesNotContain(otherSchoolRow, platformRow);
        assertThat(mine).as("校级管理员连平台级行都读不到：租户谓词是硬边界")
                .allSatisfy(entry -> assertThat(entry.tenantId()).isEqualTo(TENANT));

        List<OperationAuditEntry> platformView = audit.listForActor(platformAdmin(), OPERATOR, null, 50, AuditFilter.NONE).items();
        assertThat(platformView).extracting(OperationAuditEntry::id).contains(platformRow, mineRow)
                .as("平台管理员的可见集是\"本人租户行 ∪ 平台级行\"：只读 tenant_id IS NULL 会把他做的每一条强操作漏掉")
                .doesNotContain(otherSchoolRow);
        assertThat(platformView).allSatisfy(entry -> assertThat(entry.actorId()).isEqualTo(OPERATOR));
    }

    @Test
    @DisplayName("平台级管理员的默认审计查询必须读回他自己的强操作：动作行的 tenant_id 是操作者租户，不是 NULL")
    void platformAdminSeesOwnForcedActionsNotOnlyPlatformLevelRows() {
        // 平台管理员对某校订单强制退款：AdminAuditService 只在 CROSS_TENANT_READ 上记 NULL，
        // 其余动作一律记操作者自己的租户。所以"平台管理员走 tenant_id IS NULL 分支"会把他的
        // 每一条资金动作整批漏掉——正是"操作审计可追溯"最不该失效的那一类。
        PublicId refund = audit.record(platformAdmin(), AdminAuditService.SensitiveAction.FORCE_REFUND,
                "secondhand_order", PublicId.random(), "争议判定成立需强制退款", "APPROVAL-2026-0003", null,
                "settlement=ACCEPTED", "10.1.2.3", null).id();
        PublicId ban = audit.record(platformAdmin(), AdminAuditService.SensitiveAction.ACCOUNT_BAN, "account",
                PublicId.random(), "屡次发布违规内容", null, null, "status=DISABLED", "10.1.2.3", null).id();

        List<OperationAuditEntry> view = audit.listForActor(platformAdmin(), OPERATOR, null, 200,
                AuditFilter.NONE).items();

        assertThat(view).as("本人做过的资金与账号动作都要查得回来").extracting(OperationAuditEntry::id)
                .contains(refund, ban);
        assertThat(view).as("留空 actorId 的默认视图是\"本人\"，不是全站流水")
                .allSatisfy(entry -> assertThat(entry.actorId()).isEqualTo(OPERATOR));
    }

    @Test
    @DisplayName("平台管理员的可见集不放宽到别人的行：同租户的他人动作也不许串进来（把 actor 与租户两个谓词分开证）")
    void platformAdminVisibilityDoesNotExtendToOtherActors() {
        audit.record(platformAdmin(), AdminAuditService.SensitiveAction.CONTENT_FORCE_DELETE, "content",
                PublicId.random(), "违规内容已核实", null, null, "status=HIDDEN", "10.1.2.3", null);
        PublicId colleagueRowInOtherSchool = audit.record(new ActiveTenant(PublicId.random(), OTHER_TENANT,
                OTHER_TENANT, ActorRole.PLATFORM_ADMIN, 1L, Set.of(ActiveTenant.PLATFORM_SCOPE)),
                AdminAuditService.SensitiveAction.FORCE_REFUND, "secondhand_order", PublicId.random(),
                "他校平台管理员自己的退款", "APPROVAL-2026-0004", null, "settlement=ACCEPTED", "10.1.2.4",
                null).id();
        // 同一租户、不同操作者：这条才能单独证到 actor 谓词——丢掉它时"别人的行"会因为租户命中而混进来，
        // 而上面那条别校行只靠租户谓词就被挡下了，两条都不是多余也不是够用。
        PublicId colleagueRowInOwnSchool = audit.record(new ActiveTenant(PublicId.random(), TENANT, TENANT,
                ActorRole.PLATFORM_ADMIN, 1L, Set.of(ActiveTenant.PLATFORM_SCOPE)),
                AdminAuditService.SensitiveAction.ACCOUNT_BAN, "account", PublicId.random(),
                "同租户的他人封禁", null, null, "status=DISABLED", "10.1.2.5", null).id();

        assertThat(audit.listForActor(platformAdmin(), OPERATOR, null, 200, AuditFilter.NONE).items())
                .extracting(OperationAuditEntry::id)
                .doesNotContain(colleagueRowInOtherSchool, colleagueRowInOwnSchool);
    }

    @Test
    @DisplayName("审计筛选（action / from / to）在真 SQL 上生效：收了参数不筛等于给出一份假的核查清单")
    void auditFiltersNarrowTheRealQuery() {
        PublicId ban = audit.record(schoolAdmin(), AdminAuditService.SensitiveAction.ACCOUNT_BAN, "account",
                PublicId.random(), "多次骚扰他人已核实", null, null, "status=DISABLED", null, null).id();
        PublicId refund = audit.record(schoolAdmin(), AdminAuditService.SensitiveAction.FORCE_REFUND,
                "secondhand_order", PublicId.random(), "争议判定成立需强制退款", "APPROVAL-2026-0002", null,
                "settlement=ACCEPTED", null, null).id();

        assertThat(audit.listForActor(schoolAdmin(), OPERATOR, null, 100,
                new AuditFilter("ACCOUNT_BAN", null, null)).items())
                .as("按动作码筛：结果里不许混进另一类动作（审计查询是按动作码取证据的入口）")
                .extracting(OperationAuditEntry::id).contains(ban).doesNotContain(refund);

        assertThat(audit.listForActor(schoolAdmin(), OPERATOR, null, 100,
                new AuditFilter(null, T0, T0.plusSeconds(1))).items())
                .as("下界是闭区间：本批行恰好发生在 from 上，必须被算进来")
                .extracting(OperationAuditEntry::id).contains(ban, refund);
        assertThat(audit.listForActor(schoolAdmin(), OPERATOR, null, 100,
                new AuditFilter(null, T0.minusSeconds(1), T0)).items())
                .as("上界是开区间：行恰好压在 to 上时必须落到下一段——写成 <= 会让同一条动作在相邻两个窗口里各出现一次")
                .extracting(OperationAuditEntry::id).doesNotContain(ban, refund);
        assertThat(audit.listForActor(schoolAdmin(), OPERATOR, null, 100,
                new AuditFilter(null, T0.plusSeconds(1), null)).items())
                .as("下界把本批行全部排除（它们都发生在 T0）")
                .noneMatch(entry -> entry.id().equals(ban) || entry.id().equals(refund));

        assertThatThrownBy(() -> audit.listForActor(schoolAdmin(), OPERATOR, null, 100,
                new AuditFilter(null, T0.plusSeconds(3600), T0)))
                .isInstanceOf(V2Exception.class)
                .as("倒挂的时间窗返回空页，看起来像\"这个人什么都没做过\"")
                .extracting(failure -> ((V2Exception) failure).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("资金类动作缺审批引用时连审计都进不去：append-only 表没有\"作废\"这一说")
    void approvalRequiredActionIsNotRecordedWithoutRef() {
        assertThatThrownBy(() -> audit.record(schoolAdmin(), AdminAuditService.SensitiveAction.ESCROW_RELEASE,
                "secondhand_order", PublicId.random(), "放款给卖家", null, null, null, "10.1.2.3", null))
                .isInstanceOf(V2Exception.class)
                .extracting(failure -> ((V2Exception) failure).errorCode())
                .isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM operation_audit WHERE action = 'ESCROW_RELEASE'",
                Integer.class)).isZero();
    }

    // ------------------------------------------------------------------ 夹具

    private static ActiveTenant schoolAdmin() {
        return new ActiveTenant(OPERATOR, TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L, Set.of());
    }

    private static ActiveTenant platformAdmin() {
        return new ActiveTenant(OPERATOR, TENANT, TENANT, ActorRole.PLATFORM_ADMIN, 1L,
                Set.of(ActiveTenant.PLATFORM_SCOPE));
    }

    private static PublicId insertAccount(String displayName, long homeSchoolId) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO account (id, home_school_id, status, display_name, created_at, updated_at)"
                + " VALUES (?, ?, 'ACTIVE', ?, ?, ?)", bytes(id), homeSchoolId, displayName, utc(T0), utc(T0));
        return id;
    }

    private static void insertMembership(PublicId account, long tenantId, String role, Instant grantedAt,
                                         Instant revokedAt) {
        jdbc.update("INSERT INTO tenant_membership (id, tenant_id, account_id, role, granted_by, granted_at,"
                + " revoked_at, version) VALUES (?, ?, ?, ?, ?, ?, ?, 1)",
                bytes(PublicId.random()), tenantId, bytes(account), role, bytes(OPERATOR), utc(grantedAt),
                revokedAt == null ? null : utc(revokedAt));
    }

    private static PublicId insertContent(boolean withSubmittedAt) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO content (id, tenant_id, author_id, kind, state, title, visibility, anonymous,"
                + " author_verification, policy_version, reply_policy, pinned, version, submitted_at,"
                + " created_at, updated_at)"
                + " VALUES (?, ?, ?, 'POST', 'UNDER_REVIEW', '待审核内容', 'SCHOOL_ONLY', 0, 'VERIFIED', 1,"
                + " 'ANYONE', 0, 1, ?, ?, ?)",
                bytes(id), TENANT, bytes(PublicId.random()),
                withSubmittedAt ? utc(T0.plusSeconds(600)) : null, utc(T0), utc(T0));
        return id;
    }

    /** 作者列的期望值取自库里那一行本身：拿测试自己造的 id 反推等于自证。 */
    private static String authorOf(PublicId contentId) {
        byte[] raw = jdbc.queryForObject("SELECT author_id FROM content WHERE id = ?", byte[].class,
                bytes(contentId));
        return uuid(raw).toString();
    }

    private static PublicId insertSecondhandOrder(PublicId buyer, PublicId seller) {
        return insertSecondhandOrder(TENANT, buyer, seller);
    }

    private static PublicId insertSecondhandOrder(long tenantId, PublicId buyer, PublicId seller) {
        PublicId id = PublicId.random();
        // order_no 上的是 (tenant_id, order_no) 唯一键，而 UUIDv7 的前 8 位是毫秒时间戳：
        // 截前缀做订单号会在同一毫秒内的两行间撞键（本 IT 第一跑就是这么炸的）。
        jdbc.update("INSERT INTO secondhand_order (id, tenant_id, order_no, listing_id, buyer_id, seller_id,"
                + " item_title, amount_minor, currency, order_state, payment_state, shipping_state,"
                + " escrow_state, settlement_state, refunded_minor, version, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, '冒烟商品', 1000, 'CNY', 'PAID', 'PAID', 'NOT_SHIPPED',"
                + " 'HELD', 'NOT_SETTLED', 0, 1, ?, ?)",
                bytes(id), tenantId, "SH-" + id.value(), bytes(PublicId.random()), bytes(buyer),
                bytes(seller), utc(T0), utc(T0));
        return id;
    }

    private static PublicId insertErrandOrder(PublicId rider, PublicId publisher) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO errand_order (id, tenant_id, order_no, campus_id, requester_id, rider_id,"
                + " required_rider_tier, distance_meters, service_window_start, service_window_end,"
                + " service_type, fee_minor, currency, rider_income_minor, platform_fee_minor, pickup_point,"
                + " deliver_to_point, order_state, payment_state, settlement_state, version,"
                + " created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, 1, 800, ?, ?, 'DELIVERY', 1200, 'CNY', 1000, 200, 'A1',"
                + " 'B2', 'ACCEPTED', 'PAID', 'NOT_SETTLED', 1, ?, ?)",
                bytes(id), TENANT, "ER-" + id.value(), bytes(PublicId.random()), bytes(publisher),
                bytes(rider), utc(T0.plusSeconds(60)), utc(T0.plusSeconds(3600)), utc(T0), utc(T0));
        return id;
    }

    /** 管理端行按 subjectType 定位；同一容器里其它用例会留下别的行，所以只在自己的 id 集合里找。 */
    private static AdminRow onlyRow(List<AdminRow> rows, PublicId recordId) {
        return rows.stream().filter(row -> row.recordId().equals(recordId)).findFirst().orElseThrow(
                () -> new AssertionError("管理端列表没读到行 " + recordId + "，实际：" + rows.stream()
                        .map(row -> row.recordId().value()).toList()));
    }

    private static String field(AdminRow row, String name) {
        Optional<AdminReadGateway.AdminField> field = row.fields().stream()
                .filter(candidate -> candidate.name().equals(name)).findFirst();
        assertThat(field).as("字段表里没有登记 %s", name).isPresent();
        return field.orElseThrow().value();
    }

    /**
     * DATETIME(6) 列存 UTC 挂钟：绑 {@code java.sql.Timestamp} 会被驱动按 JVM 默认时区换算一次，
     * 东八度机器上种下的行比谓词晚 8 小时——"本机绿、UTC 机器红"的那种假象源。
     */
    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static UUID toUuid(PublicId id) {
        return id.uuid();
    }

    private static byte[] bytes(PublicId id) {
        return bytes(id.uuid());
    }

    private static byte[] bytes(UUID uuid) {
        ByteBuffer buffer = ByteBuffer.allocate(16);
        buffer.putLong(uuid.getMostSignificantBits());
        buffer.putLong(uuid.getLeastSignificantBits());
        return buffer.array();
    }

    /** BINARY(16) → UUID：与 {@link #bytes(UUID)} 同一套大端序（与 UuidBytes 一致）。 */
    private static UUID uuid(byte[] raw) {
        ByteBuffer buffer = ByteBuffer.wrap(raw);
        return new UUID(buffer.getLong(), buffer.getLong());
    }
}
