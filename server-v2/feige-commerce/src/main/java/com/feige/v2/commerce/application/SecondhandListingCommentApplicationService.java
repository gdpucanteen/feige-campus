package com.feige.v2.commerce.application;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandListingComment;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.SecondhandListingCommentRepository;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import java.util.Objects;

/**
 * 二手商品留言用例（契约 {@code listSecondhandListingComments} / {@code createSecondhandListingComment} /
 * {@code deleteSecondhandListingComment}，V66 批次）。
 *
 * <p>留言是商品页的公开问答流。三条用例的第一步都是商品详情可见性校验（复用
 * {@link SecondhandListingApplicationService#detail} 的 403/404 口径），可见性判定不在这里复述。
 *
 * <p>三条不可让的口径：
 * <ol>
 *   <li><b>只有 {@code ON_SALE} 商品可发言</b>（其余状态 {@code CONFLICT}）：留言区挂在
 *       "可买的现在"上；卖家可以留言自己的商品（答疑是留言区常态），所以没有卖家豁免
 *       也没有卖家拦截；</li>
 *   <li><b>作者快照随发言冻结</b>：认证状态与认证学校取自
 *       {@link StudentVerificationSnapshotPort}（与二手准入策略同一快照源），落库后
 *       作者掉认证不改变历史留言的展示事实；</li>
 *   <li><b>删除只认作者本人</b>（他人 {@code ACCESS_DENIED} 403，不存在或不属于当前租户 404）；
 *       对已删留言重复删是幂等的 204，不升级成错误。</li>
 * </ol>
 */
public class SecondhandListingCommentApplicationService {

    /** 契约允许 1~100 的游标页尺寸（与全域列表同口径）。 */
    private static final int MAX_PAGE_SIZE = 100;

    private final SecondhandListingApplicationService listings;
    private final SecondhandListingCommentRepository comments;
    private final StudentVerificationSnapshotPort verifications;
    private final IdempotentCommandRepository idempotency;
    private final com.feige.v2.kernel.time.TimeProvider time;
    private final com.feige.v2.kernel.tx.UnitOfWork unitOfWork;

