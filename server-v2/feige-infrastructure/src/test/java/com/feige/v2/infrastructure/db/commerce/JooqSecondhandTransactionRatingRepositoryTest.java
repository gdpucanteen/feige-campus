package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating.Dimensions;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating.RatedSide;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JooqSecondhandTransactionRatingRepositoryTest {

    private static final Field<byte[]> ID = DSL.field(DSL.name("id"), byte[].class);
    private static final Field<Long> TENANT = DSL.field(DSL.name("tenant_id"), Long.class);
    private static final Field<byte[]> BUYER = DSL.field(DSL.name("buyer_id"), byte[].class);
    private static final Field<byte[]> SELLER = DSL.field(DSL.name("seller_id"), byte[].class);
    private static final Field<String> STATE = DSL.field(DSL.name("order_state"), String.class);
    private static final Field<LocalDateTime> COMPLETED_AT = DSL.field(DSL.name("completed_at"), LocalDateTime.class);
    private static final Instant NOW = Instant.parse("2026-10-01T08:00:00Z");

    private static final com.feige.v2.infrastructure.security.AesGcmCipher CIPHER =
            new com.feige.v2.infrastructure.security.AesGcmCipher(
                    "0123456789abcdef0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.UTF_8));

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqSecondhandTransactionRatingRepository repository =
            new JooqSecondhandTransactionRatingRepository(db.dsl(), CIPHER);

    @Test
    @DisplayName("璁㈠崟鏂硅鍙栧湪 SQL 涓悓鏃堕檺瀹氱鎴峰拰璁㈠崟 ID")
    void orderLookupIsTenantScoped() {
        PublicId orderId = PublicId.random();
        PublicId buyerId = PublicId.random();
        PublicId sellerId = PublicId.random();
        db.enqueueRows(new Field<?>[] {ID, TENANT, BUYER, SELLER, STATE, COMPLETED_AT},
                new Object[] {UuidBytes.toBytes(orderId.uuid()), 71L, UuidBytes.toBytes(buyerId.uuid()),
                        UuidBytes.toBytes(sellerId.uuid()), "COMPLETED",
                        LocalDateTime.ofInstant(NOW.minusSeconds(172_800), ZoneOffset.UTC)});

        var facts = repository.findOrder(71L, orderId).orElseThrow();

        assertThat(facts.buyerId()).isEqualTo(buyerId);
        assertThat(facts.sellerId()).isEqualTo(sellerId);
        assertThat(facts.state().name()).isEqualTo("COMPLETED");
        // completed_at 列回读（评价窗口按完结时刻起算的数据面）；未完结单该列为 NULL
        assertThat(facts.completedAt()).isEqualTo(NOW.minusSeconds(172_800));
        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("from `secondhand_order`").contains("`tenant_id` = ?")
                .contains("`id` = ?");
        assertThat(db.lastBindings()[0]).isEqualTo(71L);
    }

    @Test
    @DisplayName("insert 浣跨敤鏁版嵁搴撳敮涓€绾︽潫澶勭悊閲嶅璇勪环锛屽苟鍙皢鍞竴鍐茬獊杞负 false")
    void duplicateRatingMapsOnlyUniqueConflictToFalse() {
        SecondhandTransactionRating rating = new SecondhandTransactionRating(PublicId.random(), 71L,
                PublicId.random(), PublicId.random(), PublicId.random(), RatedSide.BUYER, 90,
                new Dimensions(89, 92, 88), "椤哄埄", NOW);

        assertThat(repository.insert(rating)).isTrue();
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).startsWith("insert into `secondhand_transaction_rating`");
        assertThat(db.lastBindings()).contains(71L, "BUYER", 90,
                LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        // 正文只落密文：明文不得再作为任何绑定；密文必须能用本行 AAD 解回原文
        assertThat(db.lastBindings()).as("comment_text 列不应再收到明文").doesNotContain(rating.comment());
        java.util.Arrays.stream(db.lastBindings())
                .filter(b -> b instanceof byte[])
                .map(b -> (byte[]) b)
                .filter(b -> rating.comment().equals(decryptOrNull(b, rating)))
                .findFirst()
                .orElseThrow(() -> new AssertionError("没有可用本行 AAD 解开的正文密文"));

        db.enqueueDuplicateKey("uk_sh_rating_order_rater");
        assertThat(repository.insert(rating)).isFalse();

        db.enqueueFailure(new org.jooq.exception.DataAccessException("connection dead"));
        org.assertj.core.api.Assertions.assertThatExceptionOfType(org.jooq.exception.DataAccessException.class)
                .isThrownBy(() -> repository.insert(rating));
    }

    @Test
    @DisplayName("用户评价列表同时按租户和被评价用户过滤，并按创建时间稳定排序")
    void listIsTenantAndRateeScoped() {
        PublicId ratingId = PublicId.random();
        PublicId orderId = PublicId.random();
        PublicId raterId = PublicId.random();
        PublicId rateeId = PublicId.random();
        db.enqueueRows(new Field<?>[] {ID, TENANT, DSL.field(DSL.name("order_id"), byte[].class),
                        DSL.field(DSL.name("rater_id"), byte[].class), DSL.field(DSL.name("ratee_id"), byte[].class),
                        DSL.field(DSL.name("rated_side"), String.class), DSL.field(DSL.name("score"), Integer.class),
                        DSL.field(DSL.name("communication"), Integer.class), DSL.field(DSL.name("item_accuracy"), Integer.class),
                        DSL.field(DSL.name("handoff"), Integer.class), DSL.field(DSL.name("comment_text"), String.class),
                        DSL.field(DSL.name("comment_ciphertext"), byte[].class),
                        DSL.field(DSL.name("created_at"), LocalDateTime.class)},
                new Object[] {UuidBytes.toBytes(ratingId.uuid()), 71L, UuidBytes.toBytes(orderId.uuid()),
                        UuidBytes.toBytes(raterId.uuid()), UuidBytes.toBytes(rateeId.uuid()), "BUYER", 92, 90, 94, 92,
                        "顺利", null, LocalDateTime.ofInstant(NOW, ZoneOffset.UTC)});

        var result = repository.findForUser(71L, rateeId);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).ratingId()).isEqualTo(ratingId);
        assertThat(result.get(0).rateeId()).isEqualTo(rateeId);
        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("from `secondhand_transaction_rating`")
                .contains("`tenant_id` = ?").contains("`ratee_id` = ?")
                .contains("order by");
        assertThat(db.lastBindings()[0]).isEqualTo(71L);
        assertThat(db.lastBindings()[1]).isEqualTo(UuidBytes.toBytes(rateeId.uuid()));
    }
    @Test
    @DisplayName("璁㈠崟璇勪环鍒楄〃鎸夌鎴峰拰璁㈠崟杩囨护")
    void listIsTenantAndOrderScoped() {
        PublicId orderId = PublicId.random();

        assertThat(repository.findForOrder(71L, orderId)).isEmpty();

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("from `secondhand_transaction_rating`")
                .contains("`tenant_id` = ?").contains("`order_id` = ?")
                .contains("order by");
        assertThat(db.lastBindings()[0]).isEqualTo(71L);
    }

    @Test
    @DisplayName("重加密扫描排除已记入跳过表的行：NOT EXISTS durable_job，business_key 由 hex(id) 在 SQL 侧同源算出")
    void pendingEncryptionExcludesSkippedRows() {
        PublicId ratingId = PublicId.random();
        db.enqueueRows(new Field<?>[] {ID, DSL.field(DSL.name("comment_text"), String.class)},
                new Object[] {UuidBytes.toBytes(ratingId.uuid()), "存量明文"});

        var pending = repository.pendingCommentEncryption(50);

        assertThat(pending).hasSize(1);
        assertThat(pending.get(0).ratingId()).isEqualTo(ratingId);
        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("from `secondhand_transaction_rating`")
                .contains("`comment_ciphertext` is null").contains("`comment_text` is not null")
                .contains("not exists").contains("from `durable_job`")
                .contains("`job_type` = ?").contains("concat('secondhand-comment-encrypt:', hex(")
                .contains("order by").contains("limit ?");
        // job_type 绑定值必须与 markEncryptionFailed 写入的类型逐字一致，否则排除永远落空
        assertThat(db.lastBindings()).contains(JooqSecondhandTransactionRatingRepository.ENCRYPT_SKIP_JOB_TYPE);
    }

    @Test
    @DisplayName("markEncryptionFailed 写 durable_job 一条 BLOCKED 跳过行，key 为前缀+主键 HEX；撞键转 false")
    void markEncryptionFailedInsertsBlockedSkipRow() {
        PublicId ratingId = PublicId.random();
        String expectedKey = "secondhand-comment-encrypt:" + java.util.HexFormat.of().withUpperCase()
                .formatHex(UuidBytes.toBytes(ratingId.uuid()));

        assertThat(repository.markEncryptionFailed(ratingId, "IllegalStateException: AAD 不匹配", NOW)).isTrue();

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).startsWith("insert into `durable_job`");
        assertThat(db.lastBindings()).contains("SECONDHAND_COMMENT_ENCRYPT_SKIP", expectedKey, "BLOCKED",
                "IllegalStateException: AAD 不匹配", LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));

        db.enqueueDuplicateKey("uk_job_business_key");
        assertThat(repository.markEncryptionFailed(ratingId, "again", NOW)).isFalse();

        db.enqueueFailure(new org.jooq.exception.DataAccessException("connection dead"));
        org.assertj.core.api.Assertions.assertThatExceptionOfType(org.jooq.exception.DataAccessException.class)
                .isThrownBy(() -> repository.markEncryptionFailed(ratingId, "again", NOW));
    }

    @Test
    @DisplayName("明文积压读数整表 COUNT；跳过行仍计入（跳过不是清完）")
    void pendingEncryptionCountUsesWholeTablePredicate() {
        db.enqueueRows(new Field<?>[] {DSL.field(DSL.name("count(*)"), Integer.class)},
                new Object[] {7});

        assertThat(repository.pendingCommentEncryptionCount()).isEqualTo(7L);

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("count(").contains("from `secondhand_transaction_rating`")
                .contains("`comment_ciphertext` is null").contains("`comment_text` is not null");

        db.enqueueEmptySelect();
        assertThat(repository.pendingCommentEncryptionCount()).isZero();
    }

    private static String decryptOrNull(byte[] ciphertext,
                                        com.feige.v2.commerce.domain.trade.SecondhandTransactionRating rating) {
        try {
            return CIPHER.decryptToText(ciphertext,
                    com.feige.v2.infrastructure.db.commerce.JooqSecondhandTransactionRatingRepository
                            .aad(rating.ratingId()));
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
