package com.feige.v2.infrastructure.db.identity;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.identity.port.SchoolPolicyWorkflowRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Record;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

public final class JooqSchoolPolicyWorkflowRepository implements SchoolPolicyWorkflowRepository {
    private final DSLContext db;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<Map<String, Columns>> COLUMNS = new TypeReference<>() {};
    private static final String REVISION = """
            SELECT policy_version, mode, intake_enabled, CAST(action_matrix AS CHAR) AS matrix_json,
                   source, BIN_TO_UUID(actor_id) AS actor, reason, created_at
            FROM school_policy_revision WHERE tenant_id = ?
            """;

    public JooqSchoolPolicyWorkflowRepository(DSLContext db) { this.db = db; }

    public long lock(long school) {
        var row = db.fetchOne("SELECT policy_version FROM school_access_policy WHERE school_id=? FOR UPDATE", school);
        if (row == null) throw ErrorCode.RESOURCE_NOT_FOUND.of("学校策略不存在");
        return row.get(0, Long.class);
    }
    public Revision revision(long school, long version) {
        var row = db.fetchOne(REVISION + " AND policy_version=?", school, version);
        if (row == null) throw ErrorCode.RESOURCE_NOT_FOUND.of("找不到该校策略版本");
        return revision(row);
    }
    public List<Revision> history(long school, Long before) {
        return db.fetch(REVISION + " AND (? IS NULL OR policy_version < ?) ORDER BY policy_version DESC LIMIT 101",school,before,before).map(this::revision);
    }
    private Revision revision(Record row) {
        var proposal = new Proposal(SchoolAccessPolicyMode.valueOf(row.get("mode", String.class)),
                row.get("intake_enabled", Boolean.class), JSON.readValue(row.get("matrix_json", String.class), COLUMNS));
        return new Revision(row.get("policy_version", Long.class), proposal, row.get("source", String.class),
                row.get("actor", String.class), row.get("reason", String.class), instant(row,"created_at"));
    }
    public Draft draft(long school) {
        var row = db.fetchOne("""
                SELECT draft_version, base_version, CAST(proposal AS CHAR) AS body, status, scheduled_at, attempts, failure_code, retry_at,
                       BIN_TO_UUID(actor_id) AS actor, reason FROM school_policy_draft WHERE tenant_id=?
                """, school);
        if (row == null) return null;
        return new Draft(row.get(0, Long.class), row.get(1, Long.class), JSON.readValue(row.get("body", String.class), Proposal.class),
                row.get("status", String.class), instant(row,"scheduled_at"), row.get("actor", String.class), row.get("reason", String.class),
                row.get("attempts",Integer.class),row.get("failure_code",String.class),instant(row,"retry_at"));
    }
    private static Instant instant(Record row, String field) {
        var dt = row.get(field, LocalDateTime.class);
        return dt == null ? null : dt.toInstant(ZoneOffset.UTC);
    }
    private static LocalDateTime utc(Instant at) { return at == null ? null : LocalDateTime.ofInstant(at, ZoneOffset.UTC); }

    public void saveDraft(long school, Draft draft) {
        db.execute("""
                INSERT INTO school_policy_draft (tenant_id,draft_version,base_version,proposal,status,scheduled_at,actor_id,reason,attempts,failure_code,retry_at)
                VALUES (?,?,?,?,?,?,UUID_TO_BIN(?),?,?,?,?) AS incoming ON DUPLICATE KEY UPDATE
                draft_version=incoming.draft_version,base_version=incoming.base_version,proposal=incoming.proposal,
                status=incoming.status,scheduled_at=incoming.scheduled_at,actor_id=incoming.actor_id,reason=incoming.reason,
                attempts=incoming.attempts,failure_code=incoming.failure_code,retry_at=incoming.retry_at
                """,school,draft.version(),draft.baseVersion(),JSON.writeValueAsString(draft.proposal()),draft.status(),
                utc(draft.scheduledAt()),draft.actor(),draft.reason(),draft.attempts(),draft.failureCode(),utc(draft.retryAt()));
    }
    public List<OperationEntry> operations(long school, Long before) {
        return db.fetch("""
                SELECT operation,BIN_TO_UUID(actor_id) AS actor,reason,policy_version,draft_version,created_at,scheduled_at,rollback_version
                FROM school_policy_command WHERE tenant_id=? AND (? IS NULL OR draft_version < ?) ORDER BY draft_version DESC LIMIT 101
                """,school,before,before).map(row -> new OperationEntry(row.get("operation",String.class),row.get("actor",String.class),
                row.get("reason",String.class),row.get("policy_version",Long.class),row.get("draft_version",Long.class),
                instant(row,"created_at"),instant(row,"scheduled_at"),row.get("rollback_version",Long.class)));
    }
    public Logged logged(long school, PublicId actor, Operation operation, String key) {
        var row = db.fetchOne("""
                SELECT request_digest, policy_version, draft_version FROM school_policy_command
                WHERE tenant_id=? AND actor_id=UUID_TO_BIN(?) AND operation=? AND request_key=?
                """,school, actor.value(), operation.name(), key);
        return row == null ? null : new Logged(row.get(0,String.class), new Receipt(row.get(1,Long.class),row.get(2,Long.class)));
    }
    public void log(long school, PublicId actor, String key, String digest, Operation operation, String reason,
                    Instant at, Instant scheduledAt, Long rollbackVersion, Receipt receipt) {
        db.execute("""
                INSERT INTO school_policy_command
                (tenant_id,actor_id,request_key,request_digest,operation,reason,created_at,policy_version,draft_version,scheduled_at,rollback_version)
                VALUES (?,UUID_TO_BIN(?),?,?,?,?,?,?,?,?,?)
                """, school,actor.value(),key,digest,operation.name(),reason,utc(at),receipt.policyVersion(),receipt.draftVersion(),utc(scheduledAt),rollbackVersion);
    }
    public void publish(long school, long expectedVersion, Proposal proposal, PublicId actor, String reason, Instant at) {
        int count = db.execute("""
                UPDATE school_access_policy SET policy_version=policy_version+1, mode=?, student_verification_enabled=?,
                action_matrix=?, updated_by=UUID_TO_BIN(?), change_reason=?,updated_at=? WHERE school_id=? AND policy_version=?
                """,proposal.mode().name(),proposal.studentVerificationEnabled(),JSON.writeValueAsString(proposal.actions()),
                actor.value(),reason,utc(at),school,expectedVersion);
        if (count != 1) throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("学校策略版本已变更");
        archive(db,school,"PUBLISHED");
    }
    static void archive(DSLContext db, long school, String source) {
        int inserted = db.execute("""
                INSERT INTO school_policy_revision
                    (tenant_id,policy_version,mode,intake_enabled,action_matrix,source,actor_id,reason,created_at)
                SELECT school_id,policy_version,mode,student_verification_enabled,COALESCE(action_matrix,JSON_OBJECT()),
                       ?,updated_by,change_reason,updated_at FROM school_access_policy WHERE school_id=?
                """,source,school);
        if (inserted != 1) throw ErrorCode.CONFLICT.of("学校策略缺失");
    }
    public List<Appointment> due(Instant now,long afterSchool) {
        return db.fetch("""
                SELECT tenant_id,draft_version FROM school_policy_draft
                WHERE status='SCHEDULED' AND scheduled_at<=? AND (retry_at IS NULL OR retry_at<=?) AND tenant_id>?
                ORDER BY tenant_id LIMIT 100
                """,utc(now),utc(now),afterSchool).map(row -> new Appointment(row.get(0,Long.class),row.get(1,Long.class)));
    }
}
