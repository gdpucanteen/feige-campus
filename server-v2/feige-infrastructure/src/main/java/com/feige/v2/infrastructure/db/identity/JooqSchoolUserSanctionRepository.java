package com.feige.v2.infrastructure.db.identity;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.identity.domain.SchoolUserSanction;
import com.feige.v2.identity.port.SchoolUserSanctionRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jooq.DSLContext;
import org.jooq.Record;
import tools.jackson.databind.json.JsonMapper;

/** 仅返回当前动作键，内部证据只在授权管理端读取时解密。 */
public final class JooqSchoolUserSanctionRepository implements SchoolUserSanctionRepository {

    private final DSLContext db;
    private final AesGcmCipher cipher;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public JooqSchoolUserSanctionRepository(DSLContext db, AesGcmCipher cipher) {
        this.db = db;
        this.cipher = cipher;
    }

    @Override
    public Set<BusinessAction> effectiveActions(long schoolId, PublicId subjectId, Instant now) {
        var rows = db.fetch("""
                SELECT DISTINCT action.action_key
                FROM school_user_sanction sanction
                JOIN school_user_sanction_action action
                  ON action.tenant_id=sanction.tenant_id AND action.sanction_id=sanction.id
                WHERE sanction.tenant_id=? AND sanction.subject_id=UUID_TO_BIN(?)
                  AND sanction.revoked_at IS NULL AND sanction.starts_at<=?
                  AND (sanction.ends_at IS NULL OR sanction.ends_at>?)
                """, schoolId, subjectId.value(), utc(now), utc(now));
        var result = EnumSet.noneOf(BusinessAction.class);
        for (var row : rows) {
            try {
                result.add(BusinessAction.fromKey(row.get("action_key", String.class)));
            } catch (IllegalArgumentException corruptAction) {
                throw ErrorCode.INTERNAL_ERROR.of("处分记录包含未知动作，已拒绝继续授权判断");
            }
        }
        return Set.copyOf(result);
    }

    @Override
    public void lockDirectorySubject(long schoolId, PublicId subjectId, String sourceType, String sourceId, String sourceRole) {
        if (!"ADMIN_USER_DIRECTORY".equals(sourceType) || !subjectId.value().equals(sourceId)
                || !"SUBJECT".equals(sourceRole)) {
            throw ErrorCode.ACCESS_DENIED.of("处分来源与目标账号不匹配");
        }
        var row = db.fetchOne("""
                SELECT membership.id FROM tenant_membership membership
                JOIN account ON account.id=membership.account_id
                WHERE membership.tenant_id=? AND membership.account_id=UUID_TO_BIN(?)
                  AND membership.revoked_at IS NULL AND membership.status='ACTIVE'
                  AND account.status='ACTIVE' AND account.deleted_at IS NULL
                ORDER BY membership.id LIMIT 1 FOR UPDATE
                """, schoolId, subjectId.value());
        if (row == null) throw ErrorCode.RESOURCE_NOT_FOUND.of("本校用户目录来源不存在");
    }

    @Override
    public Optional<CommandReceipt> command(long schoolId, PublicId actorId, String operation, String requestKey) {
        var row = db.fetchOne("""
                SELECT BIN_TO_UUID(sanction_id) AS sanction_id,resulting_version,request_digest
                FROM school_user_sanction_command
                WHERE tenant_id=? AND actor_id=UUID_TO_BIN(?) AND operation=? AND request_key=?
                """, schoolId, actorId.value(), operation, requestKey);
        if (row == null) return Optional.empty();
        return Optional.of(new CommandReceipt(PublicId.parse(row.get("sanction_id", String.class)),
                row.get("resulting_version", Long.class), row.get("request_digest", String.class)));
    }

    @Override
    public Optional<SchoolUserSanction> find(long schoolId, PublicId sanctionId) {
        return Optional.ofNullable(load(schoolId, sanctionId));
    }

