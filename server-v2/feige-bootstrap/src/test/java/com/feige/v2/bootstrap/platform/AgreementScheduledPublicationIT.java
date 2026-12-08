package com.feige.v2.bootstrap.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.platform.JooqAgreementDocumentRepository;
import com.feige.v2.infrastructure.db.platform.JooqAgreementPublicationScheduleRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.AgreementPublicationSchedule;
import com.feige.v2.platform.operation.AgreementPublicationScheduleService;
import com.feige.v2.platform.operation.AgreementService;
import com.feige.v2.testutil.V2TestSchemas;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class AgreementScheduledPublicationIT {

    private static final Instant NOW = Instant.parse("2026-12-04T00:00:00Z");

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    @Test
    void duePublicationSwitchesOnlyTheReviewedDraftAndRunsOnce() {
        var fixture = fixture();
        var article = fixture.agreements.createArticle("教材规则", "<p>第一版</p>", "v1", "admin-1");
        var online = fixture.agreements.publish(article.docKey(), article.editRevision(), "admin-1");
        var draft = fixture.agreements.update(article.docKey(), "教材规则新版", "<p>第二版</p>",
                "v2", online.editRevision(), "admin-1");

        var schedule = fixture.schedules.schedule(article.docKey(), draft.editRevision(),
                NOW.plusSeconds(60), "admin-1", "学期更新");
        assertThat(schedule.status()).isEqualTo(AgreementPublicationSchedule.Status.SCHEDULED);
        assertThat(fixture.agreements.getPublished(article.docKey()).content()).isEqualTo("<p>第一版</p>");
        assertThat(fixture.schedules.activateDue(NOW.plusSeconds(59))).isZero();
        assertThat(fixture.schedules.activateDue(NOW.plusSeconds(61))).isEqualTo(1);
        assertThat(fixture.schedules.activateDue(NOW.plusSeconds(120))).isZero();
        assertThat(fixture.agreements.getPublished(article.docKey()).content()).isEqualTo("<p>第二版</p>");
        assertThat(fixture.schedules.latest(article.docKey()).orElseThrow().status())
                .isEqualTo(AgreementPublicationSchedule.Status.APPLIED);
        assertThat(fixture.schedules.latest(article.docKey()).orElseThrow().resolvedBy())
                .isEqualTo("system:scheduled-publish");
    }

    @Test
    void editedDraftFailsTheOldScheduleWithoutPublishingUnreviewedContent() {
        var fixture = fixture();
        var article = fixture.agreements.createArticle("教材规则", "<p>初稿</p>", "v1", "admin-1");
        fixture.schedules.schedule(article.docKey(), article.editRevision(),
                NOW.plusSeconds(60), "admin-1", "学期更新");
        fixture.agreements.update(article.docKey(), "教材规则", "<p>未经预约人复核的新稿</p>",
                "v2", article.editRevision(), "admin-2");

        assertThat(fixture.schedules.activateDue(NOW.plusSeconds(61))).isZero();
        assertThat(fixture.schedules.latest(article.docKey()).orElseThrow().status())
                .isEqualTo(AgreementPublicationSchedule.Status.FAILED);
        assertThatThrownBy(() -> fixture.agreements.getPublished(article.docKey()))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    void cancellationPreventsPublicationAndAllowsNewSchedule() {
        var fixture = fixture();
        var article = fixture.agreements.createArticle("教材规则", "<p>初稿</p>", "v1", "admin-1");
        var first = fixture.schedules.schedule(article.docKey(), article.editRevision(),
                NOW.plusSeconds(60), "admin-1", "学期更新");
        assertThat(fixture.schedules.cancel(article.docKey(), first.id(), "admin-2").resolvedBy())
                .isEqualTo("admin-2");
        assertThat(fixture.schedules.activateDue(NOW.plusSeconds(61))).isZero();
        var second = fixture.schedules.schedule(article.docKey(), article.editRevision(),
                NOW.plusSeconds(120), "admin-2", "重新安排");
        assertThat(second.id()).isNotEqualTo(first.id());
        assertThat(fixture.schedules.latest(article.docKey()).orElseThrow().id()).isEqualTo(second.id());
        assertThat(fixture.schedules.activateDue(NOW.plusSeconds(121))).isEqualTo(1);
    }

    @Test
    void twoWorkersCannotPublishTheSameScheduleTwice() throws Exception {
        var fixture = fixture();
        var article = fixture.agreements.createArticle("教材规则", "<p>初稿</p>", "v1", "admin-1");
        fixture.schedules.schedule(article.docKey(), article.editRevision(),
                NOW.plusSeconds(60), "admin-1", "学期更新");

        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> fixture.schedules.activateDue(NOW.plusSeconds(61)));
            var second = workers.submit(() -> fixture.schedules.activateDue(NOW.plusSeconds(61)));
            assertThat(first.get(30, TimeUnit.SECONDS) + second.get(30, TimeUnit.SECONDS)).isEqualTo(1);
        }
        assertThat(fixture.schedules.latest(article.docKey()).orElseThrow().status())
                .isEqualTo(AgreementPublicationSchedule.Status.APPLIED);
        assertThat(fixture.agreements.listPublishedRevisions(article.docKey(), null).items()).hasSize(1);
    }

    @Test
    void scheduleRollsBackWhenOuterAuditTransactionFails() {
        var fixture = fixture();
        var article = fixture.agreements.createArticle("教材规则", "<p>初稿</p>", "v1", "admin-1");

        assertThatThrownBy(() -> fixture.unitOfWork.inTransaction(() -> {
            fixture.schedules.schedule(article.docKey(), article.editRevision(),
                    NOW.plusSeconds(60), "admin-1", "学期更新");
            throw new IllegalStateException("audit unavailable");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(fixture.schedules.latest(article.docKey())).isEmpty();
    }

    private static Fixture fixture() {
        var dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).isNotNegative();
        var dsl = V2TestSchemas.transactionalDsl(dataSource);
        var unitOfWork = new JooqUnitOfWork(dsl);
        var agreements = new AgreementService(new JooqAgreementDocumentRepository(dsl, unitOfWork),
                TimeProvider.fixed(NOW));
        var schedules = new AgreementPublicationScheduleService(agreements,
                new JooqAgreementPublicationScheduleRepository(dsl), unitOfWork, TimeProvider.fixed(NOW));
        return new Fixture(agreements, schedules, unitOfWork);
    }

    private record Fixture(AgreementService agreements, AgreementPublicationScheduleService schedules,
                           JooqUnitOfWork unitOfWork) {}
}
