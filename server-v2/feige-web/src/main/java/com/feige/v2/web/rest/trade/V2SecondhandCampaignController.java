package com.feige.v2.web.rest.trade;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.port.SecondhandCampaignReminderPort;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Campaign;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Position;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v2/secondhand/campaigns")
public class V2SecondhandCampaignController {

    private final SecondhandListingApplicationService listings;
    private final SecondhandCampaignReminderPort reminders;

    public V2SecondhandCampaignController(SecondhandListingApplicationService listings,
                                          SecondhandCampaignReminderPort reminders) {
        this.listings = listings;
        this.reminders = reminders;
    }

    @GetMapping
    public List<CampaignHeader> listSecondhandCampaigns(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        return listings.activeCampaigns(V2Requests.tenant(request)).stream().map(CampaignHeader::of).toList();
    }

    @GetMapping("/subscribable")
    public List<CampaignHeader> listSubscribableCampaigns(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        return listings.subscribableCampaigns(V2Requests.tenant(request)).stream().map(CampaignHeader::of).toList();
    }

    @GetMapping("/{key}")
    public CampaignView getSecondhandCampaign(@PathVariable String key, HttpServletRequest request,
                                               HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        return CampaignView.of(listings.browseSubscribableCampaign(V2Requests.tenant(request), key));
    }

    @GetMapping("/{key}/subscription")
    public CampaignReminderState getReminderState(@PathVariable String key, HttpServletRequest request) {
        return CampaignReminderState.of(reminders.state(V2Requests.tenant(request), key));
    }

    @PutMapping("/{key}/subscription")
    public CampaignReminderState subscribe(@PathVariable String key, HttpServletRequest request) {
        return CampaignReminderState.of(reminders.subscribe(V2Requests.tenant(request), key,
                V2Requests.idempotencyKey(request)));
    }

    @DeleteMapping("/{key}/subscription")
    public CampaignReminderState cancelSubscription(@PathVariable String key, HttpServletRequest request) {
        return CampaignReminderState.of(reminders.cancel(V2Requests.tenant(request), key,
                V2Requests.idempotencyKey(request)));
    }

    public record CampaignHeader(String key, String title, Position position, Instant startsAt, Instant endsAt,
                                 String campusId) {
        static CampaignHeader of(Campaign campaign) {
            return new CampaignHeader(campaign.key(), campaign.title(), campaign.position(), campaign.startsAt(),
                    campaign.endsAt(), campaign.campusId() == null ? null : campaign.campusId().value());
        }
    }

    public record CampaignView(CampaignHeader campaign, List<CampaignListing> items) {
        public static CampaignView of(SecondhandListingApplicationService.CampaignPage page) {
            return new CampaignView(CampaignHeader.of(page.campaign()),
                    page.items().stream().map(CampaignListing::of).toList());
        }
    }

    public record CampaignReminderState(boolean subscribed, boolean canSubscribe, Instant startsAt, Instant endsAt) {
        static CampaignReminderState of(SecondhandCampaignReminderPort.State state) {
            return new CampaignReminderState(state.subscribed(), state.canSubscribe(), state.startsAt(), state.endsAt());
        }
    }

    public record CampaignListing(String listingId, String title, long priceAmountMinor, String currency,
                                  String coverMediaId) {
        static CampaignListing of(SecondhandListing listing) {
            String cover = listing.mediaIds().stream().findFirst().map(PublicId::value).orElse(null);
            return new CampaignListing(listing.listingId().value(), listing.title(), listing.price().minor(),
                    listing.price().currency(), cover);
        }
    }
}
