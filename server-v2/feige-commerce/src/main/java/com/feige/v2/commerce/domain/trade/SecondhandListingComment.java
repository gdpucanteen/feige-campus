package com.feige.v2.commerce.domain.trade;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import java.time.Instant;
import java.util.Objects;

/**
 * 二手商品留言聚合（契约 {@code SecondhandListingComment}，V66）。
 *
 * <p>留言是商品页的公开问答流，聚合刻意保持最小：没有楼中楼、没有审核队列、没有表态——
 * 商品域的对话闭环在咨询会话（IM），留言区只回答"这件东西公开可见的问答"。
 * 正文是密文列（{@code body_ciphertext}，PII）：加密与解密是仓储的事，聚合只持有明文与
 * 码点上限不变式；密文搬到自己行之外就解不开（AAD 绑留言 ID）。
 *
 * <p><b>作者快照随发言冻结</b>（镜像 {@code content_comment} 的快照列语义）：认证状态与
 * 认证学校在落库时刻定格，作者事后掉认证不改变历史留言的展示事实；匿名只影响前台展示
 * 身份（读取时按查看者口径脱敏），不改变权限与审计归属。
 */
public record SecondhandListingComment(
        PublicId id,
        long tenantId,
        PublicId listingId,
        PublicId authorId,
        String body,
        boolean anonymous,
        AuthorVerification verification,
        State state,
        Instant createdAt) {

    /** 契约与域内同一换算口径：UTF-16 长度放宽到 1000，真判定是 500 码点。 */
    public static final int MAX_BODY_CODE_POINTS = 500;

    public SecondhandListingComment {
        id = Objects.requireNonNull(id, "id");
        authorId = Objects.requireNonNull(authorId, "authorId");
        listingId = Objects.requireNonNull(listingId, "listingId");
        body = Invariant.requireText(body, ErrorCode.VALIDATION_FAILED, "留言正文不得为空");
        Invariant.check(body.codePointCount(0, body.length()) <= MAX_BODY_CODE_POINTS,
                ErrorCode.VALIDATION_FAILED, "留言正文最多 " + MAX_BODY_CODE_POINTS + " 码点");
        state = Objects.requireNonNull(state, "state");
        Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "留言缺少租户归属");
    }

    /** 发言时冻结的作者认证快照。 */
    public record AuthorVerification(VerificationStatus verification, Long verificationSchoolId) {

        public AuthorVerification {
            Objects.requireNonNull(verification, "verification");
        }
    }

    /** 生命周期：只有作者软删一条退场路径（治理走 admin 交易管理面）。 */
    public enum State {
        PUBLISHED, POLICY_HIDDEN, DELETED
    }
}
