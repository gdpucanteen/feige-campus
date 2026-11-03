package com.feige.v2.bootstrap.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.domain.MachineDecision;
import com.feige.v2.content.domain.ReviewRecord;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.content.JooqContentRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * P0-01 真库集成：过审持有的定时帖被编辑后，review/publish_at/machine_decision 三列必须在
 * InnoDB 里真的被清成 NULL，到期扫描 {@code dueScheduledPublish} 不再返回它；
 * 重审通过后按原 scheduled_at 重新持有并在到点发布新正文。
 *
 * <p>为什么不能只靠内存单测：领域层把字段置 null 之后，UPDATE 语句少写一列就会让旧审核结论
 * 原样留在行里，扫描 SQL 照旧捞得到——只有在真库回读物理列才能证明"清空"落了地。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("P0-01 定时帖编辑重审（真库）")
class ContentScheduledPublishIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final byte[] CIPHER_KEY = new byte[32];
    private static final Instant T0 = Instant.parse("2026-10-01T10:00:00Z");
    private static final long TENANT = 8402L;
    private static final String OLD_BODY = "定时帖旧正文";
    private static final String NEW_BODY = "定时帖改后的正文";

    static {
        Arrays.fill(CIPHER_KEY, (byte) 0x62);
    }

    private static JdbcTemplate jdbc;
    private static JooqContentRepository contents;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        contents = new JooqContentRepository(DSL.using(dataSource, SQLDialect.MYSQL),
                new AesGcmCipher(CIPHER_KEY));
    }

    private static Content approvedScheduledHold(Instant due) {
        PublicId contentId = PublicId.random();
        PublicId authorId = PublicId.random();
        ContentVisibilitySnapshot visibility = new ContentVisibilitySnapshot(contentId, TENANT, authorId,
                VerificationStatus.VERIFIED, TENANT, false, PublicId.random(),
                ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY, 1L);
        Content content = Content.create(new Content.NewContent(contentId, TENANT, authorId, ContentType.POST,
                PublicId.random(), null, Set.of(), List.of(), OLD_BODY, null, null, null, due, List.of(), null),
                visibility, TimeProvider.fixed(T0));
        // 新增行必须是 version=1（仓储硬约束），过审动作走一次真实 CAS 回写
        contents.insert(content.toRecord());
        Content stored = contents.findById(contentId).orElseThrow();
        long expectedLock = stored.lockVersion();
        stored.approve(ReviewRecord.approved(PublicId.random(), T0, "人工审核通过",
                ReviewRecord.EvidenceType.MANUAL, 1L), TimeProvider.fixed(T0));
        assertThat(stored.publishAt()).isEqualTo(due);
        // 机审结论同一步落库：否则下面"编辑后 machine_* 为 NULL"会是空判——
        // 那三列从来没被写过时同样断言也成立（变异探针 M4 实测就是这样溜过去的）。
        stored.markMachineScan(MachineDecision.PASS, T0, "label=100");
        contents.update(stored, expectedLock);
        assertThat(machineDecisionOf(contentId)).as("机审结论必须先真的写进行里").isEqualTo("PASS");
        return stored;
    }

    private static byte[] rowKey(PublicId id) {
        return UuidBytes.toBytes(id.value());
    }

    private static String reviewOutcomeOf(PublicId id) {
        return jdbc.queryForObject("select review_outcome from content where id = ?", String.class, rowKey(id));
    }

    private static Object publishAtOf(PublicId id) {
        return jdbc.queryForObject("select publish_at from content where id = ?", Object.class, rowKey(id));
    }

    private static String machineDecisionOf(PublicId id) {
        return jdbc.queryForObject("select machine_decision from content where id = ?", String.class, rowKey(id));
    }

    private static String machineReasonOf(PublicId id) {
        return jdbc.queryForObject("select machine_reason from content where id = ?", String.class, rowKey(id));
    }

    @Test
    @DisplayName("编辑过审定时帖：三列清空、到期扫描为空、publishIfDue 拒绝发布")
    void editingApprovedHoldClearsColumnsAndBlocksScheduledPublish() {
        Instant due = T0.plusSeconds(3_600);
        Content hold = approvedScheduledHold(due);
        PublicId contentId = hold.id();

        Content loaded = contents.findById(contentId).orElseThrow();
        long expectedLock = loaded.lockVersion();
        loaded.editContent(NEW_BODY, null, null, null, TimeProvider.fixed(T0.plusSeconds(60)));
        contents.update(loaded, expectedLock);

        assertThat(reviewOutcomeOf(contentId)).as("旧 APPROVED 结论对应的旧正文已被替换").isNull();
        assertThat(publishAtOf(contentId)).as("没有审核结论不得保留发布时刻").isNull();
        assertThat(machineDecisionOf(contentId)).as("编辑后的正文未经机审，旧机审结论不得留在行上").isNull();
        assertThat(machineReasonOf(contentId)).isNull();

        Content reloaded = contents.findById(contentId).orElseThrow();
        assertThat(reloaded.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(reloaded.review()).isNull();
        assertThat(reloaded.publishAt()).isNull();
        assertThat(contents.dueScheduledPublish(due.plusSeconds(60), 50))
                .as("到期扫描 SQL 不得捞到无审核结论的定时帖").isEmpty();
        assertThat(reloaded.publishIfDue(due.plusSeconds(60))).isNull();
    }

    @Test
    @DisplayName("编辑后重审通过：按原 scheduled_at 重新持有，到点发布新正文")
    void reapprovedEditPublishesNewBodyAtOriginalSchedule() {
        Instant due = T0.plusSeconds(7_200);
        Content hold = approvedScheduledHold(due);
        PublicId contentId = hold.id();

        Content loaded = contents.findById(contentId).orElseThrow();
        long editLock = loaded.lockVersion();
        loaded.editContent(NEW_BODY, null, null, null, TimeProvider.fixed(T0.plusSeconds(60)));
        loaded.markMachineScan(MachineDecision.PASS, T0.plusSeconds(60), "label=100");
        contents.update(loaded, editLock);

        Content beforeReview = contents.findById(contentId).orElseThrow();
        assertThat(beforeReview.review()).isNull();
        long reviewLock = beforeReview.lockVersion();
        Instant reapprovedAt = T0.plusSeconds(120);
        beforeReview.approve(ReviewRecord.approved(PublicId.random(), reapprovedAt, "机审重审通过",
                ReviewRecord.EvidenceType.AUTO_MODEL, 1L), TimeProvider.fixed(reapprovedAt));
        contents.update(beforeReview, reviewLock);

        Content reloaded = contents.findById(contentId).orElseThrow();
        assertThat(reloaded.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(reloaded.publishAt()).as("重审通过仍按原定时时刻持有").isEqualTo(due);
        assertThat(contents.dueScheduledPublish(due.minusSeconds(1), 50)).isEmpty();
        assertThat(contents.dueScheduledPublish(due, 50)).extracting(row -> row.id())
                .containsExactly(contentId);

        long publishLock = reloaded.lockVersion();
        Content published = reloaded.publishIfDue(due);
        assertThat(published).isNotNull();
        contents.update(published, publishLock);

        Content finalRow = contents.findById(contentId).orElseThrow();
        assertThat(finalRow.status()).isEqualTo(ContentStatus.PUBLISHED);
        assertThat(finalRow.publishedAt()).isEqualTo(due);
        assertThat(finalRow.persistedBodyForStorage()).isEqualTo(NEW_BODY);
        assertThat(contents.dueScheduledPublish(due.plusSeconds(60), 50)).isEmpty();
    }
}
