package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.feige.v2.commerce.application.ErrandRiderInviteService.CandidatePage;
import com.feige.v2.commerce.port.AdminErrandFinanceReadPort;
import com.feige.v2.commerce.port.RiderEligibilityPort.Candidate;
import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.Test;

class ErrandReadPageImmutabilityTest {
    @Test
    void invitationCandidatesKeepTheOriginalPageWhenTheSourceListChanges() {
        var candidate = new Candidate("rider-1", "骑手一", "APPROVED", true, null);
        var source = new ArrayList<>(List.of(candidate));
        var page = new CandidatePage(source, "next");

        source.clear();

        assertThat(page.items()).containsExactly(candidate);
        assertThatThrownBy(() -> page.items().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void financeFactsKeepTheOriginalPageWhenTheSourceListChanges() {
        var fact = new AdminErrandFinanceReadPort.Fact("PAYMENT", "pay-1", "ERRAND", "SUCCEEDED",
                Instant.EPOCH, Money.ofCnyMinor(500), null, null, null, null, null, null, null, null, null, null, null);
        var source = new ArrayList<>(List.of(fact));
        var page = new AdminErrandFinanceReadPort.Page(source, null);

        source.clear();

        assertThat(page.items()).containsExactly(fact);
        assertThatThrownBy(() -> page.items().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
