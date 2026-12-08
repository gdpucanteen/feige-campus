package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.application.SecondhandListingCommentApplicationService;
import com.feige.v2.commerce.application.SecondhandListingReviewApplicationService;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.content.port.AuthorQueryPort;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;

class V2AdminSecondhandListingReadModelTest {

    @Test
    void queueReturnsTradeLocationAndWeightFromListing() throws Exception {
        long tenantId = 101L;
        Instant now = Instant.parse("2026-11-25T08:00:00Z");
        PublicId sellerId = PublicId.random();
        SecondhandListing listing = new SecondhandListing(PublicId.random(), tenantId, sellerId,
                "二手教材", "九成新", SecondhandListing.ConditionLevel.GOOD, Money.ofCnyMinor(2_500L),
                "教材", List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false,
                SecondhandListing.State.REVIEWING, 0L, now, now, 1L, "图书馆北门",
                Money.ofCnyMinor(3_000L), SecondhandListing.TradeMode.EXPRESS, 750);

        SecondhandListingReviewApplicationService reviews = mock(SecondhandListingReviewApplicationService.class);
        SecondhandListingCommentApplicationService comments = mock(SecondhandListingCommentApplicationService.class);
        AuthorQueryPort authors = mock(AuthorQueryPort.class);
        when(reviews.queue(tenantId, SecondhandListing.State.REVIEWING, null, 20))
                .thenReturn(new CursorPage<>(List.of(listing), null, false));
        when(authors.findAuthor(any())).thenReturn(Optional.of(new AuthorSnapshot(
                sellerId, "卖家", tenantId, VerificationStatus.VERIFIED, false)));
        TenantApplicationService tenants = V2AdminEndpointHarness.tenants();
        var mvc = V2AdminEndpointHarness.mvc(
                new V2AdminSecondhandReviewController(reviews, comments, authors, mock(AdminAuditService.class),
                        com.feige.v2.kernel.tx.UnitOfWork.passthrough()),
                tenants);

        mvc.perform(get("/api/v2/admin/secondhand/listings")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].tradeLocation").value("图书馆北门"))
                .andExpect(jsonPath("$.items[0].weightGrams").value(750));
    }
}
