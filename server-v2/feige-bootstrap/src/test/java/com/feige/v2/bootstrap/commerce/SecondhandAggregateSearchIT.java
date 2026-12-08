package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.policy.SecondhandSearchAliases;
import com.feige.v2.commerce.domain.policy.SecondhandSearchAliases.Kind;
import com.feige.v2.commerce.domain.policy.SecondhandSearchAliases.Rule;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandListingRepository.ListingFilter;
import com.feige.v2.commerce.port.SecondhandListingRepository.Sort;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandGlobalSettingRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingRepository;
import com.feige.v2.infrastructure.db.content.JooqAggregateSearchPort;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.testutil.V2TestSchemas;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class SecondhandAggregateSearchIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static JdbcTemplate jdbc;
    private static JooqAggregateSearchPort search;
    private static JooqSecondhandGlobalSettingRepository settings;
    private static JooqSecondhandListingRepository listings;

    @BeforeAll
    static void setup() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).isPositive();
        jdbc = new JdbcTemplate(dataSource);
        var db = DSL.using(dataSource, SQLDialect.MYSQL);
        search = new JooqAggregateSearchPort(db);
        settings = new JooqSecondhandGlobalSettingRepository(db);
        listings = new JooqSecondhandListingRepository(db, new AesGcmCipher(new byte[32]));
    }

    @Test
    void filtersSchoolStateAndLegacyAnonymousBeforePaging() {
        long school = 91001L;
        UUID first = id(1);
        UUID legacyAnonymous = id(2);
        UUID sold = id(3);
        UUID deleted = id(4);
        UUID otherSchool = id(5);
        UUID second = id(6);
        insert(first, school, "教材一", "ON_SALE", false, false);
        insert(legacyAnonymous, school, "教材匿名", "ON_SALE", true, false);
        insert(sold, school, "教材已售", "SOLD", false, false);
        insert(deleted, school, "教材已删除", "ON_SALE", false, true);
        insert(otherSchool, school + 1, "教材他校", "ON_SALE", false, false);
        insert(second, school, "教材二", "ON_SALE", false, false);

        assertThat(search.searchGoods(school, "教材", null, 1))
                .extracting(hit -> hit.listingId()).containsExactly(first);
        assertThat(search.searchGoods(school, "教材", first, 1))
                .extracting(hit -> hit.listingId()).containsExactly(second);
        assertThat(search.searchGoods(school, "教材", second, 1)).isEmpty();
    }

    @Test
    void treatsLikeMetacharactersAsLiteralSearchText() {
        long school = 91002L;
        UUID literal = id(7);
        insert(literal, school, "教材_100%", "ON_SALE", false, false);
        insert(id(8), school, "教材X1000", "ON_SALE", false, false);

        assertThat(search.searchGoods(school, "_100%", null, 20))
                .extracting(hit -> hit.listingId()).containsExactly(literal);
    }

    @Test
    void schoolAliasesExpandBeforePaginationAndKeepPriceSortAndVisibility() {
        long school = 91003L;
        var rules = List.of(new Rule("线代", Kind.TITLE, "线性代数", Instant.parse("2099-01-01T00:00:00Z")),
                new Rule("教辅", Kind.CATEGORY, "BOOKS", null),
                new Rule("线代老称", Kind.TITLE, "线性代数", Instant.parse("2000-01-01T00:00:00Z")),
                new Rule("Ａ１", Kind.TITLE, "_100%", null), new Rule("线代\"上册", Kind.TITLE, "线性代数第三版", null),
                new Rule("math   book", Kind.TITLE, "线性代数第三版", null));
        var operator = new PublicId(id(999));
        settings.save(school, searchSettings(new SecondhandSearchAliases(true, rules)), operator, null, Instant.now())
                .orElseThrow();
        assertThat(settings.find(school).orElseThrow().settings().operational().searchAliases().rules())
                .containsExactlyInAnyOrderElementsOf(rules);
        var expensive = publish(21, school, "线性代数第三版", "BOOKS", 900);
        var cheap = publish(23, school, "线性代数教材", "BOOKS", 100);
        var literal = publish(24, school, "线代_100%", "BOOKS", 500);
        publish(25, school, "英语_1000", "BOOKS", 300);
        publish(26, school, "黑色台灯", "DIGITAL", 400);
        publish(27, school + 1, "线性代数他校", "BOOKS", 100);
        insert(id(22), school, "线性代数已售", "SOLD", false, false);
        insert(id(28), school, "线性代数匿名", "ON_SALE", true, false);
        insert(id(29), school, "线性代数已删除", "ON_SALE", false, true);

        assertThat(search.searchGoods(school, " 线代 ", null, 1))
                .extracting(hit -> hit.listingId()).containsExactly(expensive.uuid());
        assertThat(search.searchGoods(school, "线代", expensive.uuid(), 10))
                .extracting(hit -> hit.listingId()).containsExactly(cheap.uuid(), literal.uuid());
        assertThat(search.searchGoods(school + 1, "线代", null, 10)).isEmpty();
        assertThat(search.searchGoods(school, "线代老称", null, 10)).isEmpty();
        assertThat(search.searchGoods(school, "教辅", null, 10)).hasSize(4);
        assertThat(search.searchGoods(school, "Ａ１", null, 10))
                .extracting(hit -> hit.listingId()).containsExactly(literal.uuid());
        assertThat(search.searchGoods(school, "线代\"上册", null, 10))
                .extracting(hit -> hit.listingId()).containsExactly(expensive.uuid());
        assertThat(search.searchGoods(school,
                com.feige.v2.content.application.AggregateSearchService.normalize("MATH   BOOK"), null, 10))
                .extracting(hit -> hit.listingId()).containsExactly(expensive.uuid());

        var filter = new ListingFilter("线代", "BOOKS", null, null, null, Sort.PRICE_ASC);
        var first = listings.findPageByTenantForBrowse(school, filter, null, 1);
        assertThat(first.items()).extracting(SecondhandListing::listingId).containsExactly(cheap);
        assertThat(listings.findPageByTenantForBrowse(school, filter, first.nextCursor(), 10).items())
                .extracting(SecondhandListing::listingId).containsExactly(literal, expensive);
        settings.save(school, searchSettings(new SecondhandSearchAliases(false, rules)), operator, 1, Instant.now())
                .orElseThrow();
        assertThat(listings.findPageByTenantForBrowse(school, filter, null, 10).items())
                .extracting(SecondhandListing::listingId).containsExactly(literal);
        assertThat(search.searchGoods(school, "教辅", null, 10)).isEmpty();
    }

    private static SecondhandGlobalSettings searchSettings(SecondhandSearchAliases aliases) {
        var defaults = SecondhandGlobalSettings.defaults();
        var ops = defaults.operational();
        return new SecondhandGlobalSettings(defaults.quota(), defaults.membership(), defaults.graduationSeason(),
                defaults.imRetention(), defaults.moderation(), defaults.expiryHandling(), defaults.notificationTemplates(),
                defaults.feePolicy(), new SecondhandGlobalSettings.OperationalSettings(ops.creditRewards(),
                        ops.wantControls(), ops.reviewSla(), ops.publishBounds(), ops.sellerCountPolicy(),
                        ops.saleReminder(), ops.freeGiftPolicy(), 0, 0, true, false, aliases));
    }

    private static PublicId publish(int sequence, long school, String title, String category, long price) {
        var listingId = new PublicId(id(sequence));
        var listing = SecondhandListing.publish(new SecondhandListing.NewListing(listingId, school,
                new PublicId(id(999)), title, "实物说明", SecondhandListing.ConditionLevel.GOOD,
                Money.ofCnyMinor(price), category, List.of(), SecondhandListing.ContactPolicy.DM_ONLY,
                false, false, Instant.now(), "校内自取", null, SecondhandListing.TradeMode.F2F));
        assertThat(listings.insert(listing)).isTrue();
        return listingId;
    }

    private static void insert(UUID id, long school, String title, String state,
                               boolean anonymous, boolean deleted) {
        jdbc.update("INSERT INTO secondhand_listing"
                        + "(id,tenant_id,seller_id,title,price_minor,state,anonymous,created_at,updated_at,deleted_at)"
                        + " VALUES(UUID_TO_BIN(?),?,UUID_TO_BIN(?),?,100,?,?,NOW(6),NOW(6),"
                        + (deleted ? "NOW(6))" : "NULL)"),
                id.toString(), school, id(999).toString(), title, state, anonymous);
    }

    private static UUID id(int suffix) {
        return UUID.fromString("00000000-0000-7000-8000-" + String.format("%012d", suffix));
    }
}
