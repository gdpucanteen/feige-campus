package com.feige.v2.commerce.application;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandListingComment;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.AuthorStandingPort;
import com.feige.v2.commerce.port.SecondhandListingCommentRepository;
import com.feige.v2.commerce.port.SensitiveWordScanPort;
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

    // P0-5 三闸（2026-11-06）：可空 = 切片装配缺席时跳过（生产装配必接）。
    private final AuthorStandingPort authors;
    private final SensitiveWordScanPort sensitiveWords;
    private volatile com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        this.actionDecisions = Objects.requireNonNull(actionDecisions, "actionDecisions");
    }

    /**
     * 发言冷却与每日上限（forum_setting commerce.secondhandComment* 热读，2026-11-08 配置化）：
     * 缺省保持 30s / 50 条常量档（既有单测行为不变）；0=不限制。
     * 每日上限按 UTC 自然日窗口计数（含已删，"发一条删一条洗频控"从这里堵住）。
     */
    private java.util.function.IntSupplier commentCooldownSeconds = () -> 30;
    private java.util.function.IntSupplier commentDailyLimit = () -> 50;
    private java.util.function.LongFunction<Integer> commentLengthLimit = tenantId -> SecondhandListingComment.MAX_BODY_CODE_POINTS;

    public void setCommentCooldownSeconds(java.util.function.IntSupplier v) {
        this.commentCooldownSeconds = java.util.Objects.requireNonNull(v, "commentCooldownSeconds");
    }

    public void setCommentDailyLimit(java.util.function.IntSupplier v) {
        this.commentDailyLimit = java.util.Objects.requireNonNull(v, "commentDailyLimit");
    }

    public void setCommentLengthLimit(java.util.function.LongFunction<Integer> limit) {
        this.commentLengthLimit = java.util.Objects.requireNonNull(limit, "commentLengthLimit");
    }

    public SecondhandListingCommentApplicationService(SecondhandListingApplicationService listings,
                                                      SecondhandListingCommentRepository comments,
                                                      StudentVerificationSnapshotPort verifications,
                                                      IdempotentCommandRepository idempotency,
                                                      com.feige.v2.kernel.time.TimeProvider time,
                                                      com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        this(listings, comments, verifications, idempotency, time, unitOfWork, null, null);
    }

    public SecondhandListingCommentApplicationService(SecondhandListingApplicationService listings,
                                                      SecondhandListingCommentRepository comments,
                                                      StudentVerificationSnapshotPort verifications,
                                                      IdempotentCommandRepository idempotency,
                                                      com.feige.v2.kernel.time.TimeProvider time,
                                                      com.feige.v2.kernel.tx.UnitOfWork unitOfWork,
                                                      AuthorStandingPort authors,
                                                      SensitiveWordScanPort sensitiveWords) {
        this.listings = Objects.requireNonNull(listings, "listings");
        this.comments = Objects.requireNonNull(comments, "comments");
        this.verifications = Objects.requireNonNull(verifications, "verifications");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.authors = authors;
        this.sensitiveWords = sensitiveWords;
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
        Invariant.check(!anonymous, ErrorCode.VALIDATION_FAILED, "商品留言不能匿名");
        Invariant.requireNonNull(idempotencyKey, ErrorCode.VALIDATION_FAILED, "发表商品留言必须携带 Idempotency-Key");
        SecondhandListing listing = listings.detail(actor, listingId);
        // 卖家给自己商品留言是答疑常态，不拦；留言被并发下架的商品会在 detail 的 403 先行挡住，
        // 409 只回答"读到的还是 ON_SALE"这一公开事实。
        Invariant.check(listing.state() == SecondhandListing.State.ON_SALE, ErrorCode.CONFLICT,
                "只有正在出售的商品可以留言，当前状态: " + listing.state());
        if (actionDecisions != null) {
            actionDecisions.require(actor, listingId, null,
                    com.feige.v2.contracts.access.BusinessAction.SECONDHAND_COMMENT_CREATE);
        }

        String scopedKey = idempotencyKey.scopedTo(actor.actorId(), ACTION_POST);
        // 占有键与写公开事实必须同提交：分成两条自动提交时，"占了键没落行"会让这把键
        // 永久停在执行中，客户端按同一键重试只会在商品页前撞 409
        return unitOfWork.inTransaction(() -> postInTx(actor, listingId, body, anonymous, scopedKey));
    }

    /**
     * 闸一：账号状态（P0-5）。停用/禁言账号不得在商品页继续刷公开留言——此前的防注水
     * 缺口（审查 P0-5）：商品留言链全程没有账号状态检查。账号不存在按 404（与 detail 口径一致）。
     */
    private void requireAuthorStanding(ActiveTenant actor) {
        if (authors == null) {
            return;
        }
        com.feige.v2.contracts.identity.AuthorSnapshot author =
                authors.find(actor.actorId())
                        .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("账号不存在: " + actor.actorId()));
        if (!author.active()) {
            throw new com.feige.v2.kernel.error.V2Exception(ErrorCode.ACCOUNT_DISABLED, "账号已停用，不能发表留言");
        }
        if (author.mutedNow(time.now())) {
            throw new com.feige.v2.kernel.error.V2Exception(ErrorCode.ACCOUNT_MUTED, author.mutedMessage(time.now()));
        }
    }

    /** 闸二：本地敏感词机审（P0-5）。命中即拒——商品留言没有人工审核队列，只能拒绝式实现。 */
    private void requireCleanText(long tenantId, String body) {
        if (sensitiveWords == null) {
            return;
        }
        sensitiveWords.firstHit(tenantId, body).ifPresent(hit -> {
            throw ErrorCode.VALIDATION_FAILED.of("留言包含违规内容，请修改后重试");
        });
    }

    /** 闸三：发言节奏（P0-5）。冷却 + UTC 自然日窗口计数（含已删），刷屏从频率上堵住。 */
    private void requireCadence(ActiveTenant actor, java.time.Instant now) {
        int cooldownSeconds = commentCooldownSeconds.getAsInt();
        if (cooldownSeconds > 0) {
            java.time.Duration cooldown = java.time.Duration.ofSeconds(cooldownSeconds);
            comments.lastAuthoredAt(actor.tenantId(), actor.actorId()).ifPresent(last -> {
                if (last.plus(cooldown).isAfter(now)) {
                    throw ErrorCode.VALIDATION_FAILED.of("发言太频繁，请稍候再试");
                }
            });
        }
        int dailyLimit = commentDailyLimit.getAsInt();
        if (dailyLimit > 0 && comments.countAuthoredSince(actor.tenantId(), actor.actorId(),
                now.truncatedTo(java.time.temporal.ChronoUnit.DAYS)) >= dailyLimit) {
            throw ErrorCode.VALIDATION_FAILED.of("今日留言已达上限（" + dailyLimit + " 条），请明天再来");
        }
    }

    /** 发言落库段（重放判定 + 键占有 + 留言行 + 结算）：整段在一个工作单元里。 */
    private SecondhandListingComment postInTx(ActiveTenant actor, PublicId listingId, String body,
                                              boolean anonymous, String scopedKey) {
        String fingerprint = RequestFingerprint.of(actor.tenantId(), listingId, actor.actorId(), body, anonymous);
        java.util.Optional<IdempotentCommandRepository.Claim> existing = idempotency.lookup(scopedKey);
        if (existing.isPresent()) {
            return replay(actor, existing.get(), fingerprint);
        }

        // 先查后插的冷却/日上限必须在同一作者的数据库行锁内重放。作者级锁跨 UTC 日界，
        // 避免按日拆锁时两个请求分别锁住前后两天、都读到昨日/今日的空窗口。
        return comments.withAuthorCadenceLock(actor.tenantId(), actor.actorId(), () -> {
            // 等锁期间同一幂等键可能已由另一请求完成；重放不再消耗频控，也不写第二条公开事实。
            java.util.Optional<IdempotentCommandRepository.Claim> afterLock = idempotency.lookup(scopedKey);
            if (afterLock.isPresent()) {
                return replay(actor, afterLock.get(), fingerprint);
            }

            // P0-5 三闸（2026-11-06）：只在首次执行裁决，重放不受频控约束（重放返回首次事实，
            // 不是新发言）。切片装配缺席（null）时对应闸跳过，生产装配必接。
            requireAuthorStanding(actor);
            requireCleanText(actor.tenantId(), body);
            java.time.Instant now = time.now();
            requireCadence(actor, now);

            StudentVerificationSnapshotPort.Snapshot snapshot = verifications.snapshot(actor.actorId(),
                    actor.tenantId());
            PublicId commentId = PublicId.random();
            int maxLength = commentLengthLimit.apply(actor.tenantId());
            Invariant.check(body == null || body.strip().codePointCount(0, body.strip().length()) <= maxLength,
                    ErrorCode.VALIDATION_FAILED, "商品留言最多 " + maxLength + " 个字符");
            SecondhandListingComment comment = new SecondhandListingComment(commentId, actor.tenantId(),
                    listingId, actor.actorId(), body, anonymous,
                    new SecondhandListingComment.AuthorVerification(snapshot.status(), snapshot.verificationSchoolId()),
                    SecondhandListingComment.State.PUBLISHED, now);
            if (!idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                    actor.tenantId(), ACTION_POST, commentId, now, null, fingerprint))) {
                throw ErrorCode.CONFLICT.of("留言请求正在处理中，请以同一幂等键重试");
            }
            // 主键冲突 = 同一 ID 被并发抢先（PublicId.random() 基本不可能）：按幂等成功返回重读事实。
            if (!comments.insert(comment)) {
                java.util.Optional<SecondhandListingComment> raced = comments.findByIdInTenant(comment.id(),
                        actor.tenantId());
                idempotency.complete(scopedKey, comment.id(), time.now());
                return raced.orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("留言落库冲突后重读不到行: " + comment.id()));
            }
            idempotency.complete(scopedKey, comment.id(), time.now());
            return comment;
        });
    }

    /** 幂等重放只返回本租户首次留言；未完成键仍按处理中冲突拒绝。 */
    private SecondhandListingComment replay(ActiveTenant actor, IdempotentCommandRepository.Claim claim,
                                            String fingerprint) {
        Invariant.check(claim.completed(), ErrorCode.CONFLICT,
                "同一幂等键的留言仍在执行中，请稍后以同一键重试");
        if (claim.tenantId() != actor.tenantId()) {
            // 他校复用同一把键不算重放，也不能把对方留言的存在性透出去：判不存在而不是 403。
            throw ErrorCode.RESOURCE_NOT_FOUND.of("商品留言不存在: " + claim.resultId());
        }
        RequestFingerprint.requireSame(claim, fingerprint);
        // 重放返回首次那条事实本身（契约对 Idempotency-Key 的承诺就是"重放返回首次结果"）。
        return comments.findByIdInTenant(claim.resultId(), actor.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("商品留言不存在: " + claim.resultId()));
    }

    /** 商品公开留言列表（只含未删除、非匿名记录，旧→新游标分页）。 */
    public CursorPage<SecondhandListingComment> list(ActiveTenant actor, PublicId listingId, String cursor,
                                                     int limit) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(listingId, "listingId");
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~" + MAX_PAGE_SIZE + "，收到 " + limit);
        }
        listings.detail(actor, listingId);
        return comments.findPublicPageByListing(actor.tenantId(), listingId, cursor, limit);
    }

    /** 作者自助查看仍发布的历史匿名留言；范围完全由可信租户与当前 actor 派生。 */
    public CursorPage<SecondhandListingComment> myLegacyAnonymousComments(ActiveTenant actor, String cursor,
                                                                          int limit) {
        Objects.requireNonNull(actor, "actor");
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~" + MAX_PAGE_SIZE + "，收到 " + limit);
        }
        if (cursor != null && !cursor.isBlank() && !PublicId.isValid(cursor)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
        return comments.findLegacyAnonymousPageByAuthor(actor.tenantId(), actor.actorId(), cursor, limit);
    }

    /**
     * 管理端留言列表（2026-11-07）：与读者侧 {@link #list} 的区别只有两点——
     * 不做"商品对查看者可见"的前置判定（管理员要能读已下架商品的留言），
     * 并要求管理员身份。租户谓词仍在仓储查询里，跨校留言读不出来。
     *
     * <p>只回 {@code PUBLISHED}（仓储查询固定该谓词）：治理页要看的是"还挂着的留言"，
     * 已软删的行既无正文价值也不该在详情里复活。
     */
    public CursorPage<SecondhandListingComment> adminList(ActiveTenant admin, PublicId listingId, String cursor,
                                                          int limit) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(listingId, "listingId");
        Invariant.check(admin.role().administrative(), ErrorCode.ACCESS_DENIED, "商品留言治理需要管理员身份");
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~" + MAX_PAGE_SIZE + "，收到 " + limit);
        }
        return comments.findPageByListing(admin.tenantId(), listingId, cursor, limit);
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

    /**
     * 管理员删除留言（P0-5 治理闭环，2026-11-06）：此前 openapi 承诺"治理走 admin 交易管理面"
     * 但端点不存在——违规留言没有任何后端处置通道。口径：同校管理员 + 理由必填（与商品审核
     * adminDelist 同规则）；软删（读者侧即刻不可见），重复删除幂等 204；与作者自删同一软删
     * 事实，不另立状态。
     */
    public void adminDelete(ActiveTenant admin, PublicId commentId, String reason) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(commentId, "commentId");
        Invariant.check(admin.role().administrative(), ErrorCode.ACCESS_DENIED, "商品留言治理需要管理员身份");
        Invariant.check(reason != null && !reason.isBlank(), ErrorCode.VALIDATION_FAILED,
                "留言治理必须写明理由");
        SecondhandListingComment comment = comments.findByIdInTenant(commentId, admin.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("商品留言不存在: " + commentId));
        if (comment.state() == SecondhandListingComment.State.DELETED) {
            return;
        }
        comments.softDelete(commentId, admin.tenantId(), time.now());
    }
}
