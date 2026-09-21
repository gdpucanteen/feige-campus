package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.function.Function;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.port.OperationAuditGateway;
import com.feige.v2.platform.port.OperationAuditGateway.AuditFilter;
import com.feige.v2.platform.port.OperationAuditGateway.OperationAuditEntry;
import com.feige.v2.platform.port.OperationAuditGateway.StateFilter;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqOperationAuditGateway} 的语句形状断言：append-only（全文件无 UPDATE/DELETE）、
 * 平台级行集按 {@code tenant_id IS NULL} 显式读、摘要密文 AAD 绑行。
 */
class JooqOperationAuditGatewayTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ACTOR_ID = field(name("actor_id"), byte[].class);
    private static final Field<String> ACTOR_ROLE = field(name("actor_role"), String.class);
    private static final Field<String> ACTION = field(name("action"), String.class);
    private static final Field<String> TARGET_TYPE = field(name("target_type"), String.class);
    private static final Field<String> TARGET_ID = field(name("target_id"), String.class);
    private static final Field<byte[]> BEFORE_SUMMARY = field(name("before_summary_ciphertext"), byte[].class);
    private static final Field<byte[]> AFTER_SUMMARY = field(name("after_summary_ciphertext"), byte[].class);
    private static final Field<String> REASON = field(name("reason"), String.class);
    private static final Field<String> APPROVAL_REF = field(name("approval_ref"), String.class);
    private static final Field<String> TRACE_ID = field(name("trace_id"), String.class);
    private static final Field<String> IP_PREFIX = field(name("ip_prefix"), String.class);
    private static final Field<java.time.LocalDateTime> OCCURRED_AT =
            field(name("occurred_at"), java.time.LocalDateTime.class);
    private static final Field<String> OUTCOME = field(name("outcome"), String.class);

    private static final Field<?>[] ROW = {ID, TENANT_ID, ACTOR_ID, ACTOR_ROLE, ACTION, TARGET_TYPE,
            TARGET_ID, OUTCOME, BEFORE_SUMMARY, AFTER_SUMMARY, REASON, APPROVAL_REF, TRACE_ID, IP_PREFIX,
            OCCURRED_AT};

    private static final Function<String, byte[]> BYTES =
            text -> text == null ? null : com.feige.v2.infrastructure.db.UuidBytes.toBytes(text);

    private RecordingDatabase db;
    private AesGcmCipher cipher;
    private JooqOperationAuditGateway gateway;
    private PublicId entryId;
    private PublicId actorId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        cipher = new AesGcmCipher(key);
        gateway = new JooqOperationAuditGateway(db.dsl(), cipher);
        entryId = PublicId.random();
        actorId = PublicId.random();
    }

    private OperationAuditEntry entry() {
        return OperationAuditEntry.of(entryId, 7L, actorId, ActorRole.SCHOOL_ADMIN, "FORCE_REFUND",
                "payment_order", PublicId.random(), "用户申诉全额退款", "trace-abc", "10.1.2", T0)
                .withSummaries("调整前余额 100", "调整后余额 0")
                .withApproval("APPROVAL-1");
    }

    private Object[] row(OperationAuditEntry source) {
        return rowWithOutcome(source, source.outcome() == null ? null : source.outcome().name());
    }

    /** 允许把 outcome 那一格换成任意列值：历史行的 NULL 与"库里躺着不认识的值"都要照读。 */
    private Object[] rowWithOutcome(OperationAuditEntry source, String rawOutcome) {
        return new Object[] {BYTES.apply(source.id().value()), source.tenantId(),
                BYTES.apply(source.actorId().value()), source.actorRole().name(), source.action(),
                source.targetType(),
                source.targetId() == null ? null : source.targetId().value(),
                rawOutcome,
                cipher.encrypt("调整前余额 100", "operation_audit:" + source.id().value() + ":before"),
                cipher.encrypt("调整后余额 0", "operation_audit:" + source.id().value() + ":after"),
                source.reason(), source.approvalRef(), source.traceId(), source.ipPrefix(),
                LocalDateTime.ofInstant(source.occurredAt(), ZoneOffset.UTC)};
    }

    @Test
    @DisplayName("append：只有 INSERT；摘要走密文、角色落枚举名、平台级行 tenant_id 为 NULL 绑定")
    void appendInsertsEncryptedSummaries() {
        gateway.append(entry());

        assertThat(db.lastSql()).startsWith("insert into");
        assertThat(db.lastBindings()).contains("SCHOOL_ADMIN", "FORCE_REFUND");
        // 平台级审计行：tenant_id 显式 NULL 绑定
        gateway.append(OperationAuditEntry.of(PublicId.random(), null, actorId, ActorRole.PLATFORM_ADMIN,
                "CROSS_TENANT_READ", "cross_tenant_analytics_view", null, "跨校统计读取",
                null, null, T0).withSummaries("schools=[1,2]", null));
        assertThat(db.lastBindings()).containsNull();
    }

    @Test
    @DisplayName("写侧校动作码形状、读侧不校：混中文或超列宽的码进了库就再也按 action 查不出来")
    void writeSideGuardsActionShapeReadSideStaysTolerant() {
        // 目录里的码照常写入
        gateway.append(entry());
        assertThat(db.lastSql()).startsWith("insert into");

        for (String malformed : java.util.List.of("CROSS_TENANT_导出", "force_refund", "AD SLOT PAUSE",
                "FORCE_" + "R".repeat(60))) {
            assertThatThrownBy(() -> gateway.append(OperationAuditEntry.of(PublicId.random(), 7L, actorId,
                    ActorRole.SCHOOL_ADMIN, malformed, "payment_order", PublicId.random(), "理由",
                    null, "10.1.2", T0)))
                    .as("动作码「" + malformed + "」必须写不进去：查不回来的审计行等于没记")
                    .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        }

        OperationAuditEntry legacy = OperationAuditEntry.of(entryId, 7L, actorId, ActorRole.SCHOOL_ADMIN,
                "CROSS_TENANT_导出", "admin_read", null, "平台级跨校读取: 导出", null, "10.1.2", T0);
        db.enqueueRows(ROW, row(legacy));
        assertThat(gateway.findById(entryId).orElseThrow().action())
                .as("历史行照读：审计表不允许有「格式不合就查不出来」这种第二种缺口")
                .isEqualTo("CROSS_TENANT_导出");
    }

    @Test
    @DisplayName("outcome 三态照读：ALLOWED 原样、V28 之前的 NULL 保持 NULL、库里躺着不认识的值也判不可考")
    void outcomeReadsBackAsThreeStates() {
        db.enqueueRows(ROW, rowWithOutcome(entry(), "ALLOWED"));
        assertThat(gateway.findById(entryId).orElseThrow().outcome())
                .isEqualTo(OperationAuditGateway.Outcome.ALLOWED);

        db.enqueueRows(ROW, rowWithOutcome(entry(), null));
        assertThat(gateway.findById(entryId).orElseThrow().outcome())
                .as("NULL 必须是 NULL：读成 ALLOWED 就等于替一次可能被拒的动作出具\"已执行\"")
                .isNull();

        db.enqueueRows(ROW, rowWithOutcome(entry(), "APPLIED"));
        assertThat(gateway.findById(entryId).orElseThrow().outcome())
                .as("不认识的值降级成\"不可考\"而不是抛错——审计表没有\"读不出来\"这个选项")
                .isNull();
    }

    @Test
    @DisplayName("写侧不许漏结论：outcome 为 null 的收据写不进去（缺默认值的构造点会被当场逮）")
    void appendRejectsEntryWithoutOutcome() {
        OperationAuditEntry noOutcome = new OperationAuditEntry(entryId, 7L, actorId, ActorRole.SCHOOL_ADMIN,
                "FORCE_REFUND", "payment_order", PublicId.random(), null, null, "理由", null,
                "trace-abc", "10.1.2", T0, null);

        assertThatThrownBy(() -> gateway.append(noOutcome))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThat(db.executed()).as("拒绝发生在打库之前").isEmpty();
    }

    @Test
    @DisplayName("append-only：任何查询路径都不产生 UPDATE/DELETE")
    void appendOnlyByConstruction() {
        gateway.append(entry());
        db.enqueueRows(ROW, row(entry()));
        gateway.listByActor(7L, actorId, null, 10, AuditFilter.NONE);
        db.enqueueRows(ROW, row(entry()));
        gateway.listVisibleToPlatformAdmin(actorId, 7L, null, 10, AuditFilter.NONE);
        db.enqueueRows(ROW, row(entry()));
        gateway.findById(entryId);

        assertThat(db.executed()).allSatisfy(executed -> {
            String sql = executed.normalised();
            assertThat(sql.startsWith("insert") || sql.startsWith("select"))
                    .as("审计网关只允许追加与查询: " + sql)
                    .isTrue();
        });
    }

    @Test
    @DisplayName("平台管理员可见集：操作者必进谓词，租户是\"本校 OR 平台级\"；listByActor 仍是本校 + 操作者")
    void platformAdminVisibilityPredicate() {
        db.enqueueRows(ROW, row(entry()));
        gateway.listVisibleToPlatformAdmin(actorId, 7L, entryId, 10, AuditFilter.NONE);
        assertThat(db.wherePart())
                .as("漏掉 actor_id 就变成全站流水；OR 组丢了括号则 `a AND b OR c` 会无视前半段放行所有平台级行")
                .contains("`actor_id` = ?")
                .contains("(`tenant_id` = ? or `tenant_id` is null)")
                .contains("`id` > ?");
        assertThat(db.lastBindings()).contains(7L);

        db.enqueueRows(ROW, row(entry()));
        gateway.listByActor(7L, actorId, null, 10, AuditFilter.NONE);
        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`actor_id` = ?")
                .as("校级查询不得沾上 OR 分支：那是平台管理员的可见集")
                .doesNotContain(" or ");
    }

    @Test
    @DisplayName("findById：摘要密文解回、手工编码 target_id 读回 null（原文留在库内）")
    void findByIdDecryptsSummaries() {
        db.enqueueRows(ROW, row(entry()));
        OperationAuditEntry loaded = gateway.findById(entryId).orElseThrow();

        assertThat(loaded.beforeSummary()).isEqualTo("调整前余额 100");
        assertThat(loaded.afterSummary()).isEqualTo("调整后余额 0");
        assertThat(loaded.approvalRef()).isEqualTo("APPROVAL-1");
        assertThat(loaded.platformLevel()).isFalse();
    }

    @Test
    @DisplayName("listByActor：limit+1 探测翻页")
    void listPagination() {
        db.enqueueRows(ROW, row(entry()), row(entry()));
        CursorPage<OperationAuditEntry> page = gateway.listByActor(7L, actorId, null, 1, AuditFilter.NONE);

        assertThat(page.hasMore()).isTrue();
        assertThat(page.items()).hasSize(1);
        assertThat(page.nextCursor()).isNotNull();
    }

    @Test
    @DisplayName("审计筛选三件套都进 WHERE；不筛时不许凭空拼出条件，也不许丢掉租户谓词")
    void filtersLandInTheWhereClause() {
        db.enqueueRows(ROW, row(entry()));
        gateway.listByActor(7L, actorId, null, 10, new AuditFilter("FORCE_REFUND", T0, T0.plusSeconds(3600)));

        assertThat(db.wherePart())
                .as("契约声明了 action/from/to 三个筛选项：收了参数不筛，等于给出一份假的核查清单")
                .contains("`action` = ?").contains("`occurred_at` >= ?").contains("`occurred_at` < ?");
        assertThat(db.lastBindings()).contains("FORCE_REFUND");

        db.enqueueRows(ROW, row(entry()));
        gateway.listVisibleToPlatformAdmin(actorId, 7L, null, 10, new AuditFilter("  ", T0, null));
        assertThat(db.wherePart())
                .as("空白动作码等于不筛：不能拼出 action = ''；时间窗只给下界时不得凭空加 < ?")
                .doesNotContain("`action` =").contains("`occurred_at` >= ?").doesNotContain("`occurred_at` < ?")
                .contains("(`tenant_id` = ? or `tenant_id` is null)");
    }

    @Test
    @DisplayName("结论筛选：UNKNOWN 只能是 outcome is null，多取值之间 OR、与其它条件之间 AND，不筛时一个字都不拼")
    void stateFilterLandsInTheWhereClause() {
        db.enqueueRows(ROW, row(entry()));
        gateway.listByActor(7L, actorId, null, 10,
                new AuditFilter(null, null, null, java.util.Set.of(StateFilter.UNKNOWN)));
        assertThat(db.wherePart())
                .as("V28 之前写入的行这一列根本没有值：折成任何等值都会把它们整个藏掉")
                .contains("`outcome` is null").doesNotContain("`outcome` = ?");

        db.enqueueRows(ROW, row(entry()));
        gateway.listByActor(7L, actorId, null, 10, new AuditFilter("FORCE_REFUND", null, null,
                java.util.Set.of(StateFilter.UNKNOWN, StateFilter.DENIED, StateFilter.APPLIED)));
        String where = db.wherePart();
        assertThat(where).as("三格全选也要逐值拼出来，不能退化成\"不过滤\"")
                .contains("`outcome` = ?").contains("`outcome` is null");
        assertThat(where).as("三个取值必须在同一个括号组里 OR（允许折叠时带上 jOOQ 的 false 种子）；"
                        + "拆成三个独立组或干脆不加括号，都会让这一格和别的筛选项互相污染")
                .containsPattern("\\((?:false or )?`outcome` = \\? or `outcome` = \\? or `outcome` is null\\)");
        assertThat(where).as("动作码那一格和结论组之间是 AND：筛 FORCE_REFUND 时不许把别的动作也放进来")
                .containsPattern("`action` = \\? and \\(");
        assertThat(db.lastBindings()).contains("FORCE_REFUND", "DENIED");

        db.enqueueRows(ROW, row(entry()));
        gateway.listByActor(7L, actorId, null, 10, AuditFilter.NONE);
        assertThat(db.wherePart()).as("没提这一格时不得凭空拼出 outcome 条件")
                .doesNotContain("`outcome`");
    }
}
