package com.feige.v2.bootstrap.lowcode;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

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

import com.feige.v2.infrastructure.db.platform.JooqMediaObjectRepository;
import com.feige.v2.infrastructure.db.platform.JooqPageTemplateRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.media.MediaObject;
import com.feige.v2.platform.operation.PageModel;
import com.feige.v2.platform.operation.PagePublisher;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.platform.port.MediaObjectRepository;
import com.feige.v2.platform.port.PageTemplateRepository;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 低代码页面/媒体适配器真库 IT：补两条新查询的真库欠账——
 * {@code page_revision} 修订线元数据（{@code revisionSummaries}，服务端修订历史端点的数据面）
 * 与 {@code pageApprovedWithinTenant}（管理端素材库，APPROVED/未隔离/未删除过滤 + 游标 keyset）。
 * 此前两者只有 Mock/Fake 覆盖，DATETIME(6) 往返、密文解密、二进制 id 排序从未在真库上验证过。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("低代码页面/媒体适配器（真库）：修订线元数据往返与排序 / 素材库过滤与游标 keyset")
class PageLowcodeAdaptersIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final byte[] CIPHER_KEY = new byte[32];

    static {
        java.util.Arrays.fill(CIPHER_KEY, (byte) 0x4A);
    }

    private static JdbcTemplate jdbc;
    private static PageTemplateRepository pages;
    private static MediaObjectRepository mediaObjects;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway（含 V7 page_* 三表）必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        var dsl = DSL.using(dataSource, org.jooq.SQLDialect.MYSQL);
        pages = new JooqPageTemplateRepository(dsl, new AesGcmCipher(CIPHER_KEY));
        mediaObjects = new JooqMediaObjectRepository(dsl);
    }

    private static byte[] bytes(PublicId id) {
        UUID uuid = id.uuid();
        ByteBuffer buffer = ByteBuffer.allocate(16);
        buffer.putLong(uuid.getMostSignificantBits());
        buffer.putLong(uuid.getLeastSignificantBits());
        return buffer.array();
    }

    private record PageFixture(PublicId templateId, long tenantId) {
    }

    private PageFixture newTemplate(long tenantId) {
        PublicId templateId = PublicId.random();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        PageModel.Template template = PageModel.Template.create(templateId, tenantId, "page-" + templateId.value().substring(0, 8),
                "真库IT页面", now);
        assertThat(pages.insertTemplate(template)).isTrue();
        return new PageFixture(templateId, tenantId);
    }

    private static final String REVISION_SCHEMA = "{\"schemaVersion\":\"3.0\",\"pageKey\":\"home\"}";

    private static String sha256Hex(String text) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private void appendRevision(PageFixture page, int revision, PublicId createdBy, Instant createdAt) {
        PageModel.Revision revisionRow = new PageModel.Revision(PublicId.random(), page.tenantId(), page.templateId(),
                revision, REVISION_SCHEMA, sha256Hex(REVISION_SCHEMA), createdBy, createdAt);
        assertThat(pages.appendRevision(revisionRow)).isTrue();
    }

    private MediaObject media(PublicId id, long tenantId, String state, boolean quarantined, Instant deletedAt) {
        return new MediaObject(id, tenantId, PublicId.random(), "tenant/" + id.value() + ".png", "image/png",
                1024L, "a".repeat(64), "image/png", state, quarantined, null,
                Instant.now().truncatedTo(ChronoUnit.MICROS), deletedAt, false, 1L);
    }

    @Test
    void agreementImpactReadsOnlyOnlineRevisionsInTheActiveSchoolAcrossSparsePages() {
        long school = 8991L;
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        PublicId actor = PublicId.random();
        String articleLink = """
                {"schemaVersion":"3.0","pageKey":"home","actions":[
                  {"id":"open-rules","actionType":"navigate","config":{"target":"internal-page","pageKey":"agreement",
                    "params":{"docKey":{"type":"literal","value":"TRADING_RULES"}}}},
                  {"id":"open-directory","actionType":"navigate","config":{"target":"internal-page","pageKey":"agreement"}}
                ]}
                """;
        for (int index = 1; index <= 20; index++) {
            addImpactScheme(school, "scan-%02d".formatted(index), REVISION_SCHEMA, actor, now, false);
        }
        PublicId matching = addImpactScheme(school, "scan-21", articleLink, actor, now, false);
        addImpactScheme(school, "scan-22", articleLink, actor, now, true);
        addImpactScheme(8992L, "scan-23", articleLink, actor, now, false);
        assertThat(pages.appendRevision(new PageModel.Revision(PublicId.random(), school, matching, 2,
                REVISION_SCHEMA, sha256Hex(REVISION_SCHEMA), actor, now))).isTrue();

        var operator = new ActiveTenant(actor, school, school, ActorRole.PLATFORM_ADMIN, 1L, java.util.Set.of(0L));
        var publisher = new PagePublisher(pages, org.mockito.Mockito.mock(com.feige.v2.platform.port.DomainEventPublisher.class),
                TimeProvider.fixed(now));
        var first = publisher.agreementReferences(operator, "TRADING_RULES", null);
        assertThat(first.items()).isEmpty();
        assertThat(first.hasMore()).isTrue();
        assertThat(first.nextCursor()).isEqualTo("scan-20");
        var second = publisher.agreementReferences(operator, "TRADING_RULES", first.nextCursor());
        assertThat(second.hasMore()).isFalse();
        assertThat(second.items()).singleElement().satisfies(reference -> {
            assertThat(reference.pageId()).isEqualTo(matching.value());
            assertThat(reference.revision()).isEqualTo(1);
            assertThat(reference.actionIds()).containsExactly("open-rules");
        });
    }

    private static PublicId addImpactScheme(long school, String slug, String schema, PublicId actor, Instant now,
                                           boolean archived) {
        PublicId id = PublicId.random();
        var template = PageModel.Template.create(id, school, slug, slug, now)
                .withHeadRevision(1, now).withPublishedRevision(1, now);
        assertThat(pages.insertTemplate(archived ? template.archived(now) : template)).isTrue();
        assertThat(pages.appendRevision(new PageModel.Revision(PublicId.random(), school, id, 1,
                schema, sha256Hex(schema), actor, now))).isTrue();
        return id;
    }

    @Test
    @DisplayName("revisionSummaries：最新在前、createdBy/createdAt 真库往返、limit 生效；schema 密文不入元数据查询")
    void revisionSummariesRoundTrip() {
        PageFixture page = newTemplate(8801L);
        PublicId author1 = PublicId.random();
        PublicId author2 = PublicId.random();
        Instant t1 = Instant.now().truncatedTo(ChronoUnit.MICROS);
        appendRevision(page, 1, author1, t1);
        appendRevision(page, 2, author1, t1.plusSeconds(60));
        appendRevision(page, 3, author2, t1.plusSeconds(120));

        List<PageModel.RevisionSummary> summaries = pages.revisionSummaries(page.templateId(), 10);

        assertThat(summaries).as("三条修订全部返回").hasSize(3);
        assertThat(summaries.stream().map(PageModel.RevisionSummary::revision).toList())
                .as("最新在前").containsExactly(3, 2, 1);
        assertThat(summaries.get(0).createdBy()).isEqualTo(author2);
        assertThat(summaries.get(0).createdAt().truncatedTo(ChronoUnit.MICROS)).isEqualTo(t1.plusSeconds(120));
        assertThat(summaries.get(2).createdBy()).isEqualTo(author1);

        assertThat(pages.revisionSummaries(page.templateId(), 2))
                .as("limit 生效").hasSize(2);

        // 元数据查询不得解密 schema：真库直查确认列仍是密文
        var row = jdbc.queryForMap("SELECT schema_ciphertext FROM page_revision WHERE template_id = ? AND revision = 1",
                bytes(page.templateId()));
        assertThat(new String((byte[]) row.get("schema_ciphertext"))).doesNotContain("schemaVersion");

        // 单修订读取走解密：明文往返一致
        PageModel.Revision revision = pages.revision(page.templateId(), 2).orElseThrow();
        assertThat(revision.schema()).isEqualTo(REVISION_SCHEMA);
        assertThat(revision.createdAt().truncatedTo(ChronoUnit.MICROS)).isEqualTo(t1.plusSeconds(60));
    }

    @Test
    @DisplayName("真库防篡改：校验和列被改写的修订读取即拒绝（append-only 事实不被冒用）")
    void tamperedRevisionRejected() {
        PageFixture page = newTemplate(8802L);
        appendRevision(page, 1, PublicId.random(), Instant.now().truncatedTo(ChronoUnit.MICROS));

        // 校验和列被改写（密文本身完好、解密可过）：读取时校验和比对必须拒绝
        jdbc.update("UPDATE page_revision SET schema_checksum = ? WHERE template_id = ? AND revision = 1",
                "f".repeat(64), bytes(page.templateId()));

        org.assertj.core.api.Assertions.assertThatCode(() -> pages.revision(page.templateId(), 1))
                .hasMessageContaining("校验和不一致");
    }

    @Test
    @DisplayName("pageApprovedWithinTenant：只出本租户 APPROVED 且未隔离未删除的媒体；游标 keyset 翻页与租户隔离")
    void approvedLibraryFilterAndCursor() {
        long tenantA = 8901L;
        long tenantB = 8902L;
        MediaObjectRepository repo = mediaObjects;

        PublicId approved1 = PublicId.random();
        PublicId approved2 = PublicId.random();
        List<PublicId> approvedIds = new ArrayList<>(List.of(approved1, approved2));

        // 本租户：APPROVED 在库（应返回）
        assertThat(repo.insert(media(approved1, tenantA, MediaObject.APPROVED, false, null))).isTrue();
        assertThat(repo.insert(media(approved2, tenantA, MediaObject.APPROVED, false, null))).isTrue();
        // 本租户：逻辑删除 / 隔离 / 待审（一律不返回）
        assertThat(repo.insert(media(PublicId.random(), tenantA, MediaObject.APPROVED, false,
                Instant.now()))).isTrue();
        assertThat(repo.insert(media(PublicId.random(), tenantA, MediaObject.APPROVED, true, null))).isTrue();
        assertThat(repo.insert(media(PublicId.random(), tenantA, MediaObject.PENDING, false, null))).isTrue();
        // 邻租户：APPROVED 在库（租户隔离，不返回）
        PublicId otherTenant = PublicId.random();
        assertThat(repo.insert(media(otherTenant, tenantB, MediaObject.APPROVED, false, null))).isTrue();

        CursorPage<MediaObject> page = repo.pageApprovedWithinTenant(tenantA, null, 10);
        assertThat(page.items()).hasSize(2);
        List<byte[]> idBytes = page.items().stream().map(MediaObject::id).map(id -> bytes(id)).toList();
        assertThat(idBytes).as("按二进制 id 升序").isSortedAccordingTo((a, b) -> java.util.Arrays.compare(a, b));
        assertThat(page.items().stream().map(MediaObject::id).toList()).containsExactlyInAnyOrder(approved1, approved2);
        assertThat(page.hasMore()).isFalse();

        // 游标 keyset：limit=1 翻两页拿全且不重复
        CursorPage<MediaObject> firstPage = repo.pageApprovedWithinTenant(tenantA, null, 1);
        assertThat(firstPage.items()).hasSize(1);
        assertThat(firstPage.hasMore()).isTrue();
        PublicId cursor = firstPage.items().get(0).id();
        CursorPage<MediaObject> secondPage = repo.pageApprovedWithinTenant(tenantA, cursor, 1);
        assertThat(secondPage.items()).hasSize(1);
        assertThat(secondPage.items().get(0).id()).isNotEqualTo(cursor);
        List<PublicId> combined = List.of(firstPage.items().get(0).id(), secondPage.items().get(0).id());
        assertThat(combined).containsExactlyInAnyOrder(approved1, approved2);

        // 批量插入 id 升序断言辅助：approvedIds 有序性自检（UUIDv7 时间有序则天然成立）
        approvedIds.sort((a, b) -> java.util.Arrays.compare(bytes(a), bytes(b)));
        assertThat(approvedIds).hasSize(2);
    }
}
