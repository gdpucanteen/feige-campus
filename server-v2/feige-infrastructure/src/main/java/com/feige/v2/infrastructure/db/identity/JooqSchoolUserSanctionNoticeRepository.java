package com.feige.v2.infrastructure.db.identity;

import com.feige.v2.identity.port.SchoolUserSanctionNoticeRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Durable notification outbox adapter. */
public final class JooqSchoolUserSanctionNoticeRepository implements SchoolUserSanctionNoticeRepository {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<Map<String, Object>> PAYLOAD = new TypeReference<>() {};
    private final DSLContext db;
    private final AesGcmCipher cipher;

    public JooqSchoolUserSanctionNoticeRepository(DSLContext db, AesGcmCipher cipher) {
        this.db = db;
        this.cipher = cipher;
    }

    @Override
    public int materializeExpired(Instant at, int limit) {
        LocalDateTime cutoff = utc(at);
        return db.transactionResult(configuration -> {
            DSLContext tx = org.jooq.impl.DSL.using(configuration);
            var expired = tx.fetch("""
                    SELECT BIN_TO_UUID(id) AS id,tenant_id,BIN_TO_UUID(subject_id) AS subject_id,
                           starts_at,ends_at,public_reason
                    FROM school_user_sanction
                    WHERE revoked_at IS NULL AND ends_at IS NOT NULL AND ends_at<=?
                      AND expiry_notice_at IS NULL
                    ORDER BY ends_at,id LIMIT ? FOR UPDATE SKIP LOCKED
                    """, cutoff, Math.max(1, Math.min(limit, 100)));
            for (var row : expired) {
                PublicId sanctionId = PublicId.parse(row.get("id", String.class));
                var actions = tx.fetch("""
                        SELECT action_key FROM school_user_sanction_action
                        WHERE tenant_id=? AND sanction_id=UUID_TO_BIN(?) ORDER BY action_key
                        """, row.get("tenant_id", Long.class), sanctionId.value())
                        .getValues("action_key", String.class);
                PublicId noticeId = PublicId.random();
                var payload = new java.util.LinkedHashMap<String, Object>();
                payload.put("publicReason", row.get("public_reason", String.class));
                payload.put("actionKeys", actions);
                payload.put("startsAt", row.get("starts_at", LocalDateTime.class).toInstant(ZoneOffset.UTC).toString());
                payload.put("endsAt", row.get("ends_at", LocalDateTime.class).toInstant(ZoneOffset.UTC).toString());
                byte[] ciphertext = cipher.encrypt(JSON.writeValueAsBytes(payload),
                        "school-user-sanction-notice:" + noticeId.value() + ":payload:v1");
                int claimed = tx.execute("""
                        UPDATE school_user_sanction SET expiry_notice_at=?
                        WHERE id=UUID_TO_BIN(?) AND expiry_notice_at IS NULL
                        """, cutoff, sanctionId.value());
                if (claimed != 1) continue;
                tx.execute("""
                        INSERT INTO school_user_sanction_notice_outbox
                            (id,tenant_id,recipient_id,sanction_id,operation,payload_ciphertext,attempts,created_at)
                        VALUES (UUID_TO_BIN(?),?,UUID_TO_BIN(?),UUID_TO_BIN(?),'EXPIRED',?,0,?)
                        """, noticeId.value(), row.get("tenant_id", Long.class),
                        row.get("subject_id", String.class), sanctionId.value(), ciphertext, cutoff);
            }
            return expired.size();
        });
    }

    @Override
    public List<Notice> pending(int limit) {
        return db.fetch("""
                SELECT BIN_TO_UUID(id) AS id,tenant_id,BIN_TO_UUID(recipient_id) AS recipient_id,
                       BIN_TO_UUID(sanction_id) AS sanction_id,operation,payload_ciphertext,created_at
                FROM school_user_sanction_notice_outbox
                WHERE delivered_at IS NULL AND (retry_at IS NULL OR retry_at<=UTC_TIMESTAMP(6))
                ORDER BY created_at,id LIMIT ?
        """, Math.max(1, Math.min(limit, 100))).map(row -> {
            PublicId noticeId = PublicId.parse(row.get("id", String.class));
            try {
                byte[] ciphertext = row.get("payload_ciphertext", byte[].class);
                Map<String, Object> payload = JSON.readValue(cipher.decrypt(ciphertext,
                        "school-user-sanction-notice:" + noticeId.value() + ":payload:v1"), PAYLOAD);
                return new Notice(noticeId, row.get("tenant_id", Long.class),
                        PublicId.parse(row.get("recipient_id", String.class)),
                        PublicId.parse(row.get("sanction_id", String.class)), row.get("operation", String.class),
                        (String) payload.get("publicReason"), castStrings(payload.get("actionKeys")),
                        Instant.parse((String) payload.get("startsAt")),
                        payload.get("endsAt") == null ? null : Instant.parse((String) payload.get("endsAt")),
                        (String) payload.get("appealStatus"), (String) payload.get("reviewReason"),
                        instant(row.get("created_at", LocalDateTime.class)));
            } catch (Exception invalidPayload) {
                return new Notice(noticeId, row.get("tenant_id", Long.class),
                        PublicId.parse(row.get("recipient_id", String.class)),
                        PublicId.parse(row.get("sanction_id", String.class)), "CORRUPT_PAYLOAD",
                        "", List.of(), Instant.EPOCH, null, null, null,
                        instant(row.get("created_at", LocalDateTime.class)));
            }
        });
    }

    @Override
    public void delivered(PublicId noticeId, Instant at) {
        db.execute("UPDATE school_user_sanction_notice_outbox SET delivered_at=?,last_error=NULL WHERE id=UUID_TO_BIN(?) AND delivered_at IS NULL",
                utc(at), noticeId.value());
    }

    @Override
    public void failed(PublicId noticeId, String errorCode, Instant at) {
        db.execute("""
                UPDATE school_user_sanction_notice_outbox
                SET attempts=attempts+1,last_error=?,
                    retry_at=DATE_ADD(?, INTERVAL LEAST(attempts+1,60) MINUTE)
                WHERE id=UUID_TO_BIN(?) AND delivered_at IS NULL
                """, errorCode == null ? "INTERNAL_ERROR" : errorCode.substring(0, Math.min(errorCode.length(), 40)),
                utc(at), noticeId.value());
    }

    private static List<String> castStrings(Object raw) {
        if (!(raw instanceof List<?> values)) throw new IllegalStateException("处分通知动作负载非法");
        return values.stream().map(String.class::cast).toList();
    }

    private static Instant instant(LocalDateTime value) {
        return value.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }
}
