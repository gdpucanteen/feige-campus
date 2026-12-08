package com.feige.v2.web.rest.admin;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.identity.application.SchoolPolicyWorkflow;
import com.feige.v2.identity.port.SchoolPolicyWorkflowRepository.*;
import com.feige.v2.identity.port.SchoolPolicyWorkflowRepository.Receipt;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v2/admin/schools/{schoolId}/access-policy/workspace")
public class V2SchoolPolicyWorkflowController {
    private final SchoolPolicyWorkflow workflow;
    public V2SchoolPolicyWorkflowController(SchoolPolicyWorkflow workflow) { this.workflow = workflow; }

    public record DraftView(long version,long baseVersion,Proposal proposal,String status,Instant scheduledAt,String actor,String reason,int attempts,String failureCode,Instant retryAt) {
        static DraftView from(Draft draft) {
            return draft == null ? null : new DraftView(draft.version(),draft.baseVersion(),draft.proposal(),
                    AdminStateVocabulary.requireEmitted("SchoolPolicyDraft.status",draft.status(),null),
                    draft.scheduledAt(),draft.actor(),draft.reason(),draft.attempts(),draft.failureCode(),draft.retryAt());
        }
    }
    public record WorkspaceView(String tenantId,long policyVersion,Revision current,DraftView draft,
                                List<SchoolPolicyWorkflow.Row> actions,List<Revision> history,List<OperationEntry> operations,Long nextHistoryBefore,Long nextOperationBefore) {}
    @GetMapping
    public WorkspaceView workspace(@PathVariable long schoolId,@Positive @RequestParam(name = "historyBefore", required = false) Long historyBefore,
                                   @Positive @RequestParam(name = "operationBefore", required = false) Long operationBefore,HttpServletRequest request) {
        var value = workflow.workspace(V2AdminRequests.schoolAdministrator(request),schoolId,historyBefore,operationBefore);
        return new WorkspaceView(value.tenantId(),value.policyVersion(),value.current(),DraftView.from(value.draft()),value.actions(),value.history(),value.operations(),value.nextHistoryBefore(),value.nextOperationBefore());
    }
    public record Update(@NotNull Operation operation, @NotNull @Positive Long expectedVersion,
                         @NotNull @PositiveOrZero Long expectedDraftVersion, SchoolAccessPolicyMode mode,
                         Boolean studentVerificationEnabled, @Size(max=256) Map<String, @NotNull Columns> actions,
                         Long rollbackVersion, Instant scheduledAt, @NotBlank @Size(max=512) String reason,
                         @Size(max=16) String otpCode) {
        boolean completeProposal() { return mode != null && studentVerificationEnabled != null; }
        @Override public String toString() { return "SchoolPolicyUpdate[redacted]"; }
    }
    @PostMapping
    public Receipt execute(@PathVariable long schoolId, @RequestBody @Valid Update body, HttpServletRequest request) {
        var actor = V2AdminRequests.schoolAdministrator(request);
        Proposal proposal = null;
        if (body.operation() == Operation.SAVE) {
            if (!body.completeProposal())
                throw ErrorCode.VALIDATION_FAILED.of("请填写模式与认证受理状态");
            proposal = new Proposal(body.mode(),body.studentVerificationEnabled(),body.actions());
        } else if (body.actions() != null || body.mode() != null || body.studentVerificationEnabled() != null) {
            throw ErrorCode.VALIDATION_FAILED.of("发布操作使用已保存的草稿");
        }
        if ((body.rollbackVersion() != null) != (body.operation() == Operation.ROLLBACK)
                || (body.scheduledAt() != null) != (body.operation() == Operation.SCHEDULE)) {
            throw ErrorCode.VALIDATION_FAILED.of("操作参数不匹配");
        }
        return workflow.execute(actor,schoolId,V2Requests.context(request),new SchoolPolicyWorkflow.Command(
                body.operation(),body.expectedVersion(),body.expectedDraftVersion(),proposal,body.rollbackVersion(),body.scheduledAt(),
                body.reason(),body.otpCode()));
    }
    public record Preview(@NotNull @Positive Long expectedVersion, @NotNull SchoolAccessPolicyMode mode,
                          @NotNull Boolean studentVerificationEnabled, Map<String,@NotNull Columns> actions) {}
    public record PreviewView(List<SchoolPolicyWorkflow.Row> actions, boolean newApplications, boolean pendingReviewContinues,
                              boolean unverifiedReader, boolean verifiedSameSchoolReader, boolean verifiedOtherSchoolReader) {}
    @PostMapping("/preview")
    public PreviewView preview(@PathVariable long schoolId, @Valid @RequestBody Preview body,
                                                  HttpServletRequest request) {
        var result = workflow.preview(V2AdminRequests.schoolAdministrator(request),schoolId,body.expectedVersion(),
                new Proposal(body.mode(),body.studentVerificationEnabled(),body.actions()));
        return new PreviewView(result.actions(),result.newApplications(),result.pendingReviewContinues(),result.unverifiedReader(),
                result.verifiedSameSchoolReader(),result.verifiedOtherSchoolReader());
    }
}
