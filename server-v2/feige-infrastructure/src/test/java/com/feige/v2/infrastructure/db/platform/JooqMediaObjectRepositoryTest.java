package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.media.MediaObject;
import com.feige.v2.platform.media.MediaType;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqMediaObjectRepository} 的语句形状断言：object_key 判重走显式 1062、
 * purge 必须自带回收期双保险谓词、配额只计未删除、游标翻页用 id 键集 + limit+1 探测。
 */
class JooqMediaObjectRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> OWNER_ID = field(name("owner_id"), byte[].class);
    private static final Field<String> OBJECT_KEY = field(name("object_key"), String.class);
    private static final Field<String> MIME_TYPE = field(name("mime_type"), String.class);
    private static final Field<Long> BYTE_SIZE = field(name("byte_size"), Long.class);
    private static final Field<String> SHA256 = field(name("sha256"), String.class);
    private static final Field<String> MAGIC_SNIFFED = field(name("magic_sniffed"), String.class);
    private static final Field<String> MODERATION_STATE = field(name("moderation_state"), String.class);
    private static final Field<Boolean> QUARANTINE = field(name("quarantine"), Boolean.class);
    private static final Field<LocalDateTime> RETENTION_UNTIL = field(name("retention_until"),
            LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> DELETED_AT = field(name("deleted_at"), LocalDateTime.class);
    private static final Field<Boolean> STRIP_EXIF = field(name("strip_exif"), Boolean.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);

    private static final Field<byte[]> CM_CONTENT_ID = field(name("content_media", "content_id"), byte[].class);

    /** 仓储投影里的列顺序。 */
    private static final Field<?>[] ROW = {ID, TENANT_ID, OWNER_ID, OBJECT_KEY, MIME_TYPE, BYTE_SIZE,
            SHA256, MAGIC_SNIFFED, MODERATION_STATE, QUARANTINE, RETENTION_UNTIL, CREATED_AT, DELETED_AT,
            STRIP_EXIF, field(name("upload_purpose"), String.class), VERSION};

    private RecordingDatabase db;
    private JooqMediaObjectRepository repository;
    private PublicId mediaId;
    private PublicId ownerId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        repository = new JooqMediaObjectRepository(db.dsl());
        mediaId = PublicId.random();
        ownerId = PublicId.random();
    }

    private MediaObject fresh() {
        return MediaObject.fresh(mediaId, 1L, ownerId, "1/sha256key.jpg", MediaType.IMAGE_JPEG,
                1024L, "aa".repeat(32), T0);
    }

    private Object[] row(MediaObject object) {
        return new Object[] {
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(object.id().uuid()),
                object.tenantId(),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(object.ownerId().uuid()),
                object.objectKey(), object.mimeType(), object.byteSize(), object.sha256(), object.magicSniffed(),
                object.moderationState(), object.quarantine(),
                object.retentionUntil() == null ? null
                        : LocalDateTime.ofInstant(object.retentionUntil(), ZoneOffset.UTC),
                LocalDateTime.ofInstant(object.createdAt(), ZoneOffset.UTC),
                object.deletedAt() == null ? null : LocalDateTime.ofInstant(object.deletedAt(), ZoneOffset.UTC),
                object.stripExif(), object.uploadPurpose(),
                object.version()};
    }

    @Test
    @DisplayName("insert：uk_media_object_key 的 1062 = 同一文件重复登记返回 false，其余错误照抛")
    void insertDuplicateObjectKey() {
        assertThat(repository.insert(fresh())).isTrue();
        assertThat(db.lastBindings()).contains("1/sha256key.jpg", "image/jpeg", 1L);
        assertThat(db.lastSql()).contains("`dedupe_key`");

        db.enqueueDuplicateKey("uk_media_object_key");
        assertThat(repository.insert(fresh())).isFalse();

        db.enqueueFailure(new IllegalStateException("boom"));
        assertThatThrownBy(() -> repository.insert(fresh())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("update：CAS 落在 id + version；审核结论与隔离位是可变列")
    void updateCas() {
        MediaObject quarantined = fresh().quarantinedForScan();

        assertThat(repository.update(quarantined, 1L)).isTrue();
        assertThat(db.setPart()).contains("`moderation_state` = ?").contains("`quarantine` = ?");
        assertThat(db.lastBindings()).contains("PENDING", true, 2L);
        assertThat(db.wherePart()).contains("`id` = ?").contains("`version` = ?");

        db.enqueueUpdateCount(0);
        assertThat(repository.update(quarantined, 1L))
                .as("0 行 = 状态被并发迁移，必须重读")
                .isFalse();
    }

    @Test
    @DisplayName("EXIF 清洗的逻辑键唯一冲突返回 false，调用方不得放行原件")
    void rekeyDuplicateLogicalKey() {
        db.enqueueDuplicateKey("uk_media_dedupe_key");
        assertThat(repository.rekeyAfterCleanup(fresh(), "clean.jpg/generation/" + mediaId.value(),
                512L, "bb".repeat(32))).isFalse();
    }

    @Test
    @DisplayName("purge：双保险谓词（deleted_at 非空 + retention_until <= notBefore），返回影响行数")
    void purgeGuards() {
        db.enqueueUpdateCount(1);
        assertThat(repository.purge(mediaId, T0)).isEqualTo(1);
        String sql = db.lastSql();
        assertThat(sql).contains("`deleted_at` is not null");
        assertThat(sql).contains("`retention_until` is not null");
        assertThat(sql).contains("`retention_until` <= ?");
        assertThat(sql).contains("`secondhand_arbitration_evidence_media`");
        assertThat(db.lastBindings()).contains(UTC_T0);

        db.enqueueUpdateCount(0);
        assertThat(repository.purge(mediaId, T0))
                .as("回收期未过：SQL 层就没有删除路径")
                .isZero();
    }

    @Test
    @DisplayName("配额只计未删除对象；SUM 为 NULL 时按 0 处理而不是 NPE")
    void usedBytesGuards() {
        db.enqueueRows(new Field<?>[] {field(name("byte_size"), java.math.BigDecimal.class)},
                new Object[] {new java.math.BigDecimal(4096)});
        assertThat(repository.usedBytesByOwner(1L, ownerId)).isEqualTo(4096L);
        assertThat(db.wherePart()).contains("`deleted_at` is null");
        assertThat(db.lastBindings()).contains(1L);

        db.enqueueRows(new Field<?>[] {field(name("byte_size"), java.math.BigDecimal.class)},
                new Object[] {null});
        assertThat(repository.usedBytesByTenant(1L)).isZero();
    }

    @Test
    @DisplayName("listByOwner：id 键集翻页 + limit+1 探测，游标是本页最后一行")
    void listByKeyset() {
        PublicId other = PublicId.random();
        db.enqueueRows(ROW, row(fresh()), row(MediaObject.fresh(other, 1L, ownerId, "1/k2.png",
                MediaType.IMAGE_PNG, 10L, "bb".repeat(32), T0)));

        CursorPage<MediaObject> page = repository.listByOwner(1L, ownerId, null, 1);

        assertThat(page.hasMore()).isTrue();
        assertThat(page.items()).hasSize(1);
        assertThat(page.nextCursor()).isEqualTo(mediaId.value());
        assertThat(db.wherePart()).contains("`owner_id` = ?");
        assertThat(db.lastSql()).containsIgnoringCase("order by").containsIgnoringCase("limit ?");

        db.enqueueRows(ROW);
        CursorPage<MediaObject> last = repository.listByOwner(1L, ownerId, PublicId.parse(page.nextCursor()), 1);
        assertThat(last.hasMore()).isFalse();
        assertThat(db.wherePart()).contains("`id` > ?");
    }

    @Test
    @DisplayName("linkedContentIds：反查 content_media，把 contentId 交给内容侧访问策略")
    void linkedContentQuery() {
        PublicId contentId = PublicId.random();
        db.enqueueRows(new Field<?>[] {CM_CONTENT_ID}, new Object[] {
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(contentId.uuid())});

        List<PublicId> linked = repository.linkedContentIds(mediaId);

        assertThat(db.wherePart()).contains("`media_id` = ?");
        assertThat(linked).containsExactly(contentId);
    }

    @Test
    @DisplayName("hasLiveReferences：活动封面也属于媒体引用，不能被删帖级联误杀")
    void referenceSurfacesAreAllChecked() {
        PublicId deletedContent = PublicId.random();
        db.enqueueRows(new Field<?>[] {field(name("one"), Integer.class)}, new Object[] {1});

        assertThat(repository.hasLiveReferences(mediaId, deletedContent)).isTrue();

        String sql = db.lastSql();
        assertThat(sql).contains("`content_media`", "`comment_media`", "`direct_message`",
                        "`secondhand_listing`", "`errand_rider_document`", "`errand_evidence`",
                        "`errand_handoff`", "`course_material`", "`platform_contact_config`", "`activity`",
                        "`secondhand_arbitration_evidence_media`", "`secondhand_listing_appeal_media`")
                .as("媒体 ID 是 UUIDv7，任何一面漏查都可能把别人仍在用的字节置入回收期");
        assertThat(sql).contains("`activity`.`cover_media_id`");
        // 二手图存 CSV（V18:41 不为此建关联表）：按元素匹配，不用 LIKE（LIKE 会串门匹配子串）
        assertThat(sql).containsIgnoringCase("find_in_set");
        // 光是"字符串里有 find_in_set"抓不到 2026-11-07 真库 IT 抓到的那一发：裸函数调用引用了
        // secondhand_listing.media_ids 却没有该表的 FROM，MySQL prepare 期直接 Unknown column。
        // 判据必须打在"这一面真的被 EXISTS 包进自己的 FROM"上。
        assertThat(sql).containsIgnoringCase("from `secondhand_listing`");
        assertThat(sql).contains("`secondhand_listing`.`id` <> ?")
                .as("删除商品自己仍保留 media_ids 时，不应把自己的引用当作其他活引用");
        assertThat(db.lastBindings()).contains(mediaId.value());
        assertThat(sql).contains("`content_media`.`content_id` <> ?");
        assertThat(sql).contains("`comment_media`.`comment_id` <> ?")
                .as("当前被删评论自己的配图关联不能被当作另一条活引用");
        assertThat(db.lastBindings()).contains(
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(deletedContent.uuid()));

        db.enqueueRows(ROW);
        assertThat(repository.hasLiveReferences(mediaId, deletedContent))
                .as("九个面全空才允许退休")
                .isFalse();

        db.enqueueRows(new Field<?>[] {field(name("one"), Integer.class)}, new Object[] {1});
        assertThat(repository.hasLiveReferences(mediaId, null)).isTrue();
        assertThat(db.lastBindings())
                .as("没有触发删除的内容时不写排除谓词")
                .doesNotContain(com.feige.v2.infrastructure.db.UuidBytes.toBytes(deletedContent.uuid()));
        assertThat(db.wherePart()).doesNotContain("<>");
    }

    @Test
    @DisplayName("findReclaimable/findOrphaned：扫描谓词与回收/孤儿语义一致")
    void reclaimAndOrphanScans() {
        db.enqueueRows(ROW);
        assertThat(repository.findReclaimable(T0, 5)).isEmpty();
        assertThat(db.lastSql()).contains("`deleted_at` is not null")
                .contains("`retention_until` is not null")
                .contains("`retention_until` <= ?")
                .containsIgnoringCase("not exists")
                .contains("`comment_media`.`media_id` = `media_object`.`id`");

        db.enqueueRows(ROW);
        assertThat(repository.findOrphaned(T0, 5)).isEmpty();
        assertThat(db.wherePart()).contains("`retention_until` is null")
                .contains("`deleted_at` is null")
                .contains("`moderation_state` = ?")
                .contains("`created_at` < ?");
    }

    @Test
    @DisplayName("find 双路径：按 id 与按 object_key 都落谓词，空结果返回 empty")
    void findPaths() {
        db.enqueueRows(ROW);
        assertThat(repository.findById(mediaId)).isEmpty();
        assertThat(db.wherePart()).contains("`id` = ?");

        db.enqueueRows(ROW);
        assertThat(repository.findByObjectKey("1/sha256key.jpg")).isEmpty();
        assertThat(db.wherePart()).contains("`object_key` = ?");

        db.enqueueRows(ROW);
        assertThat(repository.findByLogicalKey("1/sha256key.jpg")).isEmpty();
        assertThat(db.wherePart()).contains("`dedupe_key` = ?");
    }
}
