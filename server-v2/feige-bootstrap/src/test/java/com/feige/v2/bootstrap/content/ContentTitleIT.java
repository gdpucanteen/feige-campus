package com.feige.v2.bootstrap.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.content.JooqContentRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 内容标题在真实 MySQL 上的往返。
 *
 * <p>为什么必须有真库这一级：标题此前是"契约有、列也有、代码没有"的第三条断链——聚合不持有、
 * 仓储 INSERT 里写死 NULL、UPDATE 的 SET 也不含它，所以只补聚合与出口映射，行仍然会是 NULL。
 * 内存替身按语句形状断言照不见这件事：写路径少绑一列、UPDATE 的 SET 少一列、读投影少一列，
 * 都只有在把行真落进 InnoDB 再读回来时才暴露。
 *
 * <p>三条例外的口径在这里一并钉住：标题<b>明文</b>入库（正文/附言/失物招领才走密文列）、
 * 改名走 CAS 且版本不回退、清空标题必须真的落 NULL（"只增不改"的 UPDATE 会让撤回的标题一直挂着）。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("内容标题（真库）：明文入库 / 回读 / 改名与清空")
class ContentTitleIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final byte[] CIPHER_KEY = new byte[32];
    private static final Instant T0 = Instant.parse("2026-09-21T10:00:00Z");
    private static final long TENANT = 7391L;
    private static final String TITLE = "今晚操场有流星雨";
    private static final String BODY = "正文：集合在东门。";

    static {
        Arrays.fill(CIPHER_KEY, (byte) 0x51);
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

    private static Content newPost(String title) {
        PublicId contentId = PublicId.random();
        PublicId authorId = PublicId.random();
        ContentVisibilitySnapshot visibility = new ContentVisibilitySnapshot(contentId, TENANT, authorId,
                VerificationStatus.VERIFIED, TENANT, false, PublicId.random(),
                ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY, 1L);
        return Content.create(new Content.NewContent(contentId, TENANT, authorId, ContentType.POST,
                PublicId.random(), title, Set.of(), List.of(), BODY, null, null, null, null, List.of()),
                visibility, TimeProvider.fixed(T0));
    }

    /** BINARY(16) 主键的物理形态。 */
    private static byte[] rowKey(PublicId id) {
        return UuidBytes.toBytes(id.value());
    }

    /** 直接读物理列：绕开仓储映射，才能证明"列里真有这个值"而不是映射层自说自话。 */
    private static String titleColumnOf(PublicId id) {
        return jdbc.queryForObject("select title from content where id = ?", String.class, rowKey(id));
    }

    private static long versionOf(PublicId id) {
        return jdbc.queryForObject("select version from content where id = ?", Long.class, rowKey(id));
    }

    @Test
    @DisplayName("带标题发布：明文落在 content.title 上，回读得到的仍是同一个值")
    void titleSurvivesInsertAndRead() {
        Content post = newPost(TITLE);

        contents.insert(post.toRecord());

        assertThat(titleColumnOf(post.id())).as("标题列必须真被写入，而不是聚合改了、行里还是 NULL")
                .isEqualTo(TITLE);
        assertThat(contents.findById(post.id()).orElseThrow().toRecord().title()).isEqualTo(TITLE);
    }

    @Test
    @DisplayName("改名走 CAS：版本按期望+1 推进，标题随编辑覆写，正文一个字节都不动")
    void renameBumpsVersionAndRewritesTitle() {
        Content post = newPost(TITLE);
        contents.insert(post.toRecord());

        Content loaded = contents.findById(post.id()).orElseThrow();
        long expectedLock = loaded.lockVersion();
        loaded.editContent(null, null, null, "改名后的标题", TimeProvider.fixed(T0.plusSeconds(60)));

        contents.update(loaded, expectedLock);

        assertThat(titleColumnOf(post.id())).isEqualTo("改名后的标题");
        assertThat(versionOf(post.id())).isEqualTo(expectedLock + 1);
        assertThat(contents.findById(post.id()).orElseThrow().persistedBodyForStorage()).isEqualTo(BODY);
    }

    @Test
    @DisplayName("清空标题要真的落 NULL：撤回的标题不能因为 UPDATE 只增不改而一直挂着")
    void clearingTitlePersistsNull() {
        Content post = newPost(TITLE);
        contents.insert(post.toRecord());

        Content loaded = contents.findById(post.id()).orElseThrow();
        long expectedLock = loaded.lockVersion();
        loaded.editContent(null, null, null, "   ", TimeProvider.fixed(T0.plusSeconds(120)));

        contents.update(loaded, expectedLock);

        assertThat(titleColumnOf(post.id())).isNull();
        assertThat(loaded.toRecord().title()).isNull();
    }

    @Test
    @DisplayName("超过契约 120 码点的标题在领域层就被拒，库里不留半套事实")
    void overlongTitleNeverReachesStorage() {
        Content post = newPost("题".repeat(120));
        contents.insert(post.toRecord());

        Content loaded = contents.findById(post.id()).orElseThrow();
        assertThatThrownBy(() -> loaded.editContent(null, null, null, "题".repeat(121),
                TimeProvider.fixed(T0.plusSeconds(180))))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThat(titleColumnOf(post.id())).as("失败的一次编辑不得留下半套事实").isEqualTo("题".repeat(120));
        assertThat(versionOf(post.id())).as("聚合内校验失败不得推进版本").isEqualTo(1L);
    }

    @Test
    @DisplayName("存量长标题（121~200 字）仍然读得出来：读取按列宽把，不按契约 120 把")
    void legacyTitleBeyondContractCapStaysReadable() {
        Content post = newPost(TITLE);
        contents.insert(post.toRecord());
        // 模拟 Task 14 把 V1 bbs_content.title（同样是 VARCHAR(200)）整段搬进来的存量行：
        // 写路径永远产不出这种值，但库里可能已经有。
        String legacy = "题".repeat(150);
        assertThat(jdbc.update("update content set title = ? where id = ?", legacy, rowKey(post.id())))
                .as("存量行必须能落到 200 字列宽里").isEqualTo(1);

        Content reread = contents.findById(post.id()).orElseThrow();

        assertThat(reread.toRecord().title())
                .as("按契约 120 在读取路径上拒，会让这一行内容每次读都抛 VALIDATION_FAILED")
                .isEqualTo(legacy);
        // 存量能读不等于新增可以超：写路径仍然只认 120。
        assertThatThrownBy(() -> reread.editContent(null, null, null, "题".repeat(121),
                TimeProvider.fixed(T0.plusSeconds(240))))
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }
}
