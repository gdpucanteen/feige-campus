package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JooqSecondhandListingCommentRepository} 的 SQL 形状断言。
 *
 * <p>留言正文是按行 AAD 加密的密文，因此"先按主键取行、再在内存里判租户"这条默认路径的代价
 * 不是多读一行，而是<b>把他人留言解成明文并构造出完整聚合</b>之后才丢弃——越权的读取已经在
 * 进程里发生，filter 抹不掉它。本文件锁死：面向请求方的按 ID 读取必须带 {@code tenant_id} 谓词。
 */
class JooqSecondhandListingCommentRepositoryTest {

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final long TENANT = 1001L;

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqSecondhandListingCommentRepository repository =
            new JooqSecondhandListingCommentRepository(db.dsl(), new AesGcmCipher(KEY_32));

    @Test
    @DisplayName("findByIdInTenant：租户谓词进 WHERE，跨租户行根本不会被取出")
    void tenantScopedLookupFiltersInSql() {
        PublicId commentId = PublicId.random();

        assertThat(repository.findByIdInTenant(commentId, TENANT)).as("台架未预置行 → 空结果").isEmpty();

        String where = db.last().wherePart();
        assertThat(where).as("按主键读必须同时锁租户").contains("`tenant_id`");
        assertThat(where).contains("`id`");
        // 末位 1L 是 limit 的绑定值（MySQL 方言下 jOOQ 把 LIMIT 也当参数绑定），不是多出来的谓词
        assertThat(db.lastBindings()).containsExactly(UuidBytes.toBytes(commentId.uuid()), TENANT, 1L);
    }

    @Test
    @DisplayName("正对照：列表读路径本就带租户谓词（证明上一条断言看得见 tenant_id，不是恒真）")
    void listQueryCarriesTenantPredicateToo() {
        repository.findPageByListing(TENANT, PublicId.random(), null, 20);

        assertThat(db.last().wherePart()).contains("`tenant_id`").contains("`listing_id`")
                .contains("`state`");
    }

    @Test
    @DisplayName("内部读 findById 不带租户谓词：删除用例要靠它看到 DELETED 行，租户收口由调用方与本类的 findByIdInTenant 承担")
    void rawFindByIdStaysTenantAgnostic() {
        repository.findById(PublicId.random());

        List<String> where = List.of(db.last().wherePart());
        assertThat(where.get(0)).as("findById 只按主键，是本文件第一条断言的负对照").doesNotContain("`tenant_id`");
    }
}
