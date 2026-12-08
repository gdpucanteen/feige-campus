package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.infrastructure.db.commerce.JooqSecondhandSellerSummaryRepository;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.port.SecondhandSellerSummaryRepository.SoldCountPreview;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;
import java.util.UUID;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class SecondhandSellerSoldCountIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static JdbcTemplate jdbc;
    private static JooqSecondhandSellerSummaryRepository summaries;

    @BeforeAll
    static void setup() {
        var dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).isPositive();
        jdbc = new JdbcTemplate(dataSource);
        summaries = new JooqSecondhandSellerSummaryRepository(DSL.using(dataSource, SQLDialect.MYSQL));
    }

    @Test
    void countsCompletedSalesOnlyWhileExcludingFullyRefundedOrders() {
        PublicId seller = PublicId.random();
        PublicId otherSeller = PublicId.random();
        long school = 95101L;
        insert(school, seller, "COMPLETED", "PAID", 100);
        insert(school, seller, "COMPLETED", "REFUNDED_PARTIAL", 100);
        insert(school, seller, "COMPLETED", "REFUNDED_FULL", 100);
        insert(school, seller, "COMPLETED", "UNPAID", 0);
        insert(school, seller, "PAID", "PAID", 100);
        insert(school + 1, seller, "COMPLETED", "PAID", 100);
        insert(school, otherSeller, "COMPLETED", "PAID", 100);

        assertThat(summaries.countSold(school, seller)).isEqualTo(3);
        assertThat(summaries.countSold(school + 1, seller)).isEqualTo(1);
        assertThat(summaries.countSold(school, otherSeller)).isEqualTo(1);
        assertThat(summaries.countSold(school, seller,
                new SecondhandGlobalSettings.SellerCountPolicy(true, true, true))).isEqualTo(4);
        assertThat(summaries.countSold(school, seller,
                new SecondhandGlobalSettings.SellerCountPolicy(false, false, true))).isEqualTo(2);
        assertThat(summaries.countSold(school, seller,
                new SecondhandGlobalSettings.SellerCountPolicy(false, true, false))).isEqualTo(2);
        assertThat(summaries.countSold(school, seller,
                new SecondhandGlobalSettings.SellerCountPolicy(false, false, false))).isEqualTo(1);
    }

    @Test
    void previewsDistinctAffectedOrdersBeforeChangingSchoolPolicy() {
        PublicId seller = PublicId.random();
        long school = 95103L;
        insert(school, seller, "COMPLETED", "PAID", 100);
        insert(school, seller, "COMPLETED", "REFUNDED_PARTIAL", 100);
        insert(school, seller, "COMPLETED", "REFUNDED_FULL", 100);
        insert(school, seller, "COMPLETED", "UNPAID", 0);
        insert(school + 1, seller, "COMPLETED", "PAID", 100);
        insert(school, seller, "PAID", "PAID", 100);

        var preview = summaries.previewSoldCount(school,
                SecondhandGlobalSettings.SellerCountPolicy.defaults(),
                new SecondhandGlobalSettings.SellerCountPolicy(true, false, false));
        assertThat(preview.currentCount()).isEqualTo(3);
        assertThat(preview.proposedCount()).isEqualTo(2);
        assertThat(preview.affectedOrders()).isEqualTo(3);
    }

    @Test
    void excludesTestOrdersFromPublicCountAndPolicyPreview() {
        PublicId seller = PublicId.random();
        long school = 95110L;
        insert(school, seller, "COMPLETED", "PAID", 100);
        UUID testOrder = insert(school, seller, "COMPLETED", "REFUNDED_PARTIAL", 100);
        jdbc.update("UPDATE secondhand_order SET reporting_test_order=TRUE, reporting_version=1 "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", school, testOrder.toString());

        var current = SecondhandGlobalSettings.SellerCountPolicy.defaults();
        var proposed = new SecondhandGlobalSettings.SellerCountPolicy(false, false, true);
        assertThat(summaries.countSold(school, seller, current)).isEqualTo(1);
        assertThat(summaries.previewSoldCount(school, current, proposed))
                .isEqualTo(new SoldCountPreview(1, 1, 0));

        jdbc.update("UPDATE secondhand_order SET reporting_test_order=FALSE, reporting_version=2 "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", school, testOrder.toString());
        assertThat(summaries.countSold(school, seller, current)).isEqualTo(2);
        assertThat(summaries.previewSoldCount(school, current, proposed))
                .isEqualTo(new SoldCountPreview(2, 1, 1));
    }

    private static UUID insert(long school, PublicId seller, String orderState, String paymentState,
                               long amountMinor) {
        UUID orderId = UUID.randomUUID();
        jdbc.update("INSERT INTO secondhand_order"
                        + "(id,tenant_id,order_no,listing_id,buyer_id,seller_id,item_title,amount_minor,paid_minor,"
                        + "currency,order_state,payment_state,shipping_state,escrow_state,settlement_state,"
                        + "refunded_minor,free_gift,created_at,updated_at)"
                        + " VALUES(UUID_TO_BIN(?),?,?,UUID_TO_BIN(?),UUID_TO_BIN(?),UUID_TO_BIN(?),'fixture',?,?,"
                        + "'CNY',?,?,?,?,?,?,?,NOW(6),NOW(6))",
                orderId.toString(), school, UUID.randomUUID().toString(),
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), seller.value(), amountMinor,
                "UNPAID".equals(paymentState) ? 0 : amountMinor, orderState, paymentState,
                "RECEIVED", "RELEASED", "SETTLED",
                "REFUNDED_FULL".equals(paymentState) ? amountMinor : "REFUNDED_PARTIAL".equals(paymentState) ? 50 : 0,
                amountMinor == 0);
        return orderId;
    }
}
