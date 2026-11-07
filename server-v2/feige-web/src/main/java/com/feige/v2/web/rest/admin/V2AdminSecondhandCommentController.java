package com.feige.v2.web.rest.admin;

import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandListingCommentApplicationService;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 商品留言治理（P0-5，2026-11-06）：管理员删除违规留言。
 *
 * <p>此前 openapi 承诺"治理走 admin 交易管理面"但端点不存在——违规留言没有后端处置通道。
 * 口径与商品审核 adminDelist 同规则：同校管理员（服务端签发上下文）、理由必填、软删、
 * 幂等（重复删除 204）。读者侧列表固定 PUBLISHED，删除即刻不可见。
 */
@RestController
@RequestMapping("/api/v2/admin/secondhand")
public class V2AdminSecondhandCommentController {

    private final SecondhandListingCommentApplicationService comments;

    public V2AdminSecondhandCommentController(SecondhandListingCommentApplicationService comments) {
        this.comments = Objects.requireNonNull(comments, "comments");
    }

    @PostMapping("/comments/{id}/delete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String id, @RequestBody @Valid AdminCommentDeleteRequest body,
                       HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        com.feige.v2.contracts.idempotency.IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("管理端/交易写操作必须携带 Idempotency-Key 头");
        }
        comments.adminDelete(operator, requireId(id), body.reason());
    }

    public record AdminCommentDeleteRequest(@NotBlank @Size(max = 200) String reason) {
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
