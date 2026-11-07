package com.feige.v2.bootstrap.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.sql.DataSource;

import com.feige.v2.content.domain.MediaRef;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.platform.JooqMediaObjectRepository;
import com.feige.v2.infrastructure.storage.JooqMediaAccessAdapter;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.media.MediaObject;
import com.feige.v2.platform.media.MediaPolicy;
import com.feige.v2.platform.media.MediaType;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.platform.port.ContentAccessGateway;
import com.feige.v2.platform.port.DurableJobRepository;
import com.feige.v2.platform.port.MediaIdempotencyLog;
import com.feige.v2.platform.port.ModerationQueueRepository;
import com.feige.v2.platform.port.VirusScanGateway;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 卡 #53 的最后一半：<b>删帖 → 媒体进回收期 → 到期 reclaim</b> 在真库（真 Flyway 150+ 迁移）
 * 上跑通，字节删除由对象存储替身接住。
 *
 * <p>此前这条链的每个环节都有单测，但都打在替身上：内容侧级联（{@code ContentLifecycleTest}）、
 * 装配（{@code ContentContextWiringTest}）、媒体退休语义（{@code MediaApplicationTest}）、
 * 仓储语句形状（{@code JooqMediaObjectRepositoryTest} 的 {@code RecordingDatabase}）。
 * 真库上没验过的是三件<b>只有 SQL 能回答</b>的事：
 * <ul>
 *   <li>{@code hasLiveReferences} 的九面 OR 链在真表上确实"排除被删内容自己那一行"；</li>
 *   <li>{@code retention_until} 真的按 {@code MediaPolicy.retentionPeriod()} 落成 DATETIME(6)；</li>
 *   <li>{@code findReclaimable}/{@code purge} 的回收期双保险在到期前一行都删不掉、到期后才删。</li>
 * </ul>
 *
 * <p>本测试用的不是桩适配器：{@code JooqMediaAccessAdapter} 以生产同一形装配
 * （{@code media::retireAfterContentDeletion}），{@code MediaApplicationService} 的仓储是
 * 真 {@code JooqMediaObjectRepository}；只有外部系统（存储/病毒扫描/审核队列/作业/访问策略/幂等日志）
 * 是替身。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("媒体删除链（真库）：删帖退休写保留期 / 到期前不回收 / 到期后行与字节同删")
class MediaRetirementReclaimIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 7401L;
    private static final Instant T0 = Instant.parse("2026-11-07T02:00:00Z");
    private static final MediaPolicy POLICY = MediaPolicy.defaults();

    private static JdbcTemplate jdbc;
    private static JooqMediaObjectRepository repository;
    private static TimeProvider.MutableTimeProvider clock;
    private static RecordingStorage storage;
    private static MediaApplicationService media;
    private static JooqMediaAccessAdapter adapter;

    @BeforeAll
    void setUpDatabase() {
        DataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过（含 media 相关迁移）").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        repository = new JooqMediaObjectRepository(DSL.using(dataSource, SQLDialect.MYSQL));
        clock = TimeProvider.mutable(T0);
        storage = new RecordingStorage();
        media = new MediaApplicationService(repository, storage,
                mock(VirusScanGateway.class), mock(ModerationQueueRepository.class),
                mock(DurableJobRepository.class), mock(ContentAccessGateway.class),
                POLICY, clock, mock(MediaIdempotencyLog.class));
        // 与 V2ContentConfiguration 生产装配同一形：退休真源在媒体上下文，适配器只转调。
        adapter = new JooqMediaAccessAdapter(DSL.using(dataSource, SQLDialect.MYSQL),
                media::retireAfterContentDeletion);
    }

    @Test
    @DisplayName("删帖退休写 deleted_at + retention_until；到期前 reclaim 为 0，到期后行与字节同删且幂等")
    void deleteRetiresThenReclaimPurgesRowAndBytes() {
        PublicId mediaId = PublicId.random();
        PublicId contentId = PublicId.random();
        PublicId ownerId = PublicId.random();
        String objectKey = "media/" + mediaId.value() + ".jpg";
        insertApproved(mediaId, ownerId, objectKey);
        jdbc.update("INSERT INTO content_media (content_id, tenant_id, media_id, position) VALUES (?,?,?,0)",
                UuidBytes.toBytes(contentId.uuid()), TENANT, UuidBytes.toBytes(mediaId.uuid()));

        adapter.retireAfterContentDeletion(TENANT, contentId, List.of(refOf(mediaId)));

        MediaObject retired = repository.findById(mediaId).orElseThrow();
        assertThat(retired.deletedAt()).as("删帖必须让最后一张自有图进入回收期").isEqualTo(T0);
        LocalDateTime retention = jdbc.queryForObject(
                "SELECT retention_until FROM media_object WHERE id = ?", LocalDateTime.class,
                UuidBytes.toBytes(mediaId.uuid()));
        assertThat(retention).as("保留期真源是媒体策略（DATETIME(6) 按 UTC 落库）")
                .isEqualTo(LocalDateTime.ofInstant(T0.plus(POLICY.retentionPeriod()), ZoneOffset.UTC));

        clock.advance(POLICY.retentionPeriod().minusSeconds(1));
        assertThat(media.reclaimExpired(10)).as("到期前一行都不许删").isZero();
        assertThat(rowCount(mediaId)).isEqualTo(1);
        assertThat(storage.deleted).isEmpty();

        clock.advance(Duration.ofSeconds(1));
        assertThat(media.reclaimExpired(10)).as("到期后物理删除（行 + 字节）").isEqualTo(1);
        assertThat(rowCount(mediaId)).isZero();
        assertThat(storage.deleted).as("字节删除必须拿到原 object_key").containsExactly(objectKey);
        assertThat(media.reclaimExpired(10)).as("第二轮幂等：候选已空").isZero();
    }

    @Test
    @DisplayName("同一媒体仍被另一条内容引用时不退休：排除的只是被删内容自己那一行")
    void stillReferencedByAnotherContentIsNotRetired() {
        PublicId mediaId = PublicId.random();
        PublicId deletedContentId = PublicId.random();
        PublicId otherContentId = PublicId.random();
        insertApproved(mediaId, PublicId.random(), "media/" + mediaId.value() + ".jpg");
        insertContentRef(deletedContentId, mediaId);
        insertContentRef(otherContentId, mediaId);

        adapter.retireAfterContentDeletion(TENANT, deletedContentId, List.of(refOf(mediaId)));

        assertThat(repository.findById(mediaId).orElseThrow().deletedAt())
                .as("还有别人在用这张图，退休必须返回 false 且一个字节都不动").isNull();
        assertThat(media.reclaimExpired(10)).isZero();
        assertThat(storage.deleted).isEmpty();
    }

    @Test
    @DisplayName("评论配图面也算活引用（九面 OR 链在真表上生效）")
    void commentReferenceBlocksRetirement() {
        PublicId mediaId = PublicId.random();
        PublicId contentId = PublicId.random();
        insertApproved(mediaId, PublicId.random(), "media/" + mediaId.value() + ".jpg");
        jdbc.update("INSERT INTO comment_media (comment_id, tenant_id, media_id, position) VALUES (?,?,?,0)",
                UuidBytes.toBytes(PublicId.random().uuid()), TENANT, UuidBytes.toBytes(mediaId.uuid()));

        adapter.retireAfterContentDeletion(TENANT, contentId, List.of(refOf(mediaId)));

        assertThat(repository.findById(mediaId).orElseThrow().deletedAt()).isNull();
        assertThat(media.reclaimExpired(10)).isZero();
    }

    private void insertApproved(PublicId mediaId, PublicId ownerId, String objectKey) {
        MediaObject object = MediaObject.fresh(mediaId, TENANT, ownerId, objectKey,
                MediaType.IMAGE_JPEG, 1024L, "aa".repeat(32), T0).approved(T0);
        assertThat(repository.insert(object)).isTrue();
    }

    private void insertContentRef(PublicId contentId, PublicId mediaId) {
        jdbc.update("INSERT INTO content_media (content_id, tenant_id, media_id, position) VALUES (?,?,?,0)",
                UuidBytes.toBytes(contentId.uuid()), TENANT, UuidBytes.toBytes(mediaId.uuid()));
    }

    private int rowCount(PublicId mediaId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM media_object WHERE id = ?", Integer.class,
                UuidBytes.toBytes(mediaId.uuid()));
        return count == null ? 0 : count;
    }

    private static MediaRef refOf(PublicId mediaId) {
        return new MediaRef(new MediaRef.PublicMediaId(mediaId.value()), MediaRef.Kind.IMAGE, 1024L, null);
    }

    /** 只替"字节进出对象存储"：本测试只关心 reclaim 有没有拿原 key 调 delete。 */
    static final class RecordingStorage implements BlobStorageGateway {

        final List<String> deleted = new CopyOnWriteArrayList<>();

        @Override
        public void put(String objectKey, byte[] payload) {
            throw new UnsupportedOperationException("真库 IT 不需要写字节");
        }

        @Override
        public byte[] readPrefix(String objectKey, int maxBytes) {
            throw new UnsupportedOperationException("真库 IT 不需要读字节");
        }

        @Override
        public boolean exists(String objectKey) {
            return false;
        }

        @Override
        public void delete(String objectKey) {
            deleted.add(objectKey);
        }

        @Override
        public SignedUrl sign(String objectKey, Instant expiresAt, String aclVersion) {
            throw new UnsupportedOperationException("真库 IT 不签发 URL");
        }

        @Override
        public Optional<MediaMetadata> stat(String objectKey) {
            return Optional.empty();
        }
    }
}
