package com.feige.v2.infrastructure.db.content;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import org.jooq.Field;
import org.jooq.impl.DSL;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.content.domain.ContentRecord;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.domain.LostAndFoundInfo;
import com.feige.v2.content.domain.MediaRef;
import com.feige.v2.content.domain.ReviewRecord;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;

/**
 * 内容仓储单测共用的行与聚合夹具：投影列顺序必须与
 * {@link JooqContentRepository} 的 {@code COLUMNS} 逐位一致，密文一律用测试内
 * 同一把 {@link AesGcmCipher} 现场生成（AES-GCM 随机 IV，不能拿"上次加密结果"做期望值）。
 */
final class ContentRows {

    static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    static final Instant T0 = Instant.parse("2026-09-18T08:00:00Z");
    static final Instant T1 = Instant.parse("2026-09-18T08:30:00Z");
    static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    static final LocalDateTime UTC_T1 = LocalDateTime.ofInstant(T1, ZoneOffset.UTC);
    static final long TENANT = 7L;
    static final String TITLE = "今晚操场有流星雨";
    static final String BODY = "校园墙正文：今晚操场有流星雨。";
    static final String REPOST_NOTE = "转发附言：求扩。";
    static final String REVIEW_REASON = "机审通过转人工确认";

    // 与 JooqContentRepository.COLUMNS 完全同序（V69 起含机审/SLA 四列，共 41 列）。
    static final Field<?>[] ROW = {
            DSL.field(DSL.name("content", "id"), byte[].class),
            DSL.field(DSL.name("content", "tenant_id"), Long.class),
            DSL.field(DSL.name("content", "author_id"), byte[].class),
            DSL.field(DSL.name("content", "kind"), String.class),
            DSL.field(DSL.name("content", "state"), String.class),
            DSL.field(DSL.name("content", "board_id"), byte[].class),
            DSL.field(DSL.name("content", "title"), String.class),
            DSL.field(DSL.name("content", "body_ciphertext"), byte[].class),
            DSL.field(DSL.name("content", "repost_note_ciphertext"), byte[].class),
            DSL.field(DSL.name("content", "lost_found_ciphertext"), byte[].class),
            DSL.field(DSL.name("content", "lost_found_orientation"), String.class),
            DSL.field(DSL.name("content", "visibility"), String.class),
            DSL.field(DSL.name("content", "anonymous"), Boolean.class),
            DSL.field(DSL.name("content", "author_pseudonym_id"), byte[].class),
            DSL.field(DSL.name("content", "author_verification"), String.class),
            DSL.field(DSL.name("content", "author_verification_school_id"), Long.class),
            DSL.field(DSL.name("content", "policy_version"), Long.class),
            DSL.field(DSL.name("content", "pinned"), Boolean.class),
            DSL.field(DSL.name("content", "collapsed"), Boolean.class),
            DSL.field(DSL.name("content", "repost_of"), byte[].class),
            DSL.field(DSL.name("content", "revision"), Long.class),
            DSL.field(DSL.name("content", "review_reviewer_id"), byte[].class),
            DSL.field(DSL.name("content", "review_outcome"), String.class),
            DSL.field(DSL.name("content", "review_reviewed_at"), LocalDateTime.class),
            DSL.field(DSL.name("content", "review_reason"), String.class),
            DSL.field(DSL.name("content", "review_evidence_type"), String.class),
            DSL.field(DSL.name("content", "review_policy_version"), Long.class),
            DSL.field(DSL.name("content", "published_at"), LocalDateTime.class),
            DSL.field(DSL.name("content", "scheduled_at"), LocalDateTime.class),
            DSL.field(DSL.name("content", "publish_at"), LocalDateTime.class),
            DSL.field(DSL.name("content", "submitted_at"), LocalDateTime.class),
            DSL.field(DSL.name("content", "created_at"), LocalDateTime.class),
            DSL.field(DSL.name("content", "updated_at"), LocalDateTime.class),
            DSL.field(DSL.name("content", "deleted_at"), LocalDateTime.class),
            DSL.field(DSL.name("content", "deleted_by"), byte[].class),
            DSL.field(DSL.name("content", "version"), Long.class),
            DSL.field(DSL.name("content", "thread_root_id"), byte[].class),
            // V69 机审/SLA 四列 + V93 featured_at：与 JooqContentRepository.COLUMNS 完全同序（共 42 列）
            DSL.field(DSL.name("content", "review_due_at"), LocalDateTime.class),
            DSL.field(DSL.name("content", "machine_decision"), String.class),
            DSL.field(DSL.name("content", "machine_scanned_at"), LocalDateTime.class),
            DSL.field(DSL.name("content", "machine_reason"), String.class),
            DSL.field(DSL.name("content", "featured_at"), LocalDateTime.class),
    };

    private ContentRows() {
    }

    /**
     * 绑定数组里是否含某个 PublicId：byte[] 的 equals 是同一性比较，
     * 断言必须按内容比（每次 UuidBytes.toBytes 都是新的数组）。
     */
    static boolean bindingsContainId(Object[] bindings, PublicId id) {
        byte[] expected = UuidBytes.toBytes(id.uuid());
        for (Object binding : bindings) {
            if (binding instanceof byte[] candidate && java.util.Arrays.equals(candidate, expected)) {
                return true;
            }
        }
        return false;
    }

