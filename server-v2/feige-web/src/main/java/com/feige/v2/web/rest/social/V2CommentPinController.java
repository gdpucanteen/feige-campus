package com.feige.v2.web.rest.social;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.CommentPinApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 帖子作者的评论置顶/取消置顶入口；帖子作者与评论作者的双重校验由领域服务完成。 */
@RestController
@RequestMapping("/api/v2/contents/{contentId}/comments/{commentId}")
public final class V2CommentPinController {
    private final CommentPinApplicationService pins;
    private final StudentVerificationApplicationService profiles;
    public V2CommentPinController(CommentPinApplicationService pins, StudentVerificationApplicationService profiles) {
        this.pins = pins; this.profiles = profiles;
    }
    @PostMapping("/pin")
    @ResponseStatus(HttpStatus.OK)
    public PinReceipt pin(@PathVariable String contentId, @PathVariable String commentId, HttpServletRequest request) {
        var result = pins.pinByAuthor(context(request), requireId(contentId), requireId(commentId)).pin().orElseThrow();
        return new PinReceipt(result.contentId().value(), result.commentId().value(), result.source().name(), result.revision());
    }
    @PostMapping("/unpin")
    @ResponseStatus(HttpStatus.OK)
    public PinReceipt unpin(@PathVariable String contentId, @PathVariable String commentId, HttpServletRequest request) {
        var command = pins.unpinByAuthor(context(request), requireId(contentId), requireId(commentId));
        return command.pin().map(pin -> new PinReceipt(pin.contentId().value(), pin.commentId().value(), pin.source().name(), pin.revision()))
                .orElseGet(() -> new PinReceipt(requireId(contentId).value(), requireId(commentId).value(), "NONE", 0));
    }
    private SocialCommandContext context(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) throw ErrorCode.VALIDATION_FAILED.of("评论置顶必须携带 Idempotency-Key");
        var snapshot = profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new SocialCommandContext(actor, snapshot.status(), snapshot.verificationSchoolId(), key,
                snapshot.policyVersion(), TraceIdFilter.of(request));
    }
    private static PublicId requireId(String value) {
        if (!PublicId.isValid(value)) throw ErrorCode.VALIDATION_FAILED.of("评论置顶标识无效");
        return PublicId.parse(value);
    }
    public record PinReceipt(String contentId, String commentId, String source, long revision) { }
}