    @Override
    public List<SchoolUserSanction> page(long schoolId, PublicId subjectId, PublicId cursor,
            int limit, Instant startedBy) {
        var cutoff = utc(startedBy);
        LocalDateTime cursorCreatedAt = null;
        if (cursor != null) {
            var anchor = db.fetchOne("""
                    SELECT created_at FROM school_user_sanction
                    WHERE tenant_id=? AND subject_id=UUID_TO_BIN(?) AND id=UUID_TO_BIN(?)
                      AND (? IS NULL OR starts_at<=?)
                    """, schoolId, subjectId.value(), cursor.value(), cutoff, cutoff);
            if (anchor == null) throw ErrorCode.VALIDATION_FAILED.of("cursor 不属于当前处分历史");
            cursorCreatedAt = anchor.get("created_at", LocalDateTime.class);
        }
        var rows = db.fetch("""
                SELECT BIN_TO_UUID(sanction.id) AS id,BIN_TO_UUID(sanction.subject_id) AS subject_id,
                       starts_at,ends_at,revoked_at,public_reason,internal_evidence_ciphertext,
                       case_reference,BIN_TO_UUID(operator_id) AS operator_id,version,created_at,action.action_key
                FROM (
                    SELECT * FROM school_user_sanction
                    WHERE tenant_id=? AND subject_id=UUID_TO_BIN(?)
                      AND (? IS NULL OR starts_at<=?)
                      AND (? IS NULL OR created_at<? OR (created_at=? AND id<UUID_TO_BIN(?)))
                    ORDER BY created_at DESC,id DESC
                    LIMIT ?
                ) sanction
                JOIN school_user_sanction_action action
                  ON action.tenant_id=sanction.tenant_id AND action.sanction_id=sanction.id
                ORDER BY sanction.created_at DESC,sanction.id DESC,action.action_key
                """, schoolId, subjectId.value(), cutoff, cutoff,
                cursorCreatedAt, cursorCreatedAt, cursorCreatedAt, cursor == null ? null : cursor.value(), limit);
        return mapSanctions(schoolId, rows);
    }

    @Override
    public Map<BusinessAction, Integer> countOverlaps(long schoolId, PublicId subjectId,
            Instant startsAt, Instant endsAt) {
        var rows = db.fetch("""
                SELECT action.action_key, COUNT(*) AS overlaps_count
                FROM school_user_sanction sanction
                JOIN school_user_sanction_action action
                  ON action.tenant_id=sanction.tenant_id AND action.sanction_id=sanction.id
                WHERE sanction.tenant_id=? AND sanction.subject_id=UUID_TO_BIN(?)
                  AND sanction.revoked_at IS NULL
                  AND (sanction.ends_at IS NULL OR sanction.ends_at>?)
                  AND (? IS NULL OR sanction.starts_at<?)
                GROUP BY action.action_key
                """, schoolId, subjectId.value(), utc(startsAt), utc(endsAt), utc(endsAt));
        var counts = new EnumMap<BusinessAction, Integer>(BusinessAction.class);
        for (var row : rows) {
            counts.put(BusinessAction.fromKey(row.get("action_key", String.class)), row.get("overlaps_count", Integer.class));
        }
        return counts;
    }

    @Override
    public void create(SchoolUserSanction sanction, String requestKey, String requestDigest,
            String sourceType, String sourceId, String sourceRole) {
        db.execute("""
                INSERT INTO school_user_sanction
                    (id,tenant_id,subject_id,starts_at,ends_at,revoked_at,revoked_by,version,
                     public_reason,internal_evidence_ciphertext,case_reference,operator_id,created_at)
                VALUES (UUID_TO_BIN(?),?,UUID_TO_BIN(?),?,?,NULL,NULL,?,?,?,?,UUID_TO_BIN(?),?)
                """, sanction.id().value(), sanction.schoolId(), sanction.subjectId().value(), utc(sanction.startsAt()),
                utc(sanction.endsAt()), sanction.version(), sanction.publicReason(),
                cipher.encrypt(sanction.internalEvidence(), evidenceAad(sanction.id())),
                sanction.caseReference(), sanction.operatorId().value(), utc(sanction.createdAt()));
        for (var action : sanction.actions()) {
            db.execute("INSERT INTO school_user_sanction_action (tenant_id,sanction_id,action_key) VALUES (?,UUID_TO_BIN(?),?)",
                    sanction.schoolId(), sanction.id().value(), action.key);
        }
        PublicId decisionId = PublicId.random();
        byte[] after = cipher.encrypt(diff(sanction, null), diffAad(decisionId, "after"));
        db.execute("""
                INSERT INTO school_user_sanction_decision
                    (id,tenant_id,sanction_id,actor_id,operation,source_type,source_id,source_role,version,
                     before_diff_ciphertext,after_diff_ciphertext,public_reason,occurred_at)
                VALUES (UUID_TO_BIN(?),?,UUID_TO_BIN(?),UUID_TO_BIN(?),'CREATE',?,?,?,1,NULL,?,?,?)
                """, decisionId.value(), sanction.schoolId(), sanction.id().value(), sanction.operatorId().value(),
                sourceType, sourceId, sourceRole, after, sanction.publicReason(), utc(sanction.createdAt()));
        recordCommand(sanction.schoolId(), sanction.operatorId(), "CREATE", requestKey, requestDigest,
                sanction.id(), sanction.version(), sanction.createdAt(), sourceType, sourceId, sourceRole);
        enqueueNotice(sanction, "CREATED", sanction.createdAt());
    }

