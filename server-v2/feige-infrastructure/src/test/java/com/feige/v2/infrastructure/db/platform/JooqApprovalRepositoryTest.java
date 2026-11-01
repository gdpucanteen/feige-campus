package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.ApprovalDecision;
import com.feige.v2.platform.operation.ApprovalRequest;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JooqApprovalRepository} 的语句形状：审批事实落库、复核/执行的版本 CAS 与状态谓词、
 * 同一人重复表决的 1062 翻译、惰性过期的窗口条件。
 *
 * <p>这些断言必须看绑定值而不只是 SQL 文本：CAS 若绑成"对象自己的版本"，
 * 文本长得一模一样，但并发复核永远不冲突——正是审批中心最不能出的错。
 */
class JooqApprovalRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-10-31T02:00:00Z");
    private static final long TENANT = 1001L;
    private static final PublicId TARGET = PublicId.random();
    private static final PublicId REQUESTER = PublicId.random();
    private static final PublicId REVIEWER = PublicId.random();

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqApprovalRepository repo = new JooqApprovalRepository(db.dsl());

    private static ApprovalRequest pending(Long amountMinor) {
        return ApprovalRequest.request(PublicId.random(), TENANT, "FORCE_REFUND", "secondhand_order",
                TARGET, amountMinor, amountMinor == null ? null : "CNY", "买家投诉商品破损",
                REQUESTER, "SCHOOL_ADMIN", T0);
    }

    @Test
    @DisplayName("insert：审批单全部事实按列落库，更新时间取申请时刻")
    void insertBindsEveryFact() {
        ApprovalRequest request = pending(150_000L);
        repo.insert(request);

        assertThat(db.lastSql().toLowerCase(java.util.Locale.ROOT)).startsWith("insert into `operation_approval`");
        Object[] bindings = db.lastBindings();
        assertThat(bindings).hasSize(19);
        assertThat((byte[]) bindings[0]).isEqualTo(UuidBytes.toBytes(request.id().uuid()));
        assertThat(bindings[1]).isEqualTo(TENANT);
        assertThat(bindings[2]).isEqualTo("FORCE_REFUND");
        assertThat(bindings[3]).isEqualTo("secondhand_order");
        assertThat((byte[]) bindings[4]).isEqualTo(UuidBytes.toBytes(TARGET.uuid()));
        assertThat(bindings[5]).isEqualTo(150_000L);
        assertThat(bindings[6]).isEqualTo("CNY");
        assertThat(bindings[7]).isEqualTo("买家投诉商品破损");
        assertThat(bindings[8]).isEqualTo(2);
        assertThat(bindings[9]).isEqualTo(0);
        assertThat(bindings[10]).isEqualTo("PENDING");
        assertThat((byte[]) bindings[11]).isEqualTo(UuidBytes.toBytes(REQUESTER.uuid()));
        assertThat(bindings[12]).isEqualTo("SCHOOL_ADMIN");
        assertThat(bindings[13]).isEqualTo(LocalDateTime.ofInstant(T0, ZoneOffset.UTC));
        assertThat(bindings[14]).isEqualTo(LocalDateTime.ofInstant(T0.plus(ApprovalRequest.TTL), ZoneOffset.UTC));
        assertThat(bindings[15]).isNull();
        assertThat(bindings[16]).isNull();
        assertThat(bindings[17]).isEqualTo(0L);
        assertThat(bindings[18]).isEqualTo(LocalDateTime.ofInstant(T0, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("复核 CAS：WHERE 同时带 version 与 state='PENDING'，绑的是期望版本而不是对象版本")
    void updateIsVersionCasOnPendingOnly() {
        ApprovalRequest current = pending(50_000L);
        ApprovalRequest approved = current.decide(ApprovalRequest.Decision.APPROVE, REVIEWER, T0);

        assertThat(repo.update(approved, current.version(), T0)).isTrue();

        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).startsWith("update `operation_approval`");
        String where = db.wherePart();
        assertThat(where).contains("`version` = ?");
        assertThat(where).contains("`state` = ?");
        Object[] bindings = db.lastBindings();
        assertThat(bindings.length).isEqualTo(8);
        assertThat(bindings[0]).isEqualTo(1);
        assertThat(bindings[1]).isEqualTo("APPROVED");
        assertThat(bindings[2]).isEqualTo(approved.version());
        // WHERE 段绑的是期望版本（0），不是对象推进后的版本（1）——绑错就永远不会冲突。
        assertThat(bindings[6]).isEqualTo(current.version());
        assertThat(bindings[6]).isEqualTo(0L);
        assertThat(bindings[7]).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("执行 CAS：只有 APPROVED 可推进到 EXECUTED，执行人与时刻同一次写入")
    void markExecutedRequiresApprovedState() {
        ApprovalRequest approved = pending(50_000L)
                .decide(ApprovalRequest.Decision.APPROVE, REVIEWER, T0);
        ApprovalRequest executed = approved.executed(REVIEWER, T0.plusSeconds(60));

        assertThat(repo.markExecuted(executed, approved.version(), T0.plusSeconds(60))).isTrue();

        String where = db.wherePart();
        assertThat(where).contains("`version` = ?");
        assertThat(where).contains("`state` = ?");
        Object[] bindings = db.lastBindings();
        assertThat(bindings.length).isEqualTo(9);
        assertThat(bindings[0]).isEqualTo("EXECUTED");
        assertThat((byte[]) bindings[2]).isEqualTo(UuidBytes.toBytes(REVIEWER.uuid()));
        assertThat(bindings[3]).isEqualTo(executed.version());
        assertThat(bindings[7]).isEqualTo(approved.version());
        assertThat(bindings[8]).isEqualTo("APPROVED");
    }

    @Test
    @DisplayName("表决：同单同人唯一键 1062 返回 false，其余失败原样上抛")
    void duplicateDecisionIsTranslatedOnlyFor1062() {
        ApprovalDecision decision = ApprovalDecision.of(pending(50_000L).id(), TENANT, REVIEWER,
                "SCHOOL_ADMIN", ApprovalRequest.Decision.APPROVE, "同意", T0);
        db.enqueueDuplicateKey("uk_approval_actor");
        assertThat(repo.appendDecision(decision)).isFalse();

        db.enqueueFailure(new IllegalStateException("connection reset"));
        assertThatThrownBy(() -> repo.appendDecision(decision))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("connection reset");
    }

    @Test
    @DisplayName("惰性过期：租户 + PENDING/APPROVED + expires_at <= now 三个条件都在 WHERE 里")
    void expireStaleCarriesWindowAndStates() {
        repo.expireStale(TENANT, T0);

        String where = db.wherePart();
        assertThat(where).contains("`tenant_id` = ?");
        assertThat(where).contains("`state` in");
        assertThat(where).contains("`expires_at` <=");
        assertThat(db.lastBindings()).contains(TENANT, "EXPIRED", "PENDING", "APPROVED");
    }

    @Test
    @DisplayName("分页：租户 + 状态 + id 倒序游标，多取一条判 hasMore")
    void pageIsTenantScopedNewestFirst() {
        Object[] row = row(PublicId.random(), "PENDING");
        db.enqueueRows(columns(), row, row);
        CursorPage<ApprovalRequest> page = repo.page(TENANT, ApprovalRequest.State.PENDING, "FORCE_REFUND",
                TARGET, PublicId.random(), 1);

        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).contains("order by `id` desc");
        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`state` = ?").contains("`id` < ?");
        assertThat(page.hasMore()).isTrue();
        assertThat(page.items()).hasSize(1);
    }

    @Test
    @DisplayName("按租户读取：跨校审批单与不存在同形（空）")
    void findIsTenantScoped() {
        PublicId approvalId = PublicId.random();
        ApprovalRequest request = pending(50_000L);
        db.enqueueRows(columns(), row(request.id(), "PENDING"));
        Optional<ApprovalRequest> found = repo.find(TENANT, request.id());
        assertThat(found).isPresent();
        assertThat(found.get().id()).isEqualTo(request.id());
        assertThat(db.wherePart()).contains("`tenant_id` = ?");

        // 未预置行时 Mock 给空结果集：跨租户/不存在都返回 empty，不泄露别校单据。
        assertThat(repo.find(2002L, approvalId)).isEmpty();
    }

    private static Field<?>[] columns() {
        return new Field<?>[] {
                field(name("id"), byte[].class), field(name("tenant_id"), Long.class),
                field(name("action"), String.class), field(name("target_type"), String.class),
                field(name("target_id"), byte[].class), field(name("amount_minor"), Long.class),
                field(name("currency"), String.class), field(name("reason"), String.class),
                field(name("required_approvals"), Integer.class), field(name("approved_count"), Integer.class),
                field(name("state"), String.class), field(name("requested_by"), byte[].class),
                field(name("requested_role"), String.class), field(name("requested_at"), LocalDateTime.class),
                field(name("expires_at"), LocalDateTime.class), field(name("executed_at"), LocalDateTime.class),
                field(name("executed_by"), byte[].class), field(name("version"), Long.class),
                field(name("updated_at"), LocalDateTime.class)};
    }

    private static Object[] row(PublicId id, String state) {
        return new Object[] {UuidBytes.toBytes(id.uuid()), TENANT, "FORCE_REFUND", "secondhand_order",
                UuidBytes.toBytes(TARGET.uuid()), 50_000L, "CNY", "理由",
                1, 0, state, UuidBytes.toBytes(REQUESTER.uuid()), "SCHOOL_ADMIN",
                LocalDateTime.ofInstant(T0, ZoneOffset.UTC), LocalDateTime.ofInstant(T0.plus(ApprovalRequest.TTL),
                        ZoneOffset.UTC), null, null, 0L, LocalDateTime.ofInstant(T0, ZoneOffset.UTC)};
    }
}
