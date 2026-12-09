package com.feige.v2.web.rest.admin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

import com.feige.v2.identity.application.AdminPermissionService;
import com.feige.v2.identity.port.AdminRoleRepository.Candidate;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.platform.operation.OperationApplicationService.FeedbackHandling;
import com.feige.v2.platform.operation.OperationApplicationService.FeedbackHandlingAction;
import com.feige.v2.web.config.V2ApprovalJson;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v2/admin/feedback")
public class V2AdminFeedbackHandlingController {
    private final OperationApplicationService operations;
    private final AdminPermissionService permissions;
    private final IdempotentRequestLog idempotency;
    private final UnitOfWork transactions;
    private final TimeProvider time;
    private final V2ApprovalJson receipts;

    public V2AdminFeedbackHandlingController(OperationApplicationService operations,
                                             AdminPermissionService permissions,
                                             IdempotentRequestLog idempotency, UnitOfWork transactions,
                                             TimeProvider time, V2ApprovalJson receipts) {
        this.operations = operations;
        this.permissions = permissions;
        this.idempotency = idempotency;
        this.transactions = transactions;
        this.time = time;
        this.receipts = receipts;
    }

    @GetMapping("/assignees")
    public FeedbackAssigneeList assignees(@RequestParam(defaultValue = "") String q,
                                           HttpServletRequest request) {
        var actor = V2AdminRequests.administrator(request);
        if (q.length() > 80) throw ErrorCode.VALIDATION_FAILED.of("搜索词不得超过 80 字");
        return new FeedbackAssigneeList(permissions.eligibleMembers(actor.tenantId(), "feedback.manage",
                q.strip(), null, null, 20));
    }

    @GetMapping("/{feedbackId}/handling")
    public FeedbackHandling get(@PathVariable String feedbackId, HttpServletRequest request) {
        return operations.feedbackHandling(V2AdminRequests.administrator(request), requireId(feedbackId));
    }

    @PostMapping("/{feedbackId}/handling")
    public FeedbackHandling update(@PathVariable String feedbackId, @RequestBody @Valid FeedbackHandlingRequest body,
                                   HttpServletRequest request) {
        var actor = V2AdminRequests.administrator(request);
        var key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("工单分派必须携带 Idempotency-Key");
        }
        if ((body.action() == FeedbackHandlingAction.TAKE_OVER) == (body.assigneeId() != null)) {
            throw ErrorCode.VALIDATION_FAILED.of("接管无需填写处理人，分派与升级必须选择处理人");
        }
        PublicId id = requireId(feedbackId);
        String scopedKey = key.scopedTo(actor.tenantId() + ":" + actor.actorId().value(), "feedback.handling");
        String fingerprint = fingerprint(id, body);
        return transactions.inTransaction(() -> {
            var now = time.now();
            if (!idempotency.tryReserve(scopedKey, fingerprint, now)) {
                operations.feedbackHandling(actor, id);
                var existing = idempotency.find(scopedKey)
                        .orElseThrow(() -> ErrorCode.IDEMPOTENT_REPLAY.of("同一工单操作正在处理，请稍后重试"));
                if (!fingerprint.equals(existing.requestFingerprint())) {
                    throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键被不同工单操作复用");
                }
                if (existing.resultRef() == null) {
                    throw ErrorCode.IDEMPOTENT_REPLAY.of("同一工单操作正在处理，请稍后重试");
                }
                return receipts.read(existing.resultRef(), FeedbackHandling.class);
            }
            var result = operations.routeFeedback(actor, id, body.action(), body.assigneeId(),
                    body.expectedVersion(), body.reason().strip());
            idempotency.complete(scopedKey, fingerprint, receipts.write(result), now);
            return result;
        });
    }

    private String fingerprint(PublicId ticketId, FeedbackHandlingRequest body) {
        try {
            byte[] request = receipts.write(List.of(ticketId.value(), body))
                    .getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(request));
        } catch (NoSuchAlgorithmException failure) {
            throw ErrorCode.INTERNAL_ERROR.of("SHA-256 不可用", failure);
        }
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) throw ErrorCode.VALIDATION_FAILED.of("无效的工单标识");
        return PublicId.parse(raw);
    }

    public record FeedbackAssigneeList(List<Candidate> items) {
        public FeedbackAssigneeList { items = List.copyOf(items); }
    }
    public record FeedbackHandlingRequest(@NotNull FeedbackHandlingAction action, PublicId assigneeId,
                                         @NotNull @Positive Long expectedVersion,
                                         @NotBlank @Size(max = 200) String reason) { }
}
