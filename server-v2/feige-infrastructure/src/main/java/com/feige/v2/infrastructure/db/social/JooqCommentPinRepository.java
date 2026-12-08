package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.*;
import static org.jooq.impl.DSL.*;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.CommentPin;
import com.feige.v2.social.port.CommentPinRepository;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

public final class JooqCommentPinRepository implements CommentPinRepository {
    private static final Table<?> T = table(name("comment_pin_state"));
    private static final Field<Long> TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> CONTENT = field(name("content_id"), byte[].class);
    private static final Field<byte[]> COMMENT = field(name("comment_id"), byte[].class);
    private static final Field<String> SOURCE = field(name("source"), String.class);
    private static final Field<byte[]> ACTOR = field(name("actor_id"), byte[].class);
    private static final Field<Long> REVISION = field(name("revision"), Long.class);
    private static final Field<LocalDateTime> PINNED = field(name("pinned_at"), LocalDateTime.class);
    private static final Field<byte[]> CONTENT_ROW_ID = field(name("content", "id"), byte[].class);
    private static final Field<Long> CONTENT_TENANT = field(name("content", "tenant_id"), Long.class);
    private final DSLContext dsl;
    public JooqCommentPinRepository(DSLContext dsl) { this.dsl = Objects.requireNonNull(dsl); }

    @Override public boolean lockThread(long tenantId, PublicId contentId) {
        return dsl.select(CONTENT_ROW_ID).from(table(name("content")))
                .where(CONTENT_TENANT.eq(tenantId)).and(CONTENT_ROW_ID.eq(bytes(contentId)))
                .forUpdate().fetchOne() != null;
    }

    @Override public List<CommentPin> findByContent(long tenantId, PublicId contentId) {
        return dsl.select(TENANT, CONTENT, COMMENT, SOURCE, ACTOR, REVISION, PINNED).from(T)
                .where(TENANT.eq(tenantId)).and(CONTENT.eq(bytes(contentId)))
                .fetch(r -> new CommentPin(r.get(TENANT), id(r.get(CONTENT)), id(r.get(COMMENT)),
                        CommentPin.Source.valueOf(r.get(SOURCE)), id(r.get(ACTOR)), r.get(REVISION), instant(r.get(PINNED))));
    }

    @Override public void save(CommentPin v, long expectedRevision) {
        requireNextVersion(v.revision(), Math.addExact(expectedRevision, 1), "comment pin", v.contentId());
        try {
            if (expectedRevision == 0) {
                dsl.insertInto(T).set(TENANT, v.tenantId()).set(CONTENT, bytes(v.contentId())).set(COMMENT, bytes(v.commentId()))
                        .set(SOURCE, v.source().name()).set(ACTOR, bytes(v.actorId())).set(REVISION, v.revision())
                        .set(PINNED, utc(v.pinnedAt())).execute();
            } else if (dsl.update(T).set(COMMENT, bytes(v.commentId())).set(ACTOR, bytes(v.actorId()))
                    .set(REVISION, v.revision()).set(PINNED, utc(v.pinnedAt()))
                    .where(TENANT.eq(v.tenantId())).and(CONTENT.eq(bytes(v.contentId())))
                    .and(SOURCE.eq(v.source().name())).and(REVISION.eq(expectedRevision)).execute() != 1) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("置顶状态已变更，请刷新后重试");
            }
        } catch (org.jooq.exception.DataAccessException ex) {
            if (!isDuplicateKey(ex)) throw ex;
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("置顶状态已变更，请刷新后重试");
        }
    }

    @Override public void remove(long tenantId, PublicId contentId, CommentPin.Source source, long expectedRevision) {
        if (dsl.deleteFrom(T).where(TENANT.eq(tenantId)).and(CONTENT.eq(bytes(contentId)))
                .and(SOURCE.eq(source.name())).and(REVISION.eq(expectedRevision)).execute() != 1) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("置顶状态已变更，请刷新后重试");
        }
    }

    @Override public void append(PinEvent e) {
        dsl.insertInto(table(name("comment_pin_event"))).set(field(name("event_id"), byte[].class), bytes(e.eventId()))
                .set(TENANT, e.tenantId()).set(CONTENT, bytes(e.contentId())).set(COMMENT, bytes(e.commentId()))
                .set(SOURCE, e.source().name()).set(field(name("action"), String.class), e.action())
                .set(ACTOR, bytes(e.actorId())).set(field(name("occurred_at"), LocalDateTime.class), utc(e.occurredAt())).execute();
    }
}
