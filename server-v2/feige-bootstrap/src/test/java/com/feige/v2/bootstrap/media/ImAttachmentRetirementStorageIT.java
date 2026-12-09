package com.feige.v2.bootstrap.media;

import static com.feige.v2.infrastructure.db.UuidBytes.toBytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

import com.feige.v2.bootstrap.event.ImAttachmentRetirementWorker;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.platform.JooqMediaObjectRepository;
import com.feige.v2.infrastructure.db.social.JooqImRetentionPort;
import com.feige.v2.infrastructure.http.JdkHttpTransport;
import com.feige.v2.infrastructure.storage.S3BlobStorageAdapter;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.media.MediaObject;
import com.feige.v2.platform.media.MediaPolicy;
import com.feige.v2.platform.media.MediaType;
import com.feige.v2.platform.port.ContentAccessGateway;
import com.feige.v2.platform.port.DurableJobRepository;
import com.feige.v2.platform.port.MediaIdempotencyLog;
import com.feige.v2.platform.port.ModerationQueueRepository;
import com.feige.v2.platform.port.VirusScanGateway;
import com.feige.v2.social.port.ImRetentionPort.Scope;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class ImAttachmentRetirementStorageIT {
    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
    @Container
    static final GenericContainer<?> MINIO = new GenericContainer<>("minio/minio:RELEASE.2025-09-07T16-13-09Z")
            .withCommand("server /data").withExposedPorts(9000).waitingFor(Wait.forHttp("/minio/health/live"));

    private static final long TENANT = 8091L;

    @Test
    void finalMessageReleasesRowAndBytesAndDeferredSiblingTaskFinishesOnReplay() throws Exception {
        var source = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(source)).isPositive();
        var jdbc = new JdbcTemplate(source);
        var dsl = V2TestSchemas.transactionalDsl(source);
        var repository = new JooqMediaObjectRepository(dsl);
        var retention = new JooqImRetentionPort(dsl);
        var clock = TimeProvider.mutable(Instant.parse("2026-12-01T10:00:00Z"));
        var storage = new S3BlobStorageAdapter(new JdkHttpTransport(Duration.ofSeconds(2), false),
                "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000),
                "us-east-1", "im-retirement-test", "minioadmin", "minioadmin",
                Duration.ofSeconds(2), Duration.ofSeconds(10), TimeProvider.system(), null);
        storage.ensureBucket();
        var media = new MediaApplicationService(repository, storage, mock(VirusScanGateway.class),
                mock(ModerationQueueRepository.class), mock(DurableJobRepository.class), mock(ContentAccessGateway.class),
                MediaPolicy.defaults(), clock, mock(MediaIdempotencyLog.class), new JooqUnitOfWork(dsl));
        var worker = new ImAttachmentRetirementWorker(retention, media, clock);

        PublicId mediaId = PublicId.random();
        PublicId sender = PublicId.random();
        PublicId conversation = PublicId.random();
        String key = "im-retirement-test/" + mediaId.value() + ".png";
        byte[] png = Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jLz8AAAAASUVORK5CYII=");
        storage.put(key, png);
        var fixture = MediaObject.pendingUpload(mediaId, TENANT, sender, key, MediaType.IMAGE_PNG, png.length,
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png)), false, "CHAT_MEDIA",
                clock.now()).uploadedClean(MediaType.IMAGE_PNG).approved(clock.now());
        assertThat(repository.insert(fixture)).isTrue();
        jdbc.update("INSERT INTO conversation(id,tenant_id,participant_a,participant_b,created_at,listing_id) "
                        + "VALUES (?,?,?,?,?,?)", toBytes(conversation.uuid()), TENANT, toBytes(sender.uuid()),
                toBytes(PublicId.random().uuid()), Timestamp.from(clock.now()), toBytes(PublicId.random().uuid()));
        PublicId first = insertMessage(jdbc, conversation, sender, mediaId, clock.now().minus(Duration.ofDays(100)));
        PublicId last = insertMessage(jdbc, conversation, sender, mediaId, clock.now().minus(Duration.ofDays(40)));

        var firstBatch = retention.findExpiredBatch(TENANT, Scope.SECONDHAND, clock.now().minus(Duration.ofDays(90)),
                clock.now(), 10);
        assertThat(firstBatch.messages()).extracting("messageId").containsExactly(first);
        assertThat(retention.destroyBatch(firstBatch, clock.now(), "im-older")).isOne();
        worker.runOnce();
        assertThat(repository.findById(mediaId).orElseThrow().deleted()).isFalse();
        assertThat(storage.readAll(key, png.length)).containsExactly(png);
        assertTask(jdbc, first, 1, false);

        clock.advance(Duration.ofSeconds(1));
        var lastBatch = retention.findExpiredBatch(TENANT, Scope.SECONDHAND, clock.now().minus(Duration.ofDays(30)),
                clock.now(), 10);
        assertThat(lastBatch.messages()).extracting("messageId").containsExactly(last);
        assertThat(retention.destroyBatch(lastBatch, clock.now(), "im-final")).isOne();
        worker.runOnce();
        assertTask(jdbc, last, 1, true);
        assertTask(jdbc, first, 1, false);
        assertThat(repository.findById(mediaId)).isEmpty();
        assertThat(storage.exists(key)).isFalse();

        clock.advance(Duration.ofMinutes(6));
        worker.runOnce();
        assertTask(jdbc, first, 2, true);
        worker.runOnce();
        assertTask(jdbc, first, 2, true);
        assertTask(jdbc, last, 1, true);
        assertThat(retention.claimAttachmentRetirements(clock.now(), Duration.ofMinutes(5), 10)).isEmpty();
    }

    private static PublicId insertMessage(JdbcTemplate jdbc, PublicId conversation, PublicId sender,
                                          PublicId mediaId, Instant createdAt) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO direct_message(id,tenant_id,conversation_id,sender_id,body_ciphertext,"
                        + "client_message_id,created_at,media_id) VALUES (?,?,?,?,?,?,?,?)",
                toBytes(id.uuid()), TENANT, toBytes(conversation.uuid()), toBytes(sender.uuid()), new byte[] {1},
                id.value(), Timestamp.from(createdAt), toBytes(mediaId.uuid()));
        return id;
    }

    private static void assertTask(JdbcTemplate jdbc, PublicId messageId, int attempts, boolean completed) {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM im_attachment_retirement WHERE message_id=? "
                        + "AND attempts=? AND (completed_at IS NOT NULL)=? AND lease_token IS NULL", Integer.class,
                toBytes(messageId.uuid()), attempts, completed))
                .as("message %s attempts=%d completed=%s", messageId, attempts, completed).isOne();
    }
}