    @Override
    public SchoolUserSanction revoke(long schoolId, PublicId sanctionId, PublicId actorId, long expectedVersion,
            Instant revokedAt, String publicReason, String internalEvidence, String caseReference,
            String requestKey, String requestDigest, String sourceType, String sourceId, String sourceRole) {
        var current = load(schoolId, sanctionId);
        if (current == null) throw ErrorCode.RESOURCE_NOT_FOUND.of("本校处分不存在");
        if (current.version() != expectedVersion) throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("处分版本已变化");
        PublicId decisionId = PublicId.random();
        int updated = db.execute("""
                UPDATE school_user_sanction SET revoked_at=?,revoked_by=UUID_TO_BIN(?),version=version+1
                WHERE tenant_id=? AND id=UUID_TO_BIN(?) AND version=? AND revoked_at IS NULL
                """, utc(revokedAt), actorId.value(), schoolId, sanctionId.value(), expectedVersion);
        if (updated != 1) throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("处分版本已变化");
        var afterRow = new SchoolUserSanction(current.id(), current.schoolId(), current.subjectId(), current.actions(),
                current.startsAt(), current.endsAt(), current.publicReason(), current.internalEvidence(),
                current.caseReference(), current.operatorId(), current.version() + 1, current.createdAt(), revokedAt);
        byte[] before = cipher.encrypt(diff(current, null), diffAad(decisionId, "before"));
        byte[] after = cipher.encrypt(diff(afterRow, internalEvidence), diffAad(decisionId, "after"));
        db.execute("""
                INSERT INTO school_user_sanction_decision
                    (id,tenant_id,sanction_id,actor_id,operation,source_type,source_id,source_role,version,
                     before_diff_ciphertext,after_diff_ciphertext,public_reason,occurred_at)
                VALUES (UUID_TO_BIN(?),?,UUID_TO_BIN(?),UUID_TO_BIN(?),'REVOKE',?,?,?,?,?,?,?,?)
                """, decisionId.value(), schoolId, sanctionId.value(), actorId.value(), sourceType, sourceId,
                sourceRole, expectedVersion + 1, before, after, publicReason, utc(revokedAt));
        recordCommand(schoolId, actorId, "REVOKE", requestKey, requestDigest, sanctionId,
                expectedVersion + 1, revokedAt, sourceType, sourceId, sourceRole);
        enqueueNotice(afterRow, "REVOKED", revokedAt);
        return afterRow;
    }

    @Override
    public void createAppeal(long schoolId, PublicId subjectId, PublicId sanctionId, String appeal,
            Instant submittedAt, String requestKey, String requestDigest) {
        PublicId appealId = PublicId.random();
        var sanction = load(schoolId, sanctionId);
        if (sanction == null || !sanction.subjectId().equals(subjectId)) throw ErrorCode.RESOURCE_NOT_FOUND.of("处分不存在");
        db.execute("""
                INSERT INTO school_user_sanction_appeal
                    (id,tenant_id,sanction_id,subject_id,appeal_ciphertext,status,submitted_at,version)
                VALUES (UUID_TO_BIN(?),?,UUID_TO_BIN(?),UUID_TO_BIN(?),?,'OPEN',?,1)
                """, appealId.value(), schoolId, sanctionId.value(), subjectId.value(),
                cipher.encrypt(appeal, "school-user-sanction-appeal:" + appealId.value() + ":body:v1"), utc(submittedAt));
        recordCommand(schoolId, subjectId, "APPEAL", requestKey, requestDigest,
                sanctionId, sanction.version(), submittedAt, "SELF", subjectId.value(), "OWNER");
    }

