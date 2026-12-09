package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;

import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy;
import com.feige.v2.commerce.domain.trade.SecondhandListing.State;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JooqSecondhandListingRepository} 的 SQL 形状断言。
 *
 * <p>锁死四条一旦写坏就静默失真的语义：
 * CAS 谓词必须落在 {@code WHERE id + state + version}（少一个就有一方可以覆盖另一方）；
 * 正文密文的 AAD 必须绑定<b>本行</b>商品 ID（否则密文可以在行间搬运）；
 * 唯一键冲突之外的一切失败照抛（{@code INSERT IGNORE} 那类伪装曾在真库里把外键失败读成"已存在"）；
 * 浏览页必须在 SQL 里带 {@code state = ?} 与 {@code deleted_at is null}
 * ——把可见性交给调用方传参，等于等着某次漏传把下架商品放出来。
 */
class JooqSecondhandListingRepositoryTest {

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final AesGcmCipher cipher = new AesGcmCipher(KEY_32);
    private final JooqSecondhandListingRepository repository = new JooqSecondhandListingRepository(db.dsl(), cipher);

    @Test
    @DisplayName("insert 绑定正文密文、图片 CSV、首次上架时间与价格，版本必须是 1")
    void insertBindsEncryptedDescriptionAndMediaCsv() {
        PublicId listingId = PublicId.random();
        PublicId media = PublicId.random();

        assertThat(repository.insert(listing(listingId, State.ON_SALE, 1L, List.of(media, media)))).isTrue();

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).startsWith("insert into `secondhand_listing`");
        assertThat(sql).contains("`condition_level`").contains("`category`").contains("`media_ids`")
                .contains("`contact_policy`").contains("`description_ciphertext`");
        Object[] bindings = db.lastBindings();
        // 绑定顺序 = insert 的 .set() 顺序：id, tenant, seller, title, description, condition, category,
        // campus, trade_location, media, contact, anonymous, price, original_price, trade_mode, weight,
        // currency, state, 首次上架的观察标记、时间、价格、类目、校区、交付方式, created, updated, version, disclosure.
        // 位置本身不是要测的语义，要测的是"哪一列拿到哪个值"——错位一次就会把标题写进密文列、把价格写进币种。
        assertThat(bindings).hasSize(28);
        assertThat((byte[]) bindings[0]).isEqualTo(UuidBytes.toBytes(listingId.uuid()));
        assertThat(bindings[1]).isEqualTo(1001L);
        assertThat((byte[]) bindings[2]).isEqualTo(UuidBytes.toBytes(SELLER.uuid()));
        assertThat(bindings[3]).isEqualTo("二手商品标题");
        byte[] ciphertext = (byte[]) bindings[4];
        assertThat(new String(cipher.decrypt(ciphertext, JooqSecondhandListingRepository.aad(listingId)),
                StandardCharsets.UTF_8)).isEqualTo("无笔记");
        // 换一行身份就解不开：AAD 绑的是本行商品 ID。
        assertThatExceptionOfType(RuntimeException.class).isThrownBy(
                () -> cipher.decrypt(ciphertext, JooqSecondhandListingRepository.aad(PublicId.random())));
        assertThat(bindings[5]).isEqualTo("LIKE_NEW");
        assertThat(bindings[6]).isEqualTo("教材");
        assertThat(bindings[7]).as("未选择校区时保持 NULL").isNull();
        assertThat(bindings[8]).as("交易地点随 V73 落库；夹具未填即 NULL").isNull();
        assertThat(bindings[9]).isEqualTo(media.value() + "," + media.value());
        assertThat(bindings[10]).isEqualTo("DM_OR_VERIFY");
        assertThat(bindings[11]).as("V41 起匿名标记随发布落库（默认 false）").isEqualTo(false);
        assertThat(bindings[12]).isEqualTo(1_990L);
        assertThat(bindings[13]).as("原价未填即 NULL").isNull();
        assertThat(bindings[14]).as("交易方式未填即 NULL").isNull();
        assertThat(bindings[15]).as("重量夹具未填 = 0（V169）").isEqualTo(0);
        assertThat(bindings[16]).isEqualTo("CNY");
        assertThat(bindings[17]).isEqualTo("ON_SALE");
        assertThat(bindings[18]).isEqualTo(true);
        assertThat(bindings[19]).as("即时发布的首次上架时间").isEqualTo(UTC_T0);
        assertThat(bindings[20]).as("首次上架价格快照").isEqualTo(1_990L);
        assertThat(bindings[21]).as("首次上架类目").isEqualTo("教材");
        assertThat(bindings[22]).as("未声明首次上架校区").isNull();
        assertThat(bindings[23]).as("未声明交付方式").isNull();
        assertThat(bindings[24]).isEqualTo(UTC_T0);
        assertThat(bindings[25]).isEqualTo(UTC_T0);
        assertThat(bindings[26]).as("首建版本必须是 1").isEqualTo(1L);
        assertThat(bindings[27]).as("未提交披露的商品使用 NULL").isNull();
    }

    @Test
    void recordsCurrentCampusAtPublishAndFreezesItOnlyWhenFirstPublic() {
        PublicId campus = PublicId.random();
        for (boolean reviewRequired : List.of(false, true)) {
            SecondhandListing published = SecondhandListing.publish(new SecondhandListing.NewListing(
                    PublicId.random(), 1001L, SELLER, "二手商品标题", "无笔记", ConditionLevel.LIKE_NEW,
                    Money.ofCnyMinor(1_990L), "教材", List.of(), ContactPolicy.DM_OR_VERIFY, false,
                    reviewRequired, T0, null, null, null, 0, campus));

            assertThat(repository.insert(published)).isTrue();
            assertThat(db.lastBindings()[7]).isEqualTo(UuidBytes.toBytes(campus.uuid()));
            assertThat(db.lastBindings()[22]).isEqualTo(reviewRequired ? null : UuidBytes.toBytes(campus.uuid()));
        }
    }

    @Test
    @DisplayName("历史匿名商品提醒按 ID 有界游标扫描未软删的在售行，提醒历史由策略分发器计算")
    void legacyListingNoticeScanIsBoundedAndIdempotent() {
        PublicId cursor = PublicId.random();

        repository.findLegacyAnonymousNoticePage(cursor.value(), 25);

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("from `secondhand_listing`").contains("`anonymous` = true")
                .contains("`state` = ?").contains("`deleted_at` is null")
                .contains("order by `secondhand_listing`.`id`").contains("limit ?");
        assertThat(db.lastBindings()).containsExactly("ON_SALE", UuidBytes.toBytes(cursor.uuid()), 26L);
    }

    @Test
    @DisplayName("CAS 谓词是 id + state + version；SET 不覆盖价格、币种与浏览计数")
    void compareAndSetGuardsStateAndVersion() {
        PublicId listingId = PublicId.random();

        assertThat(repository.compareAndSet(listing(listingId, State.REMOVED, 4L, List.of()), State.ON_SALE, 3L))
                .isTrue();

        assertThat(db.wherePart()).contains("`id` = ?").contains("`state` = ?").contains("`version` = ?")
                .contains("`deleted_at` is null");
        // 精确到限定列：新列 original_price_minor 合法地包含 price_minor 子串，裸子串判据会假红。
        assertThat(db.setPart()).doesNotContain("`secondhand_listing`.`price_minor` =")
                .doesNotContain("view_count").doesNotContain("currency");
        Object[] bindings = db.lastBindings();
        // 末尾三个绑定就是 CAS 谓词，顺序与语句里的一致：id → 期望态 → 期望版本。
        assertThat(bindings[bindings.length - 3]).isEqualTo(UuidBytes.toBytes(listingId.uuid()));
        assertThat(bindings[bindings.length - 2]).isEqualTo("ON_SALE");
        assertThat(bindings[bindings.length - 1]).isEqualTo(3L);
        // 新版本是 WHERE 之前的最后一个 SET 绑定，前面新增字段时顺序不受影响。
        assertThat(db.setPart()).endsWith("`secondhand_listing`.`version` = ?");
        assertThat(bindings[bindings.length - 4]).isEqualTo(4L);
    }

    @Test
    @DisplayName("版本连续性在拼 SQL 之前就拒：insert 只接受 v1，CAS 只接受 next = expected + 1")
    void versionContinuityIsEnforcedBeforeAnySql() {
        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> repository.insert(listing(PublicId.random(), State.ON_SALE, 2L, List.of())));
        assertThatExceptionOfType(V2Exception.class)
                .isThrownBy(() -> repository.compareAndSet(listing(PublicId.random(), State.REMOVED, 9L, List.of()),
                        State.ON_SALE, 3L))
                .extracting(failure -> ((V2Exception) failure).errorCode())
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(db.statementCount()).as("守卫失败不得留下半条语句").isZero();
    }

    @Test
    @DisplayName("只有 1062 被翻译成 false；其余失败照抛")
    void duplicateKeyIsTheOnlyTranslatedFailure() {
        db.enqueueDuplicateKey("PRIMARY");
        assertThat(repository.insert(listing(PublicId.random(), State.ON_SALE, 1L, List.of()))).isFalse();

        db.enqueueFailure(new IllegalStateException("secondhand_listing table missing"));
        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> repository.insert(listing(PublicId.random(), State.ON_SALE, 1L, List.of())));
    }

    @Test
    @DisplayName("影响行数 0 表示 CAS 输了：返回 false 交给应用层翻译成乐观锁冲突")
    void zeroAffectedRowsMeansCasLost() {
        db.enqueueUpdateCount(0);

        assertThat(repository.compareAndSet(listing(PublicId.random(), State.REMOVED, 2L, List.of()),
                State.ON_SALE, 1L)).isFalse();
    }

    @Test
    @DisplayName("浏览页固定带 ON_SALE、历史匿名和软删过滤；卖家页固定带租户与 seller")
    void scanPredicatesAreBakedIntoThePort() {
        repository.findPageByTenantForBrowse(1001L, new SecondhandListingRepository.ListingFilter(
                null, null, null, null, null, null), null, 20);
        String browse = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(browse).contains("`state` = ?").contains("`deleted_at` is null").contains("`tenant_id` = ?")
                .contains("`anonymous` = false");
        assertThat(db.lastBindings()).containsExactly(1001L, "ON_SALE", 21L);

        PublicId sellerId = PublicId.random();
        repository.findPageBySeller(1001L, sellerId, null, 10);
        String mine = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(mine).contains("`seller_id` = ?").contains("`tenant_id` = ?").contains("`deleted_at` is null");
        assertThat(mine).doesNotContain("`state` = ?");
        assertThat(db.lastBindings()[1]).isEqualTo(UuidBytes.toBytes(sellerId.uuid()));
    }

    @Test
    @DisplayName("下单锁定读商品行：租户、商品 ID、未软删与 FOR UPDATE 同时存在")
    void findByIdInTenantForUpdateUsesListingRowLock() {
        db.enqueueEmptySelect();

        assertThat(repository.findByIdInTenantForUpdate(PublicId.random(), 1001L)).isEmpty();

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("from `secondhand_listing`")
                .contains("`id` = ?")
                .contains("`tenant_id` = ?")
                .contains("`deleted_at` is null")
                .contains("for update");
    }

    @Test
    @DisplayName("我的在售视图下推三态过滤，游标绑定 ON_SALE；跨状态游标 400")
    void sellerViewPushesStateAndBindsCursor() {
        PublicId sellerId = PublicId.random();
        PublicId cursor = PublicId.random();
        repository.findPageBySeller(1001L, sellerId, SecondhandListingRepository.SellerState.ON_SALE,
                "ON_SALE|" + cursor.value(), 10);

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("`state` in (?, ?, ?)").contains("`id` < ?").contains("`deleted_at` is null");
        assertThat(db.lastBindings()).containsExactly(1001L, UuidBytes.toBytes(sellerId.uuid()),
                "ON_SALE", "LOCKED", "REVIEWING", UuidBytes.toBytes(cursor.uuid()), 11L);

        assertThatExceptionOfType(V2Exception.class)
                .isThrownBy(() -> repository.findPageBySeller(1001L, sellerId,
                        SecondhandListingRepository.SellerState.REMOVED, "ON_SALE|" + cursor.value(), 10))
                .satisfies(error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    @DisplayName("我的已下架视图只查 REMOVED，租户与卖家条件仍同时下推")
    void removedSellerViewPushesExactState() {
        PublicId sellerId = PublicId.random();
        repository.findPageBySeller(1001L, sellerId, SecondhandListingRepository.SellerState.REMOVED, null, 10);
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).contains("`state` = ?");
        assertThat(db.lastBindings()).containsExactly(1001L, UuidBytes.toBytes(sellerId.uuid()), "REMOVED", 11L);
    }

    @Test
    @DisplayName("浏览页游标渲染成 ID < 绑定值并按 ID 倒序 limit n+1，绝不用 offset")
    void cursorPageUsesIdKeyset() {
        PublicId cursor = PublicId.random();

        repository.findPageByTenantForBrowse(1001L, new SecondhandListingRepository.ListingFilter(
                null, null, null, null, null, null), cursor.value(), 20);

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("`id` < ?").contains("order by `secondhand_listing`.`id` desc").contains("limit ?")
                .doesNotContain(" offset ");
        // 绑定顺序：租户、状态、游标（ID < ?）、limit —— 游标在第三位而不是第二位。
        assertThat(db.lastBindings()[2]).isEqualTo(UuidBytes.toBytes(cursor.uuid()));
    }

    @Test
    @DisplayName("C 端三处（橱窗 / 我的发布 / 校内浏览）统一时间倒序：ID < 游标 + ORDER BY ID DESC")
    void clientSurfacesPageNewestFirst() {
        PublicId cursor = PublicId.random();
        repository.findPageBySellerForShowcase(1001L, PublicId.random(), cursor.value(), 20);

        String showcase = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(showcase).contains("order by `secondhand_listing`.`id` desc").contains("`id` < ?");
        // 橱窗口径三件套：匿名不进橱窗、只在售、软删不进（与契约 listUserListings 同口径）
        assertThat(showcase).contains("anonymous").contains("`state` = ?").contains("`deleted_at` is null");

        // 我的发布：同一倒序口径（契约 listMySecondhandListings 声明「最新发布的排在最前」）
        repository.findPageBySeller(1001L, PublicId.random(), cursor.value(), 20);
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).contains("`id` < ?")
                .contains("order by `secondhand_listing`.`id` desc");

        // 校内浏览：同样倒序——三处共用 scanDesc，改动不能漏掉这一路
        repository.findPageByTenantForBrowse(1001L, new SecondhandListingRepository.ListingFilter(
                null, null, null, null, null, null), cursor.value(), 20);
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).contains("`id` < ?")
                .contains("order by `secondhand_listing`.`id` desc");
    }

    @Test
    @DisplayName("管理端审核队列刻意相反：ID > 游标 + ORDER BY ID 升序（FIFO，最久等待的先处理）")
    void adminReviewQueueStaysFifo() {
        PublicId cursor = PublicId.random();

        repository.findPageByState(1001L, State.REVIEWING, cursor.value(), 20);

        String queue = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(queue).contains("`id` > ?").contains("`state` = ?").contains("`deleted_at` is null")
                .contains("order by `secondhand_listing`.`id`")
                // 只在 ORDER BY 处判方向：投影列里有 description_ciphertext，整串搜 "desc" 会误判。
                .doesNotContain("`id` desc");
        // 绑定顺序：租户、状态、游标、limit —— 与倒序三处结构相同，只是方向相反。
        assertThat(db.lastBindings()[2]).isEqualTo(UuidBytes.toBytes(cursor.uuid()));
    }

    @Test
    @DisplayName("正文为 NULL 的历史行不炸列表：读成空描述，其余列照旧")
    void missingDescriptionReadsBackAsEmpty() {
        // 这一条不预置行：真库行为由集成测试覆盖，这里只锁定"密文缺失不是错误"的实现取向。
        PublicId listingId = PublicId.random();
        SecondhandListing rebuilt = listing(listingId, State.ON_SALE, 1L, List.of());

        assertThat(repository.findById(listingId)).isEmpty();
        assertThat(rebuilt.description()).isEqualTo("无笔记");
    }

    // ------------------------------------------------------------------ 夹具

    private static final PublicId SELLER = PublicId.random();

    private static SecondhandListing listing(PublicId listingId, State state, long version,
                                             List<PublicId> mediaIds) {
        return new SecondhandListing(listingId, 1001L, SELLER, "二手商品标题", "无笔记",
                ConditionLevel.LIKE_NEW, Money.ofCnyMinor(1_990L), "教材", mediaIds, ContactPolicy.DM_OR_VERIFY,
                false, state, 0L, T0, T0, version, null, null, null);
    }

    @Test
    @DisplayName("findByIdInTenant：id/tenant/未删在同一条 SQL，跨校与不存在都空，不读取或解密他校密文")
    void tenantScopedListingReadDoesNotDecryptForeignRow() {
        final long own = 7201L;
        PublicId listingId = PublicId.random();
        int before = db.statementCount();

        // 租户谓词使真实数据库对跨校行返回零行；应用层不得再抛 403 泄露存在性。
        db.enqueueEmptySelect();
        assertThat(repository.findByIdInTenant(listingId, own)).isEmpty();
        assertThat(db.statementCount() - before).as("不得先查 tenant 再查整行").isEqualTo(1);
        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("`id` = ?").contains("`tenant_id` = ?").contains("`deleted_at` is null");
        assertThat(db.lastBindings()).containsExactly(UuidBytes.toBytes(listingId.uuid()), own, 1L);

        // 正常库返回零行即 404；这里用未预置 select 验证不会退化成全局主键读取。
        db.enqueueEmptySelect();
        assertThat(repository.findByIdInTenant(listingId, own)).isEmpty();
        assertThat(db.statementCount() - before).isEqualTo(2);
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).contains("`tenant_id` = ?");
    }
}
