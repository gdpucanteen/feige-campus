package com.feige.v2.bootstrap.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.infrastructure.db.platform.JooqAgreementDocumentRepository;
import com.feige.v2.infrastructure.db.platform.JooqMediaObjectRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.media.MediaObject;
import com.feige.v2.platform.media.MediaType;
import com.feige.v2.platform.operation.AgreementDocument;
import com.feige.v2.platform.operation.AgreementDocumentPage;
import com.feige.v2.platform.operation.AgreementDirectory;
import com.feige.v2.platform.operation.AgreementService;
import com.feige.v2.platform.operation.AgreementWithdrawn;
import com.feige.v2.testutil.V2TestSchemas;
import java.time.Instant;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class AgreementPublishedRevisionIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    @Test
    void withdrawalPointsOnlyToAnotherPublishedArticleAndKeepsArchivedBody() {
        var dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).isNotNegative();
        var dsl = V2TestSchemas.transactionalDsl(dataSource);
        var store = new JooqAgreementDocumentRepository(dsl,
                new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl));
        var service = new AgreementService(store, TimeProvider.fixed(Instant.parse("2026-12-04T00:00:00Z")));
        var sourceDraft = service.createArticle("原教材规则", "<p>原正文</p>", "v1", "admin-1");
        var source = service.publish(sourceDraft.docKey(), sourceDraft.editRevision(), "admin-1");
        var replacementDraft = service.createArticle("新版教材规则", "<p>新正文</p>", "v1", "admin-1");
        assertThatThrownBy(() -> service.offline(source.docKey(), source.editRevision(), "admin-1", source.docKey()))
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> service.offline(source.docKey(), source.editRevision(), "admin-1", replacementDraft.docKey()))
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        var replacement = service.publish(replacementDraft.docKey(), replacementDraft.editRevision(), "admin-1");
        var withdrawn = service.offline(source.docKey(), source.editRevision(), "admin-1", replacement.docKey());
        assertThatThrownBy(() -> service.getPublished(source.docKey())).isInstanceOfSatisfying(
                AgreementWithdrawn.class, error ->
                        assertThat(error.replacement().orElseThrow().docKey()).isEqualTo(replacement.docKey()));
        assertThat(service.listPublished(null, 100).items()).extracting(AgreementDocument.Summary::docKey)
                .doesNotContain(source.docKey());
        var revision = service.listPublishedRevisions(source.docKey(), null).items().getFirst();
        assertThat(service.getPublishedRevision(source.docKey(), revision.revisionId()).content()).isEqualTo("<p>原正文</p>");

        assertThatThrownBy(() -> service.offline(replacement.docKey(), replacement.editRevision(), "admin-1", source.docKey()))
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        service.offline(replacement.docKey(), replacement.editRevision(), "admin-1");
        assertThatThrownBy(() -> service.getPublished(source.docKey())).isInstanceOfSatisfying(
                AgreementWithdrawn.class, error ->
                        assertThat(error.replacement()).isEmpty());
        var updated = service.update(source.docKey(), source.title(), "<p>恢复正文</p>", "v2",
                withdrawn.editRevision(), "admin-1");
        var restored = service.publish(source.docKey(), updated.editRevision(), "admin-1");
        assertThat(service.getPublished(source.docKey()).content()).isEqualTo("<p>恢复正文</p>");
        service.offline(source.docKey(), restored.editRevision(), "admin-1");
        assertThatThrownBy(() -> service.getPublished(source.docKey())).isInstanceOfSatisfying(
                AgreementWithdrawn.class, error ->
                        assertThat(error.replacement()).isEmpty());
    }

    @Test
    void simultaneousReverseWithdrawalsPreserveOnePublishedReplacement() throws Exception {
        var dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).isNotNegative();
        var dsl = V2TestSchemas.transactionalDsl(dataSource);
        var store = new JooqAgreementDocumentRepository(dsl,
                new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl));
        var service = new AgreementService(store, TimeProvider.fixed(Instant.parse("2026-12-04T00:00:00Z")));
        var leftDraft = service.createArticle("规则左", "<p>左正文</p>", "v1", "admin-1");
        var rightDraft = service.createArticle("规则右", "<p>右正文</p>", "v1", "admin-1");
        var left = service.publish(leftDraft.docKey(), leftDraft.editRevision(), "admin-1");
        var right = service.publish(rightDraft.docKey(), rightDraft.editRevision(), "admin-1");
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        AgreementDocument withdrawn;
        try {
            var leftAttempt = executor.submit(() -> withdrawAtStart(service, left, right, ready, start));
            var rightAttempt = executor.submit(() -> withdrawAtStart(service, right, left, ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var leftResult = leftAttempt.get(10, TimeUnit.SECONDS);
            var rightResult = rightAttempt.get(10, TimeUnit.SECONDS);
            assertThat(java.util.stream.Stream.of(leftResult, rightResult).filter(java.util.Objects::nonNull).count())
                    .isEqualTo(1);
            withdrawn = leftResult == null ? rightResult : leftResult;
        } finally {
            executor.shutdownNow();
        }
        var published = withdrawn.docKey().equals(left.docKey()) ? right : left;
        assertThat(service.getPublished(published.docKey()).status()).isEqualTo(AgreementDocument.Status.PUBLISHED);
        assertThat(store.findPublishedReplacement(withdrawn.docKey()).orElseThrow().docKey())
                .isEqualTo(published.docKey());
    }

    private static AgreementDocument withdrawAtStart(AgreementService service, AgreementDocument source,
                                                     AgreementDocument replacement, CountDownLatch ready,
                                                     CountDownLatch start) throws InterruptedException {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Timed out waiting to start the withdrawal");
        }
        try {
            return service.offline(source.docKey(), source.editRevision(), "admin-1", replacement.docKey());
        } catch (V2Exception exception) {
            assertThat(exception.errorCode()).isEqualTo(ErrorCode.CONFLICT);
            return null;
        }
    }

    @Test
    void directoryUsesPublishedMetadataAndKeepsUnlistedDirectLinks() {
        var dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).isNotNegative();
        var dsl = V2TestSchemas.transactionalDsl(dataSource);
        var store = new JooqAgreementDocumentRepository(dsl,
                new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl));
        var service = new AgreementService(store, TimeProvider.fixed(Instant.parse("2026-12-04T00:00:00Z")));
        var firstMetadata = new AgreementDirectory("教材检查项", "二手交易", 1, true, true);
        var secondMetadata = new AgreementDirectory("收费说明", "收费与退款", 2, true, true);
        var firstDraft = service.createArticle("教材规则", "<p>版次</p>", "v1", "admin-1", firstMetadata);
        var first = service.publish(firstDraft.docKey(), firstDraft.editRevision(), "admin-1");
        var secondDraft = service.createArticle("费用规则", "<p>费率</p>", "v1", "admin-1", secondMetadata);
        service.publish(secondDraft.docKey(), secondDraft.editRevision(), "admin-1");

        var firstPage = service.listPublished(null, 1);
        assertThat(firstPage.items()).extracting(AgreementDocument.Summary::docKey)
                .containsExactly(first.docKey());
        assertThat(service.listPublished(firstPage.nextCursor(), 1).items())
                .extracting(AgreementDocument.Summary::docKey).containsExactly(secondDraft.docKey());
        assertThat(firstPage.items().getFirst().directory()).isEqualTo(firstMetadata);
        assertThat(service.listPublished(null, 1, "收费与退款").items())
                .extracting(AgreementDocument.Summary::docKey).containsExactly(secondDraft.docKey());
        assertThat(service.listPublished(null, 1, "新分类").items()).isEmpty();

        var unlistedMetadata = new AgreementDirectory("改版摘要", "新分类", 99, false, false);
        var next = service.update(first.docKey(), first.title(), "<p>新版</p>", "v2",
                first.editRevision(), "admin-2", unlistedMetadata);
        assertThat(service.getPublished(first.docKey()).directory()).isEqualTo(firstMetadata);
        assertThat(service.listPublished(null, 1).items().getFirst().docKey()).isEqualTo(first.docKey());
        service.publish(first.docKey(), next.editRevision(), "admin-2");
        assertThat(service.listPublished(null, 100).items()).extracting(AgreementDocument.Summary::docKey)
                .doesNotContain(first.docKey());
        assertThat(service.getPublished(first.docKey()).directory()).isEqualTo(unlistedMetadata);
        var revision = service.listPublishedRevisions(first.docKey(), null).items().stream()
                .filter(row -> row.version().equals("v1")).findFirst().orElseThrow();
        assertThat(service.getPublishedRevision(first.docKey(), revision.revisionId()).directory())
                .isEqualTo(firstMetadata);
    }

    @Test
    void publishedContentHasVerifiableDigestAndCorruptionFailsClosed() throws Exception {
        var dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).isNotNegative();
        var jdbc = new JdbcTemplate(dataSource);
        var dsl = V2TestSchemas.transactionalDsl(dataSource);
        var store = new JooqAgreementDocumentRepository(dsl,
                new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl));
        var service = new AgreementService(store, TimeProvider.fixed(Instant.parse("2026-12-04T00:00:00Z")));

        String legacy = AgreementDocument.KEY_TRADING_RULES;
        String legacyBody = jdbc.queryForObject("SELECT content FROM agreement_revision WHERE doc_key = ?",
                String.class, legacy);
        assertThat(jdbc.queryForObject("SELECT content_sha256 FROM agreement_revision WHERE doc_key = ?",
                byte[].class, legacy)).isEqualTo(MessageDigest.getInstance("SHA-256")
                .digest(legacyBody.getBytes(StandardCharsets.UTF_8)));

        AgreementDocument draft = service.createArticle("教材交易规则", "<p>正文</p>", "v1", "admin-1");
        service.publish(draft.docKey(), draft.editRevision(), "admin-1");
        var revision = service.listPublishedRevisions(draft.docKey(), null).items().get(0);
        assertThat(jdbc.queryForObject("SELECT content_sha256 FROM agreement_revision WHERE doc_key = ?",
                byte[].class, draft.docKey())).isEqualTo(MessageDigest.getInstance("SHA-256")
                .digest("<p>正文</p>".getBytes(StandardCharsets.UTF_8)));
        assertThat(service.getPublishedRevision(draft.docKey(), revision.revisionId()).content())
                .isEqualTo("<p>正文</p>");

        jdbc.update("UPDATE agreement_revision SET content = ? WHERE doc_key = ?",
                "<p>被改写</p>", draft.docKey());
        assertThatThrownBy(() -> service.getPublishedRevision(draft.docKey(), revision.revisionId()))
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
    }

    @Test
    void publicImageRequiresApprovedAgreementMediaAndOnlyCurrentRevisionExposesIt() {
        var dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).isNotNegative();
        var dsl = V2TestSchemas.transactionalDsl(dataSource);
        var store = new JooqAgreementDocumentRepository(dsl,
                new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl));
        var media = new JooqMediaObjectRepository(dsl);
        Instant now = Instant.parse("2026-12-04T00:00:00Z");
        var service = new AgreementService(store, TimeProvider.fixed(now));
        PublicId imageId = PublicId.random();
        String digest = "ab".repeat(32);
        var pending = MediaObject.pendingUpload(imageId, 7401L, PublicId.random(),
                "media/" + imageId.value(), MediaType.IMAGE_PNG, 128, digest, true, "AGREEMENT_IMAGE", now);
        assertThat(media.insert(pending)).isTrue();
        String content = "<p><img src=\"/api/v2/agreements/images/" + imageId.value()
                + "/preview\" alt=\"交付流程\"></p>";
        var draft = service.createArticle("配图规则", content, "v1", "admin-1");
        assertThat(store.isCurrentPublicImage(imageId, digest)).isFalse();
        assertThatThrownBy(() -> service.publish(draft.docKey(), draft.editRevision(), "admin-1"))
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(service.getByKey(draft.docKey()).status()).isEqualTo(AgreementDocument.Status.DRAFT);
        assertThat(service.listPublishedRevisions(draft.docKey(), null).items()).isEmpty();

        assertThat(media.update(pending.approved(now), pending.version())).isTrue();
        var published = service.publish(draft.docKey(), draft.editRevision(), "admin-1");
        var revisionId = PublicId.parse(service.listPublishedRevisions(draft.docKey(), null).items().getFirst().revisionId());
        assertThat(store.isCurrentPublicImage(imageId, digest)).isTrue();
        assertThat(store.isArchivedImage(revisionId, imageId, digest)).isTrue();
        assertThat(store.isArchivedImage(revisionId, imageId, "ac".repeat(32))).isFalse();

        PublicId wrongPurposeId = PublicId.random();
        assertThat(media.insert(MediaObject.fresh(wrongPurposeId, 7401L, PublicId.random(),
                "media/" + wrongPurposeId.value(), MediaType.IMAGE_PNG, 128, "dd".repeat(32), now)
                .approved(now))).isTrue();
        var wrongPurpose = service.update(draft.docKey(), "错误素材用途",
                content.replace(imageId.value(), wrongPurposeId.value()), "v2", published.editRevision(), "admin-1");
        assertThatThrownBy(() -> service.publish(draft.docKey(), wrongPurpose.editRevision(), "admin-1"))
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(store.isCurrentPublicImage(imageId, digest)).isTrue();

        var newDraft = service.update(draft.docKey(), "更新配图规则", "<p>新版正文</p>",
                "v2", wrongPurpose.editRevision(), "admin-1");
        service.publish(draft.docKey(), newDraft.editRevision(), "admin-1");
        assertThat(store.isCurrentPublicImage(imageId, digest)).isFalse();
        assertThat(store.isArchivedImage(revisionId, imageId, digest)).isTrue();
        assertThat(media.hasLiveReferences(imageId, null)).isTrue();
    }

    @Test
    void draftRevisionsNeverRecurAfterPublicationAndOfflineKeepsPendingDraft() {
        var dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).isNotNegative();
        var dsl = V2TestSchemas.transactionalDsl(dataSource);
        var store = new JooqAgreementDocumentRepository(dsl,
                new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl));
        var service = new AgreementService(store, TimeProvider.fixed(Instant.parse("2026-12-04T00:00:00Z")));
        AgreementDocument firstDraft = service.createArticle("校园教材规则", "<p>初版</p>", "v1", "admin-1");
        AgreementDocument firstPublished = service.publish(firstDraft.docKey(), firstDraft.editRevision(), "admin-1");

        AgreementDocument nextDraft = service.update(firstDraft.docKey(), "校园教材规则新版",
                "<p>第二版</p>", "v2", firstPublished.editRevision(), "admin-1");
        var listedDraft = service.listAll(null, 100).items().stream()
                .filter(row -> row.docKey().equals(firstDraft.docKey())).findFirst().orElseThrow();
        assertThat(listedDraft.hasDraft()).isTrue();
        assertThat(listedDraft.draftEditRevision()).isEqualTo(nextDraft.editRevision());
        assertThat(service.listPublished(null, 100).items().stream()
                .filter(row -> row.docKey().equals(firstDraft.docKey())).findFirst().orElseThrow().hasDraft()).isFalse();
        AgreementDocument editedDraft = service.update(firstDraft.docKey(), "校园教材规则新版",
                "<p>第二版补充</p>", "v2", nextDraft.editRevision(), "admin-2");
        assertThat(service.listAll(null, 100).items().stream()
                .filter(row -> row.docKey().equals(firstDraft.docKey())).findFirst().orElseThrow()
                .draftEditRevision()).isEqualTo(editedDraft.editRevision());
        AgreementDocument secondPublished = service.publish(firstDraft.docKey(), editedDraft.editRevision(), "admin-2");
        assertThat(secondPublished.editRevision()).isGreaterThan(editedDraft.editRevision());
        var publishedSummary = service.listAll(null, 100).items().stream()
                .filter(row -> row.docKey().equals(firstDraft.docKey())).findFirst().orElseThrow();
        assertThat(publishedSummary.hasDraft()).isFalse();
        assertThat(publishedSummary.draftEditRevision()).isNull();

        AgreementDocument pendingDraft = service.update(firstDraft.docKey(), "校园教材规则第三版",
                "<p>第三版</p>", "v3", secondPublished.editRevision(), "admin-1");
        assertThatThrownBy(() -> service.update(firstDraft.docKey(), "过期编辑", "<p>不得覆盖</p>",
                "v4", editedDraft.editRevision(), "admin-3"))
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        service.offline(firstDraft.docKey(), secondPublished.editRevision(), "admin-2");
        assertThatThrownBy(() -> service.getPublished(firstDraft.docKey()))
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(service.getByKey(firstDraft.docKey()).content()).isEqualTo(pendingDraft.content());
        assertThat(service.listAll(null, 100).items().stream()
                .filter(row -> row.docKey().equals(firstDraft.docKey())).findFirst().orElseThrow().hasDraft()).isTrue();
    }

    @Test
    void publishedVersionsRemainReadableAfterNewDraftAndRepublish() {
        var dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).isNotNegative();
        var jdbc = new JdbcTemplate(dataSource);
        var dsl = V2TestSchemas.transactionalDsl(dataSource);
        var store = new JooqAgreementDocumentRepository(dsl,
                new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl));
        var service = new AgreementService(store, TimeProvider.fixed(Instant.parse("2026-12-03T08:00:00Z")));
        String key = AgreementDocument.KEY_USER_AGREEMENT;

        AgreementDocument article = service.createArticle("校园教材交易规则", "<p>验货后确认</p>", "v1.0", "admin-1");
        assertThat(article.docKey()).startsWith("ARTICLE_");
        assertThat(article.status()).isEqualTo(AgreementDocument.Status.DRAFT);
        assertThatThrownBy(() -> service.getPublished(article.docKey()))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        AgreementDocument publishedArticle = service.publish(article.docKey(), article.editRevision(), "admin-1");
        AgreementDocumentPage articlePage = service.listPublished(null, 100);
        assertThat(articlePage.items()).extracting(AgreementDocument.Summary::docKey).contains(article.docKey());
        assertThat(service.getPublished(article.docKey()).content()).isEqualTo("<p>验货后确认</p>");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agreement_revision WHERE doc_key = ?",
                Integer.class, article.docKey())).isEqualTo(1);
        assertThat(publishedArticle.status()).isEqualTo(AgreementDocument.Status.PUBLISHED);

        AgreementDocument onlineDraft = service.update(article.docKey(), "校园教材交易规则新版",
                "<p>增补缺页说明</p>", "v2.0", publishedArticle.editRevision(), "admin-2");
        assertThat(onlineDraft.status()).isEqualTo(AgreementDocument.Status.DRAFT);
        assertThat(service.getPublished(article.docKey()).content()).isEqualTo("<p>验货后确认</p>");
        assertThat(service.getByKey(article.docKey()).content()).isEqualTo("<p>增补缺页说明</p>");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agreement_online_draft WHERE doc_key = ?",
                Integer.class, article.docKey())).isEqualTo(1);
        assertThatThrownBy(() -> service.update(article.docKey(), "过期草稿", "<p>过期</p>",
                "v3.0", publishedArticle.editRevision(), "admin-3"))
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        AgreementDocument nextPublished = service.publish(article.docKey(), onlineDraft.editRevision(), "admin-2");
        assertThat(nextPublished.version()).isEqualTo("v2.0");
        assertThat(service.getPublished(article.docKey()).content()).isEqualTo("<p>增补缺页说明</p>");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agreement_online_draft WHERE doc_key = ?",
                Integer.class, article.docKey())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agreement_revision WHERE doc_key = ?",
                Integer.class, article.docKey())).isEqualTo(2);

        AgreementDocument duplicateVersion = service.update(article.docKey(), "重复版号",
                "<p>不得覆盖旧版本</p>", "v2.0", nextPublished.editRevision(), "admin-3");
        assertThatThrownBy(() -> service.publish(article.docKey(), duplicateVersion.editRevision(), "admin-3"))
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(service.getPublished(article.docKey()).content()).isEqualTo("<p>增补缺页说明</p>");
        assertThat(service.getByKey(article.docKey()).content()).isEqualTo("<p>不得覆盖旧版本</p>");

        // Already published legacy documents must have a recoverable first snapshot after migration.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agreement_revision WHERE doc_key = ?",
                Integer.class, AgreementDocument.KEY_TRADING_RULES)).isEqualTo(1);
        assertThat(PublicId.of(UuidBytes.fromBytes(jdbc.queryForObject(
                "SELECT id FROM agreement_revision WHERE doc_key = ?", byte[].class,
                AgreementDocument.KEY_TRADING_RULES))).uuid().version()).isEqualTo(7);

        AgreementDocument first = service.publish(key, 0L, "admin-1");
        String firstBody = store.findByKey(key).orElseThrow().content();
        assertThat(jdbc.queryForObject("SELECT content FROM agreement_revision WHERE doc_key = ? AND doc_version = ?",
                String.class, key, "v0.1")).isEqualTo(firstBody);
        var history = service.listPublishedRevisions(key, null);
        assertThat(history.items()).hasSize(1);
        assertThat(history.items().get(0).content()).isEmpty();
        assertThat(service.getPublishedRevision(key, history.items().get(0).revisionId()).content())
                .isEqualTo(service.getPublished(key).content());
        service.offline(key, first.editRevision(), "admin-1");
        AgreementDocument secondDraft = service.update(key, "新版用户协议", "<p>第二版正文</p>",
                "v2.0", first.editRevision() + 1, "admin-1");
        AgreementDocument second = service.publish(key, secondDraft.editRevision(), "admin-1");
        assertThat(second.status()).isEqualTo(AgreementDocument.Status.PUBLISHED);
        assertThat(jdbc.queryForObject("SELECT content FROM agreement_revision WHERE doc_key = ? AND doc_version = ?",
                String.class, key, "v0.1")).isEqualTo(firstBody);
        assertThat(jdbc.queryForObject("SELECT content FROM agreement_revision WHERE doc_key = ? AND doc_version = ?",
                String.class, key, "v2.0")).isEqualTo("<p>第二版正文</p>");
        assertThat(PublicId.of(UuidBytes.fromBytes(jdbc.queryForObject(
                "SELECT id FROM agreement_revision WHERE doc_key = ? AND doc_version = ?",
                byte[].class, key, "v2.0"))).uuid().version()).isEqualTo(7);
        assertThat(service.listPublishedRevisions(key, null).items()).extracting("version")
                .containsExactly("v2.0", "v0.1");
        assertThat(service.listPublishedRevisions(key,
                service.listPublishedRevisions(key, null).items().get(0).revisionId()).items())
                .extracting("version").containsExactly("v0.1");

        service.offline(key, second.editRevision(), "admin-1");
        AgreementDocument conflicting = service.update(key, "重复版号", "<p>不同的第三版正文</p>",
                "v2.0", second.editRevision() + 1, "admin-1");
        assertThatThrownBy(() -> service.publish(key, conflicting.editRevision(), "admin-1"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        assertThat(store.findByKey(key).orElseThrow().status()).isEqualTo(AgreementDocument.Status.OFFLINE);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agreement_revision WHERE doc_key = ?",
                Integer.class, key)).isEqualTo(2);

        for (int i = 0; i < 101; i++) {
            jdbc.update("INSERT INTO agreement_revision "
                            + "(id, doc_key, doc_version, title, content, content_sha256, published_by, published_at) "
                            + "VALUES (?, ?, ?, ?, ?, UNHEX(SHA2(?, 256)), ?, UTC_TIMESTAMP(6))",
                    UuidBytes.toBytes(PublicId.random().uuid()), key, "archive-" + i,
                    "历史规则", "<p>历史</p>", "<p>历史</p>", "admin-1");
        }
        var firstPage = service.listPublishedRevisions(key, null);
        assertThat(firstPage.items()).hasSize(100);
        assertThat(firstPage.hasMore()).isTrue();
        var lastPage = service.listPublishedRevisions(key, firstPage.nextCursor());
        assertThat(lastPage.items()).hasSize(3);
        assertThat(lastPage.hasMore()).isFalse();
    }
}