    @Override
    public List<SanctionAppeal> appeals(long schoolId, String status, PublicId cursor, int limit) {
        return appeals(schoolId, status, cursor, limit, java.util.Arrays.stream(BusinessAction.values())
                .filter(action -> action.wiring == BusinessAction.Wiring.CONFIGURABLE)
                .map(action -> action.key).collect(java.util.stream.Collectors.toUnmodifiableSet()));
    }

    @Override
    public List<SanctionAppeal> appeals(long schoolId, String status, PublicId cursor, int limit,
            Set<String> permittedActionKeys) {
        if (!Set.of("OPEN", "UPHELD", "REJECTED", "ALL").contains(status)) {
            throw ErrorCode.VALIDATION_FAILED.of("申诉状态无效");
        }
        if (permittedActionKeys.isEmpty()) return List.of();
        LocalDateTime before = null;
        if (cursor != null) {
            var anchor = db.fetchOne("SELECT submitted_at FROM school_user_sanction_appeal "
                    + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", schoolId, cursor.value());
            if (anchor == null) throw ErrorCode.VALIDATION_FAILED.of("cursor 不属于本校申诉队列");
            before = anchor.get("submitted_at", LocalDateTime.class);
        }
        var eligibleActions = permittedActionKeys.stream().sorted().toList();
        String eligiblePlaceholders = String.join(",", java.util.Collections.nCopies(eligibleActions.size(), "?"));
        var pageBindings = new ArrayList<Object>();
        pageBindings.add(schoolId);
        pageBindings.add(status);
        pageBindings.add(status);
        pageBindings.add(before);
        pageBindings.add(before);
        pageBindings.add(before);
        pageBindings.add(cursor == null ? null : cursor.value());
        pageBindings.addAll(eligibleActions);
        pageBindings.add(Math.max(1, Math.min(limit, 101)));
        var rows = db.fetch("""
                SELECT BIN_TO_UUID(appeal.id) AS appeal_id,BIN_TO_UUID(appeal.sanction_id) AS sanction_id,
                       BIN_TO_UUID(appeal.subject_id) AS subject_id,appeal.appeal_ciphertext,appeal.status,
                       appeal.submitted_at,BIN_TO_UUID(appeal.reviewed_by) AS reviewer_id,appeal.reviewed_at,
                       appeal.review_ciphertext,appeal.version AS appeal_version,sanction.version AS sanction_version,
                       sanction.starts_at,sanction.ends_at,sanction.revoked_at,sanction.public_reason
                FROM school_user_sanction_appeal appeal
                JOIN school_user_sanction sanction
                  ON sanction.tenant_id=appeal.tenant_id AND sanction.id=appeal.sanction_id
                WHERE appeal.tenant_id=? AND (?='ALL' OR appeal.status=?)
                  AND (? IS NULL OR appeal.submitted_at<? OR (appeal.submitted_at=? AND appeal.id<UUID_TO_BIN(?)))
                  AND NOT EXISTS (
                    SELECT 1 FROM school_user_sanction_action restricted_action
                    WHERE restricted_action.tenant_id=appeal.tenant_id
                      AND restricted_action.sanction_id=appeal.sanction_id
                      AND restricted_action.action_key NOT IN (%s)
                  )
                ORDER BY appeal.submitted_at DESC,appeal.id DESC LIMIT ?
                """.replace("%s", eligiblePlaceholders), pageBindings.toArray());
        if (rows.isEmpty()) return List.of();
        var sanctionIds = rows.stream().map(row -> PublicId.parse(row.get("sanction_id", String.class))).distinct().toList();
        String placeholders = String.join(",", java.util.Collections.nCopies(sanctionIds.size(), "UUID_TO_BIN(?)"));
        var bindings = new ArrayList<Object>();
        bindings.add(schoolId);
        sanctionIds.forEach(id -> bindings.add(id.value()));
        var sanctionRows = db.fetch("""
                SELECT BIN_TO_UUID(sanction.id) AS id,BIN_TO_UUID(sanction.subject_id) AS subject_id,
                       starts_at,ends_at,revoked_at,public_reason,internal_evidence_ciphertext,
                       case_reference,BIN_TO_UUID(operator_id) AS operator_id,version,created_at,action.action_key
                FROM school_user_sanction sanction
                JOIN school_user_sanction_action action
                  ON action.tenant_id=sanction.tenant_id AND action.sanction_id=sanction.id
                WHERE sanction.tenant_id=? AND sanction.id IN (%s)
                ORDER BY sanction.id,action.action_key
                """.replace("%s", placeholders), bindings.toArray());
        var sanctions = mapSanctions(schoolId, sanctionRows).stream()
                .collect(java.util.stream.Collectors.toMap(SchoolUserSanction::id, sanction -> sanction));
        return rows.stream().map(row -> {
            PublicId sanctionId = PublicId.parse(row.get("sanction_id", String.class));
            var sanction = sanctions.get(sanctionId);
            if (sanction == null) throw ErrorCode.INTERNAL_ERROR.of("申诉引用的处分不存在");
            return mapAppeal(row, sanction);
        }).toList();
    }

    @Override
    public Optional<SanctionAppeal> findAppeal(long schoolId, PublicId appealId) {
        var row = db.fetchOne("""
                SELECT BIN_TO_UUID(appeal.id) AS appeal_id,BIN_TO_UUID(appeal.sanction_id) AS sanction_id,
                       BIN_TO_UUID(appeal.subject_id) AS subject_id,appeal.appeal_ciphertext,appeal.status,
                       appeal.submitted_at,BIN_TO_UUID(appeal.reviewed_by) AS reviewer_id,appeal.reviewed_at,
                       appeal.review_ciphertext,appeal.version AS appeal_version,sanction.version AS sanction_version,
                       sanction.starts_at,sanction.ends_at,sanction.revoked_at,sanction.public_reason
                FROM school_user_sanction_appeal appeal
                JOIN school_user_sanction sanction
                  ON sanction.tenant_id=appeal.tenant_id AND sanction.id=appeal.sanction_id
                WHERE appeal.tenant_id=? AND appeal.id=UUID_TO_BIN(?)
                """, schoolId, appealId.value());
        return Optional.ofNullable(row == null ? null : mapAppeal(schoolId, row));
    }

    @Override
    public Optional<AppealSummary> latestAppeal(long schoolId, PublicId subjectId, PublicId sanctionId) {
        var row = db.fetchOne("""
                SELECT BIN_TO_UUID(id) AS appeal_id,status,submitted_at,reviewed_at,review_ciphertext,version
                FROM school_user_sanction_appeal
                WHERE tenant_id=? AND subject_id=UUID_TO_BIN(?) AND sanction_id=UUID_TO_BIN(?)
                ORDER BY submitted_at DESC,id DESC LIMIT 1
                """, schoolId, subjectId.value(), sanctionId.value());
        if (row == null) return Optional.empty();
        PublicId appealId = PublicId.parse(row.get("appeal_id", String.class));
        return Optional.of(new AppealSummary(row.get("status", String.class),
                instant(row.get("submitted_at", LocalDateTime.class)),
                instant(row.get("reviewed_at", LocalDateTime.class)), decryptReview(appealId,
                        row.get("review_ciphertext", byte[].class)), row.get("version", Long.class)));
    }

    @Override
    public Map<PublicId, AppealSummary> latestAppeals(long schoolId, PublicId subjectId,
            java.util.Collection<PublicId> sanctionIds) {
        if (sanctionIds.isEmpty()) return Map.of();
        String placeholders = String.join(",", java.util.Collections.nCopies(sanctionIds.size(), "UUID_TO_BIN(?)"));
        var bindings = new ArrayList<Object>();
        bindings.add(schoolId);
        bindings.add(subjectId.value());
        sanctionIds.forEach(id -> bindings.add(id.value()));
        var rows = db.fetch("""
                SELECT BIN_TO_UUID(appeal_id) AS appeal_id,BIN_TO_UUID(sanction_id) AS sanction_id,
                       status,submitted_at,reviewed_at,review_ciphertext,version
                FROM (
                    SELECT id AS appeal_id,sanction_id,status,submitted_at,reviewed_at,review_ciphertext,version,
                           ROW_NUMBER() OVER (PARTITION BY sanction_id ORDER BY submitted_at DESC,id DESC) AS position
                    FROM school_user_sanction_appeal
                    WHERE tenant_id=? AND subject_id=UUID_TO_BIN(?) AND sanction_id IN (%s)
                ) ranked WHERE position=1
                """.replace("%s", placeholders), bindings.toArray());
        var result = new LinkedHashMap<PublicId, AppealSummary>();
        for (var row : rows) {
            PublicId appealId = PublicId.parse(row.get("appeal_id", String.class));
            result.put(PublicId.parse(row.get("sanction_id", String.class)), new AppealSummary(
                    row.get("status", String.class), instant(row.get("submitted_at", LocalDateTime.class)),
                    instant(row.get("reviewed_at", LocalDateTime.class)),
                    decryptReview(appealId, row.get("review_ciphertext", byte[].class)),
                    row.get("version", Long.class)));
        }
        return Map.copyOf(result);
    }

    @Override
    public SanctionAppeal decideAppeal(long schoolId, PublicId appealId, PublicId actorId,
            long expectedAppealVersion, long expectedSanctionVersion, boolean uphold, String reviewReason,
            Instant reviewedAt, String requestKey, String requestDigest) {
        var current = findAppeal(schoolId, appealId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("本校申诉不存在"));
        if (!"OPEN".equals(current.status()) || current.appealVersion() != expectedAppealVersion
                || current.sanctionVersion() != expectedSanctionVersion) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("申诉或处分版本已变化");
        }
        var sanction = load(schoolId, current.sanctionId());
        if (sanction == null) throw ErrorCode.RESOURCE_NOT_FOUND.of("处分不存在");
        if (uphold) {
            if (sanction.revokedAt() != null) throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("处分已解除，不能再次通过申诉解除");
            int sanctionUpdated = db.execute("""
                    UPDATE school_user_sanction SET revoked_at=?,revoked_by=UUID_TO_BIN(?),version=version+1
                    WHERE tenant_id=? AND id=UUID_TO_BIN(?) AND version=? AND revoked_at IS NULL
                    """, utc(reviewedAt), actorId.value(), schoolId, sanction.id().value(), expectedSanctionVersion);
            if (sanctionUpdated != 1) throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("处分版本已变化");
        }
        String status = uphold ? "UPHELD" : "REJECTED";
        byte[] reviewCipher = cipher.encrypt(reviewReason,
                "school-user-sanction-appeal:" + appealId.value() + ":review:v1");
        int appealUpdated = db.execute("""
                UPDATE school_user_sanction_appeal
                SET status=?,reviewed_by=UUID_TO_BIN(?),reviewed_at=?,review_ciphertext=?,version=version+1
                WHERE tenant_id=? AND id=UUID_TO_BIN(?) AND status='OPEN' AND version=?
                """, status, actorId.value(), utc(reviewedAt), reviewCipher, schoolId, appealId.value(),
                expectedAppealVersion);
        if (appealUpdated != 1) throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("申诉版本已变化");

        PublicId decisionId = PublicId.random();
        String operation = uphold ? "APPEAL_UPHELD" : "APPEAL_REJECTED";
        var afterSanction = new SchoolUserSanction(sanction.id(), sanction.schoolId(), sanction.subjectId(),
                sanction.actions(), sanction.startsAt(), sanction.endsAt(), sanction.publicReason(),
                sanction.internalEvidence(), sanction.caseReference(), sanction.operatorId(),
                sanction.version() + (uphold ? 1 : 0), sanction.createdAt(), uphold ? reviewedAt : null);
        byte[] before = cipher.encrypt(diff(sanction, null), diffAad(decisionId, "before"));
        byte[] after = cipher.encrypt(diff(afterSanction, reviewReason), diffAad(decisionId, "after"));
        db.execute("""
                INSERT INTO school_user_sanction_decision
                    (id,tenant_id,sanction_id,actor_id,operation,source_type,source_id,source_role,version,
                     before_diff_ciphertext,after_diff_ciphertext,public_reason,occurred_at)
                VALUES (UUID_TO_BIN(?),?,UUID_TO_BIN(?),UUID_TO_BIN(?),?,?,?,?,?,?,?,?,?)
                """, decisionId.value(), schoolId, sanction.id().value(), actorId.value(), operation,
                "SCHOOL_USER_SANCTION_APPEAL", appealId.value(), "APPEAL",
                expectedSanctionVersion + (uphold ? 1 : 0), before, after,
                reviewReason, utc(reviewedAt));
        recordCommand(schoolId, actorId, "APPEAL_DECISION", requestKey, requestDigest,
                sanction.id(), expectedAppealVersion + 1, reviewedAt,
                "SCHOOL_USER_SANCTION_APPEAL", appealId.value(), "APPEAL");
        enqueueAppealNotice(schoolId, current, status, reviewReason, reviewedAt);
        return findAppeal(schoolId, appealId).orElseThrow();
    }