    public SecondhandListingCommentApplicationService(SecondhandListingApplicationService listings,
                                                      SecondhandListingCommentRepository comments,
                                                      StudentVerificationSnapshotPort verifications,
                                                      IdempotentCommandRepository idempotency,
                                                      com.feige.v2.kernel.time.TimeProvider time,
                                                      com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        this.listings = Objects.requireNonNull(listings, "listings");
        this.comments = Objects.requireNonNull(comments, "comments");
        this.verifications = Objects.requireNonNull(verifications, "verifications");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /** 发表留言用例的动作名：幂等键作用域 = 操作者 + 动作 + 键值（契约 {@code Idempotency-Key} 口径）。 */
    private static final String ACTION_POST = "secondhand.listing_comment.post";

    /**
     * 发表留言：返回冻结了作者快照的聚合。正文上限（500 码点）由聚合构造期裁决。
     *
     * <p>幂等键必须占住并在成功后结算：留言是<b>公开事实</b>且 (商品,作者,正文) 没有唯一约束，
     * 只验"头在不在"而占不住键的话，一次弱网重试就会在商品页落下两条一模一样的留言——卖家看到
     * 两条、买家以为自己发重了，而服务端无法回答"这两条是不是同一次提交"。
     */
    public SecondhandListingComment post(ActiveTenant actor, PublicId listingId, String body, boolean anonymous,
                                         com.feige.v2.contracts.idempotency.IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(listingId, "listingId");
        Invariant.requireNonNull(idempotencyKey, ErrorCode.VALIDATION_FAILED, "发表商品留言必须携带 Idempotency-Key");
        SecondhandListing listing = listings.detail(actor, listingId);
        // 卖家给自己商品留言是答疑常态，不拦；留言被并发下架的商品会在 detail 的 403 先行挡住，
        // 409 只回答"读到的还是 ON_SALE"这一公开事实。
        Invariant.check(listing.state() == SecondhandListing.State.ON_SALE, ErrorCode.CONFLICT,
                "只有正在出售的商品可以留言，当前状态: " + listing.state());

        String scopedKey = idempotencyKey.scopedTo(actor.actorId(), ACTION_POST);
        // 占有键与写公开事实必须同提交：分成两条自动提交时，"占了键没落行"会让这把键
        // 永久停在执行中，客户端按同一键重试只会在商品页前撞 409
        return unitOfWork.inTransaction(() -> postInTx(actor, listingId, body, anonymous, scopedKey));
    }

    /** 发言落库段（重放判定 + 键占有 + 留言行 + 结算）：整段在一个工作单元里。 */
    private SecondhandListingComment postInTx(ActiveTenant actor, PublicId listingId, String body,
                                              boolean anonymous, String scopedKey) {
        String fingerprint = RequestFingerprint.of(actor.tenantId(), listingId, actor.actorId(), body, anonymous);
        java.util.Optional<IdempotentCommandRepository.Claim> existing = idempotency.lookup(scopedKey);
        if (existing.isPresent()) {
            Invariant.check(existing.get().completed(), ErrorCode.CONFLICT,
                    "同一幂等键的留言仍在执行中，请稍后以同一键重试");
            if (existing.get().tenantId() != actor.tenantId()) {
                // 他校复用同一把键不算重放，也不能把对方留言的存在性透出去：判不存在而不是 403。
                throw ErrorCode.RESOURCE_NOT_FOUND.of("商品留言不存在: " + existing.get().resultId());
            }
            RequestFingerprint.requireSame(existing.get(), fingerprint);
            // 重放返回首次那条事实本身（契约对 Idempotency-Key 的承诺就是"重放返回首次结果"）。
            return comments.findByIdInTenant(existing.get().resultId(), actor.tenantId())
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("商品留言不存在: " + existing.get().resultId()));
        }

        StudentVerificationSnapshotPort.Snapshot snapshot = verifications.snapshot(actor.actorId(),
                actor.tenantId());
        PublicId commentId = PublicId.random();
        SecondhandListingComment comment = new SecondhandListingComment(commentId, actor.tenantId(),
                listingId, actor.actorId(), body, anonymous,
                new SecondhandListingComment.AuthorVerification(snapshot.status(), snapshot.verificationSchoolId()),
                SecondhandListingComment.State.PUBLISHED, time.now());
        if (!idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                actor.tenantId(), ACTION_POST, commentId, time.now(), null, fingerprint))) {
            throw ErrorCode.CONFLICT.of("留言请求正在处理中，请以同一幂等键重试");
        }
        // 主键冲突 = 同一 ID 被并发抢先（PublicId.random() 基本不可能）：按幂等成功返回重读事实。
        if (!comments.insert(comment)) {
            java.util.Optional<SecondhandListingComment> raced = comments.findById(comment.id());
            idempotency.complete(scopedKey, comment.id(), time.now());
            return raced.orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("留言落库冲突后重读不到行: " + comment.id()));
        }
        idempotency.complete(scopedKey, comment.id(), time.now());
        return comment;
    }

    /** 商品留言列表（只含未删除，旧→新游标分页）。 */
    public CursorPage<SecondhandListingComment> list(ActiveTenant actor, PublicId listingId, String cursor,
                                                     int limit) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(listingId, "listingId");
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~" + MAX_PAGE_SIZE + "，收到 " + limit);
        }
        listings.detail(actor, listingId);
        return comments.findPageByListing(actor.tenantId(), listingId, cursor, limit);
    }

    /**
     * 作者删除自己的留言（软删）。对已删留言重复删静默幂等（返回不区分"本次删的"与"早已删的"）——
     * 对调用方而言两者都是"这条留言现在不可见"。
     */
    public void delete(ActiveTenant actor, PublicId commentId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(commentId, "commentId");
        // findById 不限状态：删除用例要看到 DELETED 行才能区分"已删幂等"与"不存在"
        SecondhandListingComment comment = comments.findByIdInTenant(commentId, actor.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("商品留言不存在: " + commentId));
        Invariant.check(comment.authorId().equals(actor.actorId()), ErrorCode.ACCESS_DENIED, "只能删除自己的留言");
        if (comment.state() == SecondhandListingComment.State.DELETED) {
            return;
        }
        comments.softDelete(commentId, actor.tenantId(), time.now());
    }
}
