package com.feige.v2.infrastructure.storage;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.content.domain.MediaRef;
import com.feige.v2.content.port.MediaAccessPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@link MediaAccessPort} 的 jOOQ 实现：直接读 {@code media_object} 的持久化事实——
 * 表是共享 schema 下的行（照 {@code JooqPaymentQuery} 的跨上下文读先例），媒体上下文的
 * Java 类型（{@code MediaObject}）不被内容域 import。
 *
 * <p>能力边界（与装配处的开关口径一致，{@code feige.v2.storage.enabled}）：
 * <ul>
 *   <li><b>requireAttachableImages / requireUsable</b>：只查库内事实——存在、归属、未删除、
 *       未隔离、审核 APPROVED、图片 MIME。这些都是内容挂载必须成立的<b>存储事实</b>，
 *       不依赖对象存储连通性；存储未接入的环境里 {@code media_object} 根本不会有
 *       APPROVED 行（上传受理本身走不通），挂载在此自然 400。</li>
 *   <li><b>配额</b>：挂载侧不再重复占用——上传受理时（{@code MediaApplicationService#enforceQuota}）
 *       已按字节判定过，{@code media_object} 上没有"配额占用"列可写，重复记账只会造出
 *       一个对不上的第二真相。因此 {@link #release} 是安全空操作。</li>
 *   <li><b>retireAfterContentDeletion</b>：只转调不写库。退休（{@code deleted_at} +
 *       {@code retention_until}）是媒体上下文的事实写入，保留期只有那边算得出，见
 *       {@link Retirement}。</li>
 *   <li><b>signFor</b>：URL 位恒为空。签名 URL 需要 OSS 凭证；V2 契约 {@code Content}
 *       只暴露 {@code mediaIds}（不暴露 URL），下载一律走
 *       {@code GET /media/{id}/download-url} 在判定放行后现签。本方法仍然履行端口的
 *       硬约束——决策不放行时返回空列表，连"封面"级别的引用都不出现。</li>
 * </ul>
 */
public final class JooqMediaAccessAdapter implements MediaAccessPort {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(JooqMediaAccessAdapter.class);

    private static final Table<?> MEDIA_OBJECT = table(name("media_object"));

    private static final Field<byte[]> ID = field(name("media_object", "id"), byte[].class);
    private static final Field<String> PURPOSE = field(name("media_object", "upload_purpose"), String.class);
    private static final Field<Long> TENANT_ID = field(name("media_object", "tenant_id"), Long.class);
    private static final Field<byte[]> OWNER_ID = field(name("media_object", "owner_id"), byte[].class);
    private static final Field<String> MIME_TYPE = field(name("media_object", "mime_type"), String.class);
    private static final Field<Long> BYTE_SIZE = field(name("media_object", "byte_size"), Long.class);
    private static final Field<String> MODERATION_STATE = field(name("media_object", "moderation_state"),
            String.class);
    private static final Field<Boolean> QUARANTINE = field(name("media_object", "quarantine"), Boolean.class);
    private static final Field<java.time.LocalDateTime> DELETED_AT =
            field(name("media_object", "deleted_at"), java.time.LocalDateTime.class);

    /** 内容媒体按契约用途固定为图片（purpose=CONTENT_IMAGE）；可挂载即审核已通过。 */
    private static final String APPROVED = "APPROVED";

    /**
     * 媒体退休的协作方：退休动作（写 {@code deleted_at} 与 {@code retention_until}）的唯一真源
     * 在媒体上下文——{@code retention_until = now + 保留期} 只有那边算得出（{@code media_object}
     * 上没有保留期策略列，{@code MediaPolicy} 是媒体侧的构造器注入值）。本适配器因此只转调，
     * 绝不自己算 Duration，否则就是第二个真源。
     */
    @FunctionalInterface
    public interface Retirement {

        /** 无退休协作方时的退化实现：一律不退休并留痕，绝不谎报"已回收"。 */
        Retirement NONE = (tenantId, mediaId, deletedContentId) -> {
            log.warn("媒体退休未执行（装配未接媒体上下文）: tenantId={} mediaId={} deletedContentId={}",
                    tenantId, mediaId, deletedContentId);
            return false;
        };

        /**
         * @return {@code true} = 已因本次内容删除进入回收期；{@code false} = 仍被引用或已退休
         */
        boolean retireAfterContentDeletion(long tenantId, PublicId mediaId, PublicId deletedContentId);
    }

    private final DSLContext dsl;
    private final Retirement retirement;

    /** 无退休协作方的装配（IT 夹具/无媒体上下文的环境）：只读校验可用，退休一律不执行。 */
    public JooqMediaAccessAdapter(DSLContext dsl) {
        this(dsl, Retirement.NONE);
    }

    public JooqMediaAccessAdapter(DSLContext dsl, Retirement retirement) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.retirement = Objects.requireNonNull(retirement, "retirement");
    }

    @Override
    public List<MediaRef> requireAttachableImages(long tenantId, PublicId actorId, List<PublicId> mediaIds) {
        return attachableImages(tenantId, actorId, mediaIds, false);
    }

    @Override
    public List<MediaRef> requireForumImages(long tenantId, PublicId actorId, List<PublicId> mediaIds) {
        return attachableImages(tenantId, actorId, mediaIds, true);
    }

    private List<MediaRef> attachableImages(long tenantId, PublicId actorId, List<PublicId> mediaIds, boolean forum) {
        Objects.requireNonNull(actorId, "actorId");
        if (mediaIds == null || mediaIds.isEmpty()) {
            return List.of();
        }
        if (mediaIds.size() > 9) {
            throw ErrorCode.VALIDATION_FAILED.of("一条内容最多携带 9 个媒体，收到 " + mediaIds.size());
        }
        Map<PublicId, Row> rows = loadAll(tenantId, mediaIds);
        // 重复引用直接拒绝：发布命令按位置落 content_media，同一媒体占两个位置只会让
        // "删图"语义变得无法解释。
        if (mediaIds.stream().distinct().count() != mediaIds.size()) {
            throw ErrorCode.VALIDATION_FAILED.of("同一媒体在一次提交里重复引用");
        }
        List<MediaRef> refs = new ArrayList<>(mediaIds.size());
        for (PublicId mediaId : mediaIds) {
            Row row = rows.get(mediaId);
            if (row == null) {
                throw ErrorCode.VALIDATION_FAILED.of("媒体不存在: " + mediaId.value());
            }
            requireAttachableRow(mediaId, actorId, row);
            requireImagePurpose(row, forum);
            refs.add(new MediaRef(new MediaRef.PublicMediaId(mediaId.value()), MediaRef.Kind.IMAGE,
                    row.byteSize(), null));
        }
        return List.copyOf(refs);
    }

    @Override
    public void requireUsable(long tenantId, PublicId actorId, List<MediaRef> refs) {
        if (refs == null || refs.isEmpty()) {
            return;
        }
        List<PublicId> ids = refs.stream()
                .map(ref -> PublicId.parse(ref.mediaId().value()))
                .toList();
        Map<PublicId, Row> rows = loadAll(tenantId, ids);
        for (MediaRef ref : refs) {
            PublicId mediaId = PublicId.parse(ref.mediaId().value());
            Row row = rows.get(mediaId);
            if (row == null) {
                throw ErrorCode.MEDIA_REJECTED.of("媒体不存在: " + ref.mediaId().value());
            }
            requireAttachableRow(mediaId, actorId, row);
            requireImagePurpose(row, true);
            // 引用声明的事实必须与库里一致：字节数对不上说明引用被改过（或媒体被替换），宁可拒绝。
            if (row.byteSize() != ref.sizeBytes()) {
                throw ErrorCode.MEDIA_REJECTED.of("媒体 " + ref.mediaId().value() + " 的字节数与引用声明不一致");
            }
        }
    }

    /** @implNote 配额在上传受理时按字节判定且无占用列可写：释放是安全空操作（见类注释）。 */
    @Override
    public void release(long tenantId, PublicId actorId, List<MediaRef> refs) {
        // no-op
    }

    /**
     * 内容删除级联：逐条把退休判定交给媒体上下文（{@link Retirement}），本类不写
     * {@code deleted_at}/{@code retention_until}，也不 import 媒体上下文的 Java 类型。
     */
    @Override
    public void retireAfterContentDeletion(long tenantId, PublicId contentId, List<MediaRef> refs) {
        if (refs == null || refs.isEmpty()) {
            return;
        }
        for (MediaRef ref : refs) {
            PublicId mediaId = PublicId.parse(ref.mediaId().value());
            if (!retirement.retireAfterContentDeletion(tenantId, mediaId, contentId)) {
                // 仍有其他引用（或已退休）：留在原位是正确结果，不是失败。
                log.debug("媒体未退休（仍被引用或已退休）: mediaId={} deletedContentId={}", mediaId, contentId);
            }
        }
    }

    @Override
    public List<SignedMedia> signFor(List<MediaRef> refs, AccessDecision decision) {
        if (refs == null || refs.isEmpty() || decision == null || !decision.allowed()) {
            // 无权时返回空列表：连封面都不出现（端口硬约束）。
            return List.of();
        }
        // URL 位恒空：契约 Content 只暴露 mediaIds，下载走 /media/{id}/download-url 现签（见类注释）。
        return refs.stream().map(ref -> new SignedMedia(ref, null, 0L)).toList();
    }

    // ------------------------------------------------------------------ 内部

    private void requireAttachableRow(PublicId mediaId, PublicId actorId, Row row) {
        if (!actorId.equals(row.ownerId())) {
            // 不区分"不存在"与"别人的"：都是请求体的缺陷，统一 400，也不给枚举他人媒体 ID 的信道。
            throw ErrorCode.VALIDATION_FAILED.of("媒体不属于当前用户: " + mediaId.value());
        }
        if (row.deletedAt() != null) {
            throw ErrorCode.VALIDATION_FAILED.of("媒体已删除，不可挂载: " + mediaId.value());
        }
        if (row.quarantine() || !APPROVED.equals(row.moderationState())) {
            throw ErrorCode.VALIDATION_FAILED.of("媒体未处于可用态（审核未通过或隔离中）: " + mediaId.value());
        }
        if (!row.mimeType().startsWith("image/")) {
            throw ErrorCode.VALIDATION_FAILED.of("内容媒体仅支持图片（purpose=CONTENT_IMAGE）: " + mediaId.value());
        }
    }

    /** 一批媒体 ID 的一次性取回：键不存在即调用方的引用缺陷，不逐条打库。 */
    private Map<PublicId, Row> loadAll(long tenantId, List<PublicId> mediaIds) {
        List<byte[]> keys = mediaIds.stream().map(id -> UuidBytes.toBytes(id.uuid())).toList();
        return dsl.select(ID, OWNER_ID, MIME_TYPE, BYTE_SIZE, MODERATION_STATE, QUARANTINE, DELETED_AT, PURPOSE)
                .from(MEDIA_OBJECT)
                .where(TENANT_ID.eq(tenantId).and(ID.in(keys)))
                .orderBy(ID.asc())
                .forUpdate()
                .fetch(this::mapRow).stream()
                .collect(LinkedHashMap::new,
                        (map, row) -> map.put(row.mediaId(), row),
                        Map::putAll);
    }

    private Row mapRow(Record record) {
        return new Row(PublicId.of(UuidBytes.fromBytes(record.get(ID))), PublicId.of(
                UuidBytes.fromBytes(record.get(OWNER_ID))), record.get(MIME_TYPE), record.get(BYTE_SIZE),
                record.get(MODERATION_STATE), Boolean.TRUE.equals(record.get(QUARANTINE)), record.get(DELETED_AT), record.get(PURPOSE));
    }

    private record Row(PublicId mediaId, PublicId ownerId, String mimeType, long byteSize, String moderationState,
                       boolean quarantine, java.time.LocalDateTime deletedAt, String purpose) {
    }

    private static void requireImagePurpose(Row row, boolean forum) {
        if (row.purpose() != null && !row.purpose().equals(forum ? "FORUM_IMAGE" : "CONTENT_IMAGE")) {
            throw ErrorCode.MEDIA_REJECTED.of("媒体登记用途与使用位置不符");
        }
    }
}