    private SanctionAppeal mapAppeal(long schoolId, Record row) {
        PublicId sanctionId = PublicId.parse(row.get("sanction_id", String.class));
        var sanction = load(schoolId, sanctionId);
        if (sanction == null) throw ErrorCode.INTERNAL_ERROR.of("申诉引用的处分不存在");
        return mapAppeal(row, sanction);
    }

    private SanctionAppeal mapAppeal(Record row, SchoolUserSanction sanction) {
        PublicId appealId = PublicId.parse(row.get("appeal_id", String.class));
        PublicId sanctionId = PublicId.parse(row.get("sanction_id", String.class));
        return new SanctionAppeal(appealId, sanctionId, PublicId.parse(row.get("subject_id", String.class)),
                cipher.decryptToText(row.get("appeal_ciphertext", byte[].class),
                        "school-user-sanction-appeal:" + appealId.value() + ":body:v1"),
                row.get("status", String.class), instant(row.get("submitted_at", LocalDateTime.class)),
                row.get("reviewer_id", String.class) == null ? null : PublicId.parse(row.get("reviewer_id", String.class)),
                instant(row.get("reviewed_at", LocalDateTime.class)),
                decryptReview(appealId, row.get("review_ciphertext", byte[].class)),
                row.get("appeal_version", Long.class), row.get("sanction_version", Long.class), sanction.actions(),
                sanction.actions().stream().sorted(java.util.Comparator.comparing(action -> action.key))
                        .map(action -> new SchoolUserSanctionRepository.ActionLabel(action.key, action.label)).toList(),
                sanction.startsAt(), sanction.endsAt(), sanction.revokedAt(), sanction.publicReason());
    }

