package com.feige.v2.bootstrap.social;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.feige.v2.infrastructure.db.social.JooqReportRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.ReportOutcomeQuery;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;
import com.feige.v2.social.port.ReportOutcomeQueryPort;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * PMX-P1-12 的真库一翼：举报结论回读走的是 {@code findByIds} 那条 IN 查询，
 * 台架（RecordingDatabase）只钉得住"一次批量、租户在 WHERE 里"这个<b>形状</b>，
 * 钉不住它在 MySQL 8.4 上真的执行得起来——BINARY(16) 的 ID 列表、utf8mb4 的裁决理由原文、
 * IN 里混入不存在或跨校的 ID。这三件都是只在真库上才会现形的那类问题。
 */
@Testcontainers
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("举报结论回读真库：IN 列表、跨校租户谓词与中文裁决理由都按 MySQL 的语义跑通")
class ReportOutcomeLookupIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9741L;
    private static final long OTHER_TENANT = 9742L;
    private static final PublicId MODERATOR = PublicId.random();
    private static final Instant T0 = Instant.parse("2026-11-04T02:00:00Z");
    private static final String UPHELD_REASON = "经查该帖含虚假交易信息，已按社区规范下架并通知作者";
    private static final String REJECTED_REASON = "举报描述与页面事实不符，未见违规，予以驳回";
    private static final String OUTSIDE_REASON = "别的学校的裁决理由，本校不得读出";

    private static JooqReportRepository reports;
    private static ReportOutcomeQuery outcomes;

    private static PublicId upheldId;
    private static PublicId rejectedId;
    private static PublicId pendingId;
    private static PublicId foldedId;
    private static PublicId outsideId;

    @BeforeAll
    static void seedRealDatabase() {
        assertThat(V2TestSchemas.migrate(V2TestSchemas.dataSource(MYSQL)))
                .as("Flyway 必须真的跑过，否则表结构是空的").isPositive();
        DSLContext dsl = DSL.using(V2TestSchemas.pooledDataSource(MYSQL), SQLDialect.MYSQL);
        reports = new JooqReportRepository(dsl);
        outcomes = new ReportOutcomeQuery(reports);
        upheldId = insert(TENANT, Report.Status.UPHELD, UPHELD_REASON);
        rejectedId = insert(TENANT, Report.Status.REJECTED, REJECTED_REASON);
        pendingId = insert(TENANT, Report.Status.PENDING, null);
        foldedId = insert(TENANT, Report.Status.FOLDED, null);
        outsideId = insert(OTHER_TENANT, Report.Status.UPHELD, OUTSIDE_REASON);
    }

    /** 落一行举报：走真实仓储的写路径，不手写 INSERT，免得测的是我自己拼的 SQL。 */
    private static PublicId insert(long tenant, Report.Status status, String reason) {
        PublicId id = PublicId.random();
        Report opened = Report.pending(id, PublicId.random(), ReactionTargetType.CONTENT, tenant,
                PublicId.random(), Report.Reason.SPAM, "举报详情", T0, false);
        Report decided = switch (status) {
            case PENDING -> opened;
            case FOLDED -> opened.folded(T0.plusSeconds(60));
            case UPHELD, REJECTED -> opened.decide(MODERATOR, status, reason, T0.plusSeconds(120));
        };
        assertThat(reports.insertIfNew(decided)).as("举报 %s 必须真的落库", id).isPresent();
        return id;
    }

    @Test
    @DisplayName("整页一次批量：终态给结论，未裁决与折叠如实缺席，中文理由按原文回读")
    void terminalRowsResolveAndUndecidedRowsAreAbsent() {
        Map<PublicId, ReportOutcomeQueryPort.Outcome> found =
                outcomes.outcomesOf(TENANT, List.of(upheldId, rejectedId, pendingId, foldedId));

        assertThat(found).as("PENDING/FOLDED 的 decision_reason 是策略文案，不能当结论替管理员说话")
                .containsOnlyKeys(upheldId, rejectedId);
        assertThat(found.get(upheldId).status()).isEqualTo(Report.Status.UPHELD);
        assertThat(found.get(upheldId).decisionReason())
                .as("utf8mb4 下中文理由必须逐字回来，不是 ????").isEqualTo(UPHELD_REASON);
        assertThat(found.get(rejectedId).status()).isEqualTo(Report.Status.REJECTED);
        assertThat(found.get(rejectedId).decisionReason()).isEqualTo(REJECTED_REASON);
    }

    @Test
    @DisplayName("租户是谓词而不是事后筛：跨校 ID 在本校读不出结论，在归属校读得出")
    void crossTenantIdDoesNotLeakItsOutcome() {
        assertThat(outcomes.outcomesOf(TENANT, List.of(outsideId)))
                .as("别校的裁决理由不得从本校的通知渲染里漏出去").isEmpty();
        assertThat(outcomes.outcomesOf(OTHER_TENANT, List.of(outsideId)))
                .containsOnlyKeys(outsideId);
    }

    @Test
    @DisplayName("IN 里混入不存在的 ID：缺席而不是报错（通知行可能指向已物理清理的举报）")
    void unknownIdsAreMissingNotFailing() {
        PublicId gone = PublicId.random();
        assertThat(reports.findByIds(TENANT, List.of(upheldId, gone)))
                .extracting(Report::reportId).containsExactly(upheldId);
        assertThat(outcomes.outcomesOf(TENANT, List.of(gone))).isEmpty();
    }

    @Test
    @DisplayName("一页塞满 50 个结论仍然是一条 IN 查询取全，不被任何隐性上限截断")
    void largeInListReturnsEveryRow() {
        List<PublicId> ids = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            ids.add(insert(TENANT, Report.Status.REJECTED, "批量驳回-" + i));
        }
        assertThat(reports.findByIds(TENANT, ids))
                .as("50 个 BINARY(16) ID 必须一次全回来").hasSize(50);
        assertThat(outcomes.outcomesOf(TENANT, ids)).hasSize(50);
    }
}
