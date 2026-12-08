package com.feige.v2.bootstrap.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.sql.DataSource;

import com.feige.v2.commerce.port.LegacyContentOverdueActionPort;
import com.feige.v2.content.domain.MediaRef;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.platform.JooqMediaObjectRepository;
import com.feige.v2.infrastructure.db.platform.JooqScheduleRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandEvidenceMedia;
import com.feige.v2.infrastructure.db.commerce.JooqErrandEvidenceRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderImageRetentionRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.storage.JooqMediaAccessAdapter;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.media.MediaObject;
import com.feige.v2.platform.media.MediaPolicy;
import com.feige.v2.platform.media.MediaType;
import com.feige.v2.commerce.domain.errand.ErrandEvidence;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStatus;
import com.feige.v2.platform.port.ScheduleRepository;
import com.feige.v2.platform.schedule.Course;
import com.feige.v2.platform.schedule.ScheduleApplicationService;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.platform.port.ContentAccessGateway;
import com.feige.v2.platform.port.DurableJobRepository;
import com.feige.v2.platform.port.MediaIdempotencyLog;
import com.feige.v2.platform.port.ModerationQueueRepository;
import com.feige.v2.platform.port.VirusScanGateway;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.SQLDialect;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
    private static DSLContext dsl;
    private static TimeProvider.MutableTimeProvider clock;
    private static RecordingStorage storage;
    private static MediaApplicationService media;
    private static JooqMediaAccessAdapter adapter;

    @BeforeAll
    void setUpDatabase() {
        DataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过（含 media 相关迁移）").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        dsl = DSL.using(dataSource, SQLDialect.MYSQL);
        repository = new JooqMediaObjectRepository(dsl);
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

    @BeforeEach
    void clearStorageObservations() {
        storage.deleted.clear();
        clock.set(T0);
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
        assertThat(media.reclaimExpired(10)).as("到期后至少物理删除本测试对象（行 + 字节）").isPositive();
        assertThat(rowCount(mediaId)).isZero();
        assertThat(storage.deleted).as("字节删除必须拿到原 object_key").contains(objectKey);
    }

    @Test
    @DisplayName("订单图片到期只释放快照引用；有效 hold 阻止释放，解除后写自动释放审计且媒体行保留")
    void orderImageReferenceReleaseRespectsHoldAndKeepsMediaObject() {
        PublicId orderId = PublicId.random();
        PublicId mediaId = PublicId.random();
        PublicId sellerId = PublicId.random();
        PublicId buyerId = PublicId.random();
        PublicId adminId = PublicId.random();
        insertApproved(mediaId, sellerId, "media/" + mediaId.value() + ".jpg");
        jdbc.update("INSERT INTO secondhand_order(id,tenant_id,listing_id,buyer_id,seller_id,order_no,item_title,amount_minor,"
                        + "order_state,payment_state,shipping_state,escrow_state,settlement_state,created_at,updated_at) "
                        + "VALUES(?,?,?,?,?,?, '留证图片测试',100,'COMPLETED','PAID','RECEIVED','RELEASED','SETTLED',?,?)",
                UuidBytes.toBytes(orderId.uuid()), TENANT, UuidBytes.toBytes(PublicId.random().uuid()),
                UuidBytes.toBytes(buyerId.uuid()), UuidBytes.toBytes(sellerId.uuid()), orderId.value(),
                java.sql.Timestamp.from(T0), java.sql.Timestamp.from(T0));
        jdbc.update("INSERT INTO secondhand_order_listing_snapshot "
                        + "(tenant_id,order_id,listing_version,description_ciphertext,condition_level,category,image_count,image_release_after) "
                        + "VALUES(?,?,1,?,'GOOD','BOOKS',1,?)",
                TENANT, UuidBytes.toBytes(orderId.uuid()), new byte[] {1},
                java.sql.Timestamp.from(T0.plus(Duration.ofDays(30))));
        jdbc.update("INSERT INTO secondhand_order_listing_snapshot_image(tenant_id,order_id,position,media_id) "
                        + "VALUES(?,?,0,?)", TENANT, UuidBytes.toBytes(orderId.uuid()),
                UuidBytes.toBytes(mediaId.uuid()));
        var retention = new JooqSecondhandOrderImageRetentionRepository(
                DSL.using(V2TestSchemas.dataSource(MYSQL), SQLDialect.MYSQL));

        assertThat(retention.applyHold(TENANT, orderId, com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort.HoldType.DISPUTE,
                "纠纷处理中", adminId, "hold-order-image-1", "a".repeat(64), T0).changed()).isTrue();
        assertThat(retention.releaseDueImageReferences(T0.plus(Duration.ofDays(31)), 100)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order_listing_snapshot_image WHERE tenant_id=? AND order_id=?",
                Integer.class, TENANT, UuidBytes.toBytes(orderId.uuid()))).isEqualTo(1);

        retention.releaseHold(TENANT, orderId, com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort.HoldType.DISPUTE,
                "纠纷已结案", adminId, "release-order-image-1", "b".repeat(64), T0.plusSeconds(1));
        assertThat(retention.releaseDueImageReferences(T0.plus(Duration.ofDays(31)), 100)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order_listing_snapshot_image WHERE tenant_id=? AND order_id=?",
                Integer.class, TENANT, UuidBytes.toBytes(orderId.uuid()))).isZero();
        assertThat(rowCount(mediaId)).as("worker 只移除订单引用，不删 media_object").isEqualTo(1);
        assertThat(retention.order(TENANT, orderId).orElseThrow().imagesReleasedAt()).isNotNull();
        assertThat(retention.holdAudit(TENANT, orderId)).extracting("action")
                .containsExactly("HOLD", "RELEASE", "AUTO_RELEASE");
    }

    @Test
    @DisplayName("hold 与到期 worker 并发时只能先保全或先释放，不产生已释放图片上的孤儿 hold")
    void orderImageHoldSerializesWithDueReferenceRelease() throws Exception {
        PublicId orderId = PublicId.random();
        PublicId mediaId = PublicId.random();
        PublicId sellerId = PublicId.random();
        PublicId buyerId = PublicId.random();
        PublicId adminId = PublicId.random();
        insertApproved(mediaId, sellerId, "media/" + mediaId.value() + ".jpg");
        jdbc.update("INSERT INTO secondhand_order(id,tenant_id,listing_id,buyer_id,seller_id,order_no,item_title,amount_minor,"
                        + "order_state,payment_state,shipping_state,escrow_state,settlement_state,created_at,updated_at) "
                        + "VALUES(?,?,?,?,?,?, '并发保全测试',100,'COMPLETED','PAID','RECEIVED','RELEASED','SETTLED',?,?)",
                UuidBytes.toBytes(orderId.uuid()), TENANT, UuidBytes.toBytes(PublicId.random().uuid()),
                UuidBytes.toBytes(buyerId.uuid()), UuidBytes.toBytes(sellerId.uuid()), orderId.value(),
                java.sql.Timestamp.from(T0), java.sql.Timestamp.from(T0));
        jdbc.update("INSERT INTO secondhand_order_listing_snapshot "
                        + "(tenant_id,order_id,listing_version,description_ciphertext,condition_level,category,image_count,image_release_after) "
                        + "VALUES(?,?,1,?,'GOOD','BOOKS',1,?)",
                TENANT, UuidBytes.toBytes(orderId.uuid()), new byte[] {1}, java.sql.Timestamp.from(T0));
        jdbc.update("INSERT INTO secondhand_order_listing_snapshot_image(tenant_id,order_id,position,media_id) "
                        + "VALUES(?,?,0,?)", TENANT, UuidBytes.toBytes(orderId.uuid()),
                UuidBytes.toBytes(mediaId.uuid()));
        var retention = new JooqSecondhandOrderImageRetentionRepository(dsl);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> hold = pool.submit(() -> {
                await(start);
                return dsl.transactionResult(configuration -> new JooqSecondhandOrderImageRetentionRepository(
                        DSL.using(configuration)).applyHold(TENANT, orderId,
                        com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort.HoldType.LEGAL,
                        "保全竞争测试", adminId, "race-order-image-hold", "c".repeat(64), T0));
            });
            Future<Integer> release = pool.submit(() -> {
                await(start);
                return retention.releaseDueImageReferences(T0.plusSeconds(1), 10);
            });
            start.countDown();
            hold.get(10, TimeUnit.SECONDS);
            release.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        var finalState = retention.order(TENANT, orderId).orElseThrow();
        int imageReferences = jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order_listing_snapshot_image "
                + "WHERE tenant_id=? AND order_id=?", Integer.class, TENANT, UuidBytes.toBytes(orderId.uuid()));
        if (finalState.imagesReleasedAt() == null) {
            assertThat(finalState.holds()).extracting("type").containsExactly(
                    com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort.HoldType.LEGAL);
            assertThat(imageReferences).isEqualTo(1);
        } else {
            assertThat(finalState.holds()).isEmpty();
            assertThat(imageReferences).isZero();
        }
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
    @DisplayName("仲裁案卷引用阻止媒体退休，案卷密文不可被直接扫描时依赖引用投影")
    void arbitrationEvidenceReferenceBlocksRetirement() {
        PublicId mediaId = PublicId.random();
        PublicId orderId = PublicId.random();
        String objectKey = "media/" + mediaId.value() + ".jpg";
        insertApproved(mediaId, PublicId.random(), objectKey);
        insertArbitrationEvidenceRef(orderId, mediaId);

        assertThat(media.retireAfterContentDeletion(TENANT, mediaId, PublicId.random())).isFalse();
        assertThat(repository.findById(mediaId).orElseThrow().deletedAt()).isNull();
        assertThat(storage.deleted).doesNotContain(objectKey);
    }

    @Test
    @DisplayName("商品申诉附件引用阻止媒体退休及回收候选认领")
    void secondhandAppealEvidenceBlocksRetirementAndReclaim() {
        PublicId mediaId = PublicId.random();
        PublicId appealId = PublicId.random();
        String objectKey = "media/" + mediaId.value() + ".jpg";
        insertApproved(mediaId, PublicId.random(), objectKey);
        jdbc.update("INSERT INTO secondhand_listing_appeal "
                        + "(id,tenant_id,listing_id,source_review_id,seller_id,submission_text,submitted_at) "
                        + "VALUES (?,?,?,?,?,?,?)",
                UuidBytes.toBytes(appealId.uuid()), TENANT, UuidBytes.toBytes(PublicId.random().uuid()),
                UuidBytes.toBytes(PublicId.random().uuid()), UuidBytes.toBytes(PublicId.random().uuid()),
                "补充商品符合规则的证明材料", java.sql.Timestamp.from(T0));
        jdbc.update("INSERT INTO secondhand_listing_appeal_media(tenant_id,appeal_id,media_id,position) "
                        + "VALUES (?,?,?,0)",
                TENANT, UuidBytes.toBytes(appealId.uuid()), UuidBytes.toBytes(mediaId.uuid()));

        assertThat(media.retireAfterContentDeletion(TENANT, mediaId, PublicId.random()))
                .as("申诉附件仍是存活引用").isFalse();
        var row = repository.findById(mediaId).orElseThrow();
        assertThat(repository.update(row.markedDeleted(T0, T0.plus(POLICY.retentionPeriod())), row.version())).isTrue();
        clock.advance(POLICY.retentionPeriod().plusSeconds(1));

        assertThat(repository.findReclaimable(clock.now(), 10)).extracting(MediaObject::id)
                .doesNotContain(mediaId);
        assertThat(repository.purge(mediaId, clock.now())).isZero();
        assertThat(media.reclaimExpired(10)).isZero();
        assertThat(rowCount(mediaId)).isEqualTo(1);
        assertThat(storage.deleted).doesNotContain(objectKey);
    }

    @Test
    @DisplayName("旧加密案卷尚未回填时，阻止同校媒体退休但不影响其他学校")
    void unindexedHistoricalArbitrationBlocksRetirement() {
        PublicId mediaId = PublicId.random();
        insertApproved(mediaId, PublicId.random(), "media/" + mediaId.value() + ".jpg");
        PublicId orderId = PublicId.random();
        jdbc.update("INSERT INTO secondhand_order_arbitration "
                        + "(order_id,tenant_id,arbitrations_ciphertext,updated_at) VALUES (?,?,?,?)",
                UuidBytes.toBytes(orderId.uuid()), TENANT, new byte[] {1, 2, 3},
                java.sql.Timestamp.from(T0));
        try {
            assertThat(media.retireAfterContentDeletion(TENANT, mediaId, PublicId.random())).isFalse();
            assertThat(repository.findById(mediaId).orElseThrow().deletedAt()).isNull();

            long otherTenant = TENANT + 1;
            PublicId unrelatedMediaId = PublicId.random();
            assertThat(repository.insert(MediaObject.fresh(unrelatedMediaId, otherTenant, PublicId.random(),
                    "media/" + unrelatedMediaId.value() + ".jpg", MediaType.IMAGE_JPEG, 1024L,
                    "bb".repeat(32), T0).approved(T0))).isTrue();
            assertThat(media.retireAfterContentDeletion(otherTenant, unrelatedMediaId, PublicId.random()))
                    .as("旧案卷只阻断所属学校，不影响其他学校的媒体生命周期").isTrue();
        } finally {
            jdbc.update("DELETE FROM secondhand_order_arbitration WHERE order_id=?",
                    UuidBytes.toBytes(orderId.uuid()));
        }
    }

    @Test
    @DisplayName("历史退休媒体补录仲裁引用后，扫描与直接认领均不得删除证据字节")
    void backfilledArbitrationReferenceBlocksReclaim() {
        PublicId mediaId = PublicId.random();
        String objectKey = "media/" + mediaId.value() + ".jpg";
        MediaObject retired = MediaObject.fresh(mediaId, TENANT, PublicId.random(), objectKey,
                MediaType.IMAGE_JPEG, 1024L, "aa".repeat(32), T0).approved(T0).markedDeleted(T0, T0);
        assertThat(repository.insert(retired)).isTrue();
        insertArbitrationEvidenceRef(PublicId.random(), mediaId);

        assertThat(repository.findReclaimable(T0, 100)).extracting(MediaObject::id).doesNotContain(mediaId);
        assertThat(media.reclaimRetired(mediaId)).isZero();
        assertThat(rowCount(mediaId)).isEqualTo(1);
        assertThat(storage.deleted).doesNotContain(objectKey);
    }

    @Test
    @DisplayName("匿名商品移出公开状态后自身 media_ids 不得阻止最后一张图片退休")
    void listingOwnCsvReferenceDoesNotBlockItsMediaRetirement() {
        PublicId mediaId = PublicId.random();
        PublicId listingId = PublicId.random();
        insertApproved(mediaId, PublicId.random(), "media/" + mediaId.value() + ".jpg");
        jdbc.update("INSERT INTO secondhand_listing(id,tenant_id,seller_id,title,price_minor,state,media_ids,created_at,updated_at) "
                        + "VALUES(?,?,?,'retired legacy listing',100,'REMOVED',?,?,?)",
                UuidBytes.toBytes(listingId.uuid()), TENANT,
                UuidBytes.toBytes(PublicId.random().uuid()), mediaId.value(),
                java.sql.Timestamp.from(T0), java.sql.Timestamp.from(T0));

        adapter.retireAfterContentDeletion(TENANT, listingId, List.of(refOf(mediaId)));

        assertThat(repository.findById(mediaId).orElseThrow().deletedAt())
                .as("只排除刚被处置的商品行，其余引用面仍继续参与安全判定")
                .isEqualTo(T0);
    }

    @Test
    @DisplayName("其他商品仍引用同一图片时不得退休共享媒体")
    void anotherListingReferenceBlocksRetirement() {
        PublicId mediaId = PublicId.random();
        PublicId deletedListingId = PublicId.random();
        PublicId otherListingId = PublicId.random();
        insertApproved(mediaId, PublicId.random(), "media/" + mediaId.value() + ".jpg");
        insertListingWithMedia(deletedListingId, mediaId);
        insertListingWithMedia(otherListingId, mediaId);

        adapter.retireAfterContentDeletion(TENANT, deletedListingId, List.of(refOf(mediaId)));

        assertThat(repository.findById(mediaId).orElseThrow().deletedAt())
                .as("被排除的只能是本次处置商品，另一件商品仍拥有该媒体引用")
                .isNull();
    }

    private void insertListingWithMedia(PublicId listingId, PublicId mediaId) {
        jdbc.update("INSERT INTO secondhand_listing(id,tenant_id,seller_id,title,price_minor,state,media_ids,created_at,updated_at) "
                        + "VALUES(?,?,?,'shared media listing',100,'REMOVED',?,?,?)",
                UuidBytes.toBytes(listingId.uuid()), TENANT,
                UuidBytes.toBytes(PublicId.random().uuid()), mediaId.value(),
                java.sql.Timestamp.from(T0), java.sql.Timestamp.from(T0));
    }

    @Test
    @DisplayName("评论配图面也算活引用（九面 OR 链在真表上生效）")
    void commentReferenceBlocksRetirement() {
        PublicId mediaId = PublicId.random();
        PublicId contentId = PublicId.random();
        PublicId ownerId = PublicId.random();
        insertApproved(mediaId, ownerId, "media/" + mediaId.value() + ".jpg");
        jdbc.update("INSERT INTO comment_media (comment_id, tenant_id, media_id, position) VALUES (?,?,?,0)",
                UuidBytes.toBytes(PublicId.random().uuid()), TENANT, UuidBytes.toBytes(mediaId.uuid()));

        adapter.retireAfterContentDeletion(TENANT, contentId, List.of(refOf(mediaId)));

        var owner = new com.feige.v2.contracts.tenant.ActiveTenant(ownerId, TENANT, TENANT,
                com.feige.v2.contracts.tenant.ActorRole.STUDENT, 1L, java.util.Set.of());
        assertThatThrownBy(() -> media.retire(owner, mediaId))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .extracting(error -> ((com.feige.v2.kernel.error.V2Exception) error).errorCode())
                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.CONFLICT);

        assertThat(repository.findById(mediaId).orElseThrow().deletedAt()).isNull();
        assertThat(media.reclaimExpired(10)).isZero();
    }

    @Test
    @DisplayName("被删除评论自己的 comment_media 引用不阻止其配图退休")
    void deletedCommentOwnMediaReferenceDoesNotBlockRetirement() {
        PublicId mediaId = PublicId.random();
        PublicId commentId = PublicId.random();
        insertApproved(mediaId, PublicId.random(), "media/" + mediaId.value() + ".jpg");
        jdbc.update("INSERT INTO comment_media (comment_id, tenant_id, media_id, position) VALUES (?,?,?,0)",
                UuidBytes.toBytes(commentId.uuid()), TENANT, UuidBytes.toBytes(mediaId.uuid()));

        adapter.retireAfterContentDeletion(TENANT, commentId, List.of(refOf(mediaId)));

        assertThat(repository.findById(mediaId).orElseThrow().deletedAt())
                .as("删除评论对应的媒体关联行仍保留时，退休判定要排除该评论自身")
                .isEqualTo(T0);
    }

    @Test
    @DisplayName("已退休媒体被评论审计引用时不得物理回收")
    void retiredMediaWithCommentAuditReferenceIsNotPurged() {
        PublicId mediaId = PublicId.random();
        PublicId contentId = PublicId.random();
        PublicId commentId = PublicId.random();
        String objectKey = "media/" + mediaId.value() + ".jpg";
        insertApproved(mediaId, PublicId.random(), objectKey);
        insertContentRef(contentId, mediaId);
        adapter.retireAfterContentDeletion(TENANT, contentId, List.of(refOf(mediaId)));
        assertThat(repository.findById(mediaId).orElseThrow().deletedAt()).isEqualTo(T0);

        jdbc.update("INSERT INTO comment_media(comment_id,tenant_id,media_id,position) VALUES(?,?,?,0)",
                UuidBytes.toBytes(commentId.uuid()), TENANT, UuidBytes.toBytes(mediaId.uuid()));
        clock.advance(POLICY.retentionPeriod().plusSeconds(1));

        assertThat(media.reclaimRetired(mediaId)).isZero();
        assertThat(rowCount(mediaId)).isEqualTo(1);
        assertThat(storage.deleted).doesNotContain(objectKey);
    }

    @Test
    void archivedAgreementImageCannotBeClaimedOrPurgedAfterRetirement() {
        PublicId mediaId = PublicId.random();
        PublicId token = PublicId.random();
        String objectKey = "media/rule-" + mediaId.value() + ".jpg";
        Instant retiredAt = T0.minus(Duration.ofDays(365));
        insertApproved(mediaId, PublicId.random(), objectKey);
        byte[] mediaKey = UuidBytes.toBytes(mediaId.uuid());
        jdbc.update("INSERT INTO agreement_revision_image (revision_id, media_id, sha256) "
                        + "SELECT id, ?, ? FROM agreement_revision WHERE doc_key = 'TRADING_RULES' LIMIT 1",
                mediaKey, "aa".repeat(32));
        jdbc.update("UPDATE media_object SET deleted_at = ?, retention_until = ?, delete_lease_token = ? "
                        + "WHERE id = ?", java.sql.Timestamp.from(retiredAt), java.sql.Timestamp.from(retiredAt),
                UuidBytes.toBytes(token.uuid()), mediaKey);
        try {
            org.assertj.core.api.SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(repository.findReclaimable(T0, 100)).extracting(MediaObject::id)
                        .doesNotContain(mediaId);
                softly.assertThat(repository.claimDeletion(mediaId, T0, T0.plusSeconds(60), null, token))
                        .isFalse();
                softly.assertThat(repository.completeDeletion(mediaId, token, T0, null)).isFalse();
                softly.assertThat(repository.purge(mediaId, T0)).isZero();
                softly.assertThat(media.reclaimRetired(mediaId)).isZero();
                softly.assertThat(storage.deleted).doesNotContain(objectKey);
            });
        } finally {
            jdbc.update("DELETE FROM agreement_revision_image WHERE media_id = ?", mediaKey);
            jdbc.update("DELETE FROM media_object WHERE id = ?", mediaKey);
        }
    }

    @Test
    @DisplayName("评论审计媒体不占回收批次名额，后续到期媒体仍可回收")
    void commentAuditReferenceDoesNotStarveReclaimBatch() {
        Instant firstAt = T0.minus(Duration.ofDays(365));
        Instant secondAt = firstAt.plusSeconds(1);
        PublicId protectedId = PublicId.random();
        PublicId reclaimableId = PublicId.random();
        String protectedKey = "media/" + protectedId.value() + ".jpg";
        String reclaimableKey = "media/" + reclaimableId.value() + ".jpg";
        MediaObject protectedObject = MediaObject.fresh(protectedId, TENANT, PublicId.random(), protectedKey,
                MediaType.IMAGE_JPEG, 1024L, "aa".repeat(32), firstAt).approved(firstAt)
                .markedDeleted(firstAt, firstAt.plus(POLICY.retentionPeriod()));
        MediaObject reclaimableObject = MediaObject.fresh(reclaimableId, TENANT, PublicId.random(), reclaimableKey,
                MediaType.IMAGE_JPEG, 1024L, "bb".repeat(32), secondAt).approved(secondAt)
                .markedDeleted(secondAt, secondAt.plus(POLICY.retentionPeriod()));
        assertThat(repository.insert(protectedObject)).isTrue();
        assertThat(repository.insert(reclaimableObject)).isTrue();
        jdbc.update("INSERT INTO comment_media(comment_id,tenant_id,media_id,position) VALUES(?,?,?,0)",
                UuidBytes.toBytes(PublicId.random().uuid()), TENANT, UuidBytes.toBytes(protectedId.uuid()));

        assertThat(media.reclaimExpired(1)).isEqualTo(1);
        assertThat(rowCount(protectedId)).isEqualTo(1);
        assertThat(rowCount(reclaimableId)).isZero();
        assertThat(storage.deleted).contains(reclaimableKey).doesNotContain(protectedKey);
    }

    @Test
    @DisplayName("评论挂载事务持有媒体锁时，内容退休不得越过未提交引用")
    void commentAttachmentBlocksConcurrentRetirement() throws Exception {
        PublicId mediaId = PublicId.random();
        PublicId ownerId = PublicId.random();
        insertApproved(mediaId, ownerId, "media/" + mediaId.value() + ".jpg");
        try (var attachment = java.sql.DriverManager.getConnection(
                    MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var retirement = java.sql.DriverManager.getConnection(
                    MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            attachment.setAutoCommit(false);
            retirement.setAutoCommit(false);
            try {
                retirement.createStatement().execute("SET SESSION innodb_lock_wait_timeout=1");
                var attachable = new JooqMediaAccessAdapter(DSL.using(attachment, SQLDialect.MYSQL));
                assertThat(attachable.requireForumImages(TENANT, ownerId, List.of(mediaId))).hasSize(1);

                var retiringMedia = new MediaApplicationService(
                        new JooqMediaObjectRepository(DSL.using(retirement, SQLDialect.MYSQL)), storage,
                        mock(VirusScanGateway.class), mock(ModerationQueueRepository.class),
                        mock(DurableJobRepository.class), mock(ContentAccessGateway.class),
                        POLICY, clock, mock(MediaIdempotencyLog.class));
                assertThatThrownBy(() -> retiringMedia.retireAfterContentDeletion(
                        TENANT, mediaId, PublicId.random()))
                        .hasMessageContaining("Lock wait timeout exceeded");
                retirement.rollback();

                try (var insert = attachment.prepareStatement(
                        "INSERT INTO comment_media(comment_id,tenant_id,media_id,position) VALUES(?,?,?,0)")) {
                    insert.setBytes(1, UuidBytes.toBytes(PublicId.random().uuid()));
                    insert.setLong(2, TENANT);
                    insert.setBytes(3, UuidBytes.toBytes(mediaId.uuid()));
                    insert.executeUpdate();
                }
                attachment.commit();
                assertThat(repository.findById(mediaId).orElseThrow().deletedAt()).isNull();
                assertThat(media.retireAfterContentDeletion(TENANT, mediaId, PublicId.random()))
                        .as("已提交的评论引用必须阻止退休")
                        .isFalse();
            } finally {
                attachment.rollback();
                retirement.rollback();
            }
        }
    }

    @Test
    @DisplayName("内容退休持有媒体锁检查引用时，新评论挂载不得插入竞争窗口")
    void retirementLocksMediaBeforeCheckingReferences() throws Exception {
        PublicId mediaId = PublicId.random();
        PublicId ownerId = PublicId.random();
        insertApproved(mediaId, ownerId, "media/" + mediaId.value() + ".jpg");
        try (var retirement = java.sql.DriverManager.getConnection(
                    MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var attachment = java.sql.DriverManager.getConnection(
                    MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            retirement.setAutoCommit(false);
            attachment.setAutoCommit(false);
            try {
                attachment.createStatement().execute("SET SESSION innodb_lock_wait_timeout=1");
                var attachable = new JooqMediaAccessAdapter(DSL.using(attachment, SQLDialect.MYSQL));
                var realRepository = new JooqMediaObjectRepository(DSL.using(retirement, SQLDialect.MYSQL));
                var checkedRepository = (com.feige.v2.platform.port.MediaObjectRepository)
                        java.lang.reflect.Proxy.newProxyInstance(
                                getClass().getClassLoader(),
                                new Class<?>[]{com.feige.v2.platform.port.MediaObjectRepository.class},
                                (proxy, method, args) -> {
                                    if (method.getName().equals("hasLiveReferences")) {
                                        assertThatThrownBy(() -> attachable.requireForumImages(
                                                TENANT, ownerId, List.of(mediaId)))
                                                .hasMessageContaining("Lock wait timeout exceeded");
                                        attachment.rollback();
                                    }
                                    try {
                                        return method.invoke(realRepository, args);
                                    } catch (java.lang.reflect.InvocationTargetException failure) {
                                        throw failure.getCause();
                                    }
                                });
                var retiringMedia = new MediaApplicationService(checkedRepository, storage,
                        mock(VirusScanGateway.class), mock(ModerationQueueRepository.class),
                        mock(DurableJobRepository.class), mock(ContentAccessGateway.class),
                        POLICY, clock, mock(MediaIdempotencyLog.class));

                assertThat(retiringMedia.retireAfterContentDeletion(TENANT, mediaId, PublicId.random()))
                        .isTrue();
                retirement.commit();
                assertThat(repository.findById(mediaId).orElseThrow().deletedAt()).isEqualTo(T0);
            } finally {
                retirement.rollback();
                attachment.rollback();
            }
        }
    }

    @Test
    @DisplayName("二手商品先持媒体锁并提交图片引用，退休须等待且不得留下悬空图片")
    void secondhandAttachmentBeforeRetirementKeepsMediaUsable() throws Exception {
        PublicId mediaId = PublicId.random();
        PublicId sellerId = PublicId.random();
        PublicId listingId = PublicId.random();
        insertApproved(mediaId, sellerId, "media/" + mediaId.value() + ".jpg");
        try (var attachment = java.sql.DriverManager.getConnection(
                    MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var retirement = java.sql.DriverManager.getConnection(
                    MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            attachment.setAutoCommit(false);
            retirement.setAutoCommit(false);
            try {
                retirement.createStatement().execute("SET SESSION innodb_lock_wait_timeout=1");
                var attachable = new JooqMediaAccessAdapter(DSL.using(attachment, SQLDialect.MYSQL));
                assertThat(attachable.requireAttachableImages(TENANT, sellerId, List.of(mediaId))).hasSize(1);
                try (var insert = attachment.prepareStatement(
                        "INSERT INTO secondhand_listing(id,tenant_id,seller_id,title,price_minor,state,media_ids,created_at,updated_at) "
                                + "VALUES(?,?,?,'concurrent listing',100,'ON_SALE',?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))")) {
                    insert.setBytes(1, UuidBytes.toBytes(listingId.uuid()));
                    insert.setLong(2, TENANT);
                    insert.setBytes(3, UuidBytes.toBytes(sellerId.uuid()));
                    insert.setString(4, mediaId.value());
                    insert.executeUpdate();
                }
                var retiringMedia = new MediaApplicationService(
                        new JooqMediaObjectRepository(DSL.using(retirement, SQLDialect.MYSQL)), storage,
                        mock(VirusScanGateway.class), mock(ModerationQueueRepository.class),
                        mock(DurableJobRepository.class), mock(ContentAccessGateway.class),
                        POLICY, clock, mock(MediaIdempotencyLog.class));
                assertThatThrownBy(() -> retiringMedia.retireAfterContentDeletion(
                        TENANT, mediaId, PublicId.random()))
                        .hasMessageContaining("Lock wait timeout exceeded");
                retirement.rollback();
                attachment.commit();

                assertThat(media.retireAfterContentDeletion(TENANT, mediaId, PublicId.random()))
                        .as("商品引用已提交，退休复核必须看见它").isFalse();
                assertThat(repository.findById(mediaId).orElseThrow().deletedAt()).isNull();
            } finally {
                attachment.rollback();
                retirement.rollback();
            }
        }
    }

    @Test
    @DisplayName("媒体先持退休锁并提交墓碑，二手商品图片挂载须等待且随后拒绝")
    void retirementBeforeSecondhandAttachmentRejectsMedia() throws Exception {
        PublicId mediaId = PublicId.random();
        PublicId sellerId = PublicId.random();
        insertApproved(mediaId, sellerId, "media/" + mediaId.value() + ".jpg");
        try (var retirement = java.sql.DriverManager.getConnection(
                    MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var attachment = java.sql.DriverManager.getConnection(
                    MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            retirement.setAutoCommit(false);
            attachment.setAutoCommit(false);
            try {
                attachment.createStatement().execute("SET SESSION innodb_lock_wait_timeout=1");
                var retiringMedia = new MediaApplicationService(
                        new JooqMediaObjectRepository(DSL.using(retirement, SQLDialect.MYSQL)), storage,
                        mock(VirusScanGateway.class), mock(ModerationQueueRepository.class),
                        mock(DurableJobRepository.class), mock(ContentAccessGateway.class),
                        POLICY, clock, mock(MediaIdempotencyLog.class));
                assertThat(retiringMedia.retireAfterContentDeletion(TENANT, mediaId, PublicId.random()))
                        .isTrue();
                var attachable = new JooqMediaAccessAdapter(DSL.using(attachment, SQLDialect.MYSQL));
                assertThatThrownBy(() -> attachable.requireAttachableImages(TENANT, sellerId, List.of(mediaId)))
                        .hasMessageContaining("Lock wait timeout exceeded");
                attachment.rollback();
                retirement.commit();

                assertThatThrownBy(() -> attachable.requireAttachableImages(TENANT, sellerId, List.of(mediaId)))
                        .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                        .extracting(error -> ((com.feige.v2.kernel.error.V2Exception) error).errorCode())
                        .isEqualTo(com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED);
                assertThat(repository.findById(mediaId).orElseThrow().deletedAt()).isEqualTo(T0);
            } finally {
                retirement.rollback();
                attachment.rollback();
            }
        }
    }

    @Test
    @DisplayName("二手商品挂载拒绝跨校、非所有者及尚未审核通过的媒体")
    void secondhandAttachmentRejectsForeignAndUnapprovedMedia() {
        PublicId ownerId = PublicId.random();
        PublicId approvedMediaId = PublicId.random();
        insertApproved(approvedMediaId, ownerId, "media/secondhand-owner-" + approvedMediaId.value() + ".jpg");

        assertThatThrownBy(() -> adapter.requireAttachableImages(TENANT + 1, ownerId, List.of(approvedMediaId)))
                .as("媒体在另一学校租户下不可见")
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .extracting(error -> ((com.feige.v2.kernel.error.V2Exception) error).errorCode())
                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> adapter.requireAttachableImages(TENANT, PublicId.random(), List.of(approvedMediaId)))
                .as("媒体仅可由上传者本人挂载")
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .extracting(error -> ((com.feige.v2.kernel.error.V2Exception) error).errorCode())
                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED);

        PublicId pendingMediaId = PublicId.random();
        MediaObject pending = MediaObject.fresh(pendingMediaId, TENANT, ownerId,
                "media/secondhand-pending-" + pendingMediaId.value() + ".jpg",
                MediaType.IMAGE_JPEG, 1024L, "bb".repeat(32), T0);
        assertThat(repository.insert(pending)).isTrue();

        assertThatThrownBy(() -> adapter.requireAttachableImages(TENANT, ownerId, List.of(pendingMediaId)))
                .as("待审核媒体不可用于公开商品")
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .extracting(error -> ((com.feige.v2.kernel.error.V2Exception) error).errorCode())
                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("课程资料挂载持有媒体锁直到引用写入，退休不能越过未提交的资料")
    void courseMaterialAttachmentBlocksConcurrentRetirement() throws Exception {
        PublicId mediaId = PublicId.random();
        PublicId uploader = PublicId.random();
        PublicId courseId = PublicId.random();
        insertApproved(mediaId, uploader, "media/" + mediaId.value() + ".pdf");
        var dsl = V2TestSchemas.transactionalDsl(V2TestSchemas.dataSource(MYSQL));
        var scheduleRepository = new JooqScheduleRepository(dsl, new AesGcmCipher(new byte[32]));
        assertThat(scheduleRepository.insertCourse(Course.imported(courseId, TENANT,
                "MEDIA-" + courseId.value(), "Media test course", null, null, null, T0))).isTrue();
        var work = new JooqUnitOfWork(dsl);
        var transactionalMedia = new MediaApplicationService(
                new JooqMediaObjectRepository(dsl), storage,
                mock(VirusScanGateway.class), mock(ModerationQueueRepository.class),
                mock(DurableJobRepository.class), mock(ContentAccessGateway.class),
                POLICY, clock, mock(MediaIdempotencyLog.class), work);
        ScheduleRepository checkedSchedule = (ScheduleRepository) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{ScheduleRepository.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("insertMaterial")) {
                        try (var retirement = java.sql.DriverManager.getConnection(
                                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
                            retirement.createStatement().execute("SET SESSION innodb_lock_wait_timeout=1");
                            var retiringMedia = new MediaApplicationService(
                                    new JooqMediaObjectRepository(DSL.using(retirement, SQLDialect.MYSQL)), storage,
                                    mock(VirusScanGateway.class), mock(ModerationQueueRepository.class),
                                    mock(DurableJobRepository.class), mock(ContentAccessGateway.class),
                                    POLICY, clock, mock(MediaIdempotencyLog.class));
                            assertThatThrownBy(() -> retiringMedia.retireAfterContentDeletion(
                                    TENANT, mediaId, PublicId.random()))
                                    .hasMessageContaining("Lock wait timeout exceeded");
                        }
                    }
                    try {
                        return method.invoke(scheduleRepository, args);
                    } catch (java.lang.reflect.InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
        var service = new ScheduleApplicationService(checkedSchedule, transactionalMedia, clock, work);
        var tenant = new ActiveTenant(uploader, TENANT, TENANT, ActorRole.STUDENT, 1L, java.util.Set.of());

        assertThat(service.attachMaterial(tenant, courseId, mediaId, "Course handout").mediaId())
                .isEqualTo(mediaId);
        assertThat(media.retireAfterContentDeletion(TENANT, mediaId, PublicId.random()))
                .as("资料引用提交后，媒体不可退休").isFalse();
        assertThat(repository.findById(mediaId).orElseThrow().deletedAt()).isNull();
    }

    @ParameterizedTest
    @EnumSource(value = LegacyContentOverdueActionPort.ContentFamily.class,
            names = {"FORUM_COMMENT", "SECONDHAND_COMMENT"})
    @DisplayName("逾期评论软删保留审计配图：审计失败回滚评论，同请求重试不退休或清除媒体")
    void overdueCommentSoftDeletionPreservesAuditMedia(
            LegacyContentOverdueActionPort.ContentFamily family) throws Exception {
        PublicId mediaId = PublicId.random();
        PublicId commentId = PublicId.random();
        PublicId author = PublicId.random();
        boolean forum = family == LegacyContentOverdueActionPort.ContentFamily.FORUM_COMMENT;
        String commentTable = forum ? "content_comment" : "secondhand_listing_comment";
        String parentColumn = forum ? "content_id" : "listing_id";
        insertApproved(mediaId, author, "media/" + mediaId.value() + ".jpg");
        long initialMediaVersion = repository.findById(mediaId).orElseThrow().version();
        jdbc.update("INSERT INTO " + commentTable + " (id,tenant_id," + parentColumn
                        + ",author_id,body_ciphertext,anonymous,state,created_at"
                        + (forum ? ",author_verification,policy_version,version" : "")
                        + ") VALUES(?,?,?,?,?,1,'POLICY_HIDDEN',?"
                        + (forum ? ",'VERIFIED',1,1" : "") + ")",
                UuidBytes.toBytes(commentId.uuid()), TENANT, UuidBytes.toBytes(PublicId.random().uuid()),
                UuidBytes.toBytes(author.uuid()), new byte[]{1}, java.sql.Timestamp.from(T0));
        jdbc.update("INSERT INTO comment_media(comment_id,tenant_id,media_id,position) VALUES(?,?,?,0)",
                UuidBytes.toBytes(commentId.uuid()), TENANT, UuidBytes.toBytes(mediaId.uuid()));
        try (var connection = java.sql.DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            var dsl = DSL.using(connection, SQLDialect.MYSQL);
            var unitOfWork = new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl);
            var transactionalMedia = new JooqMediaObjectRepository(dsl);
            var service = new MediaApplicationService(transactionalMedia, storage,
                    mock(VirusScanGateway.class), mock(ModerationQueueRepository.class),
                    mock(DurableJobRepository.class), mock(ContentAccessGateway.class),
                    POLICY, clock, mock(MediaIdempotencyLog.class));
            var request = new LegacyContentOverdueActionPort.Request(family, TENANT, commentId,
                    T0.minus(Duration.ofDays(31)), T0.minus(Duration.ofDays(1)), T0, PublicId.random(), 7);
            var pins = mock(com.feige.v2.social.port.CommentPinLifecyclePort.class);
            var failed = new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueActionAdapter(
                    dsl, unitOfWork, audit -> {
                        throw new IllegalStateException("audit unavailable after comment deletion");
                    }, pins, com.feige.v2.kernel.growth.GrowthEventPort.NOOP);
            assertThatThrownBy(() -> failed.apply(request)).isInstanceOf(IllegalStateException.class)
                    .hasMessage("audit unavailable after comment deletion");
            var unchanged = repository.findById(mediaId).orElseThrow();
            assertThat(unchanged.deletedAt()).isNull();
            assertThat(unchanged.version()).isEqualTo(initialMediaVersion);
            assertThat(jdbc.queryForObject("SELECT retention_until FROM media_object WHERE id=?",
                    LocalDateTime.class, UuidBytes.toBytes(mediaId.uuid()))).isNull();
            assertThat(jdbc.queryForObject("SELECT state FROM " + commentTable + " WHERE id=?", String.class,
                    UuidBytes.toBytes(commentId.uuid()))).isEqualTo("POLICY_HIDDEN");
            assertThat(jdbc.queryForObject("SELECT deleted_at FROM " + commentTable + " WHERE id=?",
                    LocalDateTime.class, UuidBytes.toBytes(commentId.uuid()))).isNull();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM legacy_content_overdue_audit "
                            + "WHERE tenant_id=? AND content_id=?", Integer.class, TENANT,
                    UuidBytes.toBytes(commentId.uuid()))).isZero();
            var action = new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueActionAdapter(
                    dsl, unitOfWork,
                    new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueAuditRepository(dsl),
                    pins, com.feige.v2.kernel.growth.GrowthEventPort.NOOP);
            assertThat(action.apply(request)).isTrue();
            assertThat(action.apply(request)).isFalse();
            var retained = repository.findById(mediaId).orElseThrow();
            assertThat(retained.deletedAt()).as("软删评论必须与正文一起保留审计配图").isNull();
            assertThat(retained.version()).isEqualTo(initialMediaVersion);
            assertThat(jdbc.queryForObject("SELECT retention_until FROM media_object WHERE id=?",
                    LocalDateTime.class, UuidBytes.toBytes(mediaId.uuid()))).isNull();
            assertThat(transactionalMedia.hasLiveReferences(mediaId, null)).isTrue();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM comment_media "
                            + "WHERE tenant_id=? AND comment_id=? AND media_id=?", Integer.class, TENANT,
                    UuidBytes.toBytes(commentId.uuid()), UuidBytes.toBytes(mediaId.uuid()))).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT state FROM " + commentTable + " WHERE id=?", String.class,
                    UuidBytes.toBytes(commentId.uuid()))).isEqualTo("DELETED");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM legacy_content_overdue_audit "
                            + "WHERE tenant_id=? AND content_id=?", Integer.class, TENANT,
                    UuidBytes.toBytes(commentId.uuid()))).isEqualTo(1);
            clock.advance(POLICY.retentionPeriod().plusSeconds(1));
            assertThat(service.reclaimRetired(mediaId)).as("通用保留期届满不能销毁仍用于评论审计的配图")
                    .isZero();
            assertThat(rowCount(mediaId)).isEqualTo(1);
            assertThat(repository.findById(mediaId).orElseThrow().deletedAt()).isNull();
            assertThat(storage.deleted).as("软删除不删除对象存储字节").isEmpty();
        } finally {
            // Remove only this fixture's reclaim candidates; other tests move the shared clock forward.
            jdbc.update("DELETE FROM comment_media WHERE tenant_id=? AND comment_id=?",
                    TENANT, UuidBytes.toBytes(commentId.uuid()));
            jdbc.update("DELETE FROM " + commentTable + " WHERE tenant_id=? AND id=?",
                    TENANT, UuidBytes.toBytes(commentId.uuid()));
            jdbc.update("DELETE FROM media_object WHERE tenant_id=? AND id=?",
                    TENANT, UuidBytes.toBytes(mediaId.uuid()));
        }
    }

    @Test
    @DisplayName("逻辑键唯一且物理键分代，旧行回收后可登记同内容新对象")
    void logicalDedupeAndPhysicalGenerationSurviveRealMigration() {
        String logicalKey = "media/generation-check-" + PublicId.random().value() + ".jpg";
        PublicId oldId = PublicId.random();
        MediaObject old = MediaObject.fresh(oldId, TENANT, PublicId.random(), logicalKey,
                MediaType.IMAGE_JPEG, 1024L, "bb".repeat(32), T0).markedDeleted(T0, T0);
        assertThat(repository.insert(old)).isTrue();
        assertThat(repository.findByLogicalKey(logicalKey)).contains(old);

        PublicId newId = PublicId.random();
        MediaObject replacement = MediaObject.fresh(newId, TENANT, PublicId.random(),
                MediaObject.generationKey(logicalKey, newId), MediaType.IMAGE_JPEG,
                1024L, "bb".repeat(32), T0);
        assertThat(repository.insert(replacement)).as("回收期内逻辑键仍占用").isFalse();
        assertThat(media.reclaimExpired(10)).isEqualTo(1);
        assertThat(repository.insert(replacement)).isTrue();
        assertThat(repository.findByLogicalKey(logicalKey)).contains(replacement);
        assertThat(replacement.objectKey()).isNotEqualTo(old.objectKey());
    }

    @Test
    @DisplayName("孤儿认领推进版本并锁定上传，迟到完成不能激活已删对象")
    void orphanClaimFencesLateCompletion() {
        PublicId mediaId = PublicId.random();
        PublicId token = PublicId.random();
        Instant sweepAt = T0.plus(Duration.ofDays(2));
        MediaObject pending = MediaObject.pendingUpload(mediaId, TENANT, PublicId.random(),
                "media/orphan-" + mediaId.value() + ".jpg", MediaType.IMAGE_JPEG,
                1024L, "cc".repeat(32), false, T0);
        assertThat(repository.insert(pending)).isTrue();
        assertThat(repository.findOrphaned(sweepAt.minus(Duration.ofHours(24)), 10)).contains(pending);
        assertThat(repository.claimDeletion(mediaId, sweepAt, sweepAt.plus(Duration.ofMinutes(5)),
                sweepAt.minus(Duration.ofHours(24)), token)).isTrue();
        assertThat(repository.update(pending.uploadedClean(MediaType.IMAGE_JPEG), pending.version()))
                .as("认领推进版本，先读到旧行的完成回调不能覆盖墓碑").isFalse();

        assertThat(repository.findOrphaned(sweepAt.minus(Duration.ofHours(24)), 10))
                .extracting(MediaObject::id)
                .as("完成上传的旧行不再挤占孤儿扫描批次").doesNotContain(mediaId);
        assertThat(repository.findById(mediaId).orElseThrow().deleted()).isTrue();
        assertThat(repository.completeDeletion(mediaId, token, sweepAt,
                sweepAt.minus(Duration.ofHours(24)))).isTrue();
        assertThat(repository.findById(mediaId)).isEmpty();
    }

    @Test
    @DisplayName("跑腿证据挂载与媒体退休按同一媒体行串行化")
    void errandEvidenceAttachmentFencesConcurrentMediaRetirement() throws Exception {
        PublicId mediaId = PublicId.random();
        PublicId ownerId = PublicId.random();
        PublicId orderId = PublicId.random();
        String objectKey = "media/errand-race-" + mediaId.value() + ".jpg";
        insertApproved(mediaId, ownerId, objectKey);

        DataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        CountDownLatch mediaValidated = new CountDownLatch(1);
        CountDownLatch allowEvidenceInsert = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> evidenceWrite = executor.submit(() -> DSL.using(dataSource, SQLDialect.MYSQL)
                    .transactionResult(configuration -> {
                        DSLContext tx = DSL.using(configuration);
                        JooqErrandEvidenceMedia evidenceMedia = new JooqErrandEvidenceMedia(tx);
                        var facts = evidenceMedia.requireUsableEvidence(TENANT, mediaId, ownerId);
                        mediaValidated.countDown();
                        await(allowEvidenceInsert);
                        boolean inserted = new JooqErrandEvidenceRepository(tx).insert(new ErrandEvidence(
                                PublicId.random(), TENANT, orderId, ErrandEvidenceStage.PICKUP, mediaId, ownerId,
                                null, facts.sha256(), ErrandEvidenceStatus.ACCEPTED, null,
                                ErrandEvidence.VISIBILITY_PARTICIPANTS, T0.plus(Duration.ofDays(7)), 1, T0, T0));
                        if (!inserted) throw new AssertionError("跑腿证据未落库");
                        return null;
                    }));

            assertThat(mediaValidated.await(5, TimeUnit.SECONDS)).isTrue();
            Future<Boolean> retirement = executor.submit(() -> DSL.using(dataSource, SQLDialect.MYSQL)
                    .transactionResult(configuration -> mediaService(new JooqMediaObjectRepository(
                            DSL.using(configuration))).retireAfterContentDeletion(TENANT, mediaId, PublicId.random())));

            boolean retiredBeforeEvidenceWrite = false;
            try {
                retiredBeforeEvidenceWrite = retirement.get(250, TimeUnit.MILLISECONDS);
            } catch (TimeoutException expectedWhileTheMediaRowIsLocked) {
                // The evidence transaction owns the media row lock until its reference commits.
            }
            allowEvidenceInsert.countDown();
            evidenceWrite.get(5, TimeUnit.SECONDS);
            boolean retired = retirement.get(5, TimeUnit.SECONDS);

            assertThat(retiredBeforeEvidenceWrite)
                    .as("退休操作必须等待证据引用事务结束")
                    .isFalse();
            assertThat(retired).as("提交后的跑腿证据引用应阻止媒体退休").isFalse();
            assertThat(repository.findById(mediaId).orElseThrow().deleted()).isFalse();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM errand_evidence WHERE media_id = ?",
                    Integer.class, UuidBytes.toBytes(mediaId.uuid()))).isEqualTo(1);
            assertThat(storage.deleted).doesNotContain(objectKey);
        } finally {
            allowEvidenceInsert.countDown();
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
            jdbc.update("DELETE FROM errand_evidence WHERE media_id = ?", UuidBytes.toBytes(mediaId.uuid()));
            jdbc.update("DELETE FROM media_object WHERE id = ?", UuidBytes.toBytes(mediaId.uuid()));
        }
    }

    private MediaApplicationService mediaService(JooqMediaObjectRepository mediaRepository) {
        return new MediaApplicationService(mediaRepository, storage,
                mock(VirusScanGateway.class), mock(ModerationQueueRepository.class),
                mock(DurableJobRepository.class), mock(ContentAccessGateway.class),
                POLICY, clock, mock(MediaIdempotencyLog.class));
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new AssertionError("等待并发测试闸门超时");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("并发测试被中断", interrupted);
        }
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

    private void insertArbitrationEvidenceRef(PublicId orderId, PublicId mediaId) {
        jdbc.update("INSERT INTO secondhand_arbitration_evidence_media "
                        + "(tenant_id,order_id,evidence_id,media_id,created_at) VALUES (?,?,?,?,?)",
                TENANT, UuidBytes.toBytes(orderId.uuid()), UuidBytes.toBytes(PublicId.random().uuid()),
                UuidBytes.toBytes(mediaId.uuid()), java.sql.Timestamp.from(T0));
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
