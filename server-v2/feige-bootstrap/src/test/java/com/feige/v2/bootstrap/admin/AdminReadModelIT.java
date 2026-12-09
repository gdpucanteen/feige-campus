package com.feige.v2.bootstrap.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.domain.School;
import com.feige.v2.infrastructure.db.JooqAuditTrail;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.commerce.JooqIdempotentCommandRepository;
import com.feige.v2.infrastructure.db.identity.JooqSchoolRepository;
import com.feige.v2.infrastructure.db.platform.JooqAdminReadGateway;
import com.feige.v2.infrastructure.db.platform.JooqOperationAuditGateway;
import com.feige.v2.infrastructure.db.platform.JooqSecondhandOrderReportingGateway;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.rest.admin.V2AdminOperationController;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.SecondhandOrderReportingService;
import com.feige.v2.platform.port.AdminReadGateway;
import com.feige.v2.platform.port.AdminReadGateway.AdminRow;
import com.feige.v2.platform.port.OperationAuditGateway;
import com.feige.v2.platform.port.OperationAuditGateway.AuditFilter;
import com.feige.v2.platform.port.OperationAuditGateway.OperationAuditEntry;
import com.feige.v2.platform.port.SecondhandOrderReportingGateway;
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
    private static SecondhandOrderReportingGateway orderReporting;
    private static AdminAuditService audit;
    private static JooqAuditTrail identityAudit;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过（含 V22 submitted_at）").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        DSLContext dsl = DSL.using(dataSource, SQLDialect.MYSQL);
        orderReporting = new JooqSecondhandOrderReportingGateway(dsl, new JooqIdempotentCommandRepository(dsl));
        read = new JooqAdminReadGateway(dsl);
        audit = new AdminAuditService(new JooqOperationAuditGateway(dsl, new AesGcmCipher(CIPHER_KEY)),
                TimeProvider.fixed(T0));
        identityAudit = new JooqAuditTrail(dsl, new AesGcmCipher(CIPHER_KEY));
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

        AdminRow row = onlyRow(read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "user", null, 50, AdminReadGateway.AdminFilter.none())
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

        AdminRow row = onlyRow(read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "user", null, 50, AdminReadGateway.AdminFilter.none())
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

        List<AdminRow> rows = read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "user", null, 50, AdminReadGateway.AdminFilter.none())
                .items();

        assertThat(rows).extracting(row -> row.recordId()).contains(mine).doesNotContain(theirs, unbound);
    }

    // ------------------------------------------------------- users：verification 那一格的事实源
    //
    // 这一格不在 account 上，是 student_verification 的跨表推导值。真库才答得了这几个问题：
    // 那条相关子查询在这套 schema 上到底跑不跑得通（列名/表名/关联条件写错=那条路由现网 500）、
    // 六格状态各自筛出来的是不是该筛的那些人、他校的认证记录会不会让本校看起来"已认证"、
    // 以及最要紧的一条：**同一句里出现两次的同一条表达式，SELECT 与 WHERE 会不会挑中不同的行**。

    @Test
    @DisplayName("verification：取本校最新一条认证记录，六格状态各自可筛，从未提交折成 UNVERIFIED")
    void verificationColumnFollowsThisSchoolsLatestRecord() {
        PublicId neverApplied = insertAccount("从未提交认证", TENANT);
        PublicId verified = insertAccount("认证通过", TENANT);
        PublicId pending = insertAccount("待审核", TENANT);
        PublicId rejected = insertAccount("认证被驳回", TENANT);
        PublicId expired = insertAccount("认证已过期", TENANT);
        PublicId revoked = insertAccount("已撤销", TENANT);
        // 历史行不得被覆盖：同一账号留下 PENDING→VERIFIED 两行，读最新那条
        insertVerification(TENANT, verified, "PENDING", T0.minusSeconds(7200));
        insertVerification(TENANT, verified, "VERIFIED", T0.minusSeconds(3600));
        insertVerification(TENANT, pending, "PENDING", T0.minusSeconds(1800));
        insertVerification(TENANT, rejected, "REJECTED", T0.minusSeconds(1200));
        insertVerification(TENANT, expired, "EXPIRED", T0.minusSeconds(900));
        insertVerification(TENANT, revoked, "VERIFIED", T0.minusSeconds(600));
        insertVerification(TENANT, revoked, "REVOKED", T0);

        Map<String, String> column = verificationColumn(null);
        assertThat(column).as("这一格恒有值：coalesce 兜底，从未提交不是 null 而是 UNVERIFIED")
                .containsEntry(neverApplied.value(), "UNVERIFIED")
                .containsEntry(verified.value(), "VERIFIED")
                .containsEntry(pending.value(), "PENDING")
                .containsEntry(rejected.value(), "REJECTED")
                .containsEntry(expired.value(), "EXPIRED")
                .containsEntry(revoked.value(), "REVOKED");

        for (String value : List.of("UNVERIFIED", "PENDING", "VERIFIED", "REJECTED", "EXPIRED", "REVOKED")) {
            Map<String, String> filtered = verificationColumn(value);
            assertThat(filtered).as("六格状态每格都要真筛得出人（筛不中就是空页，那与收下不筛是同一种糊弄）")
                    .isNotEmpty();
            assertThat(filtered.values()).as("按 %s 筛回来的每一行，下发的那一格也得是 %s", value, value)
                    .containsOnly(value);
        }
        assertThat(verificationColumn("VERIFIED")).containsKey(verified.value());
        assertThat(verificationColumn("REVOKED")).containsKey(revoked.value())
                .as("筛 REVOKED 时不许把「曾经通过认证」的那位一起带出来")
                .doesNotContainKey(verified.value());
        assertThat(verificationColumn("UNVERIFIED")).containsKey(neverApplied.value());
    }

    @Test
    @DisplayName("他校的认证记录不进本校那一格：账号在本校队列里，但读作 UNVERIFIED")
    void otherSchoolsVerificationDoesNotLeak() {
        PublicId mine = insertAccount("只在他校认证过", TENANT);
        insertVerification(OTHER_TENANT, mine, "VERIFIED", T0);

        assertThat(verificationColumn(null)).containsEntry(mine.value(), "UNVERIFIED");
        assertThat(verificationColumn("VERIFIED"))
                .as("跨校记录让本校看起来已认证，是最难发现的一种串校：那一格决定放行哪些操作")
                .doesNotContainKey(mine.value());
    }

    @Test
    @DisplayName("同秒两条记录的平手裁决是 id 序：谁赢由 id 定、不由插入顺序定（反着放必须反着赢）")
    void sameSecondTieIsBrokenByIdOrderNotInsertionOrder() {
        // 两个账号的插入顺序一模一样（第一条 PENDING、第二条 VERIFIED），只有那一行的 id 先后相反。
        // 如果赢的是"最后插进来的那条"，两枚账号会给出同一个答案——那正是这一组镜像夹具要挡住的事。
        PublicId verifiedWins = insertAccount("同秒两条：VERIFIED 的 id 较大", TENANT);
        insertVerification(idAtMillis(1L), TENANT, verifiedWins, "PENDING", T0);
        insertVerification(idAtMillis(2L), TENANT, verifiedWins, "VERIFIED", T0);
        PublicId pendingWins = insertAccount("同秒两条：VERIFIED 的 id 较小", TENANT);
        insertVerification(idAtMillis(3L), TENANT, pendingWins, "VERIFIED", T0);
        insertVerification(idAtMillis(4L), TENANT, pendingWins, "PENDING", T0);

        assertThat(verificationColumn(null))
                .as("同秒时赢的是 id 较大的那条，与状态本身是谁无关")
                .containsEntry(verifiedWins.value(), "VERIFIED")
                .containsEntry(pendingWins.value(), "PENDING");
        // 筛与投影必须同解：这两位各只属于一格，另一格不许也把他带出来
        assertThat(verificationColumn("VERIFIED")).containsKey(verifiedWins.value())
                .doesNotContainKey(pendingWins.value());
        assertThat(verificationColumn("PENDING")).containsKey(pendingWins.value())
                .doesNotContainKey(verifiedWins.value());
    }

    @Test
    @DisplayName("库里的陌生认证状态原样交给交付层：coalesce 不许把它折成 UNVERIFIED，也不许当没这条记录")
    void corruptStatusIsHandedUpUnchangedRatherThanFolded() {
        PublicId corrupt = insertAccount("认证状态是契约外拼法", TENANT);
        insertVerification(TENANT, corrupt, "GRADUATED", T0);

        assertThat(verificationColumn(null)).as("网关不判断取值域：那是交付层（契约边界）的活")
                .containsEntry(corrupt.value(), "GRADUATED");
        assertThat(verificationColumn("UNVERIFIED"))
                .as("有记录但值读不懂 ≠ 没有记录：折成 UNVERIFIED 会替一次真实提交出具\"从未提交\"")
                .doesNotContainKey(corrupt.value());
        assertThat(verificationColumn("VERIFIED")).doesNotContainKey(corrupt.value());
    }

    /**
     * {@code content.kind} 这一列的真值域就是 {@code ContentType} 那六格（台账 §74 的契约修正靠这条事实撑着）。
     *
     * <p>为什么要在真库上钉：管理端那一格的值域改成了 {@code AdminContentKind}（六格），依据是
     * "列里没有声明域、写入方只有内容域聚合、它写的是 {@code type().name()}"。这三条里任何一条不在，
     * 新值域就是又一枚编造的枚举。所以这里让列真的收下六格，并证明读模型把它们各归各地交上来。
     * 列上的声明域只写在 COMMENT 里（V1 基线那行是 {@code 'POST/LOST_AND_FOUND/DRAFT/ANNOUNCEMENT'}，
     * 四格、比领域枚举少 REPOST/POLL），MySQL 也不执行注释——注释同样不是事实源，这就是它要靠用例钉的原因。
     */
    @Test
    @DisplayName("content.kind 列真收得下 ContentType 的六格，且逐格原样交上来")
    void contentKindColumnHoldsEveryDomainEnumValue() {
        Map<String, String> seeded = new LinkedHashMap<>();
        for (String kind : List.of("POST", "LOST_AND_FOUND", "REPOST", "POLL", "ANNOUNCEMENT", "DRAFT")) {
            seeded.put(insertContentWithKind(kind).value(), kind);
        }

        Map<String, String> column = contentKindColumn();
        for (Map.Entry<String, String> entry : seeded.entrySet()) {
            assertThat(column).as("%s 这一格读不回来 = 列收不下它，新值域就是编造", entry.getValue())
                    .containsEntry(entry.getKey(), entry.getValue());
        }
        // 公开 ContentKind 里那些内容域发不出的值，列照样收得下（VARCHAR 无声明域）——
        // 也就是说"契约按列登记"不够，必须有交付层那道闸；这一条与上面那条是一对。
        PublicId foreign = insertContentWithKind("SECONDHAND");
        assertThat(contentKindColumn()).as("网关不判断取值域：那是交付层（契约边界）的活")
                .containsEntry(foreign.value(), "SECONDHAND");
    }

    private static PublicId insertContentWithKind(String kind) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO content (id, tenant_id, author_id, kind, state, title, visibility, anonymous,"
                + " author_verification, policy_version, reply_policy, pinned, version, submitted_at,"
                + " created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, 'PUBLISHED', ?, 'SCHOOL_ONLY', 0, 'VERIFIED', 1, 'ANYONE', 0, 1, ?, ?, ?)",
                bytes(id), TENANT, bytes(PublicId.random()), kind, "kind 值域用例",
                utc(T0.plusSeconds(60)), utc(T0), utc(T0));
        return id;
    }

    private static Map<String, String> contentKindColumn() {
        List<AdminRow> rows = read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "content", null, 200,
                AdminReadGateway.AdminFilter.none()).items();
        Map<String, String> column = new LinkedHashMap<>();
        for (AdminRow row : rows) {
            column.put(row.recordId().value(), field(row, "kind"));
        }
        return column;
    }

    /** 本校用户队列里 {@code accountId → verification 那一格}；{@code filterValue} 为 null 时不参与查询。 */
    private static Map<String, String> verificationColumn(String filterValue) {
        List<AdminRow> rows = read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "user", null, 200,
                new AdminReadGateway.AdminFilter(null, null, null, null, filterValue)).items();
        Map<String, String> column = new LinkedHashMap<>();
        for (AdminRow row : rows) {
            column.put(row.recordId().value(), field(row, "verification"));
        }
        return column;
    }

    // ------------------------------------------------------------------ contents：送审时刻

    @Test
    @DisplayName("submitted_at 读回是 UTC 挂钟字符串：交付层按它转契约时刻，历史行则是 null")
    void contentRowCarriesSubmittedAtAndAuthor() {
        PublicId withFact = insertContent(true);
        PublicId legacy = insertContent(false);

        AdminRow row = onlyRow(read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "content",
                null, 50, AdminReadGateway.AdminFilter.none()).items(), withFact);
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
                null, 50, AdminReadGateway.AdminFilter.none()).items(), legacy);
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

        List<AdminRow> rows = read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "order", null, 20, AdminReadGateway.AdminFilter.none())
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
    @DisplayName("会员支付单也进订单队列：bizType=VIP、支付态映射成订单态、paymentId 就是支付单 id，且非 VIP 支付不重复成行")
    void orderSubjectCarriesVipPaymentsWithMappedState() {
        PublicId payer = PublicId.random();
        PublicId paid = insertPaymentOrder(payer, "VIP", "PAID");
        PublicId authorized = insertPaymentOrder(payer, "VIP", "AUTHORIZED");
        PublicId failed = insertPaymentOrder(payer, "VIP", "FAILED");
        PublicId secondhandPayment = insertPaymentOrder(payer, "SECONDHAND", "PAID");

        List<AdminRow> rows = read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "order", null, 20,
                AdminReadGateway.AdminFilter.none()).items();

        AdminRow vipRow = onlyRow(rows, paid);
        assertThat(field(vipRow, "bizType")).isEqualTo("VIP");
        assertThat(vipRow.state()).as("支付 PAID 原样落到订单态域").isEqualTo("PAID");
        assertThat(field(vipRow, "amountMinor")).as("会员单金额列也叫 amount_minor").isEqualTo("1500");
        assertThat(field(vipRow, "buyerUserId")).as("会员单的付款人就是 payer_id").isEqualTo(toUuid(payer).toString());
        assertThat(field(vipRow, "paymentId")).isEqualTo(toUuid(paid).toString());
        assertThat(field(vipRow, "sellerUserId")).isNull();
        assertThat(field(vipRow, "riderUserId")).isNull();

        AdminRow authorizedRow = onlyRow(rows, authorized);
        assertThat(authorizedRow.state()).as("AUTHORIZED 是'钱被占住未扣款'，映射成 RESERVED，不是 PAID")
                .isEqualTo("RESERVED");

        AdminRow failedRow = onlyRow(rows, failed);
        assertThat(failedRow.state()).as("FAILED 不能原样漏进订单态值域，映射成 CANCELLED").isEqualTo("CANCELLED");

        assertThat(rows).as("非 VIP 的支付单不得并进来，否则同一笔二手/跑腿单在队列里出现两次")
                .extracting(AdminRow::recordId).doesNotContain(secondhandPayment);
    }

    @Test
    @DisplayName("UNION 派生表上的游标翻页：按 id 升序 keyset，limit+1 决定 hasMore")
    void orderSubjectPagesOverTheDerivedTable() {
        PublicId first = insertSecondhandOrder(PublicId.random(), PublicId.random());
        PublicId second = insertSecondhandOrder(PublicId.random(), PublicId.random());
        insertErrandOrder(PublicId.random(), PublicId.random());

        CursorPage<AdminRow> page = read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "order",
                null, 1, AdminReadGateway.AdminFilter.none());
        assertThat(page.items()).hasSize(1);
        assertThat(page.hasMore()).as("库里至少还有第二行：limit+1 的探查必须生效").isTrue();
        assertThat(page.nextCursor()).isEqualTo(page.items().get(0).recordId().value());

        List<AdminRow> ordered = read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "order", null, 50, AdminReadGateway.AdminFilter.none())
                .items();
        assertThat(ordered).extracting(row -> row.recordId().value()).as("keyset 的排序方向必须与游标谓词同向")
                .isSorted();
        PublicId earliest = ordered.get(0).recordId();
        List<AdminRow> afterCursor = read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "order",
                earliest, 50, AdminReadGateway.AdminFilter.none()).items();
        assertThat(afterCursor).extracting(AdminRow::recordId).doesNotContain(earliest).contains(first, second);
    }

    @Test
    @DisplayName("他校订单不出现在本校队列（UNION 的两侧都受租户谓词约束）")
    void orderUnionIsNarrowedByTenant() {
        PublicId mine = insertSecondhandOrder(PublicId.random(), PublicId.random());
        PublicId theirs = insertSecondhandOrder(OTHER_TENANT, PublicId.random(), PublicId.random());

        assertThat(read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "order", null, 50, AdminReadGateway.AdminFilter.none()).items())
                .extracting(AdminRow::recordId).contains(mine).doesNotContain(theirs);
    }

    @Test
    @DisplayName("未登记的 subjectType 响亮失败：不返回空页（空页看起来像\"这所学校没有数据\"）")
    void unknownSubjectFailsLoudly() {
        assertThatThrownBy(() -> read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "secrets",
                null, 10, AdminReadGateway.AdminFilter.none()))
                .isInstanceOf(V2Exception.class)
                .extracting(failure -> ((V2Exception) failure).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    // ------------------------------------------------------------------ 全 subject 遍历与统计总览

    /**
     * 分母取自注册表本身：新增 subject 只要进注册表就被这条用例在真库上 SELECT 一次。
     *
     * <p>这条用例存在的理由是三个已经在现网 500 的 subject：{@code board} 与 {@code activity}
     * 表上根本没有 {@code created_at} 列，{@code ad_slot} 也没有——照抄别的 subject 的投影后，
     * MySQL 在解析阶段就报 Unknown column，而 mock 台架（喂预造 AdminRow）全绿。
     * 空库也照样能证：列名解析与谓词都发生在有行之前。
     */
    @Test
    @DisplayName("每个登记的 subject 都必须能在真库上跑通列表与导出：列形状错就是那条路由现网 500")
    void everyRegisteredSubjectIsExecutableOnRealSchema() {
        java.util.Set<String> subjects = read.subjectTypes();
        // 两族键名各有现役调用方：小写 = 管理端列表路由，大写 = 导出任务（ExportJob.subjectType）
        assertThat(subjects).as("注册表本身就是遍历的分母，不能靠人记得补用例")
                .contains("user", "content", "order", "board", "activity", "course", "page",
                        "announcement", "rating", "feedback", "FEEDBACK_TICKET", "AD_SLOT");

        for (String subject : subjects) {
            String label = subject;
            assertThatCode(() -> read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), subject, null, 10, AdminReadGateway.AdminFilter.none()))
                    .as("列表查询在真库上跑不通：" + label).doesNotThrowAnyException();
            assertThatCode(() -> read.exportBatch(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), subject,
                    null, 10)).as("导出批次在真库上跑不通：" + label).doesNotThrowAnyException();
        }
    }

    /**
     * 契约的 {@code resource} 词表 ↔ 读模型 subject 词表，两头都用真事实做分母。
     *
     * <p>为什么打在真注册表而不是抄一份清单：导出这条路此前坏在"两套词表没人翻译"——契约写
     * {@code USERS}，读模型只认 {@code user}，于是九个契约取值全部 400。交付层现在有一张映射表，
     * 而映射表会不会再次失效，取决于<b>读模型今天到底登记了哪些主体</b>——那正是
     * {@link JooqAdminReadGateway#subjectTypes()} 在说的话。所以这里让它自己回答：
     * 九个契约取值（Agent D 整改后 PAYMENTS/LEDGER/VERIFICATIONS/AUDIT_LOGS 也已接进读模型）
     * 必须逐个命中真注册表。任何人改名、删主体或新增一个可导出主体，这条用例都会立刻要求更新映射表。
     */
    @Test
    @DisplayName("导出的契约取值映射必须逐个落在真注册表上：九个取值读得到的全部命中")
    void exportResourceMappingTracksTheRealSubjectRegistry() {
        Set<String> subjects = read.subjectTypes();
        Map<V2AdminOperationController.ExportResource, String> mapped = Map.of(
                V2AdminOperationController.ExportResource.CONTENTS, "content",
                V2AdminOperationController.ExportResource.USERS, "user",
                V2AdminOperationController.ExportResource.ORDERS, "order",
                V2AdminOperationController.ExportResource.RATINGS, "rating",
                V2AdminOperationController.ExportResource.FEEDBACK, "feedback",
                V2AdminOperationController.ExportResource.PAYMENTS, "payment",
                V2AdminOperationController.ExportResource.LEDGER, "ledger",
                V2AdminOperationController.ExportResource.VERIFICATIONS, "verification",
                V2AdminOperationController.ExportResource.AUDIT_LOGS, "audit_log");
        mapped.forEach((resource, expectedSubject) -> {
            assertThat(resource.subjectType()).as("契约 %s 应翻成 %s", resource, expectedSubject)
                    .isEqualTo(expectedSubject);
            assertThat(subjects).as("映射指向的主体在真注册表里不存在：导出会在这里 400")
                    .contains(expectedSubject);
        });
    }

    @Test
    @DisplayName("没有创建时刻列的 subject 不接受按时间窗统计：静默丢掉时间窗会给出一个假的总数")
    void statsTimeWindowOnSubjectWithoutCreatedAtFailsLoudly() {
        assertThatThrownBy(() -> read.stats(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "board", T0,
                T0.plusSeconds(3600)))
                .isInstanceOf(V2Exception.class)
                .extracting(failure -> ((V2Exception) failure).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThat(read.stats(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "board", null, null))
                .as("不设窗口时按行统计仍然可用（board 的行是真实存在的）")
                .allSatisfy(row -> assertThat(row.tenantId()).isEqualTo(TENANT));
    }

    @Test
    @DisplayName("统计总览七个指标各自口径可核：存量不看窗口，流水看 [from,to)，两张订单表的钱要数到一起")
    void overviewMetricsReportEachDeclaredMetric() {
        // 独立租户：容器在整类用例间共享，只有把 scope 收到自己的租户上，"等于几"这种断言才有意义
        long home = 7303L;
        insertContent(home, "PUBLISHED", T0.minusSeconds(86400), null);
        insertContent(home, "DRAFT", T0.plusSeconds(60), null);
        insertContent(home, "PUBLISHED", T0.plusSeconds(120), null);
        insertSession(home, PublicId.random(), "ACTIVE", T0.minusSeconds(60));
        PublicId repeatAccount = PublicId.random();
        insertSession(home, repeatAccount, "ACTIVE", T0.minusSeconds(30));
        insertSession(home, repeatAccount, "ACTIVE", T0.minusSeconds(20));
        insertSession(home, PublicId.random(), "REVOKED", T0.minusSeconds(10));
        insertVerification(home, T0.minusSeconds(120));
        insertVerification(home, T0.minusSeconds(7200));
        insertSecondhandOrder(home, PublicId.random(), PublicId.random());
        insertErrandOrder(home, PublicId.random(), PublicId.random());
        insertRefund(home, 3500L, "SUCCEEDED", T0.minusSeconds(60));
        insertRefund(home, 9999L, "FAILED", T0.minusSeconds(60));

        Map<String, Long> metrics = new LinkedHashMap<>();
        read.overviewMetrics(AdminReadGateway.TenantScoped.self(home, OPERATOR), T0.minusSeconds(3600),
                T0.plusSeconds(3600)).forEach(row -> metrics.merge(row.metric(), row.value(), Long::sum));

        assertThat(metrics).containsOnlyKeys("publishedContentCount", "newContentCount", "activeUserCount",
                "newVerificationCount", "orderCount", "gmvAmountMinor", "refundAmountMinor",
                // V120/看板扩展：契约已声明在线骑手与客户端错误存量，缺键即响应与契约不一致。
                "onlineRiderCount", "openClientErrorCount");
        assertThat(metrics.get("publishedContentCount")).as("存量：只数 PUBLISHED，且不看窗口").isEqualTo(2L);
        assertThat(metrics.get("newContentCount")).as("流水：窗口内新建，与状态无关；窗口外那条不算").isEqualTo(2L);
        assertThat(metrics.get("activeUserCount")).as("按不同账号去重，已吊销会话不计").isEqualTo(2L);
        assertThat(metrics.get("newVerificationCount")).as("窗口外的送审不能算进本段").isEqualTo(1L);
        assertThat(metrics.get("orderCount")).as("二手与跑腿都要进同一个数").isEqualTo(2L);
        assertThat(metrics.get("gmvAmountMinor")).as("成交额 = 两表已支付金额之和（1000 + 1200）").isEqualTo(2200L);
        assertThat(metrics.get("refundAmountMinor")).as("只累加成功的退款").isEqualTo(3500L);
        assertThat(metrics.get("onlineRiderCount")).as("本夹具没有在线骑手").isZero();
        assertThat(metrics.get("openClientErrorCount")).as("本夹具没有客户端错误").isZero();

        assertThat(read.overviewMetrics(AdminReadGateway.TenantScoped.self(9999L, OPERATOR),
                T0.minusSeconds(3600), T0.plusSeconds(3600)))
                .as("换一个租户就一个都数不到：总览同样受 scope 收窄，不是全站汇总")
                .allSatisfy(row -> assertThat(row.value()).isZero());
    }

    @Test
    @DisplayName("按天序列：新增用户数来自 account.created_at（home_school_id），新增会话数另算")
    void dailySeriesSeparatesNewUsersFromNewSessions() {
        // 独立租户：容器共享，只有把 scope 收到自己租户上，"等于几"才有意义
        long home = 7304L;
        insertAccount("新用户甲", home);
        insertAccount("新用户乙", home);
        insertAccount("新用户丙", home);
        insertAccount("他校用户", OTHER_TENANT);
        PublicId repeat = PublicId.random();
        insertSession(home, repeat, "ACTIVE", T0.minusSeconds(60));
        insertSession(home, repeat, "ACTIVE", T0.minusSeconds(30));

        Map<String, Long> metrics = new LinkedHashMap<>();
        read.dailySeries(AdminReadGateway.TenantScoped.self(home, OPERATOR),
                        T0.minusSeconds(3600), T0.plusSeconds(3600))
                .forEach(row -> metrics.merge(row.metric(), row.value(), Long::sum));

        assertThat(metrics.get("newUserCount"))
                .as("本校 3 个账号；他校账号不计入（租户列是 home_school_id）").isEqualTo(3L);
        assertThat(metrics.get("newSessionCount"))
                .as("2 条设备会话不等于 2 个新增用户；两格各自统计").isEqualTo(2L);
    }

    @Test
    @DisplayName("二手日序列把赠送单与付费单分开：赠送完成数不混入付费 GMV")
    void dailySeriesSeparatesFreeGiftOrdersFromPaidTrade() {
        long home = 7305L;
        PublicId paid = insertSecondhandOrder(home, PublicId.random(), PublicId.random());
        PublicId gift = insertSecondhandOrder(home, PublicId.random(), PublicId.random(), true);
        PublicId unpaid = insertSecondhandOrder(home, PublicId.random(), PublicId.random());
        jdbc.update("UPDATE secondhand_order SET payment_state = 'UNPAID', order_state = 'CREATED' WHERE id = ?",
                bytes(unpaid));
        jdbc.update("UPDATE secondhand_order SET completed_at = ? WHERE id IN (?, ?)",
                utc(T0.plusSeconds(120)), bytes(paid), bytes(gift));

        Map<String, Long> metrics = new LinkedHashMap<>();
        read.dailySeries(AdminReadGateway.TenantScoped.self(home, OPERATOR), T0.minusSeconds(3600),
                        T0.plusSeconds(3600))
                .forEach(row -> metrics.merge(row.metric(), row.value(), Long::sum));

        assertThat(metrics.get("secondhandOrderCount")).as("成交订单只包含支付成功的普通二手单")
                .isEqualTo(1L);
        assertThat(metrics.get("secondhandGiftOrderCount")).as("单独统计赠送订单").isEqualTo(1L);
        assertThat(metrics.get("secondhandGmvAmountMinor")).as("赠送和未支付单不进入二手成交额").isEqualTo(1000L);
        assertThat(metrics.get("secondhandOrderCompletedCount")).isEqualTo(2L);
        assertThat(metrics.get("secondhandGiftOrderCompletedCount")).as("赠送完成量单独统计").isEqualTo(1L);
    }

    @Test
    void dailySeriesCountsOfflineListingsAtRegistrationWithinTheSchoolAndWindow() {
        long school = 7319L;
        Instant from = Instant.parse("2026-10-04T00:00:00Z");
        Instant to = from.plusSeconds(172_800);
        insertSoldListing(school, from.minusSeconds(1));
        insertSoldListing(school, from);
        insertSoldListing(school, from.plusSeconds(86_400));
        insertSoldListing(school, to);
        insertSoldListing(school, null);
        insertSoldListing(OTHER_TENANT, from);

        var scope = AdminReadGateway.TenantScoped.self(school, OPERATOR);
        assertThat(read.dailySeries(scope, from, to))
                .containsExactlyInAnyOrder(
                        new AdminReadGateway.DailySeriesRow("2026-10-04", "secondhandOfflineSoldListingCount", 1L),
                        new AdminReadGateway.DailySeriesRow("2026-10-05", "secondhandOfflineSoldListingCount", 1L));
        assertThat(read.funnel(scope, from, to).orderCompletedCount()).isZero();
    }

    private void insertSoldListing(long school, Instant soldOfflineAt) {
        jdbc.update("INSERT INTO secondhand_listing(id, tenant_id, seller_id, title, price_minor,"
                        + " state, created_at, updated_at, sold_offline_at)"
                        + " VALUES (?, ?, ?, 'offline report fixture', 1000, 'SOLD', ?, ?, ?)",
                bytes(PublicId.random()), school, bytes(PublicId.random()), utc(T0.minusSeconds(2_592_000)),
                utc(T0), soldOfflineAt == null ? null : utc(soldOfflineAt));
    }

    @Test
    void secondhandEfficiencyUsesFirstPublicListingCohortAndRefundsAtTheCutoff() {
        long school = 7320L;
        Instant from = Instant.parse("2026-10-01T00:00:00Z");
        Instant first = from.plus(1, java.time.temporal.ChronoUnit.DAYS);
        Instant asOf = from.plus(20, java.time.temporal.ChronoUnit.DAYS);
        var listings = new java.util.ArrayList<PublicId>();
        for (int i = 0; i < 10; i++) {
            listings.add(efficiencyListing(school, first, 1000));
        }
        var fields = List.of(new String[]{"BOOKS", "F2F"}, new String[]{"BOOKS", "EXPRESS"},
                new String[]{"DIGITAL", "F2F"}, new String[]{"BOOKS", "F2F"});
        for (int i = 0; i < fields.size(); i++) {
            jdbc.update("UPDATE secondhand_listing SET category='OTHER', trade_mode='EXPRESS_PAID',"
                            + " first_on_sale_category=?, first_on_sale_trade_mode=? WHERE id=?",
                    fields.get(i)[0], fields.get(i)[1], bytes(listings.get(i)));
        }
        efficiencyListing(school, asOf.minusSeconds(86_400), 1000);
        efficiencyListing(school, asOf.minusSeconds(172_800), 1000);
        efficiencyListing(school, first, 0);
        efficiencyListing(school, from.minusSeconds(1), 1000);
        efficiencyListing(school, asOf, 1000);
        efficiencyListing(OTHER_TENANT, first, 1000);

        PublicId laterRefunded = efficiencyOrder(school, listings.get(0), first, 1, false);
        PublicId partiallyRefunded = efficiencyOrder(school, listings.get(1), first, 2, false);
        jdbc.update("UPDATE secondhand_order SET payment_state='REFUNDED_PARTIAL', refunded_minor=100 WHERE id=?",
                bytes(partiallyRefunded));
        efficiencyOrder(school, listings.get(1), first, 3, false);
        efficiencyOrder(school, listings.get(2), first, 4, false);
        efficiencyOrder(school, listings.get(3), first, 8, false);
        PublicId alreadyRefunded = efficiencyOrder(school, listings.get(4), first, 1, false);
        efficiencyOrder(school, listings.get(5), first, 7, false);
        efficiencyOrder(school, listings.get(6), first, 1, true);
        efficiencyOrder(OTHER_TENANT, listings.get(7), first, 1, false);
        efficiencyOrder(school, listings.get(8), first, 19, false);
        auditFullRefund(school, alreadyRefunded, asOf.minusSeconds(1));
        auditFullRefund(school, laterRefunded, asOf.plusSeconds(1));

        var scope = AdminReadGateway.TenantScoped.self(school, OPERATOR);
        assertThat(read.secondhandEfficiency(scope, from, asOf))
                .isEqualTo(new AdminReadGateway.SecondhandEfficiency(10, 2, 3, 5, 345_600L, 1));
        assertThat(read.secondhandEfficiency(scope, from, asOf,
                new AdminReadGateway.SecondhandEfficiencyFilter("BOOKS", "F2F")))
                .isEqualTo(new AdminReadGateway.SecondhandEfficiency(2, 0, 1, 2, 388_800L, 0));
        assertThat(read.secondhandEfficiency(scope, from, asOf,
                new AdminReadGateway.SecondhandEfficiencyFilter(null, "F2F")))
                .isEqualTo(new AdminReadGateway.SecondhandEfficiency(3, 0, 2, 3, 345_600L, 0));
        assertThat(read.secondhandEfficiency(scope, from, asOf,
                new AdminReadGateway.SecondhandEfficiencyFilter("OTHER", null)))
                .isEqualTo(new AdminReadGateway.SecondhandEfficiency(0, 0, 0, 0, null, 0));
        assertThat(read.secondhandEfficiency(scope, from, asOf.plusSeconds(2)))
                .isEqualTo(new AdminReadGateway.SecondhandEfficiency(10, 3, 2, 5, 604_800L, 2));
        assertThat(read.secondhandEfficiency(AdminReadGateway.TenantScoped.self(9997L, OPERATOR), from, asOf))
                .isEqualTo(new AdminReadGateway.SecondhandEfficiency(0, 0, 0, 0, null, 0));
    }

    @Test
    void campusReportsUseFirstPublicCampusEvenAfterListingsMove() {
        long school = 7326L;
        Instant from = Instant.parse("2026-10-01T00:00:00Z");
        Instant first = from.plusSeconds(86_400);
        Instant cutoff = from.plusSeconds(1_728_000);
        var schools = new JooqSchoolRepository(DSL.using(jdbc.getDataSource(), SQLDialect.MYSQL),
                new AesGcmCipher(CIPHER_KEY));
        schools.insert(School.open(school, PublicId.random(), "首次上架校区学校", null,
                School.MemberSwitchPolicy.ALLOWED, from));
        PublicId north = PublicId.random();
        PublicId south = PublicId.random();
        jdbc.update("INSERT INTO secondhand_campus_directory (tenant_id, version) VALUES (?, 1)", school);
        jdbc.update("INSERT INTO secondhand_campus (tenant_id, id, name, enabled) VALUES (?, ?, '北区', FALSE)",
                school, bytes(north));
        jdbc.update("INSERT INTO secondhand_campus (tenant_id, id, name, enabled) VALUES (?, ?, '南区', TRUE)",
                school, bytes(south));
        PublicId moved = efficiencyListing(school, first, 1000);
        PublicId southListing = efficiencyListing(school, first, 1000);
        PublicId legacy = efficiencyListing(school, first, 1000);
        jdbc.update("""
                UPDATE secondhand_listing SET campus_id=?, first_on_sale_campus_id=?
                WHERE tenant_id=? AND id=?
                """, bytes(south), bytes(north), school, bytes(moved));
        jdbc.update("""
                UPDATE secondhand_listing SET campus_id=?, first_on_sale_campus_id=?
                WHERE tenant_id=? AND id=?
                """, bytes(south), bytes(south), school, bytes(southListing));
        reportOrder(school, moved, first, "IN_PERSON", false);
        reportOrder(school, southListing, first, "ERRAND", false);
        reportOrder(school, legacy, first, "EXPRESS", false);
        reportOrder(OTHER_TENANT, moved, first, "IN_PERSON", false);

        var scope = AdminReadGateway.TenantScoped.self(school, OPERATOR);
        var northFilter = new AdminReadGateway.SecondhandEfficiencyFilter(null, null, north);
        assertThat(read.secondhandEfficiency(scope, from, cutoff, northFilter))
                .isEqualTo(new AdminReadGateway.SecondhandEfficiency(1, 0, 1, 1, 86_400L, 0));
        assertThat(read.secondhandEfficiency(scope, from, cutoff).completedListingCount()).isEqualTo(3);
        assertThat(read.secondhandCompletionGroups(scope, from, cutoff, north))
                .containsExactly(new AdminReadGateway.SecondhandCompletionGroup("IN_PERSON", "UNKNOWN", 1, 0, 0));
        assertThat(read.secondhandCompletionGroups(scope, from, cutoff, south))
                .containsExactly(new AdminReadGateway.SecondhandCompletionGroup("ERRAND", "UNKNOWN", 1, 0, 0));
        assertThat(read.secondhandCompletionGroups(scope, from, cutoff)).hasSize(3);
        var foreignScope = AdminReadGateway.TenantScoped.self(OTHER_TENANT, OPERATOR);
        assertThat(read.secondhandEfficiency(foreignScope, from, cutoff, northFilter).completedListingCount())
                .isZero();
        assertThat(read.secondhandCompletionGroups(foreignScope, from, cutoff, north)).isEmpty();
    }

    @Test
    void completionGroupsUseAcceptedPaymentReceiptsAndRecordedDelivery() {
        long school = 7321L;
        Instant first = Instant.parse("2026-10-10T00:00:00Z");
        Instant from = first.plusSeconds(86_400);
        Instant asOf = from.plusSeconds(86_400);
        PublicId listing = PublicId.random();
        PublicId errand = reportOrder(school, listing, first, "ERRAND", false);
        acceptedReportPayment(school, errand, "WECHAT_FALLBACK", "secondhand.payment-consumed");
        acceptedReportPayment(school, errand, "TIANQUE", "secondhand.payment-orphan");
        jdbc.update("""
                INSERT INTO commerce_command_claim (scoped_key, actor_id, tenant_id, action, result_id,
                    claimed_at, completed_at)
                SELECT ?, actor_id, tenant_id, action, result_id, claimed_at, completed_at
                FROM commerce_command_claim
                WHERE tenant_id=? AND result_id=? AND action='secondhand.payment-consumed'
                """, "repeated-receipt-" + errand.value(), school, bytes(errand));
        auditFullRefund(school, errand, asOf.minusSeconds(1));

        PublicId unknown = reportOrder(school, listing, first, "legacy", false);
        acceptedReportPayment(OTHER_TENANT, unknown, "WECHAT", "secondhand.payment-consumed");
        reportOrder(school, listing, first, "IN_PERSON", true);
        PublicId ambiguous = reportOrder(school, listing, first, "EXPRESS", false);
        acceptedReportPayment(school, ambiguous, "WECHAT", "secondhand.payment-consumed");
        acceptedReportPayment(school, ambiguous, "TIANQUE", "secondhand.payment-consumed");
        reportOrder(school, listing, first.plusSeconds(86_400), "IN_PERSON", false);
        reportOrder(OTHER_TENANT, listing, first, "ERRAND", false);

        assertThat(read.secondhandCompletionGroups(AdminReadGateway.TenantScoped.self(school, OPERATOR), from, asOf))
                .containsExactlyInAnyOrder(
                        new AdminReadGateway.SecondhandCompletionGroup("ERRAND", "WECHAT_FALLBACK", 1, 0, 1),
                        new AdminReadGateway.SecondhandCompletionGroup("UNKNOWN", "UNKNOWN", 1, 0, 0),
                        new AdminReadGateway.SecondhandCompletionGroup("IN_PERSON", "NO_PAYMENT", 0, 1, 0),
                        new AdminReadGateway.SecondhandCompletionGroup("EXPRESS", "UNKNOWN", 1, 0, 0));
    }

    private static PublicId reportOrder(long school, PublicId listing, Instant first, String delivery, boolean gift) {
        PublicId id = efficiencyOrder(school, listing, first, 1, gift);
        jdbc.update("UPDATE secondhand_order SET carrier_code=? WHERE id=?", delivery, bytes(id));
        return id;
    }

    @Test
    void reportsSettledZeroPaySubsidizedOrdersWithNoPaymentChannel() {
        long school = 7324L;
        Instant first = Instant.parse("2026-10-10T00:00:00Z");
        Instant cutoff = first.plusSeconds(864_000);
        PublicId completed = zeroPayReportOrder(school, first, false);
        auditSubsidySettlement(school, completed, first.plusSeconds(86_401));
        PublicId laterRefunded = reportOrder(school, efficiencyListing(school, first, 1000), first, "IN_PERSON", false);
        acceptedReportPayment(school, laterRefunded, "WECHAT", "secondhand.payment-consumed");
        auditFullRefund(school, laterRefunded, cutoff.plusSeconds(1));
        PublicId laterSettled = zeroPayReportOrder(school, first, false);
        auditSubsidySettlement(school, laterSettled, cutoff.plusSeconds(1));
        PublicId testOrder = zeroPayReportOrder(school, first, true);
        auditSubsidySettlement(school, testOrder, first.plusSeconds(86_403));
        PublicId cancelled = zeroPayReportOrder(school, first, false);
        jdbc.update("UPDATE secondhand_order SET order_state='CANCELLED', completed_at=NULL WHERE id=?",
                bytes(cancelled));
        PublicId foreignEvidence = zeroPayReportOrder(school, first, false);
        auditSubsidySettlement(OTHER_TENANT, foreignEvidence, first.plusSeconds(86_404));
        reportOrder(school, efficiencyListing(school, first, 0), first, "IN_PERSON", true);

        var scope = AdminReadGateway.TenantScoped.self(school, OPERATOR);
        assertThat(read.secondhandEfficiency(scope, first, cutoff))
                .isEqualTo(new AdminReadGateway.SecondhandEfficiency(6, 0, 2, 2, 86_400L, 0));
        assertThat(read.secondhandCompletionGroups(scope, first, cutoff))
                .containsExactlyInAnyOrder(
                        new AdminReadGateway.SecondhandCompletionGroup("IN_PERSON", "NO_PAYMENT", 1, 1, 0, 1),
                        new AdminReadGateway.SecondhandCompletionGroup("IN_PERSON", "WECHAT", 1, 0, 0, 0));
        assertThat(read.secondhandEfficiency(scope, first, cutoff.plusSeconds(2)))
                .isEqualTo(new AdminReadGateway.SecondhandEfficiency(6, 0, 2, 2, 86_400L, 1));
        assertThat(read.secondhandCompletionGroups(scope, first, cutoff.plusSeconds(2)))
                .containsExactlyInAnyOrder(
                        new AdminReadGateway.SecondhandCompletionGroup("IN_PERSON", "NO_PAYMENT", 2, 1, 0, 1),
                        new AdminReadGateway.SecondhandCompletionGroup("IN_PERSON", "WECHAT", 1, 0, 1, 0));
    }

    private static PublicId zeroPayReportOrder(long school, Instant first, boolean testOrder) {
        PublicId order = reportOrder(school, efficiencyListing(school, first, 1000), first, "IN_PERSON", false);
        jdbc.update("UPDATE secondhand_order SET paid_at=NULL, paid_minor=0, payment_state='UNPAID',"
                + " escrow_state='NONE', settlement_state='SETTLED' WHERE id=?", bytes(order));
        if (testOrder) {
            assertThat(orderReporting.compareAndSet(school, order,
                    new SecondhandOrderReportingGateway.Classification(false, 0), true)).isTrue();
        }
        return order;
    }

    private static void auditSubsidySettlement(long school, PublicId order, Instant at) {
        jdbc.update("""
                INSERT INTO trade_order_move (id, tenant_id, aggregate_type, aggregate_id, action,
                    order_state_from, order_state_to, payment_state_from, payment_state_to,
                    settlement_state_from, settlement_state_to, operator_id, operator_role, reason, moved_at, to_version)
                VALUES (?, ?, 'secondhand_order', ?, 'secondhand.subsidy.settled', 'COMPLETED', 'COMPLETED',
                    'UNPAID', 'UNPAID', 'NOT_SETTLED', 'SETTLED', ?, 'SYSTEM', 'fixture', ?, 2)
                """, bytes(PublicId.random()), school, bytes(order), bytes(OPERATOR), utc(at));
    }

    @Test
    void testClassificationIsVersionedAndSeparatesCompletedOrdersFromProductionMetrics() {
        long school = 7322L;
        Instant first = Instant.parse("2026-10-10T00:00:00Z");
        Instant cutoff = first.plusSeconds(864_000);
        var listing = efficiencyListing(school, first, 1_000);
        var order = reportOrder(school, listing, first, "IN_PERSON", false);
        var gateway = orderReporting;
        var scope = AdminReadGateway.TenantScoped.self(school, OPERATOR);
        var before = gateway.find(school, order).orElseThrow();
        assertThat(before.version()).isZero();
        assertThat(gateway.compareAndSet(OTHER_TENANT, order, before, true)).isFalse();
        assertThat(gateway.compareAndSet(school, order, before, true)).isTrue();
        assertThat(gateway.compareAndSet(school, order, before, false)).isFalse();
        assertThat(read.secondhandCompletionGroups(scope, first, cutoff))
                .containsExactly(new AdminReadGateway.SecondhandCompletionGroup("IN_PERSON", "UNKNOWN", 0, 0, 0, 1));
        assertThat(read.secondhandEfficiency(scope, first, cutoff).soldWithinSevenDaysCount()).isZero();
        var marked = gateway.find(school, order).orElseThrow();
        assertThat(marked.testOrder()).isTrue();
        assertThat(gateway.compareAndSet(school, order, marked, false)).isTrue();
        assertThat(read.secondhandCompletionGroups(scope, first, cutoff))
                .containsExactly(new AdminReadGateway.SecondhandCompletionGroup("IN_PERSON", "UNKNOWN", 1, 0, 0, 0));
        assertThat(read.secondhandEfficiency(scope, first, cutoff).soldWithinSevenDaysCount()).isEqualTo(1);
    }

    @Test
    void classificationAuditFailureRollsBackOrderAndAllowsSameKeyRetry() {
        long school = 7323L;
        PublicId order = reportOrder(school, PublicId.random(), T0, "IN_PERSON", false);
        var operator = new ActiveTenant(OPERATOR, school, school, ActorRole.SCHOOL_ADMIN, 1L, Set.of());
        var dsl = V2TestSchemas.transactionalDsl(V2TestSchemas.dataSource(MYSQL));
        var transactions = new JooqUnitOfWork(dsl);
        var commands = new JooqIdempotentCommandRepository(dsl);
        var gateway = new JooqSecondhandOrderReportingGateway(dsl, commands);
        var time = TimeProvider.fixed(T0);
        var failingAudit = mock(OperationAuditGateway.class);
        doThrow(new IllegalStateException("audit unavailable")).when(failingAudit).append(any());
        var failingService = new SecondhandOrderReportingService(gateway,
                new AdminAuditService(failingAudit, time), transactions, time);
        var key = IdempotencyKey.of("secondhand-reporting-audit-retry");
        String scopedKey = key.scopedTo(OPERATOR, SecondhandOrderReportingGateway.ACTION);
        String reason = "验证报表分类操作审计";

        assertThatThrownBy(() -> failingService.classify(operator, order, true, 0, reason, key, null, "reporting-audit"))
                .isInstanceOf(IllegalStateException.class).hasMessage("audit unavailable");
        assertThat(gateway.find(school, order)).contains(new SecondhandOrderReportingGateway.Classification(false, 0));
        assertThat(commands.lookup(scopedKey)).isEmpty();

        var service = new SecondhandOrderReportingService(gateway,
                new AdminAuditService(new JooqOperationAuditGateway(dsl, new AesGcmCipher(CIPHER_KEY)), time),
                transactions, time);
        var applied = service.classify(operator, order, true, 0, reason, key, null, "reporting-audit");
        assertThat(applied).isEqualTo(new SecondhandOrderReportingGateway.Classification(true, 1));
        assertThat(service.classify(operator, order, true, 0, reason, key, null, "reporting-audit")).isEqualTo(applied);
        assertThat(gateway.find(school, order)).contains(applied);
        assertThat(commands.lookup(scopedKey)).hasValueSatisfying(claim -> assertThat(claim.completed()).isTrue());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM operation_audit WHERE tenant_id=? AND target_id=?",
                Integer.class, school, order.value())).isEqualTo(1);
    }

    private static void acceptedReportPayment(long tenant, PublicId order, String channel, String action) {
        PublicId payment = PublicId.random();
        jdbc.update("""
                INSERT INTO payment_order (id, tenant_id, payer_id, biz_type, biz_id, amount_minor, currency, state,
                    channel, paid_at, out_trade_no, idempotency_key, version, created_at, updated_at)
                SELECT ?, ?, buyer_id, 'SECONDHAND', id, paid_minor, currency, 'REFUNDED_PARTIAL',
                    ?, paid_at, ?, ?, 1, created_at, updated_at
                FROM secondhand_order WHERE id=?
                """, bytes(payment), tenant, channel, "PC-" + payment.value(), "idem-" + payment.value(), bytes(order));
        jdbc.update("""
                INSERT INTO commerce_command_claim (scoped_key, actor_id, tenant_id, action, result_id,
                    claimed_at, completed_at)
                SELECT ?, ?, ?, ?, id, paid_at, paid_at FROM secondhand_order WHERE id=?
                """, "receipt-" + payment.value(), bytes(payment), tenant, action, bytes(order));
    }

    private static PublicId efficiencyListing(long school, Instant firstAt, int firstPrice) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO secondhand_listing(id, tenant_id, seller_id, title, price_minor,"
                        + " state, created_at, updated_at, first_sale_observed, first_on_sale_at, first_on_sale_price_minor)"
                        + " VALUES (?, ?, ?, 'efficiency fixture', ?, 'ON_SALE', ?, ?, 1, ?, ?)",
                bytes(id), school, bytes(PublicId.random()), firstPrice, utc(firstAt.minusSeconds(90)),
                utc(firstAt), utc(firstAt), firstPrice);
        return id;
    }

    private static PublicId efficiencyOrder(long school, PublicId listing, Instant firstAt, long days, boolean gift) {
        PublicId order = insertSecondhandOrder(school, PublicId.random(), PublicId.random(), gift);
        jdbc.update("UPDATE secondhand_order SET listing_id=?, order_state='COMPLETED',"
                        + " completed_at=?, paid_at=?, paid_minor=? WHERE id=?",
                bytes(listing), utc(firstAt.plus(days, java.time.temporal.ChronoUnit.DAYS)),
                gift ? null : utc(firstAt.plusSeconds(30)), gift ? 0 : 1000, bytes(order));
        return order;
    }

    private static void auditFullRefund(long school, PublicId order, Instant at) {
        jdbc.update("""
                INSERT INTO trade_order_move (id, tenant_id, aggregate_type, aggregate_id, action,
                    order_state_from, order_state_to, payment_state_from, payment_state_to,
                    settlement_state_from, settlement_state_to, operator_id, operator_role, reason, moved_at, to_version)
                VALUES (?, ?, 'secondhand_order', ?, 'secondhand.refund-receipt', 'COMPLETED', 'COMPLETED',
                    'REFUND_REQUESTED', 'REFUNDED_FULL', 'SETTLED', 'SETTLED', ?, 'SYSTEM', 'fixture', ?, 2)
                """, bytes(PublicId.random()), school, bytes(order), bytes(OPERATOR), utc(at));
        jdbc.update("UPDATE secondhand_order SET payment_state='REFUNDED_FULL', refunded_minor=paid_minor WHERE id=?",
                bytes(order));
    }

    @Test
    @DisplayName("转化漏斗：窗口内下单/支付/完成按各自时刻计数；空窗口与别校为 0")
    void funnelCountsIndependentFactsInWindow() {
        PublicId paidOrder = insertSecondhandOrder(PublicId.random(), PublicId.random());
        insertSecondhandOrder(PublicId.random(), PublicId.random());
        jdbc.update("UPDATE secondhand_order SET paid_at = ?, completed_at = ? WHERE id = ?",
                utc(T0.plusSeconds(60)), utc(T0.plusSeconds(120)), bytes(paidOrder));
        PublicId errand = insertErrandOrder(PublicId.random(), PublicId.random());
        jdbc.update("UPDATE errand_order SET accepted_at = ?, delivered_at = ?, completed_at = ? WHERE id = ?",
                utc(T0.plusSeconds(30)), utc(T0.plusSeconds(90)), utc(T0.plusSeconds(150)), bytes(errand));

        var funnel = read.funnel(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR),
                T0.minusSeconds(3600), T0.plusSeconds(3600));
        assertThat(funnel.orderCreatedCount()).isGreaterThanOrEqualTo(2);
        assertThat(funnel.orderPaidCount()).isGreaterThanOrEqualTo(1);
        assertThat(funnel.orderCompletedCount()).isGreaterThanOrEqualTo(1);
        assertThat(funnel.listingCreatedCount()).isGreaterThanOrEqualTo(0);
        assertThat(funnel.errandOrderCreatedCount()).isGreaterThanOrEqualTo(1);
        assertThat(funnel.errandOrderAcceptedCount()).isGreaterThanOrEqualTo(1);
        assertThat(funnel.errandOrderDeliveredCount()).isGreaterThanOrEqualTo(1);
        assertThat(funnel.errandOrderCompletedCount()).isGreaterThanOrEqualTo(1);

        var empty = read.funnel(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR),
                T0.plusSeconds(7200), T0.plusSeconds(10800));
        assertThat(empty.orderCreatedCount()).isZero();
        assertThat(empty.orderPaidCount()).isZero();
        assertThat(empty.orderCompletedCount()).isZero();
        assertThat(empty.errandOrderCreatedCount()).isZero();
        assertThat(empty.errandOrderAcceptedCount()).isZero();
        assertThat(empty.errandOrderDeliveredCount()).isZero();
        assertThat(empty.errandOrderCompletedCount()).isZero();

        var otherTenant = read.funnel(AdminReadGateway.TenantScoped.self(7399L, OPERATOR),
                T0.minusSeconds(3600), T0.plusSeconds(3600));
        assertThat(otherTenant.orderCreatedCount()).isZero();
        assertThat(otherTenant.orderPaidCount()).isZero();
        assertThat(otherTenant.errandOrderCreatedCount()).isZero();
    }

    @Test
    @DisplayName("付费二手漏斗排除赠送领取与交付，赠送仍进入独立日序列")
    void paidTradeFunnelExcludesFreeGifts() {
        long school = 7306L;
        for (int priceMinor : new int[]{1000, 0}) {
            jdbc.update("INSERT INTO secondhand_listing(id, tenant_id, seller_id, title, price_minor,"
                            + " state, created_at, updated_at) VALUES (?, ?, ?, 'funnel fixture', ?, 'ON_SALE', ?, ?)",
                    bytes(PublicId.random()), school, bytes(PublicId.random()), priceMinor,
                    utc(T0), utc(T0));
        }
        PublicId paid = insertSecondhandOrder(school, PublicId.random(), PublicId.random());
        PublicId gift = insertSecondhandOrder(school, PublicId.random(), PublicId.random(), true);
        jdbc.update("UPDATE secondhand_order SET completed_at = ? WHERE id IN (?, ?)",
                utc(T0.plusSeconds(120)), bytes(paid), bytes(gift));

        var funnel = read.funnel(AdminReadGateway.TenantScoped.self(school, OPERATOR),
                T0.minusSeconds(3600), T0.plusSeconds(3600));
        assertThat(funnel.listingCreatedCount()).isEqualTo(1L);
        assertThat(funnel.orderCreatedCount()).isEqualTo(1L);
        assertThat(funnel.orderCompletedCount()).isEqualTo(1L);

        Map<String, Long> series = new LinkedHashMap<>();
        read.dailySeries(AdminReadGateway.TenantScoped.self(school, OPERATOR),
                        T0.minusSeconds(3600), T0.plusSeconds(3600))
                .forEach(row -> series.merge(row.metric(), row.value(), Long::sum));
        assertThat(series.get("secondhandGiftOrderCount")).isEqualTo(1L);
        assertThat(series.get("secondhandGiftOrderCompletedCount")).isEqualTo(1L);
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

    /**
     * §47.3 那格缺口的真库收口证明：端口早就承诺了 {@code outcome}，但表里到 V27 为止没这一列，
     * 于是 11 处 {@code audit.deny(...)} 写进去的"被拒"与放行行<b>在库里长得一模一样</b>。
     * 最刺眼的是 {@code AdminMfaService}——{@code "mfa." + 动作名} 同一个码既写拒绝（校验码错）又写通过。
     *
     * <p>这里要证明的不是"列存在"，而是三条<em>语义</em>：① 同码的拒绝行与放行行按值分得开；
     * ② 平台侧写入者显式写 ALLOWED（不让 NULL 长出第二种含义）；③ V28 之前的历史行仍是 NULL，
     * 且 NULL <b>不等于</b> ALLOWED——回填任何一种值都是伪造审计结论。
     */
    @Test
    @DisplayName("outcome（V28）在真库里是可查询事实：同码的拒绝与放行分得开，历史行是 NULL 而不是放行")
    void auditOutcomeIsAQueryableFactOnRealDatabase() {
        assertThat(jdbc.queryForObject("SELECT is_nullable FROM information_schema.columns"
                        + " WHERE table_schema = DATABASE() AND table_name = 'operation_audit'"
                        + " AND column_name = 'outcome'", String.class))
                .as("可空是刻意的：历史行里既有拒绝也有放行，事后没有依据把它们分开")
                .isEqualTo("YES");

        // ② 平台侧写入者：这一行的动作已经生效，写的必须是 ALLOWED 而不是留空
        PublicId forced = audit.record(schoolAdmin(), AdminAuditService.SensitiveAction.FORCE_REFUND,
                "secondhand_order", PublicId.random(), "强制退款已生效", "APPROVAL-2026-0002",
                null, null, "203.0.113.77", "trace-admin-outcome").id();
        assertThat(outcomeOf(forced)).isEqualTo("ALLOWED");
        // 读回来也要带得回来：下发端的 state 是从这条查询的投影里映射的，只写不读等于没修完
        assertThat(audit.entryOf(forced).orElseThrow().outcome())
                .isEqualTo(com.feige.v2.platform.port.OperationAuditGateway.Outcome.ALLOWED);

        // ① 身份侧写入者：同一个动作码写一次拒绝、一次放行——分得开才算事实，光有 reason 文案不算
        identityAudit.record(mfaFact("MFA 校验码错误", AuditTrailPort.Outcome.DENIED));
        identityAudit.record(mfaFact("二次因子通过", AuditTrailPort.Outcome.ALLOWED));
        assertThat(jdbc.queryForList("SELECT outcome FROM operation_audit"
                        + " WHERE action = 'mfa.ACCOUNT_BAN' ORDER BY outcome", String.class))
                .as("两行必须按值区分；少绑一次 outcome 就变回 [null, null] 或 [ALLOWED, ALLOWED]")
                .containsExactly("ALLOWED", "DENIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operation_audit"
                        + " WHERE action = 'mfa.ACCOUNT_BAN' AND outcome = 'DENIED'", Integer.class))
                .as("被拒次数从此是一个 WHERE 就能问的问题，不用 LIKE 中文文案")
                .isEqualTo(1);

        // ③ 历史行：不带 outcome 的裸插入就是 V27 之前那张表的样子，读回必须是 NULL
        PublicId legacy = PublicId.random();
        jdbc.update("insert into operation_audit (id, tenant_id, actor_id, actor_role, action, target_type,"
                        + " target_id, reason, occurred_at) values (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                bytes(legacy), TENANT, bytes(OPERATOR), "SCHOOL_ADMIN", "FORCE_REFUND", "secondhand_order",
                legacy.value(), "V27 之前写入的行", LocalDateTime.ofInstant(T0, ZoneOffset.UTC));
        assertThat(outcomeOf(legacy)).as("NULL 只表达\"结论不可考\"，不得被读成放行").isNull();
        assertThat(audit.entryOf(legacy).orElseThrow().outcome())
                .as("网关投影也必须是 null——下发端靠这个 null 才发出 UNKNOWN，而不是 APPLIED")
                .isNull();

        // ④ 结论还能**按值筛**：网关返回的行集必须与"直接按 outcome 列查出来的行集"完全一致。
        //    只在投影里读得回来、却没法当查询条件，等于把 §52 的三态下发又退回成"人肉在清单里找"。
        for (com.feige.v2.platform.port.OperationAuditGateway.StateFilter state
                : java.util.List.of(com.feige.v2.platform.port.OperationAuditGateway.StateFilter.APPLIED,
                        com.feige.v2.platform.port.OperationAuditGateway.StateFilter.DENIED,
                        com.feige.v2.platform.port.OperationAuditGateway.StateFilter.UNKNOWN)) {
            String predicate = switch (state) {
                case APPLIED -> "outcome = 'ALLOWED'";
                // UNKNOWN 走 IS NULL：这里种下的那条历史行就是它唯一的对应物，
                // 折成 outcome = 'UNKNOWN' 会查出 0 行并且看起来一切正常。
                case DENIED -> "outcome = 'DENIED'";
                case UNKNOWN -> "outcome is null";
            };
            java.util.Set<String> straightFromColumn = new java.util.TreeSet<>(jdbc.queryForList(
                    "SELECT concat(action, '#', coalesce(outcome, 'NULL')) FROM operation_audit"
                            + " WHERE tenant_id = ? AND actor_id = ? AND " + predicate,
                    String.class, TENANT, bytes(OPERATOR)));
            var page = audit.listForActor(schoolAdmin(), OPERATOR, null, 200,
                    new com.feige.v2.platform.port.OperationAuditGateway.AuditFilter(null, null, null,
                            java.util.Set.of(state)));
            assertThat(page.hasMore()).as("窗口装不下，下面的行集比较就不成立").isFalse();
            java.util.Set<String> throughGateway = new java.util.TreeSet<>();
            for (var entry : page.items()) {
                throughGateway.add(entry.action() + "#"
                        + (entry.outcome() == null ? "NULL" : entry.outcome().name()));
            }
            assertThat(throughGateway)
                    .as("state=%s 必须等于按列直查的结果集（这一格种了 ALLOWED/DENIED/NULL 三种行）", state)
                    .isEqualTo(straightFromColumn);
            assertThat(straightFromColumn).as("分母不能是空集，否则三条筛选全都在空转").isNotEmpty();
        }
        assertThat(jdbc.queryForList("SELECT concat(action, '#', coalesce(outcome, 'NULL'))"
                        + " FROM operation_audit WHERE tenant_id = ? AND actor_id = ?", String.class,
                TENANT, bytes(OPERATOR)))
                .as("三格各自筛出来的并集要等于不加筛选的那一份：没有哪一行被三种取值同时漏掉")
                .containsAll(java.util.List.of("mfa.ACCOUNT_BAN#DENIED", "mfa.ACCOUNT_BAN#ALLOWED",
                        "FORCE_REFUND#NULL"));

        // ⑤ 组合筛选：动作码非空时走的是 AdminAuditService 那条"修剪后重建 AuditFilter"的分支——
        //    那里如果只带 action/from/to 而漏带 states，结论谓词就会静默消失，而单看第 ④ 段测不出来。
        var combined = audit.listForActor(schoolAdmin(), OPERATOR, null, 200,
                new com.feige.v2.platform.port.OperationAuditGateway.AuditFilter("mfa.ACCOUNT_BAN", null, null,
                        java.util.Set.of(
                                com.feige.v2.platform.port.OperationAuditGateway.StateFilter.DENIED)));
        assertThat(combined.items())
                .as("动作码 + 结论两样必须同时生效：这一格种了 DENIED 与 ALLOWED 各一行")
                .hasSize(1)
                .allSatisfy(entry -> assertThat(entry.outcome())
                        .isEqualTo(com.feige.v2.platform.port.OperationAuditGateway.Outcome.DENIED));
    }

    private static String outcomeOf(PublicId id) {
        return jdbc.queryForObject("SELECT outcome FROM operation_audit WHERE id = ?", String.class, bytes(id));
    }

    private static AuditTrailPort.AuditFact mfaFact(String reason, AuditTrailPort.Outcome outcome) {
        return new AuditTrailPort.AuditFact(OPERATOR, ActorRole.SCHOOL_ADMIN, TENANT, "mfa.ACCOUNT_BAN",
                "account", OPERATOR.value(), reason, T0, "trace-mfa-" + outcome.name(), outcome);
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
    @DisplayName("论坛设置变更历史跨管理员可见：同租户与别校的 FORUM_SETTINGS_UPDATE 都进历史，而“本人自查”仍只回自己的行")
    void forumSettingChangesAreVisibleAcrossAdministrators() {
        // W2-T-P1-001 的反面证据：行内 version/reason 只留最新一份，历史只能来自 append-only 审计。
        // 这一条同时钉住"历史不是按 actor 收窄"——否则别的管理员改过的全局开关在核查时不可见。
        PublicId own = audit.record(platformAdmin(), AdminAuditService.SensitiveAction.FORUM_SETTINGS_UPDATE,
                "forum_setting", null, "关闭提现总开关", null,
                "money.withdrawalEnabled=1", "money.withdrawalEnabled=0;version=4", "10.1.2.3", null).id();
        PublicId colleague = audit.record(new ActiveTenant(PublicId.random(), TENANT, TENANT,
                ActorRole.PLATFORM_ADMIN, 1L, Set.of(ActiveTenant.PLATFORM_SCOPE)),
                AdminAuditService.SensitiveAction.FORUM_SETTINGS_UPDATE, "forum_setting", null,
                "重新打开提现", null, "money.withdrawalEnabled=0", "money.withdrawalEnabled=1;version=5",
                "10.1.2.6", null).id();
        PublicId otherSchool = audit.record(new ActiveTenant(PublicId.random(), OTHER_TENANT, OTHER_TENANT,
                ActorRole.PLATFORM_ADMIN, 1L, Set.of(ActiveTenant.PLATFORM_SCOPE)),
                AdminAuditService.SensitiveAction.FORUM_SETTINGS_UPDATE, "forum_setting", null,
                "别校平台管理员改全局参数", null, "social.commentPageSize=20",
                "social.commentPageSize=30;version=6", "10.1.2.7", null).id();

        List<OperationAuditEntry> history = audit.listGlobalChanges(
                AdminAuditService.SensitiveAction.FORUM_SETTINGS_UPDATE, "forum_setting", null, 200).items();

        assertThat(history).as("全局单行参数的历史必须包含所有操作者的行（同租户 + 别校）")
                .extracting(OperationAuditEntry::id).contains(own, colleague, otherSchool);
        assertThat(history).as("动作码是查询的一部分：别的动作不许混进这份历史")
                .allSatisfy(entry -> assertThat(entry.action()).isEqualTo("FORUM_SETTINGS_UPDATE"));
        assertThat(history).as("before/after 必须真的从加密列读回原文，而不是空串")
                .anySatisfy(entry -> {
                    assertThat(entry.beforeSummary()).isEqualTo("money.withdrawalEnabled=1");
                    assertThat(entry.afterSummary()).isEqualTo("money.withdrawalEnabled=0;version=4");
                });
        assertThat(audit.listForActor(platformAdmin(), OPERATOR, null, 200, AuditFilter.NONE).items())
                .as("自查视图仍然只到自己那一行（历史端点没有把 listForActor 的收窄放宽）")
                .extracting(OperationAuditEntry::id).contains(own).doesNotContain(colleague, otherSchool);

        // 倒序 + 游标：id 是 UUIDv7，"最近一次谁改的"必须是第一页第一条；下一页只能比本页最后一条更旧。
        com.feige.v2.kernel.pagination.CursorPage<OperationAuditEntry> firstPage = audit.listGlobalChanges(
                AdminAuditService.SensitiveAction.FORUM_SETTINGS_UPDATE, "forum_setting", null, 2);
        assertThat(firstPage.items()).hasSize(2);
        assertThat(firstPage.items().get(0).id().value())
                .as("第一页第一条必须比第二条新（按 id 倒序 = 按时间倒序）")
                .isGreaterThan(firstPage.items().get(1).id().value());
        com.feige.v2.kernel.pagination.CursorPage<OperationAuditEntry> secondPage = audit.listGlobalChanges(
                AdminAuditService.SensitiveAction.FORUM_SETTINGS_UPDATE, "forum_setting",
                com.feige.v2.kernel.id.PublicId.parse(firstPage.nextCursor()), 2);
        for (OperationAuditEntry older : secondPage.items()) {
            assertThat(older.id().value())
                    .as("游标必须往更旧的方向走，不能把第一页重复回来")
                    .isLessThan(firstPage.items().get(1).id().value());
        }
        assertThat(secondPage.items()).extracting(OperationAuditEntry::id).doesNotContain(otherSchool, colleague);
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

    /** 总览用例用：状态与创建时刻都能指定（"存量"与"流水"两种口径靠这两列分开）。 */
    private static void insertContent(long tenantId, String state, Instant createdAt, Instant submittedAt) {
        jdbc.update("INSERT INTO content (id, tenant_id, author_id, kind, state, title, visibility, anonymous,"
                + " author_verification, policy_version, reply_policy, pinned, version, submitted_at,"
                + " created_at, updated_at)"
                + " VALUES (?, ?, ?, 'POST', ?, 'overview seed', 'SCHOOL_ONLY', 0, 'VERIFIED', 1, 'ANYONE', 0,"
                + " 1, ?, ?, ?)",
                bytes(PublicId.random()), tenantId, bytes(PublicId.random()), state,
                submittedAt == null ? null : utc(submittedAt), utc(createdAt), utc(createdAt));
    }

    private static void insertSession(long tenantId, PublicId accountId, String status, Instant issuedAt) {
        jdbc.update("INSERT INTO device_session (id, tenant_id, account_id, device_fingerprint,"
                + " refresh_token_hash, family_id, issued_at, expires_at, status, version)"
                + " VALUES (?, ?, ?, 'fp-overview', ?, ?, ?, ?, ?, 1)",
                bytes(PublicId.random()), tenantId, bytes(accountId), uniqueTokenHash(),
                bytes(PublicId.random()), utc(issuedAt), utc(issuedAt.plusSeconds(7200)), status);
    }

    /** 唯一键（会话的 refresh_token_hash、认证的 tenant+hmac）上的固定串插第二行就撞：那是夹具的毛病。 */
    private static String uniqueTokenHash() {
        return UUID.randomUUID().toString().replace("-", "").repeat(2);
    }

    private static void insertVerification(long tenantId, Instant appliedAt) {
        insertVerification(tenantId, PublicId.random(), "PENDING", appliedAt);
    }

    /** 认证历史行：归属学校、账号、状态、提交时刻都可指定（那一格取"本校最新一条"）。 */
    private static void insertVerification(long tenantId, PublicId accountId, String status, Instant appliedAt) {
        insertVerification(PublicId.random(), tenantId, accountId, status, appliedAt);
    }

    /** 再往下抽一层：连那一行自己的 id 也指定——平手裁决（{@code id desc}）只有在这里才钉得住。 */
    private static void insertVerification(PublicId rowId, long tenantId, PublicId accountId, String status,
                                           Instant appliedAt) {
        jdbc.update("INSERT INTO student_verification (id, tenant_id, account_id, status, verification_type,"
                + " verification_source, student_number_digest, student_number_hmac, applied_at, version)"
                + " VALUES (?, ?, ?, ?, 'STUDENT_ID', 'SELF_APPLY', ?, ?, ?, 1)",
                bytes(rowId), tenantId, bytes(accountId), status,
                "digest".getBytes(StandardCharsets.UTF_8), uniqueTokenHash(), utc(appliedAt));
    }

    /**
     * 创建时刻可控的一枚 id：{@code PublicId} 的前 48 位就是创建时刻，库又是 BINARY(16) 大端存储，
     * 所以 MySQL 的 {@code ORDER BY id} 与这里的毫秒先后一致。
     */
    private static PublicId idAtMillis(long createdAtMillis) {
        return PublicId.random(createdAtMillis, new java.security.SecureRandom());
    }

    private static void insertRefund(long tenantId, long amountMinor, String state, Instant createdAt) {
        jdbc.update("INSERT INTO refund_order (id, tenant_id, payment_order_id, amount_minor, currency, state,"
                + " reason, business_event_id, requested_by, created_at)"
                + " VALUES (?, ?, ?, ?, 'CNY', ?, 'overview seed refund', ?, ?, ?)",
                bytes(PublicId.random()), tenantId, bytes(PublicId.random()), amountMinor, state,
                "ovw-" + UUID.randomUUID(), bytes(OPERATOR), utc(createdAt));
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
        return insertSecondhandOrder(tenantId, buyer, seller, false);
    }

    private static PublicId insertSecondhandOrder(long tenantId, PublicId buyer, PublicId seller,
                                                  boolean freeGift) {
        PublicId id = PublicId.random();
        // order_no 上的是 (tenant_id, order_no) 唯一键，而 UUIDv7 的前 8 位是毫秒时间戳：
        // 截前缀做订单号会在同一毫秒内的两行间撞键（本 IT 第一跑就是这么炸的）。
        jdbc.update("INSERT INTO secondhand_order (id, tenant_id, order_no, listing_id, buyer_id, seller_id,"
                + " item_title, amount_minor, currency, order_state, payment_state, shipping_state,"
                + " escrow_state, settlement_state, refunded_minor, free_gift, gift_claim_deadline_at,"
                + " version, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, '冒烟商品', ?, 'CNY', ?, ?, 'NOT_SHIPPED',"
                + " ?, 'NOT_SETTLED', 0, ?, ?, 1, ?, ?)",
                bytes(id), tenantId, "SH-" + id.value(), bytes(PublicId.random()), bytes(buyer),
                bytes(seller), freeGift ? 0 : 1000, freeGift ? "RESERVED" : "PAID",
                freeGift ? "UNPAID" : "PAID", freeGift ? "NONE" : "HELD", freeGift ? 1 : 0,
                freeGift ? utc(T0.plusSeconds(3600)) : null, utc(T0), utc(T0));
        return id;
    }

    private static PublicId insertErrandOrder(PublicId rider, PublicId publisher) {
        return insertErrandOrder(TENANT, rider, publisher);
    }

    private static PublicId insertErrandOrder(long tenantId, PublicId rider, PublicId publisher) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO errand_order (id, tenant_id, order_no, campus_id, requester_id, rider_id,"
                + " required_rider_tier, distance_meters, service_window_start, service_window_end,"
                + " service_type, fee_minor, currency, rider_income_minor, platform_fee_minor, pickup_point,"
                + " deliver_to_point, order_state, payment_state, settlement_state, version,"
                + " created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, 1, 800, ?, ?, 'DELIVERY', 1200, 'CNY', 1000, 200, 'A1',"
                + " 'B2', 'ACCEPTED', 'PAID', 'NOT_SETTLED', 1, ?, ?)",
                bytes(id), tenantId, "ER-" + id.value(), bytes(PublicId.random()), bytes(publisher),
                bytes(rider), utc(T0.plusSeconds(60)), utc(T0.plusSeconds(3600)), utc(T0), utc(T0));
        return id;
    }

    /** 支付单：business_type 决定它进不进订单队列（只有 VIP 进），state 是支付域词表。 */
    private static PublicId insertPaymentOrder(PublicId payer, String businessType, String state) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO payment_order (id, tenant_id, payer_id, business_type, business_id,"
                + " amount_minor, currency, state, channel, out_trade_no, idempotency_key, version,"
                + " created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, 1500, 'CNY', ?, 'VIRTUAL', ?, ?, 1, ?, ?)",
                bytes(id), TENANT, bytes(payer), businessType, bytes(PublicId.random()), state,
                "PO-" + id.value(), "IDEM-" + id.value(), utc(T0), utc(T0));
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
    @Test
    @DisplayName("state 过滤真下推到 SQL：同一租户里 PUBLISHED 与 DRAFT 不再互相冒充")
    void stateFilterNarrowsOnRealDatabase() {
        long tenant = 7411L;
        insertContent(tenant, "PUBLISHED", T0.minusSeconds(60), null);
        insertContent(tenant, "DRAFT", T0.minusSeconds(50), null);
        insertContent(tenant, "UNDER_REVIEW", T0.minusSeconds(40), null);

        List<AdminRow> published = read.list(AdminReadGateway.TenantScoped.self(tenant, OPERATOR), "content",
                null, 20, new AdminReadGateway.AdminFilter("PUBLISHED")).items();
        assertThat(published).extracting(AdminRow::state).containsExactly("PUBLISHED");
        assertThat(read.list(AdminReadGateway.TenantScoped.self(tenant, OPERATOR), "content", null, 20,
                AdminReadGateway.AdminFilter.none()).items()).hasSize(3);

        assertThatThrownBy(() -> read.list(AdminReadGateway.TenantScoped.self(tenant, OPERATOR), "course",
                null, 20, new AdminReadGateway.AdminFilter("PUBLISHED")))
                .as("course 表上没有 state 列：收下参数返回全量就是一个假筛选")
                .isInstanceOf(V2Exception.class)
                .extracting(failure -> ((V2Exception) failure).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    // ------------------------------------------------ C4 切片三：值域收口之后，剩下的参数真的进 SQL

    @Test
    @DisplayName("reviewOnly 落在 state 那一列上：三行都有送审时刻，队列里只有 UNDER_REVIEW 那一行")
    void reviewOnlyIsTheQueueStateNotTheSubmittedStamp() {
        long tenant = 7421L;
        PublicId queued = insertFlaggedContent(tenant, "UNDER_REVIEW", false, false);
        PublicId published = insertFlaggedContent(tenant, "PUBLISHED", true, true);
        PublicId draft = insertFlaggedContent(tenant, "DRAFT", false, false);
        AdminReadGateway.TenantScoped scope = AdminReadGateway.TenantScoped.self(tenant, OPERATOR);

        List<AdminRow> queue = read.list(scope, "content", null, 20,
                new AdminReadGateway.AdminFilter(null, null, null, Boolean.TRUE)).items();
        assertThat(recordIds(queue))
                .as("submittedAt 三行都有：按它筛会把已发布历史与草稿一起算成待审队列（前端旧谓词就是这么写的）")
                .containsExactly(queued.value());

        assertThat(recordIds(read.list(scope, "content", null, 20,
                new AdminReadGateway.AdminFilter("PUBLISHED", null, null, null)).items()))
                .as("单独给 state 时它照旧生效")
                .containsExactly(published.value());
        assertThat(recordIds(read.list(scope, "content", null, 20,
                new AdminReadGateway.AdminFilter("PUBLISHED", null, null, Boolean.TRUE)).items()))
                .as("state 与 reviewOnly 同时给出是 AND：两个队列条件互斥时结果就是空集，不是「哪一个都不筛」")
                .isEmpty();
        assertThat(recordIds(read.list(scope, "content", null, 20, AdminReadGateway.AdminFilter.none()).items()))
                .containsExactlyInAnyOrder(queued.value(), published.value(), draft.value());

        AdminRow flags = onlyRow(read.list(scope, "content", null, 20, AdminReadGateway.AdminFilter.none()).items(),
                published);
        assertThat(field(flags, "pinned")).as("置顶是 V1 标志位列，不下发就没法决定给 TOP 还是 UNTOP").isEqualTo("true");
        assertThat(field(flags, "collapsed")).isEqualTo("true");
        assertThat(field(onlyRow(read.list(scope, "content", null, 20, AdminReadGateway.AdminFilter.none()).items(),
                queued), "collapsed")).as("未折叠的行下发 false，不是缺字段").isEqualTo("false");

        // 契约旧枚举里的值在真库上必然筛不出东西——这正是 Web 边界要先把它判成 400 的理由
        assertThat(recordIds(read.list(scope, "content", null, 20,
                new AdminReadGateway.AdminFilter("PENDING_REVIEW", null, null, null)).items()))
                .as("content.state 里没有 PENDING_REVIEW 那一格（它是公开读路径折叠出来的词）")
                .isEmpty();
    }

    @Test
    @DisplayName("订单的两枚筛选真的进联合表两侧：bizType 收窄到一张表，合法但属于另一台机器的 state 是空集")
    void orderFiltersApplyToBothSidesOfTheUnion() {
        long tenant = 7422L;
        PublicId secondhand = insertSecondhandOrder(tenant, PublicId.random(), PublicId.random());
        PublicId gift = insertSecondhandOrder(tenant, PublicId.random(), PublicId.random(), true);
        PublicId errand = insertErrandOrder(tenant, PublicId.random(), PublicId.random());
        AdminReadGateway.TenantScoped scope = AdminReadGateway.TenantScoped.self(tenant, OPERATOR);

        assertThat(recordIds(read.list(scope, "order", null, 20, AdminReadGateway.AdminFilter.none()).items()))
                .as("订单并成一集：赠送二手、普通二手与跑腿都在")
                .containsExactlyInAnyOrder(secondhand.value(), gift.value(), errand.value());
        assertThat(field(onlyRow(read.list(scope, "order", null, 20,
                new AdminReadGateway.AdminFilter(null, null, "SECONDHAND", null, null, null, true)).items(),
                gift), "freeGift")).isEqualTo("1");
        assertThat(recordIds(read.list(scope, "order", null, 20,
                new AdminReadGateway.AdminFilter(null, null, "SECONDHAND", null, null, null, true)).items()))
                .containsExactly(gift.value());
        assertThat(recordIds(read.list(scope, "order", null, 20,
                new AdminReadGateway.AdminFilter(null, null, "SECONDHAND", null, null, null, false)).items()))
                .containsExactly(secondhand.value());
        assertThat(recordIds(read.list(scope, "order", null, 20,
                new AdminReadGateway.AdminFilter(null, null, "ERRAND", null)).items()))
                .containsExactly(errand.value());
        assertThat(recordIds(read.list(scope, "order", null, 20,
                new AdminReadGateway.AdminFilter(null, null, "SECONDHAND", null)).items()))
                .as("bizType=SECONDHAND 应包括普通二手单与赠送二手单；只有 freeGift=false 才排除赠送单")
                .containsExactlyInAnyOrder(secondhand.value(), gift.value());
        // 夹具种的二手是 PAID、跑腿是 ACCEPTED：按 PAID 筛只剩二手那行，按 ACCEPTED 筛只剩跑腿那行
        assertThat(recordIds(read.list(scope, "order", null, 20,
                new AdminReadGateway.AdminFilter("PAID", null, null, null)).items()))
                .containsExactly(secondhand.value());
        assertThat(recordIds(read.list(scope, "order", null, 20,
                new AdminReadGateway.AdminFilter("ACCEPTED", null, "SECONDHAND", null)).items()))
                .as("值合法但属于另一台状态机：空集是真事实，不是筛不动")
                .isEmpty();
    }

    @Test
    @DisplayName("课程关键字搜 name/code 两列明文，% 与 _ 按字面量，且大小写不敏感")
    void courseKeywordSearchesThePlaintextColumns() {
        long tenant = 7423L;
        PublicId named = insertCourse(tenant, "MATH-101", "高等数学 A（上）");
        PublicId literal = insertCourse(tenant, "MATH_102", "100% 通过率的课");
        AdminReadGateway.TenantScoped scope = AdminReadGateway.TenantScoped.self(tenant, OPERATOR);

        assertThat(recordIds(listCourses(scope, "高等"))).containsExactly(named.value());
        assertThat(recordIds(listCourses(scope, "MATH-101"))).as("code 也是明文可搜列").containsExactly(named.value());
        assertThat(recordIds(listCourses(scope, "math-101")))
                .as("列的排序规则不分大小写：管理员手打小写也该命中（这是 MySQL 默认 collation 的事实，钉在这里）")
                .containsExactly(named.value());
        // 下面两条是转义的牙齿：不转义时 % 会把全表捞出来、_ 会把 MATH-101 也命中
        assertThat(recordIds(listCourses(scope, "100%"))).containsExactly(literal.value());
        assertThat(recordIds(listCourses(scope, "MATH_10"))).containsExactly(literal.value());
        assertThat(recordIds(listCourses(scope, "   高等   "))).as("两端空白先 trim").containsExactly(named.value());
        assertThat(recordIds(listCourses(scope, "不存在的关键字"))).isEmpty();
    }

    @Test
    @DisplayName("用户关键字只搜 display_name：昵称命中，手机号 HMAC 列不参与 LIKE")
    void userKeywordSearchesNicknameOnly() {
        long tenant = 7424L;
        PublicId xiaoming = insertAccount("小明", tenant);
        PublicId xiaohong = insertAccount("小红", tenant);
        // 给小明的 HMAC 索引写一个像手机号的值：若网关把 phone_hmac_index 当可搜列，下面的 "138" 会命中
        jdbc.update("UPDATE account SET phone_hmac_index = ? WHERE id = ?", "13800000000", bytes(xiaoming));
        AdminReadGateway.TenantScoped scope = AdminReadGateway.TenantScoped.self(tenant, OPERATOR);

        assertThat(recordIds(read.list(scope, "user", null, 20,
                new AdminReadGateway.AdminFilter(null, "小明", null, null)).items()))
                .as("display_name 是明文可搜列").containsExactly(xiaoming.value());
        assertThat(recordIds(read.list(scope, "user", null, 20,
                new AdminReadGateway.AdminFilter(null, "小红", null, null)).items()))
                .containsExactly(xiaohong.value());
        assertThat(recordIds(read.list(scope, "user", null, 20,
                new AdminReadGateway.AdminFilter(null, "138", null, null)).items()))
                .as("手机号 HMAC 索引不是可搜列：搜 138 绝不能命中 phone 列")
                .isEmpty();
    }

    private static List<AdminRow> listCourses(AdminReadGateway.TenantScoped scope, String keyword) {
        return read.list(scope, "course", null, 20,
                new AdminReadGateway.AdminFilter(null, keyword, null, null)).items();
    }

    private static List<String> recordIds(List<AdminRow> rows) {
        return rows.stream().map(row -> row.recordId().value()).toList();
    }

    /** 标志位列（pinned/collapsed）+ 状态可指定的内容行：三行都带 submitted_at，好让"队列≠送审时刻"可证。 */
    private static PublicId insertFlaggedContent(long tenantId, String state, boolean pinned, boolean collapsed) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO content (id, tenant_id, author_id, kind, state, title, visibility, anonymous,"
                + " author_verification, policy_version, reply_policy, pinned, collapsed, version, submitted_at,"
                + " created_at, updated_at)"
                + " VALUES (?, ?, ?, 'POST', ?, '切片三种的内容', 'SCHOOL_ONLY', 0, 'VERIFIED', 1, 'ANYONE',"
                + " ?, ?, 1, ?, ?, ?)",
                bytes(id), tenantId, bytes(PublicId.random()), state, pinned ? 1 : 0, collapsed ? 1 : 0,
                utc(T0.plusSeconds(600)), utc(T0), utc(T0));
        return id;
    }

    private static PublicId insertCourse(long tenantId, String code, String name) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO course (id, tenant_id, code, name, source, version, created_at)"
                        + " VALUES (?, ?, ?, ?, 'MANUAL', 1, ?)",
                bytes(id), tenantId, code, name, utc(T0));
        return id;
    }

    /**
     * 评分折算的输入面：读模型交上来的 {@code score} 到底是一串什么，决定交付层 ×1000 之后是 4500
     * 还是当场抛（{@code longValueExact} 剩着小数位就抛）。
     *
     * <p>为什么这一格要在真库上钉：契约说 {@code scoreBps = 评分×1000}（{@code maximum: 10000}），而列表
     * 那条路一度按 ×10000 折（§76 追出来的口径漂移：同一枚契约格在两条路上差 10 倍）。mock 台架验得出
     * 算法，验不出 {@code DECIMAL(3,1)} 经 JDBC 回来的<b>字符串形状</b>——而算法吃的正是那串字符。
     */
    @Test
    @DisplayName("course_rating.score 经真库回来是 \"4.5\"，喂进交付层那一枚折算得 4500")
    void ratingScoreColumnFeedsTheContractScaleExactly() {
        PublicId ratingId = insertRating("4.5");

        AdminRow row = onlyRow(read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "rating",
                null, 200, AdminReadGateway.AdminFilter.none()).items(), ratingId);
        assertThat(field(row, "score")).as("列上的标度原样交上来，交付层不猜").isEqualTo("4.5");
        assertThat(com.feige.v2.web.rest.V2Wire.scoreBps(new java.math.BigDecimal(field(row, "score"))))
                .as("契约口径：4.5 星 ⇒ 4500，列表与处置详情共用这一枚折算").isEqualTo(4500L);
    }

    /** 一行评价：{@code uk_rating(course_id, account_id)} 要求逐次换主体，score 用字符串以钉住列上标度。 */
    private static PublicId insertRating(String score) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO course_rating (id, tenant_id, course_id, account_id, score, state, created_at,"
                        + " version) VALUES (?, ?, ?, ?, ?, 'PUBLISHED', ?, 1)",
                bytes(id), TENANT, bytes(PublicId.random()), bytes(PublicId.random()),
                new java.math.BigDecimal(score), utc(T0));
        return id;
    }

    /**
     * 学分那一格与评分同族，而且这一枚列还可为 NULL：读模型交上来的必须是列的原样标度（{@code "3.50"}），
     * 交付层再按契约 ×100；没填的那一行则交 null 上来，由交付层把整格省掉——那是一句合法的话。
     */
    @Test
    @DisplayName("course.credit 经真库回来是 \"3.50\" ⇒ 折算 350；列没填 ⇒ 交上来就是 null 而不是 0")
    void courseCreditColumnFeedsTheContractScaleAndAllowsSilence() {
        PublicId filled = insertCourseWithCredit("CS-76-A", "3.50");
        PublicId unfilled = insertCourseWithCredit("CS-76-B", null);

        List<AdminRow> rows = read.list(AdminReadGateway.TenantScoped.self(TENANT, OPERATOR), "course",
                null, 200, AdminReadGateway.AdminFilter.none()).items();
        assertThat(field(onlyRow(rows, filled), "credit")).as("列上的标度原样交上来").isEqualTo("3.50");
        assertThat(com.feige.v2.web.rest.V2Wire.creditBps(new java.math.BigDecimal(field(onlyRow(rows, filled), "credit"))))
                .as("契约口径：3.50 学分 ⇒ 350（前端 formatBps(x, 100) 读成 3.5）").isEqualTo(350);
        assertThat(field(onlyRow(rows, unfilled), "credit"))
                .as("NULL 就是 NULL：交付层据此省略整格，而不是替没填的课出 0 学分").isNull();
    }

    private static PublicId insertCourseWithCredit(String code, String credit) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO course (id, tenant_id, code, name, credit, source, version, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, 'MANUAL', 1, ?)",
                bytes(id), TENANT, code, "学分口径用例",
                credit == null ? null : new java.math.BigDecimal(credit), utc(T0));
        return id;
    }

}
