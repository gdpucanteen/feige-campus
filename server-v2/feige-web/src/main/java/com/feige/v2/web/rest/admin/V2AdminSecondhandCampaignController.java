package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.rest.trade.V2SecondhandCampaignController.CampaignView;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v2/admin/secondhand/campaigns")
public class V2AdminSecondhandCampaignController {

    private final SecondhandListingApplicationService listings;

    public V2AdminSecondhandCampaignController(SecondhandListingApplicationService listings) {
        this.listings = listings;
    }

    @PostMapping("/preview")
    public List<CampaignView> previewSecondhandCampaigns(@RequestBody @Valid PreviewRequest body,
                                                         HttpServletRequest request) {
        var operator = V2AdminRequests.schoolAdministrator(request);
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("预览校园专题必须携带 Idempotency-Key 头");
        }
        var schedule = new SecondhandCampaignSchedule(body.campaigns().stream()
                .map(SecondhandCampaignPayload::toDomain).toList());
        return listings.previewCampaigns(operator, schedule, body.at()).stream().map(CampaignView::of).toList();
    }

    public record PreviewRequest(@NotNull Instant at,
                                 @NotNull @Size(max = 20) List<@NotNull @Valid SecondhandCampaignPayload> campaigns) { }
}