    private String decryptReview(PublicId appealId, byte[] ciphertext) {
        if (ciphertext == null) return null;
        if (appealId == null) throw ErrorCode.INTERNAL_ERROR.of("申诉裁决密文缺少绑定标识");
        return cipher.decryptToText(ciphertext, "school-user-sanction-appeal:" + appealId.value() + ":review:v1");
    }

    private void enqueueAppealNotice(long schoolId, SanctionAppeal appeal, String status, String reviewReason, Instant at) {
        PublicId noticeId = PublicId.random();
        var payload = new LinkedHashMap<String, Object>();
        payload.put("publicReason", appeal.publicReason());
        payload.put("actionKeys", appeal.actions().stream().map(action -> action.key).sorted().toList());
        payload.put("startsAt", appeal.startsAt().toString());
        payload.put("endsAt", appeal.endsAt() == null ? null : appeal.endsAt().toString());
        payload.put("appealStatus", status);
        payload.put("reviewReason", reviewReason);
        byte[] ciphertext = cipher.encrypt(JSON.writeValueAsBytes(payload), "school-user-sanction-notice:" + noticeId.value() + ":payload:v1");
        db.execute("""
                INSERT INTO school_user_sanction_notice_outbox
                    (id,tenant_id,recipient_id,sanction_id,operation,payload_ciphertext,attempts,created_at)
                VALUES (UUID_TO_BIN(?),?,UUID_TO_BIN(?),UUID_TO_BIN(?),?,?,0,?)
                """, noticeId.value(), schoolId,
                appeal.subjectId().value(), appeal.sanctionId().value(), "APPEAL_" + status,
                ciphertext, utc(at));
    }

