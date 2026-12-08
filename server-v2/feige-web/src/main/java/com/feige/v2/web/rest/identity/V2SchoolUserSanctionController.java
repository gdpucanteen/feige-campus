package com.feige.v2.web.rest.identity;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.SchoolUserSanctionWorkflow;
import com.feige.v2.identity.application.SchoolUserSanctionWorkflow.AppealCommand;
import com.feige.v2.identity.application.SchoolUserSanctionWorkflow.CreateCommand;
import com.feige.v2.identity.application.SchoolUserSanctionWorkflow.RevokeCommand;
import com.feige.v2.identity.port.SchoolUserSanctionRepository.SanctionAppeal;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.web.rest.admin.V2AdminRequests;
import com.feige.v2.web.rest.admin.AdminSchoolSanctionAppeal;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 校级个人处分管理与本人申诉；管理输入中的 school/subject/source 均由服务端重新核验。 */
@RestController
@RequestMapping("/api/v2")
public final class V2SchoolUserSanctionController {

    private final SchoolUserSanctionWorkflow workflow;

    public V2SchoolUserSanctionController(SchoolUserSanctionWorkflow workflow) {
        this.workflow = workflow;
    }

    public record ActionOption(String key, String label, BusinessAction.Baseline unverified,
            BusinessAction.Baseline verified, String requirements) {}
    public record HistoryPage(java.util.List<SchoolUserSanctionWorkflow.AdminView> items, String nextCursor,
            boolean hasMore, java.util.List<ActionOption> actions) {}

    @GetMapping("/admin/users/{subjectId}/sanctions")
    public HistoryPage history(
            @PathVariable String subjectId,
            @RequestParam String sourceType,
            @RequestParam String sourceId,
            @RequestParam String sourceRole,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        CursorPage<SchoolUserSanctionWorkflow.AdminView> page = workflow.history(actor, PublicId.parse(subjectId),
                sourceType, sourceId, sourceRole, cursor, limit);
        var actions = java.util.Arrays.stream(BusinessAction.values())
                .filter(action -> action.wiring == BusinessAction.Wiring.CONFIGURABLE)
                .map(action -> new ActionOption(action.key, action.label, action.unverified, action.verified,
                        action.requirements)).toList();
        return new HistoryPage(page.items(), page.nextCursor(), page.hasMore(), actions);
    }

    @GetMapping("/admin/sanction-appeals")
    public CursorPage<AdminSchoolSanctionAppeal> appeals(
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        CursorPage<SanctionAppeal> page = workflow.appeals(V2AdminRequests.administrator(request), cursor, limit);
        return CursorPage.of(page.items().stream().map(AdminSchoolSanctionAppeal::from).toList(),
                page.nextCursor());
    }

    @PostMapping("/admin/sanction-appeals/{appealId}/decision")
    public AdminSchoolSanctionAppeal decideAppeal(@PathVariable String appealId,
            @Valid @RequestBody AppealDecisionBody body, HttpServletRequest request) {
        SanctionAppeal appeal = workflow.decideAppeal(V2AdminRequests.administrator(request), V2Requests.context(request),
                new SchoolUserSanctionWorkflow.AppealDecisionCommand(PublicId.parse(appealId),
                        body.expectedAppealVersion(), body.expectedSanctionVersion(), body.uphold(),
                        body.reviewReason(), body.otpCode()));
        return AdminSchoolSanctionAppeal.from(appeal);
    }

    @PostMapping("/admin/users/{subjectId}/sanctions/preview")
    public SchoolUserSanctionWorkflow.Preview preview(@PathVariable String subjectId,
            @Valid @RequestBody CreateBody body, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        return workflow.preview(actor, body.command(PublicId.parse(subjectId)));
    }

    @PostMapping("/admin/users/{subjectId}/sanctions")
    @ResponseStatus(HttpStatus.CREATED)
    public SchoolUserSanctionWorkflow.Receipt create(@PathVariable String subjectId,
            @Valid @RequestBody CreateBody body, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        return workflow.create(actor, V2Requests.context(request), body.command(PublicId.parse(subjectId)));
    }

    @PostMapping("/admin/users/{subjectId}/sanctions/{sanctionId}/revoke")
    public SchoolUserSanctionWorkflow.Receipt revoke(@PathVariable String subjectId,
            @PathVariable String sanctionId, @Valid @RequestBody RevokeBody body,
            HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        // sourceId is a navigation hint only; the application/repository re-resolves it against the sanction subject.
        if (!subjectId.equals(body.sourceId())) throw ErrorCode.ACCESS_DENIED.of("处分来源账号与路径目标不匹配");
        return workflow.revoke(actor, V2Requests.context(request), body.command(PublicId.parse(sanctionId)));
    }

    @GetMapping("/me/sanctions")
    public CursorPage<SchoolUserSanctionWorkflow.SelfReceipt> mine(
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        return workflow.mine(V2Requests.tenant(request), cursor, limit);
    }

    @PostMapping("/me/sanctions/{sanctionId}/appeals")
    @ResponseStatus(HttpStatus.CREATED)
    public SchoolUserSanctionWorkflow.Receipt appeal(@PathVariable String sanctionId,
            @Valid @RequestBody AppealBody body, HttpServletRequest request) {
        return workflow.appeal(V2Requests.tenant(request), V2Requests.context(request),
                new AppealCommand(PublicId.parse(sanctionId), body.reason()));
    }

    public record CreateBody(@NotBlank String sourceType, @NotBlank String sourceId,
            @NotBlank String sourceRole, @NotEmpty Set<@NotBlank String> actions,
            @NotNull Instant startsAt, Instant endsAt, @NotBlank @Size(max = 512) String publicReason,
            @NotBlank @Size(max = 4000) String internalEvidence, @NotBlank @Size(max = 128) String caseReference,
            String otpCode) {
        CreateCommand command(PublicId subjectId) {
            Set<BusinessAction> parsed = actions.stream().map(key -> {
                try { return BusinessAction.fromKey(key); }
                catch (IllegalArgumentException unknown) { throw ErrorCode.VALIDATION_FAILED.of("未知处分动作"); }
            }).collect(Collectors.toUnmodifiableSet());
            return new CreateCommand(subjectId, sourceType, sourceId, sourceRole, parsed, startsAt, endsAt,
                    publicReason, internalEvidence, caseReference, otpCode);
        }
    }

    public record RevokeBody(@NotNull Long expectedVersion, @NotBlank String sourceType,
            @NotBlank String sourceId, @NotBlank String sourceRole, @NotBlank @Size(max = 512) String publicReason,
            @NotBlank @Size(max = 4000) String internalEvidence, @NotBlank @Size(max = 128) String caseReference,
            String otpCode) {
        RevokeCommand command(PublicId sanctionId) {
            return new RevokeCommand(sanctionId, expectedVersion, sourceType, sourceId, sourceRole,
                    publicReason, internalEvidence, caseReference, otpCode);
        }
    }

    public record AppealBody(@NotBlank @Size(max = 2000) String reason) {}
    public record AppealDecisionBody(@NotNull Long expectedAppealVersion, @NotNull Long expectedSanctionVersion,
            boolean uphold, @NotBlank @Size(max = 512) String reviewReason, String otpCode) {}
}
