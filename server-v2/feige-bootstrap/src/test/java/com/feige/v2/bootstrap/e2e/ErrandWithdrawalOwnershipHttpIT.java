package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** S21 authenticates existing withdrawal facts over HTTP and proves owner/tenant isolation. */
class ErrandWithdrawalOwnershipHttpIT extends V2EndToEndFixture {
    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry properties) {
        registerMiddleware(properties, Map.of("feige.v2.commerce.timeout.poll-interval", "1h",
                "feige.v2.commerce.settlement.poll-interval", "1h"));
    }

    @Test
    void existingWithdrawalStatesAreVisibleOnlyToTheirWalletOwnerAndTenant() {
        var owner = registerAndLogin(SCHOOL_A);
        var sameSchoolOther = registerAndLogin(SCHOOL_A);
        var otherSchool = registerAndLogin(SCHOOL_B);
        PublicId ownerId = PublicId.parse(owner.accountId);
        PublicId sameSchoolOtherId = PublicId.parse(sameSchoolOther.accountId);
        PublicId otherSchoolId = PublicId.parse(otherSchool.accountId);

        PublicId ownerWallet = wallet(SCHOOL_A, ownerId);
        PublicId sameSchoolWallet = wallet(SCHOOL_A, sameSchoolOtherId);
        PublicId otherSchoolWallet = wallet(SCHOOL_B, otherSchoolId);
        Map<String, PublicId> ownWithdrawals = new LinkedHashMap<>();
        ownWithdrawals.put("PENDING", withdrawal(SCHOOL_A, ownerWallet, "PENDING"));
        ownWithdrawals.put("PAYOUT_ACCEPTED", withdrawal(SCHOOL_A, ownerWallet, "PAYOUT_ACCEPTED"));
        ownWithdrawals.put("SETTLED", withdrawal(SCHOOL_A, ownerWallet, "SETTLED"));
        ownWithdrawals.put("FAILED", withdrawal(SCHOOL_A, ownerWallet, "FAILED"));
        PublicId sameSchoolWithdrawal = withdrawal(SCHOOL_A, sameSchoolWallet, "SETTLED");
        PublicId otherSchoolWithdrawal = withdrawal(SCHOOL_B, otherSchoolWallet, "SETTLED");

        var list = owner.get("/api/v2/withdrawals?limit=20");
        assertThat(list.status()).as("own withdrawal list: %s", list.body()).isEqualTo(200);
        assertThat(list.body().path("items").size()).isEqualTo(4);
        Map<String, String> statusById = new LinkedHashMap<>();
        for (var item : list.body().path("items")) {
            statusById.put(item.path("id").asText(), item.path("status").asText());
        }
        Map<String, String> expectedStatuses = Map.of(
                ownWithdrawals.get("PENDING").value(), "REQUESTED",
                ownWithdrawals.get("PAYOUT_ACCEPTED").value(), "REQUESTED",
                ownWithdrawals.get("SETTLED").value(), "PAID",
                ownWithdrawals.get("FAILED").value(), "FAILED");
        assertThat(statusById).containsExactlyInAnyOrderEntriesOf(expectedStatuses);

        for (var entry : ownWithdrawals.entrySet()) {
            var detail = owner.get("/api/v2/withdrawals/" + entry.getValue().value());
            assertThat(detail.status()).as("owner reads %s withdrawal: %s", entry.getKey(), detail.body())
                    .isEqualTo(200);
            String expected = switch (entry.getKey()) {
                case "PENDING", "PAYOUT_ACCEPTED" -> "REQUESTED";
                case "SETTLED" -> "PAID";
                case "FAILED" -> "FAILED";
                default -> throw new IllegalStateException(entry.getKey());
            };
            assertThat(detail.body().path("status").asText()).isEqualTo(expected);
        }

        assertThat(owner.get("/api/v2/withdrawals/" + sameSchoolWithdrawal.value()).status())
                .as("same-school other wallet is not the authenticated owner").isEqualTo(404);
        assertThat(owner.get("/api/v2/withdrawals/" + otherSchoolWithdrawal.value()).status())
                .as("other-school withdrawal is not visible across tenants").isEqualTo(404);
        assertThat(itemIds(sameSchoolOther.get("/api/v2/withdrawals?limit=20").body().path("items")))
                .containsExactly(sameSchoolWithdrawal.value());
        assertThat(itemIds(otherSchool.get("/api/v2/withdrawals?limit=20").body().path("items")))
                .containsExactly(otherSchoolWithdrawal.value());
        assertThat(sameSchoolOther.get("/api/v2/withdrawals/" + otherSchoolWithdrawal.value()).status())
                .as("same-school rider cannot read a cross-school withdrawal").isEqualTo(404);
    }

    private PublicId wallet(long tenant, PublicId owner) {
        PublicId ledgerId = PublicId.random();
        jdbc.update("INSERT INTO ledger_account (id, tenant_id, kind, owner_id, currency, balance_minor,"
                        + " frozen_minor, version, frozen, opened_at, account_nature)"
                        + " VALUES (?, ?, 'USER_WALLET', ?, 'CNY', 0, 0, 1, 0, ?, 'LIABILITY')",
                bytes(ledgerId), tenant, bytes(owner), utc(Instant.now()));
        jdbc.update("INSERT INTO wallet_account (account_id, tenant_id, wallet_ledger_id, available_minor,"
                        + " frozen_minor, version, updated_at) VALUES (?, ?, ?, 0, 0, 1, ?)",
                bytes(ledgerId), tenant, bytes(ledgerId), utc(Instant.now()));
        return ledgerId;
    }

    private PublicId withdrawal(long tenant, PublicId payerWallet, String state) {
        PublicId id = PublicId.random();
        Instant now = Instant.now();
        boolean channelAccepted = "PAYOUT_ACCEPTED".equals(state);
        jdbc.update("INSERT INTO settlement_record (id, tenant_id, business_event_id, kind, unique_suffix,"
                        + " aggregate_type, aggregate_id, payer_account_id, payee_account_id, amount_minor, currency,"
                        + " state, operator_id, trace_id, requested_at, applied_at, failure_reason, channel_ref,"
                        + " channel_accepted_at, version) VALUES (?, ?, ?, 'WITHDRAWAL', 'WITHDRAWAL', 'WALLET',"
                        + " ?, ?, NULL, 1500, 'CNY', ?, ?, ?, ?, ?, ?, ?, ?, 1)",
                bytes(id), tenant, "S21-WITHDRAWAL-" + id.value(), bytes(PublicId.random()), bytes(payerWallet),
                state, bytes(PublicId.random()), "s21-http-test", utc(now), "SETTLED".equals(state) ? utc(now) : null,
                "FAILED".equals(state) ? "测试渠道拒绝" : null, channelAccepted ? "TEST-ACCEPTED" : null,
                channelAccepted ? utc(now) : null);
        return id;
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private static List<String> itemIds(tools.jackson.databind.JsonNode items) {
        List<String> ids = new ArrayList<>();
        items.forEach(item -> ids.add(item.path("id").asText()));
        return ids;
    }

    private static byte[] bytes(PublicId id) {
        return UuidBytes.toBytes(id.uuid());
    }
}