    private SchoolUserSanction load(long schoolId, PublicId sanctionId) {
        var rows = db.fetch("""
                SELECT BIN_TO_UUID(sanction.id) AS id,BIN_TO_UUID(sanction.subject_id) AS subject_id,
                       starts_at,ends_at,revoked_at,public_reason,internal_evidence_ciphertext,
                       case_reference,BIN_TO_UUID(operator_id) AS operator_id,version,created_at,action.action_key
                FROM school_user_sanction sanction
                JOIN school_user_sanction_action action
                  ON action.tenant_id=sanction.tenant_id AND action.sanction_id=sanction.id
                WHERE sanction.tenant_id=? AND sanction.id=UUID_TO_BIN(?)
                ORDER BY action.action_key
                """, schoolId, sanctionId.value());
        return mapSanctions(schoolId, rows).stream().findFirst().orElse(null);
    }

    private List<SchoolUserSanction> mapSanctions(long schoolId, List<Record> rows) {
        Map<PublicId, List<Record>> grouped = new LinkedHashMap<>();
        for (var row : rows) grouped.computeIfAbsent(PublicId.parse(row.get("id", String.class)), ignored -> new ArrayList<>()).add(row);
        var result = new ArrayList<SchoolUserSanction>(grouped.size());
        for (var entry : grouped.entrySet()) {
            Record row = entry.getValue().getFirst();
            var actions = EnumSet.noneOf(BusinessAction.class);
            for (var actionRow : entry.getValue()) {
                actions.add(BusinessAction.fromKey(actionRow.get("action_key", String.class)));
            }
            PublicId id = entry.getKey();
            result.add(new SchoolUserSanction(id, schoolId, PublicId.parse(row.get("subject_id", String.class)), actions,
                    instant(row.get("starts_at", LocalDateTime.class)), instant(row.get("ends_at", LocalDateTime.class)),
                    row.get("public_reason", String.class), cipher.decryptToText(row.get("internal_evidence_ciphertext", byte[].class), evidenceAad(id)),
                    row.get("case_reference", String.class), PublicId.parse(row.get("operator_id", String.class)),
                    row.get("version", Long.class), instant(row.get("created_at", LocalDateTime.class)),
                    instant(row.get("revoked_at", LocalDateTime.class))));
        }
        return List.copyOf(result);
    }

