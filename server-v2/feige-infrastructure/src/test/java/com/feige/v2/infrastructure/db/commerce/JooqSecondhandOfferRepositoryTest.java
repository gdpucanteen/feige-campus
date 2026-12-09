package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

import com.feige.v2.commerce.domain.trade.SecondhandOffer;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JooqSecondhandOfferRepository} 的 SQL 形状与映射断言（V131）。
 *
 * <p>三条承重口径：有效报价唯一性靠真库的生成列唯一键，写入时只有"唯一键冲突"才能被翻译成
 * {@code false}；接受/拒绝/消费的 CAS 必须把期望版本与期望状态同时放进 WHERE，否则两人同时处理
 * 同一张报价会互相覆盖；买家/卖家分页都必须带租户与本人 ID，否则会串出别校或别人的议价。
 */
class JooqSecondhandOfferRepositoryTest {

    private static final long TENANT = 1001L;
    private static final Instant T0 = Instant.parse("2026-10-31T06:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqSecondhandOfferRepository repository = new JooqSecondhandOfferRepository(db.dsl());

    @Test
    @DisplayName("写入：按列绑定完整报价；唯一键冲突按 409 语义返回 false，其余失败照抛")
    void insertBindsWholeOfferAndTranslatesOnlyDuplicateKey() {
        PublicId offerId = PublicId.random();
        PublicId listingId = PublicId.random();
        PublicId buyerId = PublicId.random();
        PublicId sellerId = PublicId.random();
        SecondhandOffer offer = SecondhandOffer.request(offerId, TENANT, listingId, buyerId, sellerId,
                Money.ofMinor(1999L, "CNY"), "  能便宜点吗  ", SecondhandOffer.TTL, T0, 7L);

        assertThat(repository.insert(offer)).isTrue();
        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).startsWith("insert into `secondhand_offer`");
        Object[] binds = db.lastBindings();
        assertThat(binds).hasSize(17);
        assertThat(binds[16]).isEqualTo(7L);
        assertThat((byte[]) binds[0]).isEqualTo(UuidBytes.toBytes(offerId.uuid()));
        assertThat(binds[1]).as("租户必须落在 tenant_id 列").isEqualTo(TENANT);
        assertThat((byte[]) binds[2]).isEqualTo(UuidBytes.toBytes(listingId.uuid()));
        assertThat((byte[]) binds[3]).isEqualTo(UuidBytes.toBytes(buyerId.uuid()));
        assertThat((byte[]) binds[4]).isEqualTo(UuidBytes.toBytes(sellerId.uuid()));
        assertThat(binds[5]).as("金额是分，不是元").isEqualTo(1999L);
        assertThat(binds[6]).isEqualTo("CNY");
        assertThat(binds[7]).as("留言由领域层 trim").isEqualTo("能便宜点吗");
        assertThat(binds[8]).isEqualTo("PENDING");
        assertThat(binds[14]).as("新报价尚无独占").isEqualTo(false);
        assertThat(binds[15]).as("新报价版本从 1 起").isEqualTo(1L);

        db.enqueueDuplicateKey("uk_offer_active");
        assertThat(repository.insert(offer)).as("同一买家对同一商品已有有效报价不是异常").isFalse();

        db.enqueueFailure(new IllegalStateException("secondhand_offer table missing"));
        assertThatExceptionOfType(IllegalStateException.class)
                .as("非唯一键失败不得被当成重复报价吞掉")
                .isThrownBy(() -> repository.insert(offer))
                .withMessageContaining("table missing");
    }

    @Test
    @DisplayName("接受后 CAS：WHERE 同时带 id/租户/期望版本/期望状态，0 行受影响返回 false")
    void updateRequiresVersionAndExpectedState() {
        SecondhandOffer pending = SecondhandOffer.request(PublicId.random(), TENANT, PublicId.random(),
                PublicId.random(), PublicId.random(), Money.ofMinor(1999L, "CNY"), null, T0);
        SecondhandOffer accepted = pending.accept(pending.sellerId(), T0.plusSeconds(60), SecondhandOffer.ACCEPTED_TTL, true);

        assertThat(repository.update(accepted, pending.version(), SecondhandOffer.State.PENDING)).isTrue();
        String where = db.wherePart();
        assertThat(where).contains("`id`").contains("`tenant_id`").contains("`version`").contains("`state`");
        String set = db.setPart();
        assertThat(set).contains("`state`").contains("`version`").contains("`expires_at`").contains("`responded_at`");
        Object[] binds = db.lastBindings();
        assertThat(binds).hasSize(11);
        assertThat(binds[0]).isEqualTo("ACCEPTED");
        assertThat(binds[5]).as("独占在接受时落库").isEqualTo(true);
        assertThat(binds[6]).as("写回的是新版本").isEqualTo(2L);
        assertThat(binds[9]).as("CAS 绑的是调用方读到的版本，不是对象版本").isEqualTo(1L);
        assertThat(binds[10]).as("CAS 同时钉住期望状态").isEqualTo("PENDING");

        db.enqueueUpdateCount(0);
        assertThat(repository.update(accepted, pending.version(), SecondhandOffer.State.PENDING))
                .as("版本或状态已被别人推进时必须报告失败").isFalse();
    }

