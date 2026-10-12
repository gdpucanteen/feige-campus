package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.function.Function;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.moderation.ModerationItem;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqModerationQueueRepository} 的语句形状断言：重复送审由 uk_moderation_open 的显式 1062
 * 翻译成 false（PRIMARY 冲突照抛）、审核决策 CAS 可追溯、升级深度随行持久化、待办队列按
 * id（UUIDv7 时间序）键集翻页。
 */
class JooqModerationQueueRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> TARGET_TYPE = field(name("target_type"), String.class);
    private static final Field<byte[]> TARGET_ID = field(name("target_id"), byte[].class);
    private static final Field<String> POLICY_CODE = field(name("policy_code"), String.class);
    private static final Field<String> MACHINE_DECISION = field(name("machine_decision"), String.class);
    private static final Field<byte[]> REVIEWER_ID = field(name("reviewer_id"), byte[].class);
    private static final Field<String> DECISION = field(name("decision"), String.class);
    private static final Field<LocalDateTime> DECIDED_AT = field(name("decided_at"), LocalDateTime.class);
    private static final Field<String> REASON = field(name("reason"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<Integer> ESCALATION_DEPTH = field(name("escalation_depth"), Integer.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);

    /** 仓储投影里的列顺序。 */
    private static final Field<?>[] ROW = {ID, TENANT_ID, TARGET_TYPE, TARGET_ID, POLICY_CODE,
            MACHINE_DECISION, REVIEWER_ID, DECISION, DECIDED_AT, REASON, STATE, ESCALATION_DEPTH,
            CREATED_AT, VERSION};

    private static final Function<PublicId, byte[]> BYTES = id ->
            com.feige.v2.infrastructure.db.UuidBytes.toBytes(id.uuid());

    private RecordingDatabase db;
    private JooqModerationQueueRepository repository;
    private PublicId itemId;
    private PublicId targetId;
    private PublicId reviewerId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        repository = new JooqModerationQueueRepository(db.dsl());
        itemId = PublicId.random();
        targetId = PublicId.random();
        reviewerId = PublicId.random();
    }

    private ModerationItem queued() {
        return ModerationItem.queued(itemId, 1L, "CONTENT", targetId, "spam.v1",
                ModerationItem.Machine.REVIEW, T0);
    }

    private Object[] row(ModerationItem item) {
        return new Object[] {BYTES.apply(item.id()), item.tenantId(), item.targetType(),
                BYTES.apply(item.targetId()), item.policyCode(), item.machineDecision().name(),
                item.reviewerId() == null ? null : BYTES.apply(item.reviewerId()),
                item.decision() == null ? null : item.decision().name(),
                item.decidedAt() == null ? null : LocalDateTime.ofInstant(item.decidedAt(), ZoneOffset.UTC),
                item.reason(), item.state(), item.escalationDepth(),
                LocalDateTime.ofInstant(item.createdAt(), ZoneOffset.UTC), item.version()};
    }

    @Test
    @DisplayName("insert：uk_moderation_open 的 1062 = 重复送审返回 false；PRIMARY 冲突照抛 CONFLICT")
    void insertDistinguishesDuplicateKeys() {
        assertThat(repository.insert(queued())).isTrue();
        assertThat(db.lastBindings()).contains("CONTENT", "spam.v1", "REVIEW", "OPEN", 0);

        db.enqueueDuplicateKey("uk_moderation_open");
        assertThat(repository.insert(queued()))
                .as("同一 (target_type, target_id, policy_code) 已有 OPEN 待办")
                .isFalse();

        db.enqueueDuplicateKey("PRIMARY");
        assertThatThrownBy(() -> repository.insert(queued()))
                .as("条目 id 被复用是调用方 bug，不能伪装成重复送审")
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("update：CAS 落在 id + version，写审核人/决策/时间/状态/升级深度；版本不连续即拒绝")
    void updateCas() {
        ModerationItem decided = queued().decidedBy(reviewerId, ModerationItem.Human.REJECT, "广告",
                T0.plusSeconds(5));

        assertThat(repository.update(decided, 1L)).isTrue();
        assertThat(db.setPart()).contains("`reviewer_id` = ?").contains("`decision` = ?")
                .contains("`decided_at` = ?").contains("`state` = ?").contains("`escalation_depth` = ?");
        assertThat(db.lastBindings()).contains("REJECT", "CLOSED", 2L);
        assertThat(db.wherePart()).contains("`id` = ?").contains("`version` = ?");

        assertThatThrownBy(() -> repository.update(decided, 5L))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("乐观锁版本不连续");
    }

    @Test
    @DisplayName("escalatedBy：条目保持 OPEN、深度 +1，深度随 CAS 持久化（升级链最多一层的事实载体）")
    void escalationDepthPersisted() {
        ModerationItem escalated = queued().escalatedBy(reviewerId, "需要更高权限", T0.plusSeconds(5));

        assertThat(escalated.open()).isTrue();
        assertThat(escalated.alreadyEscalated()).isTrue();

        assertThat(repository.update(escalated, 1L)).isTrue();
        assertThat(db.lastBindings()).contains("ESCALATE", "OPEN", 1, 2L);

        db.enqueueRows(ROW, row(escalated));
        ModerationItem reloaded = repository.findById(itemId).orElseThrow();
        assertThat(reloaded.alreadyEscalated())
                .as("重启后深度必须仍然可见，否则升级链可以无限走")
                .isTrue();
        assertThat(reloaded.decision()).isEqualTo(ModerationItem.Human.ESCALATE);
    }

    @Test
    @DisplayName("listOpen：id 键集翻页 + limit+1 探测，游标是本页最后一条的条目 id")
    void listOpenKeysetCursor() {
        db.enqueueRows(ROW, row(queued()));
        CursorPage<ModerationItem> single = repository.listOpen(1L, null, null, 1);

        assertThat(db.lastSql()).containsIgnoringCase("order by").containsIgnoringCase("limit ?");
        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`state` = ?");
        assertThat(single.items()).hasSize(1);
        assertThat(single.hasMore()).isFalse();
        assertThat(single.nextCursor()).isNull();

        // 两页：多排 1 行（limit+1 探测到 hasMore），游标取本页最后一行
        PublicId first = PublicId.random();
        PublicId second = PublicId.random();
        db.enqueueRows(ROW,
                row(ModerationItem.queued(first, 1L, "CONTENT", targetId, "spam.v1",
                        ModerationItem.Machine.REVIEW, T0)),
                row(ModerationItem.queued(second, 1L, "CONTENT", targetId, "spam.v1",
                        ModerationItem.Machine.REVIEW, T0)));
        CursorPage<ModerationItem> page = repository.listOpen(1L, null, null, 1);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.items()).extracting(ModerationItem::id).containsExactly(first);
        assertThat(page.nextCursor()).isEqualTo(first.value());

        db.enqueueRows(ROW);
        CursorPage<ModerationItem> next = repository.listOpen(1L, null, PublicId.parse(page.nextCursor()), 1);
        assertThat(next.hasMore()).isFalse();
        assertThat(db.wherePart()).contains("`id` > ?");
        assertThat(db.lastBindings()).contains(BYTES.apply(first));
    }

    @Test
    @DisplayName("listOpen 带机审过滤：REVIEW 过滤绑定进 WHERE（REVIEW 优先于 BLOCK 由调用方分页表达）")
    void listOpenMachineFilter() {
        db.enqueueRows(ROW);
        assertThat(repository.listOpen(1L, ModerationItem.Machine.REVIEW, null, 10).items()).isEmpty();
        assertThat(db.wherePart()).contains("`machine_decision` = ?");
        assertThat(db.lastBindings()).contains("REVIEW");
    }

    @Test
    @DisplayName("listOpenByTargetType：targetType 谓词必须进 SQL——内存过滤会让非目标类型挤占页大小并跳过目标行")
    void listOpenByTargetTypeFiltersInSql() {
        db.enqueueRows(ROW, row(ModerationItem.queued(itemId, 1L, "MEDIA", targetId, "media.image",
                ModerationItem.Machine.REVIEW, T0)));

        CursorPage<ModerationItem> page = repository.listOpenByTargetType(1L, "MEDIA", null, null, 10);

        assertThat(page.items()).hasSize(1);
        assertThat(db.wherePart())
                .as("媒体待审队列必须由 SQL 收敛 target_type，否则一页会被内容条目挤满")
                .contains("`target_type` = ?")
                .contains("`tenant_id` = ?")
                .contains("`state` = ?");
        assertThat(db.lastBindings()).contains("MEDIA", "OPEN");
    }

    @Test
    @DisplayName("listOpenByTargetType：机审过滤与键集游标与 listOpen 同形（共用同一段 shape）")
    void listOpenByTargetTypeKeepsMachineAndCursor() {
        PublicId cursorId = PublicId.random();
        db.enqueueRows(ROW);

        repository.listOpenByTargetType(1L, "MEDIA", ModerationItem.Machine.REVIEW, cursorId, 5);

        assertThat(db.wherePart()).contains("`machine_decision` = ?").contains("`id` > ?");
        assertThat(db.lastBindings()).contains("REVIEW", BYTES.apply(cursorId));

        assertThatThrownBy(() -> repository.listOpenByTargetType(1L, null, null, null, 5))
                .as("targetType 是这条查询的语义本身，缺失即调用方 bug")
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("findOpenByTarget：只找 OPEN 待办；countOpen 按租户数 OPEN")
    void findOpenByTargetOnlyOpen() {
        db.enqueueRows(ROW);
        assertThat(repository.findOpenByTarget("CONTENT", targetId)).isEmpty();
        assertThat(db.wherePart()).contains("`target_type` = ?").contains("`target_id` = ?")
                .contains("`state` = ?");
        assertThat(db.lastBindings()).contains("OPEN");

        db.enqueueRows(new Field<?>[] {field(name("count"), Long.class)}, new Object[] {2L});
        assertThat(repository.countOpen(1L)).isEqualTo(2L);
    }

    @Test
    @DisplayName("historyOf：同目标全部条目按时间倒序（状态迁移审计用）")
    void historyOfOrdersDesc() {
        db.enqueueRows(ROW);
        assertThat(repository.historyOf("CONTENT", targetId, 10)).isEmpty();
        assertThat(db.lastSql()).containsIgnoringCase("order by").containsIgnoringCase("desc");
    }
}