    private void recordCommand(long schoolId, PublicId actorId, String operation, String key, String digest,
            PublicId sanctionId, long version, Instant at, String sourceType, String sourceId, String sourceRole) {
        db.execute("""
                INSERT INTO school_user_sanction_command
                    (tenant_id,actor_id,operation,source_type,source_id,source_role,request_key,request_digest,
                     sanction_id,resulting_version,created_at)
                VALUES (?,UUID_TO_BIN(?),?,?,?,?,?,?,UUID_TO_BIN(?),?,?)
                """, schoolId, actorId.value(), operation, sourceType, sourceId, sourceRole,
                key, digest, sanctionId.value(), version, utc(at));
    }

    private void enqueueNotice(SchoolUserSanction sanction, String operation, Instant at) {
        PublicId noticeId = PublicId.random();
        var payload = new LinkedHashMap<String, Object>();
        payload.put("publicReason", sanction.publicReason());
        payload.put("actionKeys", sanction.actions().stream().map(action -> action.key).sorted().toList());
        payload.put("startsAt", sanction.startsAt().toString());
        payload.put("endsAt", sanction.endsAt() == null ? null : sanction.endsAt().toString());
        payload.put("appealPath", "/api/v2/me/sanctions/" + sanction.id() + "/appeals");
        byte[] ciphertext = cipher.encrypt(JSON.writeValueAsBytes(payload), "school-user-sanction-notice:" + noticeId.value() + ":payload:v1");
        db.execute("""
                INSERT INTO school_user_sanction_notice_outbox
                    (id,tenant_id,recipient_id,sanction_id,operation,payload_ciphertext,attempts,created_at)
                VALUES (UUID_TO_BIN(?),?,UUID_TO_BIN(?),UUID_TO_BIN(?),?,?,0,?)
                """, noticeId.value(), sanction.schoolId(), sanction.subjectId().value(), sanction.id().value(),
                operation, ciphertext, utc(at));
    }

    private static String evidenceAad(PublicId id) { return "school-user-sanction:" + id.value() + ":evidence:v1"; }
    private static String appealAad(PublicId id) { return "school-user-sanction-appeal:" + id.value() + ":body:v1"; }
    private static String diffAad(PublicId id, String side) { return "school-user-sanction-decision:" + id.value() + ":" + side + ":v1"; }
    private static byte[] diff(SchoolUserSanction row, String extraEvidence) {
        String summary = row.id().value() + "|" + row.subjectId().value() + "|" + row.actions().stream()
                .map(action -> action.key).sorted().toList() + "|" + row.startsAt() + "|" + row.endsAt()
                + "|" + row.revokedAt() + "|" + row.version() + "|" + (extraEvidence == null ? "" : extraEvidence);
        return summary.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    private static LocalDateTime utc(Instant at) {
        return at == null ? null : LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime at) {
        return at == null ? null : at.toInstant(ZoneOffset.UTC);
    }

}
