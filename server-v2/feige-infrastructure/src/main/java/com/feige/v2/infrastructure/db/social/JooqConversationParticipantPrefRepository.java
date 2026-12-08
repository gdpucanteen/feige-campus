package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static com.feige.v2.infrastructure.db.social.SocialValues.id;
import static com.feige.v2.infrastructure.db.social.SocialValues.instant;
import static com.feige.v2.infrastructure.db.social.SocialValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.ConversationParticipantPrefRepository;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@code conversation_participant_pref}（V125）的 jOOQ 仓储。
 *
 * <p>upsert 走 MySQL {@code ON DUPLICATE KEY UPDATE}：主键 (conversation_id, participant_id)
 * 撞键时只更新被置位的那一列（置顶/免打扰开关独立，互不覆盖）。
 */
public final class JooqConversationParticipantPrefRepository implements ConversationParticipantPrefRepository {

    private static final Table<?> PREF = table(name("conversation_participant_pref"));
    private static final Field<byte[]> CONVERSATION_ID =
            field(name("conversation_participant_pref", "conversation_id"), byte[].class);
    private static final Field<byte[]> PARTICIPANT_ID =
            field(name("conversation_participant_pref", "participant_id"), byte[].class);
    private static final Field<Long> TENANT_ID =
            field(name("conversation_participant_pref", "tenant_id"), Long.class);
    private static final Field<LocalDateTime> PINNED_AT =
            field(name("conversation_participant_pref", "pinned_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> MUTED_UNTIL =
            field(name("conversation_participant_pref", "muted_until"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("conversation_participant_pref", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("conversation_participant_pref", "updated_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqConversationParticipantPrefRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<Pref> find(PublicId conversationId, PublicId participantId) {
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(participantId, "participantId");
        return dsl.select(CONVERSATION_ID, PARTICIPANT_ID, TENANT_ID, PINNED_AT, MUTED_UNTIL)
                .from(PREF)
                .where(CONVERSATION_ID.eq(bytes(conversationId)))
                .and(PARTICIPANT_ID.eq(bytes(participantId)))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public void setPinnedAt(PublicId conversationId, PublicId participantId, long tenantId, Instant pinnedAt) {
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(participantId, "participantId");
        LocalDateTime now = utc(Instant.now());
        LocalDateTime pinned = utc(pinnedAt);
        // ON DUPLICATE KEY UPDATE 只更新被置位的列：取消置顶（pinned=null）不覆盖 muted_until。
        dsl.insertInto(PREF)
                .set(CONVERSATION_ID, bytes(conversationId))
                .set(PARTICIPANT_ID, bytes(participantId))
                .set(TENANT_ID, tenantId)
                .set(PINNED_AT, pinned)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .onDuplicateKeyUpdate()
                .set(PINNED_AT, pinned)
                .set(UPDATED_AT, now)
                .execute();
    }

    @Override
    public void setMutedUntil(PublicId conversationId, PublicId participantId, long tenantId, Instant mutedUntil) {
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(participantId, "participantId");
        LocalDateTime now = utc(Instant.now());
        LocalDateTime muted = utc(mutedUntil);
        dsl.insertInto(PREF)
                .set(CONVERSATION_ID, bytes(conversationId))
                .set(PARTICIPANT_ID, bytes(participantId))
                .set(TENANT_ID, tenantId)
                .set(MUTED_UNTIL, muted)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .onDuplicateKeyUpdate()
                .set(MUTED_UNTIL, muted)
                .set(UPDATED_AT, now)
                .execute();
    }

    @Override
    public Map<PublicId, Pref> findAllForParticipant(PublicId participantId, long tenantId,
                                                    Set<PublicId> conversationIds) {
        Objects.requireNonNull(participantId, "participantId");
        if (conversationIds == null || conversationIds.isEmpty()) {
            return Map.of();
        }
        Set<byte[]> ids = new HashSet<>();
        for (PublicId id : conversationIds) {
            ids.add(bytes(id));
        }
        Map<PublicId, Pref> out = new HashMap<>();
        dsl.select(CONVERSATION_ID, PARTICIPANT_ID, TENANT_ID, PINNED_AT, MUTED_UNTIL)
                .from(PREF)
                .where(PARTICIPANT_ID.eq(bytes(participantId)))
                .and(TENANT_ID.eq(tenantId))
                .and(CONVERSATION_ID.in(ids))
                .fetch(this::map)
                .forEach(pref -> out.put(pref.conversationId(), pref));
        return out;
    }

    @Override
    public Set<PublicId> mutedConversationIds(PublicId participantId, long tenantId, Instant now) {
        Objects.requireNonNull(participantId, "participantId");
        Objects.requireNonNull(now, "now");
        Set<PublicId> out = new HashSet<>();
        dsl.select(CONVERSATION_ID)
                .from(PREF)
                .where(PARTICIPANT_ID.eq(bytes(participantId)))
                .and(TENANT_ID.eq(tenantId))
                .and(MUTED_UNTIL.isNotNull())
                .and(MUTED_UNTIL.gt(utc(now)))
                .fetch(row -> out.add(id(row.get(CONVERSATION_ID))));
        return out;
    }

    private Pref map(org.jooq.Record row) {
        return new Pref(
                id(row.get(CONVERSATION_ID)),
                id(row.get(PARTICIPANT_ID)),
                row.get(TENANT_ID),
                instant(row.get(PINNED_AT)),
                instant(row.get(MUTED_UNTIL)));
    }
}
