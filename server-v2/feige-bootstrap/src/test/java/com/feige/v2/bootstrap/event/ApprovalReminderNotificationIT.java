package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.identity.JooqTenantMembershipRepository;
import com.feige.v2.infrastructure.db.platform.JooqApprovalRepository;
import com.feige.v2.infrastructure.db.platform.JooqNotificationFactGateway;
import com.feige.v2.infrastructure.db.platform.JooqOperationAuditGateway;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.notification.NotificationFact;
import com.feige.v2.platform.notification.PlatformNotificationInboxService;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.ApprovalApplicationService;
import com.feige.v2.platform.operation.ApprovalReminderPort;
import com.feige.v2.platform.operation.ApprovalRequest;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 审批到达提醒（V141）真库端到端：申请 → 提醒落 {@code notification} → 管理端那页读的同一张表能捞到。
 *
 * <p>单测只能证明命令形状；这里证明的是形状证明不了的四件事：
 * <ol>
 *   <li>{@code kind = REMINDER_APPROVAL} 真的满足收件箱的行谓词（{@code INBOX_ROW} 排除社交动作与
 *       {@code SOCIAL%}），也就是说卡 #42 那页 {@code GET /api/v2/notifications/platform} 捞得到它；</li>
 *   <li>标题/正文经 AES-GCM 落库后按 {@code notification:<id>:title|body} 的 AAD 解得回来
 *       ——写进去读不出来的提醒等于没提醒；</li>
 *   <li>幂等压在真唯一键 {@code uk_notification_dedupe} 上（重复触发不多发一条）；</li>
 *   <li>"站内-only"是真的：{@code delivered_channels} 保持 NULL，没有一条被伪装成已外发。</li>
 * </ol>
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("审批复核提醒（真库）：落库、被平台收件箱读到、幂等与置读")
class ApprovalReminderNotificationIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 8201L;
    private static final long OTHER_TENANT = 8202L;
    private static final Instant T0 = Instant.parse("2026-11-02T02:00:00Z");
    private static final byte[] CIPHER_KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);

    private static final PublicId TARGET = PublicId.random();
    private static final PublicId REQUESTER = PublicId.random();
    private static final PublicId REVIEWER_A = PublicId.random();
    private static final PublicId REVIEWER_B = PublicId.random();
    private static final PublicId MODERATOR = PublicId.random();
    private static final PublicId NEIGHBOUR_TENANT_ADMIN = PublicId.random();

    private static JdbcTemplate jdbc;
    private static DSLContext dsl;
    private static TimeProvider.MutableTimeProvider time;
    private static JooqNotificationFactGateway facts;
    private static PlatformNotificationInboxService inbox;
    private static ApprovalApplicationService approvals;
    private static ApprovalReminderPort notifier;

    private static final AtomicInteger APPROVAL_SEQ = new AtomicInteger();

    @BeforeAll
    static void wireAgainstRealDatabase() {
        DataSource dataSource = V2TestSchemas.pooledDataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        dsl = V2TestSchemas.transactionalDsl(dataSource);
        UnitOfWork unitOfWork = new JooqUnitOfWork(dsl);
        time = TimeProvider.mutable(T0);
        AesGcmCipher cipher = new AesGcmCipher(CIPHER_KEY);
        facts = new JooqNotificationFactGateway(dsl, cipher);
        NotificationApplicationService notifications = new NotificationApplicationService(facts,
                new EventConsumerTestSupport.Preferences(), new EventConsumerTestSupport.AccessNeverUsed(),
                new EventConsumerTestSupport.NoopJobs(), time, List.of());
        inbox = new PlatformNotificationInboxService(facts, time);
        notifier = new ApprovalReviewNotifier(notifications, new JooqTenantMembershipRepository(dsl));
        approvals = new ApprovalApplicationService(new JooqApprovalRepository(dsl),
                new AdminAuditService(new JooqOperationAuditGateway(dsl, cipher), time),
                unitOfWork, time, notifier);
    }

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM notification");
        jdbc.update("DELETE FROM operation_approval_decision");
        jdbc.update("DELETE FROM operation_approval");
        jdbc.update("DELETE FROM operation_audit");
        jdbc.update("DELETE FROM tenant_membership WHERE tenant_id IN (?, ?)", TENANT, OTHER_TENANT);
        insertMembership(REQUESTER, TENANT, "SCHOOL_ADMIN");
        insertMembership(REVIEWER_A, TENANT, "SCHOOL_ADMIN");
        insertMembership(REVIEWER_B, TENANT, "FINANCE_OPERATOR");
        insertMembership(MODERATOR, TENANT, "MODERATOR");
        insertMembership(NEIGHBOUR_TENANT_ADMIN, OTHER_TENANT, "SCHOOL_ADMIN");
        time.set(T0);
    }

    @Test
    @DisplayName("申请一发提醒：只有能复核的人收到，且管理端平台收件箱按 REMINDER 读得到（含解密后的正文）")
    void arrivalReminderLandsAndIsReadableByTheConsoleInbox() {
        PublicId approvalId = create(100_000L).request().id();

        assertThat(notifyCount(REVIEWER_A)).isEqualTo(1);
        assertThat(notifyCount(REVIEWER_B)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT kind FROM notification WHERE recipient_id = UNHEX(REPLACE(?, '-', ''))",
                String.class, REVIEWER_A.value())).isEqualTo("REMINDER_APPROVAL");

        CursorPage<NotificationFact> page = inbox.page(REVIEWER_A, TENANT, "REMINDER", false, null, 20);
        assertThat(page.items()).hasSize(1);
        NotificationFact row = page.items().get(0);
        // 密文回读：这一格红了就说明管理端那页只会读到乱码
        assertThat(row.title()).contains("待复核").contains("0/2");
        assertThat(row.body()).contains("¥1000").contains("FORCE_REFUND").contains(TARGET.value());
        // 审批单 id 走 targetId 这一格（正文里点的是被操作的业务目标，不是审批单自己）
        assertThat(row.targetType()).isEqualTo("operation_approval");
        assertThat(row.targetId()).isEqualTo(approvalId);
        assertThat(row.readAt()).isNull();
        // route 缺席：审批中心在控制台，小程序没有对应页面，不能给读者一条点不开的死链
        assertThat(row.route()).isNull();
        assertThat(inbox.unreadCount(REVIEWER_A, TENANT)).isEqualTo(1);
    }

    @Test
    @DisplayName("不该被打扰的人一条都没有：申请人自己、版主、他校管理员")
    void requesterModeratorAndOtherTenantGetNothing() {
        create(100_000L);
        assertThat(notifyCount(REQUESTER)).isZero();
        assertThat(notifyCount(MODERATOR)).isZero();
        assertThat(notifyCount(NEIGHBOUR_TENANT_ADMIN)).isZero();
    }

    @Test
    @DisplayName("真唯一键挡重复：同一收件人同一张单同一原因重复触发只落一条")
    void repeatDeliveryIsIdempotentOnTheRealUniqueKey() {
        ApprovalRequest request = create(100_000L).request();
        notifier.notifyReviewers(request, ApprovalReminderPort.Reason.ARRIVAL, List.of());
        notifier.notifyReviewers(request, ApprovalReminderPort.Reason.ARRIVAL, List.of());
        assertThat(notifyCount(REVIEWER_A)).isEqualTo(1);
        assertThat(notifyCount(REVIEWER_B)).isEqualTo(1);
    }

    @Test
    @DisplayName("两种原因各留一条：首票人不再被催，还没表态的人收到 SECOND_VOTE")
    void arrivalAndSecondVoteKeepSeparateRows() {
        PublicId approvalId = create(150_000L).request().id();
        assertThat(notifyCount(REVIEWER_A)).isEqualTo(1);

        approvals.decide(admin(REVIEWER_A), approvalId, ApprovalRequest.Decision.APPROVE, "同意",
                "10.0.0.2", "t-2");

        // A 刚投过票 ⇒ 不该再多一条；B 还没表态 ⇒ 到达 + 缺一票两条
        assertThat(notifyCount(REVIEWER_A)).isEqualTo(1);
        assertThat(notifyCount(REVIEWER_B)).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(DISTINCT dedupe_key) FROM notification WHERE recipient_id = "
                        + "UNHEX(REPLACE(?, '-', ''))", Integer.class, REVIEWER_B.value())).isEqualTo(2);
        assertThat(inbox.page(REVIEWER_B, TENANT, "REMINDER", false, null, 20).items())
                .anySatisfy(row -> assertThat(row.title()).contains("还差一票").contains("1/2"));
    }

    @Test
    @DisplayName("控制台置读真的收敛：markAllRead 后未读归零、只读未读的页面变空、行本身不被删")
    void markAllReadConvergesTheBadgeOnRealRows() {
        create(100_000L);
        assertThat(inbox.unreadCount(REVIEWER_A, TENANT)).isEqualTo(1);

        assertThat(inbox.markAllRead(REVIEWER_A, TENANT)).isEqualTo(1);

        assertThat(inbox.unreadCount(REVIEWER_A, TENANT)).isZero();
        assertThat(inbox.page(REVIEWER_A, TENANT, null, true, null, 20).items()).isEmpty();
        assertThat(inbox.page(REVIEWER_A, TENANT, null, false, null, 20).items()).hasSize(1);
        assertThat(notifyCount(REVIEWER_A)).isEqualTo(1);
    }

    @Test
    @DisplayName("站内-only 是真的：没有申报外部渠道，delivered_channels 全程保持 NULL")
    void inAppOnlyNeverClaimsExternalDelivery() {
        create(100_000L);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification WHERE delivered_channels IS NOT NULL", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification", Integer.class)).isEqualTo(2);
    }

    @Test
    @DisplayName("过期单不会被提醒改写：提醒只跟创建/表决这两个动作走，翻页与角标查询不动通知")
    void readPathsDoNotWriteReminders() {
        PublicId approvalId = create(100_000L).request().id();
        int before = notifyCount(REVIEWER_A) + notifyCount(REVIEWER_B);

        approvals.page(admin(REQUESTER), ApprovalRequest.State.PENDING, null, null, null, 20);
        approvals.detail(admin(REQUESTER), approvalId);
        approvals.pendingCount(admin(REQUESTER));
        inbox.page(REVIEWER_A, TENANT, null, false, null, 20);
        inbox.unreadCount(REVIEWER_A, TENANT);
        time.advance(Duration.ofHours(25));
        approvals.pendingCount(admin(REQUESTER));

        assertThat(notifyCount(REVIEWER_A) + notifyCount(REVIEWER_B)).isEqualTo(before);
    }

    // ------------------------------------------------------------------ 夹具

    private static ApprovalApplicationService.ApprovalView create(long amountMinor) {
        return approvals.create(admin(REQUESTER), new ApprovalApplicationService.CreateApprovalCommand(
                "FORCE_REFUND", "secondhand_order", TARGET, amountMinor, "CNY",
                "买家投诉商品破损，第 " + APPROVAL_SEQ.incrementAndGet() + " 次申请"), "10.0.0.1", "t-create");
    }

    private static ActiveTenant admin(PublicId actor) {
        return new ActiveTenant(actor, TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L, Set.of());
    }

    private static void insertMembership(PublicId account, long tenantId, String role) {
        jdbc.update("INSERT INTO tenant_membership (id, tenant_id, account_id, role, granted_by, granted_at,"
                        + " version) VALUES (?, ?, ?, ?, ?, ?, 1)",
                bytes(PublicId.random()), tenantId, bytes(account), role, bytes(REQUESTER), utc(T0));
    }

    private static int notifyCount(PublicId recipient) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification WHERE recipient_id = UNHEX(REPLACE(?, '-', ''))",
                Integer.class, recipient.value());
        return count == null ? 0 : count;
    }

    private static byte[] bytes(PublicId id) {
        return UuidBytes.toBytes(id.value());
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
    }
}
