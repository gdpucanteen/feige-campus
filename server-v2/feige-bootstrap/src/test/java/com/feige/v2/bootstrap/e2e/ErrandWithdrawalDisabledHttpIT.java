package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** S21 verifies the real disabled withdrawal capability is fail-closed before any wallet/settlement write. */
class ErrandWithdrawalDisabledHttpIT extends V2EndToEndFixture {
    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry properties) {
        registerMiddleware(properties, Map.of("feige.v2.commerce.timeout.poll-interval", "1h",
                "feige.v2.commerce.settlement.poll-interval", "1h"));
    }

    @Test
    void disabledCapabilityRejectsValidRequestWithoutCreatingWalletOrWithdrawalFact() {
        var rider = registerAndLogin(SCHOOL_A);
        byte[] accountId = com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                java.util.UUID.fromString(rider.accountId));

        var capability = rider.get("/api/v2/withdrawals/capability");
        assertThat(capability.status()).isEqualTo(200);
        assertThat(capability.body().path("enabled").asBoolean()).isFalse();
        assertThat(capability.body().path("reason").asText()).isEqualTo("SELF_WITHDRAWAL_DISABLED");

        int withdrawalFactsBefore = jdbc.queryForObject(
                "select count(*) from settlement_record where tenant_id=? and kind='WITHDRAWAL'",
                Integer.class, SCHOOL_A);
        var request = rider.post("/api/v2/withdrawals", body()
                .put("amountMinor", 1_000)
                .put("currency", "CNY"));
        assertThat(request.status()).as("self withdrawal is explicitly disabled: %s", request.body())
                .isEqualTo(503);
        assertThat(request.code()).isEqualTo("CAPABILITY_NOT_CONFIGURED");
        assertThat(jdbc.queryForObject("select count(*) from wallet_account where tenant_id=? and account_id=?",
                Integer.class, SCHOOL_A, accountId)).as("拒绝前后不开户、不冻结余额").isZero();
        assertThat(jdbc.queryForObject("select count(*) from settlement_record where tenant_id=? and kind='WITHDRAWAL'",
                Integer.class, SCHOOL_A)).as("不能留下无渠道的提现结算单")
                .isEqualTo(withdrawalFactsBefore);
    }
}