    @Test
    @DisplayName("按 ID 读：租户进 WHERE；行映射回完整聚合（金额分/币种/状态/版本）")
    void findByIdIsTenantScopedAndMapsAggregate() {
        PublicId offerId = PublicId.random();
        PublicId listingId = PublicId.random();
        PublicId buyerId = PublicId.random();
        PublicId sellerId = PublicId.random();
        LocalDateTime created = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);

        db.enqueueRows(columns(), new Object[] {
                UuidBytes.toBytes(offerId.uuid()), TENANT, UuidBytes.toBytes(listingId.uuid()),
                UuidBytes.toBytes(buyerId.uuid()), UuidBytes.toBytes(sellerId.uuid()), 1999L, "CNY",
                "能便宜点吗", "ACCEPTED", created, created, created.plusHours(2), created, null, 2L, true, 7L});

        SecondhandOffer offer = repository.findById(TENANT, offerId).orElseThrow();
        assertThat(db.wherePart()).contains("`id`").contains("`tenant_id`");
        assertThat(offer.id()).isEqualTo(offerId);
        assertThat(offer.listingVersion()).isEqualTo(7L);
        assertThat(offer.tenantId()).isEqualTo(TENANT);
        assertThat(offer.listingId()).isEqualTo(listingId);
        assertThat(offer.amount()).isEqualTo(Money.ofMinor(1999L, "CNY"));
        assertThat(offer.state()).isEqualTo(SecondhandOffer.State.ACCEPTED);
        assertThat(offer.respondedAt()).isEqualTo(T0);
        assertThat(offer.expiresAt()).isEqualTo(T0.plusSeconds(7200));
        assertThat(offer.version()).isEqualTo(2L);
        assertThat(offer.orderId()).isNull();
        assertThat(offer.exclusiveReservation()).isTrue();
    }

    @Test
    void activeLookupUsesListingAndGeneratedBuyerKeyWithinTenant() {
        var listing = PublicId.random();
        var buyer = PublicId.random();

        assertThat(repository.findActive(TENANT, listing, buyer)).isEmpty();
        assertThat(db.wherePart()).contains("`tenant_id`").contains("`listing_id`").contains("`active_buyer`");
        assertThat(db.lastBindings()).containsExactly(TENANT,
                UuidBytes.toBytes(listing.uuid()), UuidBytes.toBytes(buyer.uuid()));
    }

    @Test
    @DisplayName("双端分页：卖家页钉租户+卖家，游标按 ID 倒序；过期扫描只碰有效态且带租户")
    void pagesAndExpiryAreScoped() {
        PublicId sellerId = PublicId.random();
        PublicId cursor = PublicId.random();

        repository.pageForSeller(TENANT, sellerId, SecondhandOffer.State.PENDING, cursor, 2);
        String pageSql = db.last().normalised();
        assertThat(pageSql).contains("order by `id` desc").contains("limit ?");
        assertThat(db.wherePart()).contains("`tenant_id`").contains("`seller_id`").contains("`state`")
                .contains("`id` <");
        assertThat(db.lastBindings()).contains(TENANT, UuidBytes.toBytes(sellerId.uuid()), "PENDING",
                UuidBytes.toBytes(cursor.uuid()), 3L);

        repository.expireStale(TENANT, T0);
        String expireSql = db.last().normalised();
        assertThat(expireSql).startsWith("update `secondhand_offer`");
        assertThat(db.setPart()).contains("`state`").contains("`version` +");
        assertThat(db.wherePart()).contains("`tenant_id`").contains("`state` in").contains("`expires_at` <=");
        assertThat(db.lastBindings()).contains("EXPIRED", "PENDING", "ACCEPTED", TENANT,
                LocalDateTime.ofInstant(T0, ZoneOffset.UTC));
    }

    private static Field<?>[] columns() {
        return new Field<?>[] {
                DSL.field(DSL.name("id"), byte[].class),
                DSL.field(DSL.name("tenant_id"), Long.class),
                DSL.field(DSL.name("listing_id"), byte[].class),
                DSL.field(DSL.name("buyer_id"), byte[].class),
                DSL.field(DSL.name("seller_id"), byte[].class),
                DSL.field(DSL.name("amount_minor"), Long.class),
                DSL.field(DSL.name("currency"), String.class),
                DSL.field(DSL.name("message"), String.class),
                DSL.field(DSL.name("state"), String.class),
                DSL.field(DSL.name("created_at"), LocalDateTime.class),
                DSL.field(DSL.name("updated_at"), LocalDateTime.class),
                DSL.field(DSL.name("expires_at"), LocalDateTime.class),
                DSL.field(DSL.name("responded_at"), LocalDateTime.class),
                DSL.field(DSL.name("order_id"), byte[].class),
                DSL.field(DSL.name("version"), Long.class),
                DSL.field(DSL.name("exclusive_reservation"), Boolean.class),
                DSL.field(DSL.name("listing_version"), Long.class)};
    }
}