    static final class World {
        final PublicId contentId = PublicId.random();
        final PublicId authorId = PublicId.random();
        final PublicId boardId = PublicId.random();
        final PublicId topicId = PublicId.random();
        final PublicId mediaId = PublicId.random();
        final PublicId pseudonymId = PublicId.random();
        final PublicId reviewerId = PublicId.random();
        final PublicId repostOfId = PublicId.random();
        final AesGcmCipher cipher = new AesGcmCipher(KEY_32);
    }

    /** 已发布、非转发、带失物招领之外全部事实的记录（转发/失物与类型不变式互斥，分开造）。 */
    static ContentRecord published(World world, long lockVersion, long revision) {
        LostAndFoundInfo lostAndFound = new LostAndFoundInfo(LostAndFoundInfo.Orientation.LOST,
                "钥匙", "一串宿舍钥匙，带小熊挂件", null, T0, true, world.authorId, T1);
        ReviewRecord review = ReviewRecord.approved(world.reviewerId, T1, REVIEW_REASON,
                ReviewRecord.EvidenceType.ADMIN_CONFIRMED, 3L);
        ContentVisibilitySnapshot visibility = new ContentVisibilitySnapshot(world.contentId, TENANT,
                world.authorId, VerificationStatus.VERIFIED, TENANT, false, world.pseudonymId,
                ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY, 5L);
        MediaRef media = new MediaRef(new MediaRef.PublicMediaId(world.mediaId.value()),
                MediaRef.Kind.IMAGE, 2048L, null);
        return new ContentRecord(world.contentId, TENANT, world.authorId, ContentType.POST, world.boardId, TITLE,
                Set.of(world.topicId), List.of(media), BODY, null, REPOST_NOTE, lostAndFound, visibility,
                ContentStatus.PUBLISHED, review, revision, true, true, T0, T1, T1, null, null, null,
                lockVersion, null, null, List.of(), null, null, null, null, null, null);
    }

    /** 新增路径：version/revision 都是 1，只有最小事实。 */
    static ContentRecord fresh(World world) {
        ContentVisibilitySnapshot visibility = new ContentVisibilitySnapshot(world.contentId, TENANT,
                world.authorId, VerificationStatus.UNVERIFIED, null, true, world.pseudonymId,
                ContentVisibilitySnapshot.Visibility.PUBLIC, 0L);
        return new ContentRecord(world.contentId, TENANT, world.authorId, ContentType.DRAFT,
                null, null, Set.of(world.topicId), List.of(), "", null, null, null, visibility,
                ContentStatus.DRAFT, null, 1L, false, false, T0, T0, null, null, null, null, 1L, null, null,
                List.of(), null, null, null, null, null, null);
    }

    /** 转发内容：type=REPOST 必须带 repostOf（类型不变式），带附言。 */
    static ContentRecord repost(World world) {
        ContentVisibilitySnapshot visibility = new ContentVisibilitySnapshot(world.contentId, TENANT,
                world.authorId, VerificationStatus.VERIFIED, TENANT, false, world.pseudonymId,
                ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY, 5L);
        return new ContentRecord(world.contentId, TENANT, world.authorId, ContentType.REPOST, world.boardId, null,
                Set.of(), List.of(), BODY, world.repostOfId, REPOST_NOTE, null, visibility,
                ContentStatus.PUBLISHED, null, 2L, false, false, T0, T1, T1, null, null, null, 4L, null, null,
                List.of(), null, null, null, null, null, null);
    }

    /** 按仓储投影顺序把 published(world, lockVersion, revision) 一行拼出来。 */
    static Object[] publishedRow(World world, long lockVersion, long revision) {
        ContentRecord record = published(world, lockVersion, revision);
        return new Object[] {
                UuidBytes.toBytes(world.contentId.uuid()),
                TENANT,
                UuidBytes.toBytes(world.authorId.uuid()),
                "POST",
                "PUBLISHED",
                UuidBytes.toBytes(world.boardId.uuid()),
                TITLE,
                world.cipher.encrypt(BODY, JooqContentRepository.bodyAad(world.contentId)),
                world.cipher.encrypt(REPOST_NOTE, JooqContentRepository.repostNoteAad(world.contentId)),
                world.cipher.encrypt(LostFoundJson.write(record.lostAndFound()),
                        JooqContentRepository.lostFoundAad(world.contentId)),
                "LOST",
                "SCHOOL_ONLY",
                Boolean.FALSE,
                UuidBytes.toBytes(world.pseudonymId.uuid()),
                "VERIFIED",
                TENANT,
                5L,
                Boolean.TRUE,
                Boolean.TRUE,
                null,
                revision,
                UuidBytes.toBytes(world.reviewerId.uuid()),
                "APPROVED",
                UTC_T1,
                REVIEW_REASON,
                "ADMIN_CONFIRMED",
                3L,
                UTC_T1,
                null,
                null,
                null,
                UTC_T0,
                UTC_T1,
                null,
                null,
                lockVersion,
                null, // thread_root_id（V60 串文 v1）：非串内容为 NULL
                null, // review_due_at（V69）：历史行无 SLA 事实
                null, // machine_decision：机审未接入
                null, // machine_scanned_at
                null, // machine_reason
                null, // featured_at（V93）：测试行非精华
        };
    }
}
