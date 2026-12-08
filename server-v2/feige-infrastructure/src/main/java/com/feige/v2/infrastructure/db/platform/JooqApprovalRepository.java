package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.pageOf;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.ApprovalDecision;
import com.feige.v2.platform.operation.ApprovalRequest;
import com.feige.v2.platform.port.ApprovalRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code operation_approval} / {@code operation_approval_decision} 的 jOOQ 仓储（V129）。
 *
 * <p>复核与执行的 CAS 条件（{@code version}、{@code state}）都写在 SQL 的 WHERE 里；
 * 应用层读到的 {@code current.version()} 只用来拼期望值，绝不作为"我已经检查过了"的替代。
 * 表决插入撞唯一键返回 false 而不是抛错，让调用方在同一事务里回滚那一票。
 */
public final class JooqApprovalRepository implements ApprovalRepository {

    private static final Table<?> APPROVAL = table(name("operation_approval"));
    private static final Table<?> DECISION = table(name("operation_approval_decision"));

    private static final Field<byte[]> A_ID = field(name("id"), byte[].class);
    private static final Field<Long> A_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<String> A_ACTION = field(name("action"), String.class);
    private static final Field<String> A_TARGET_TYPE = field(name("target_type"), String.class);
    private static final Field<byte[]> A_TARGET_ID = field(name("target_id"), byte[].class);
    private static final Field<Long> A_AMOUNT = field(name("amount_minor"), Long.class);
    private static final Field<String> A_CURRENCY = field(name("currency"), String.class);
    private static final Field<String> A_REASON = field(name("reason"), String.class);
    private static final Field<Integer> A_REQUIRED = field(name("required_approvals"), Integer.class);
    private static final Field<Integer> A_COUNT = field(name("approved_count"), Integer.class);
    private static final Field<String> A_STATE = field(name("state"), String.class);
    private static final Field<byte[]> A_REQUESTED_BY = field(name("requested_by"), byte[].class);
    private static final Field<String> A_REQUESTED_ROLE = field(name("requested_role"), String.class);
    private static final Field<LocalDateTime> A_REQUESTED_AT = field(name("requested_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> A_EXPIRES_AT = field(name("expires_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> A_EXECUTED_AT = field(name("executed_at"), LocalDateTime.class);
    private static final Field<byte[]> A_EXECUTED_BY = field(name("executed_by"), byte[].class);
    private static final Field<Long> A_VERSION = field(name("version"), Long.class);
    private static final Field<LocalDateTime> A_UPDATED_AT = field(name("updated_at"), LocalDateTime.class);

    private static final Field<?>[] A_COLUMNS = {A_ID, A_TENANT, A_ACTION, A_TARGET_TYPE, A_TARGET_ID,
            A_AMOUNT, A_CURRENCY, A_REASON, A_REQUIRED, A_COUNT, A_STATE, A_REQUESTED_BY, A_REQUESTED_ROLE,
            A_REQUESTED_AT, A_EXPIRES_AT, A_EXECUTED_AT, A_EXECUTED_BY, A_VERSION, A_UPDATED_AT};

    private static final Field<byte[]> D_ID = field(name("id"), byte[].class);
    private static final Field<byte[]> D_APPROVAL = field(name("approval_id"), byte[].class);
    private static final Field<Long> D_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> D_ACTOR = field(name("actor_id"), byte[].class);
    private static final Field<String> D_ROLE = field(name("actor_role"), String.class);
    private static final Field<String> D_DECISION = field(name("decision"), String.class);
    private static final Field<String> D_COMMENT = field(name("comment"), String.class);
    private static final Field<LocalDateTime> D_DECIDED_AT = field(name("decided_at"), LocalDateTime.class);

    private static final Field<?>[] D_COLUMNS = {D_ID, D_APPROVAL, D_TENANT, D_ACTOR, D_ROLE, D_DECISION,
            D_COMMENT, D_DECIDED_AT};

    private final DSLContext dsl;

    public JooqApprovalRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<ApprovalRequest> find(long tenantId, PublicId approvalId) {
        if (approvalId == null) {
            return Optional.empty();
        }
        return dsl.select(A_COLUMNS)
                .from(APPROVAL)
                .where(A_ID.eq(bytes(approvalId)))
                .and(A_TENANT.eq(tenantId))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<ApprovalRequest> findForUpdate(long tenantId, PublicId approvalId) {
        return dsl.select(A_COLUMNS).from(APPROVAL).where(A_ID.eq(bytes(approvalId)))
                .and(A_TENANT.eq(tenantId)).forUpdate().fetchOptional(this::map);
    }

    @Override
    public Optional<ExecutionReceipt> executionReceipt(long tenantId, PublicId approvalId) {
        return dsl.fetchOptional("""
                select bin_to_uuid(execution_actor) actor,execution_key_hash,execution_digest,cast(execution_receipt as char) receipt
                from errand_approval_commitment where tenant_id=? and approval_id=uuid_to_bin(?)
                    and execution_receipt is not null
                """,tenantId,approvalId.value()).map(row -> new ExecutionReceipt(
                        PublicId.parse(row.get(0,String.class)),row.get(1,String.class),row.get(2,String.class),row.get(3,String.class)));
    }

    @Override
    public void saveExecutionReceipt(long tenantId, PublicId approvalId, ExecutionReceipt receipt) {
        final int updated;
        try {
            updated = dsl.execute("""
                    update errand_approval_commitment set execution_actor=uuid_to_bin(?),execution_key_hash=?,execution_digest=?,
                        execution_receipt=cast(? as json)
                    where tenant_id=? and approval_id=uuid_to_bin(?) and execution_receipt is null
                    """,receipt.actor().value(),receipt.keyHash(),receipt.fingerprint(),receipt.json(),tenantId,approvalId.value());
        } catch (RuntimeException rejected) {
            for(Throwable cause=rejected;cause!=null;cause=cause.getCause()) {
                if(cause instanceof java.sql.SQLException sql && sql.getErrorCode()==1062) {
                    throw com.feige.v2.kernel.error.ErrorCode.IDEMPOTENT_KEY_REUSED.of("本校操作者的跑腿资金请求 key 已用于另一张审批",rejected);
                }
            }
            throw rejected;
        }
        if (updated != 1) throw com.feige.v2.kernel.error.ErrorCode.CONFLICT.of("审批回执已被并发写入");
    }

    @Override
    public void insertErrandCommitment(ApprovalRequest request, ErrandCommitment commitment) {
        dsl.execute("""
                insert into errand_approval_commitment
                    (approval_id,tenant_id,order_id,schema_version,order_version,impact_revision,decision_json)
                values(uuid_to_bin(?),?,uuid_to_bin(?),1,?,?,cast(? as json))
                """, request.id().value(), request.tenantId(), request.targetId().value(),
                commitment.orderVersion(), commitment.impactRevision(), commitment.decisionJson());
    }

    @Override
    public Optional<ErrandCommitment> errandCommitment(long tenantId, PublicId approvalId) {
        return dsl.fetchOptional("""
                select order_version,impact_revision,cast(decision_json as char) decision_json
                from errand_approval_commitment where tenant_id=? and approval_id=uuid_to_bin(?)
                """, tenantId, approvalId.value()).map(row -> new ErrandCommitment(row.get(0,Long.class),
                        row.get(1,String.class),row.get(2,String.class)));
    }

    @Override
    public void insert(ApprovalRequest request) {
        Objects.requireNonNull(request, "request");
        dsl.insertInto(APPROVAL)
                .set(A_ID, bytes(request.id()))
                .set(A_TENANT, request.tenantId())
                .set(A_ACTION, request.action())
                .set(A_TARGET_TYPE, request.targetType())
                .set(A_TARGET_ID, bytes(request.targetId()))
                .set(A_AMOUNT, request.amountMinor())
                .set(A_CURRENCY, request.currency())
                .set(A_REASON, request.reason())
                .set(A_REQUIRED, request.requiredApprovals())
                .set(A_COUNT, request.approvedCount())
                .set(A_STATE, request.state().name())
                .set(A_REQUESTED_BY, bytes(request.requestedBy()))
                .set(A_REQUESTED_ROLE, request.requestedRole())
                .set(A_REQUESTED_AT, utc(request.requestedAt()))
                .set(A_EXPIRES_AT, utc(request.expiresAt()))
                .set(A_EXECUTED_AT, utc(request.executedAt()))
                .set(A_EXECUTED_BY, bytes(request.executedBy()))
                .set(A_VERSION, request.version())
                .set(A_UPDATED_AT, utc(request.requestedAt()))
                .execute();
    }

    @Override
    public boolean update(ApprovalRequest request, long expectedVersion, Instant now) {
        Objects.requireNonNull(request, "request");
        return dsl.update(APPROVAL)
                .set(A_COUNT, request.approvedCount())
                .set(A_STATE, request.state().name())
                .set(A_VERSION, request.version())
                .set(A_UPDATED_AT, utc(now))
                .where(A_ID.eq(bytes(request.id())))
                .and(A_TENANT.eq(request.tenantId()))
                .and(A_VERSION.eq(expectedVersion))
                .and(A_STATE.eq(ApprovalRequest.State.PENDING.name()))
                .execute() == 1;
    }

    @Override
    public boolean appendDecision(ApprovalDecision decision) {
        Objects.requireNonNull(decision, "decision");
        try {
            dsl.insertInto(DECISION)
                    .set(D_ID, bytes(decision.id()))
                    .set(D_APPROVAL, bytes(decision.approvalId()))
                    .set(D_TENANT, decision.tenantId())
                    .set(D_ACTOR, bytes(decision.actorId()))
                    .set(D_ROLE, decision.actorRole())
                    .set(D_DECISION, decision.decision().name())
                    .set(D_COMMENT, decision.comment())
                    .set(D_DECIDED_AT, utc(decision.decidedAt()))
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (!PlatformValues.isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
    }

    @Override
    public List<ApprovalDecision> decisions(long tenantId, PublicId approvalId) {
        return dsl.select(D_COLUMNS)
                .from(DECISION)
                .where(D_TENANT.eq(tenantId))
                .and(D_APPROVAL.eq(bytes(approvalId)))
                .orderBy(D_DECIDED_AT, D_ID)
                .fetch(this::mapDecision);
    }

    @Override
    public CursorPage<ApprovalRequest> page(long tenantId, ApprovalRequest.State state, String action,
                                            PublicId targetId, PublicId cursor, int limit) {
        Condition condition = A_TENANT.eq(tenantId);
        if (state != null) {
            condition = condition.and(A_STATE.eq(state.name()));
        }
        if (action != null && !action.isBlank()) {
            condition = condition.and(A_ACTION.eq(action));
        }
        if (targetId != null) {
            condition = condition.and(A_TARGET_ID.eq(bytes(targetId)));
        }
        if (cursor != null) {
            condition = condition.and(A_ID.lessThan(bytes(cursor)));
        }
        List<ApprovalRequest> fetched = dsl.select(A_COLUMNS)
                .from(APPROVAL)
                .where(condition)
                .orderBy(A_ID.desc())
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, request -> request.id().value());
    }

    @Override
    public int expireStale(long tenantId, Instant now) {
        return dsl.update(APPROVAL)
                .set(A_STATE, ApprovalRequest.State.EXPIRED.name())
                .set(A_VERSION, A_VERSION.plus(1))
                .set(A_UPDATED_AT, utc(now))
                .where(A_TENANT.eq(tenantId))
                .and(A_STATE.in(ApprovalRequest.State.PENDING.name(), ApprovalRequest.State.APPROVED.name()))
                .and(A_EXPIRES_AT.le(utc(now)))
                .execute();
    }

    @Override
    public boolean markExecuted(ApprovalRequest executed, long expectedVersion, Instant now) {
        Objects.requireNonNull(executed, "executed");
        return dsl.update(APPROVAL)
                .set(A_STATE, ApprovalRequest.State.EXECUTED.name())
                .set(A_EXECUTED_AT, utc(executed.executedAt()))
                .set(A_EXECUTED_BY, bytes(executed.executedBy()))
                .set(A_VERSION, executed.version())
                .set(A_UPDATED_AT, utc(now))
                .where(A_ID.eq(bytes(executed.id())))
                .and(A_TENANT.eq(executed.tenantId()))
                .and(A_VERSION.eq(expectedVersion))
                .and(A_STATE.eq(ApprovalRequest.State.APPROVED.name()))
                .execute() == 1;
    }

    @Override
    public long countPending(long tenantId, Instant now) {
        return dsl.fetchCount(APPROVAL, A_TENANT.eq(tenantId)
                .and(A_STATE.eq(ApprovalRequest.State.PENDING.name()))
                .and(A_EXPIRES_AT.gt(utc(now))));
    }

    private ApprovalRequest map(Record row) {
        PublicId approvalId = requireColumn(id(row.get(A_ID)), "id", "ApprovalRequest", null);
        return new ApprovalRequest(approvalId,
                requireColumn(row.get(A_TENANT), "tenant_id", "ApprovalRequest", approvalId),
                requireColumn(row.get(A_ACTION), "action", "ApprovalRequest", approvalId),
                requireColumn(row.get(A_TARGET_TYPE), "target_type", "ApprovalRequest", approvalId),
                requireColumn(id(row.get(A_TARGET_ID)), "target_id", "ApprovalRequest", approvalId),
                row.get(A_AMOUNT),
                row.get(A_CURRENCY),
                requireColumn(row.get(A_REASON), "reason", "ApprovalRequest", approvalId),
                requireColumn(row.get(A_REQUIRED), "required_approvals", "ApprovalRequest", approvalId),
                requireColumn(row.get(A_COUNT), "approved_count", "ApprovalRequest", approvalId),
                ApprovalRequest.State.valueOf(requireColumn(row.get(A_STATE), "state", "ApprovalRequest", approvalId)),
                requireColumn(id(row.get(A_REQUESTED_BY)), "requested_by", "ApprovalRequest", approvalId),
                requireColumn(row.get(A_REQUESTED_ROLE), "requested_role", "ApprovalRequest", approvalId),
                requireInstant(row.get(A_REQUESTED_AT), "requested_at", "ApprovalRequest", approvalId),
                requireInstant(row.get(A_EXPIRES_AT), "expires_at", "ApprovalRequest", approvalId),
                instant(row.get(A_EXECUTED_AT)),
                id(row.get(A_EXECUTED_BY)),
                requireColumn(row.get(A_VERSION), "version", "ApprovalRequest", approvalId));
    }

    private ApprovalDecision mapDecision(Record row) {
        PublicId decisionId = requireColumn(id(row.get(D_ID)), "id", "ApprovalDecision", null);
        return new ApprovalDecision(decisionId,
                requireColumn(id(row.get(D_APPROVAL)), "approval_id", "ApprovalDecision", decisionId),
                requireColumn(row.get(D_TENANT), "tenant_id", "ApprovalDecision", decisionId),
                requireColumn(id(row.get(D_ACTOR)), "actor_id", "ApprovalDecision", decisionId),
                requireColumn(row.get(D_ROLE), "actor_role", "ApprovalDecision", decisionId),
                ApprovalRequest.Decision.valueOf(requireColumn(row.get(D_DECISION), "decision",
                        "ApprovalDecision", decisionId)),
                row.get(D_COMMENT),
                requireInstant(row.get(D_DECIDED_AT), "decided_at", "ApprovalDecision", decisionId));
    }
}
