package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.ErrandEvidenceMediaPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code media_object} 直读的跑腿证据媒体事实端口：交易域不复制 MIME/审核/隔离规则，
 * "这条媒体能不能当证据"由媒体上下文的事实回答。
 *
 * <p>拒绝一律抛 {@link ErrorCode#MEDIA_REJECTED}（65_004）且不区分具体原因：证据资格是复合判定
 * （同租户 + 上传人本人 + 审核通过 + 未删除 + 未隔离），指出具体哪条失败等于教伪造者绕过哪一关。
 */
public final class JooqErrandEvidenceMedia implements ErrandEvidenceMediaPort {

    private static final Table<?> MEDIA_OBJECT = table(name("media_object"));

    private static final Field<byte[]> ID = field(name("media_object", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("media_object", "tenant_id"), Long.class);
    private static final Field<byte[]> OWNER_ID = field(name("media_object", "owner_id"), byte[].class);
    private static final Field<String> SHA256 = field(name("media_object", "sha256"), String.class);
    private static final Field<String> MODERATION_STATE =
            field(name("media_object", "moderation_state"), String.class);
    private static final Field<Boolean> QUARANTINE = field(name("media_object", "quarantine"), Boolean.class);
    private static final Field<java.time.LocalDateTime> DELETED_AT =
            field(name("media_object", "deleted_at"), java.time.LocalDateTime.class);

    private static final String APPROVED = "APPROVED";
    private static final String REJECTED = "REJECTED";

    private final DSLContext dsl;

    public JooqErrandEvidenceMedia(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public MediaFacts requireUsableEvidence(long tenantId, PublicId mediaId, PublicId uploaderId) {
        Objects.requireNonNull(mediaId, "mediaId");
        Objects.requireNonNull(uploaderId, "uploaderId");
        // This qualification is followed by an errand_evidence INSERT in the caller's UnitOfWork.
        // Locking media_object through that transaction serializes attachment with the reclaim
        // worker's deletion lease update. The read-only reconciliation paths intentionally do not lock.
        MediaRow row = fetchRow(tenantId, mediaId, true)
                .orElseThrow(() -> ErrorCode.MEDIA_REJECTED.of("媒体对象不存在或不属于当前租户: "
                        + mediaId.value()));
        if (!row.ownerId().equals(uploaderId)
                || !APPROVED.equals(row.moderationState())
                || Boolean.TRUE.equals(row.quarantine())
                || row.deletedAt() != null) {
            throw ErrorCode.MEDIA_REJECTED.of("媒体不能作为跑腿证据: " + mediaId.value());
        }
        return new MediaFacts(mediaId, row.ownerId(), row.sha256(), true, false, false);
    }

    /**
     * 按媒体对象取事实（证据墙展示 hash 摘要 + 证据审核回写 ER-4）；媒体不存在或跨租户返回 empty。
     *
     * <p>{@code moderationRejected} 只看 {@code REJECTED} 这一个词表值：隔离位 {@code quarantine}
     * 同时被"审核拒绝"与"扫描期临时隔离（仍 PENDING）"置位，用它推"被拒"会把扫描中的媒体误判成拒绝。
     */
    @Override
    public Optional<MediaFacts> findFacts(long tenantId, PublicId mediaId) {
        Objects.requireNonNull(mediaId, "mediaId");
        return fetchRow(tenantId, mediaId, false)
                .map(row -> new MediaFacts(mediaId, row.ownerId(), row.sha256(),
                        APPROVED.equals(row.moderationState()) && !Boolean.TRUE.equals(row.quarantine()),
                        row.deletedAt() != null,
                        REJECTED.equals(row.moderationState())));
    }

    /**
     * 批量取事实：一条 {@code media_id IN (...)} 查询取回整批（证据回写循环用，消 N+1）。
     *
     * <p>租户谓词仍在 WHERE 里：跨租户的行读不到，因此不会出现在返回 map 中。
     * 空集合直接返回空 map，不产生任何 SQL。
     */
    @Override
    public java.util.Map<PublicId, MediaFacts> findFactsBatch(long tenantId, java.util.Collection<PublicId> mediaIds) {
        java.util.Objects.requireNonNull(mediaIds, "mediaIds");
        java.util.List<byte[]> ids = new java.util.ArrayList<>(mediaIds.size());
        for (PublicId mediaId : mediaIds) {
            java.util.Objects.requireNonNull(mediaId, "mediaId");
            ids.add(UuidBytes.toBytes(mediaId.uuid()));
        }
        if (ids.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Map<PublicId, MediaFacts> found = new java.util.LinkedHashMap<>();
        var rows = dsl.select(ID, OWNER_ID, SHA256, MODERATION_STATE, QUARANTINE, DELETED_AT)
                .from(MEDIA_OBJECT)
                .where(ID.in(ids))
                .and(TENANT_ID.eq(tenantId))
                .fetch();
        for (org.jooq.Record row : rows) {
            PublicId mediaId = id(row.get(ID));
            found.put(mediaId, new MediaFacts(mediaId, id(row.get(OWNER_ID)), row.get(SHA256),
                    APPROVED.equals(row.get(MODERATION_STATE)) && !Boolean.TRUE.equals(row.get(QUARANTINE)),
                    row.get(DELETED_AT) != null,
                    REJECTED.equals(row.get(MODERATION_STATE))));
        }
        return java.util.Map.copyOf(found);
    }

    // ---------------------------------------------------------------- 内部

    /** 单行单查：归属谓词进 WHERE（跨租户读不到行），隔离/删除事实原样带回。 */
    private Optional<MediaRow> fetchRow(long tenantId, PublicId mediaId, boolean forUpdate) {
        var selection = dsl.select(ID, OWNER_ID, SHA256, MODERATION_STATE, QUARANTINE, DELETED_AT)
                .from(MEDIA_OBJECT)
                .where(ID.eq(UuidBytes.toBytes(mediaId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .limit(1);
        if (forUpdate) {
            return selection.forUpdate().fetchOptional(this::mapMediaRow);
        }
        return selection.fetchOptional(this::mapMediaRow);
    }

    private MediaRow mapMediaRow(Record row) {
        return new MediaRow(id(row.get(OWNER_ID)), row.get(SHA256), row.get(MODERATION_STATE),
                row.get(QUARANTINE), row.get(DELETED_AT));
    }

    private record MediaRow(PublicId ownerId, String sha256, String moderationState, Boolean quarantine,
                            java.time.LocalDateTime deletedAt) {
    }
}
