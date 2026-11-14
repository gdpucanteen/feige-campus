package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.pagination.CursorPage;

import com.feige.v2.commerce.domain.policy.PublishDecision;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository;
import com.feige.v2.commerce.port.SecondhandListingReviewRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 二手商品审核用例（V43，执行文档 §1.2/§2.3）：待审核 → 通过上架 / 驳回。
 *
 * <p>口径：
 * <ul>
 *   <li>只有 REVIEWING 商品可审，其他状态 409——决策恰好一次由商品状态 CAS 裁决，
 *       重放/并发审核只有一方成功；</li>
 *   <li>每次成功决策落一行 append-only 审核记录（谁、何时、决策、理由），
 *       并进操作审计（审批引用=商品 ID）；</li>
 *   <li>REJECTED 是终态：重发走新发布（重新过额度与审核开关），不存在"改一改复活"的旁路；</li>
 *   <li>REASON 在两种决策下都必填（契约 minLength 4）：通过也要写明审核了什么，
 *       驳回更要让卖家知道为什么。</li>
 * </ul>
 *
 * <p>额度复核（审查 P1-S3，2026-11-06）：APPROVE 上架与卖家自主发布同一额度口径——
 * REVIEWING 不计在线额度，若不做复核，审核开启租户可积压任意多 REVIEWING 商品经批量
 * 审批一次性突破免费额度。通过与发布 {@code publishInTx} 相同的"落库后复核"模式：
 * CAS 上架后按服务端口径重算在线数，超限即回滚本次上架并以 QUOTA_EXCEEDED 拒绝。
 */
public class SecondhandListingReviewApplicationService {

    private final SecondhandListingRepository listings;
    private final SecondhandListingReviewRepository reviews;
    private final SecondhandFeeSnapshotRepository feeSnapshots;
    private final SecondhandPolicyApplicationService policy;
    private final TimeProvider time;
    private final com.feige.v2.kernel.tx.UnitOfWork unitOfWork;

    public SecondhandListingReviewApplicationService(SecondhandListingRepository listings,
                                                     SecondhandListingReviewRepository reviews,
                                                     SecondhandFeeSnapshotRepository feeSnapshots,
                                                     SecondhandPolicyApplicationService policy,
                                                     TimeProvider time,
                                                     com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        this.listings = Objects.requireNonNull(listings, "listings");
        this.reviews = Objects.requireNonNull(reviews, "reviews");
        this.feeSnapshots = Objects.requireNonNull(feeSnapshots, "feeSnapshots");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /**
     * 费用快照管理页（V2 PM 审查 C）：按租户游标翻页（架构约束：web 层不得直依赖
     * *Repository 端口，读路径统一经应用服务）。
     */
    public CursorPage<SecondhandFeeSnapshot> feeSnapshotPage(long tenantId, PublicId cursor, int limit) {
        return feeSnapshots.listForAdmin(tenantId, cursor, limit);
    }

    /** 该租户全部快照的平台收入合计（与列表同租户谓词，不分页）。 */
    public long feeSnapshotPlatformRevenueTotal(long tenantId) {
        return feeSnapshots.sumPlatformRevenueMinor(tenantId);
    }

    /**
     * 审核队列（管理端分页）：交付层不得直依赖 *Repository（web 层架构口径），
     * 队列读取由本服务转发——租户与状态谓词在端口里，软删固定成立。
     */
    public CursorPage<SecondhandListing> queue(long tenantId, SecondhandListing.State state, String cursor,
                                               int pageSize) {
        Objects.requireNonNull(state, "state");
        return listings.findPageByState(tenantId, state, cursor, pageSize);
    }

    /**
     * 管理端商品详情（2026-11-07）：按主键读单条，租户不符一律 404。
     *
     * <p>与队列同一租户口径，但<b>不按状态收窄</b>：管理员要能回看已下架（REMOVED）、
     * 已驳回（REJECTED）与已售（SOLD）商品，否则时间线里点开只剩一个空壳。
     * 跨校读取按 404 处理而不是 403——不向调用方确认"别校存在这件商品"。
     */
    public SecondhandListing detail(ActiveTenant admin, PublicId listingId) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(listingId, "listingId");
        SecondhandListing listing = listings.findById(listingId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("商品不存在: " + listingId));
        if (listing.tenantId() != admin.tenantId()) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("商品不存在: " + listingId);
        }
        return listing;
    }

    /** 审核决策命令（reason 契约已限 4~200 字，领域再校验一次非空白）。 */
    public record ReviewCommand(long tenantId, PublicId listingId,
                                SecondhandListingReviewRepository.ReviewRecord.Decision decision, String reason) {
    }

    /** 审核决策：REVIEWING → APPROVE=ON_SALE / REJECT=REJECTED。 */
    public SecondhandListing review(ActiveTenant admin, ReviewCommand command) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(command, "command");
        Invariant.check(admin.role().administrative(), ErrorCode.ACCESS_DENIED, "商品审核需要管理员身份");
        Invariant.check(command.reason() != null && !command.reason().isBlank(), ErrorCode.VALIDATION_FAILED,
                "审核说明必填（通过写审核结论，驳回写理由）");
        SecondhandListing current = listings.findById(command.listingId())
                .filter(listing -> listing.tenantId() == command.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("二手商品不存在: " + command.listingId()));
        Invariant.check(current.state() == SecondhandListing.State.REVIEWING, ErrorCode.CONFLICT,
                "只有待审核的商品可以审核（当前 " + current.state() + "）");

        SecondhandListing target = switch (command.decision()) {
            case APPROVE -> current.approveReview(time.now());
            case REJECT -> current.rejectReview(command.reason(), time.now());
            case TAKEDOWN -> throw ErrorCode.VALIDATION_FAILED.of("违规下架请走 adminDelist 入口");
        };
        // 商品状态迁移与审核决策行必须同提交同回滚：分成两条自动提交时，
        // "CAS 赢了、决策行没落"就是一条商品已上架而库里查不到谁批的、为什么批的事实，
        // 而且没有任何一处能自愈（重放会撞 CAS 而不是补上审计）。
        return unitOfWork.inTransaction(() -> {
            SecondhandListing decided = decide(target, current, admin, command);
            if (command.decision() == SecondhandListingReviewRepository.ReviewRecord.Decision.APPROVE) {
                // P1-S3：CAS 上架后才复核——REVIEWING 不计在线数，上架后本件已被计入，
                // 直接按服务端口径重算即可，无需 +1 修正。
                assertOnlineQuotaAfterApproval(decided, current);
            }
            return decided;
        });
    }

    /**
     * 批准上架后的在线额度复核（P1-S3）：与卖家发布 {@code publishInTx} 同一模式。
     * 超限即把刚上架的本件撤回 REVIEWING（真实事务下抛错即整体回滚，撤回 CAS 是
     * 无事务台架的兜底），并以 QUOTA_EXCEEDED 拒绝——审核员应改走驳回或让卖家
     * 自行清理超额在售，而不是让审批悄悄击穿免费额度。
     */
    private void assertOnlineQuotaAfterApproval(SecondhandListing approved, SecondhandListing reviewing) {
        ActiveTenant seller = ActiveTenant.of(approved.tenantId(), approved.sellerId());
        PublishDecision.Result post = policy.publishPolicy(seller);
        if (post.unlimited() || post.onlineCount() <= post.effectiveQuota()) {
            return;
        }
        // 撤回刚上架的本件：真实事务里这行会被回滚抹掉，这里是 passthrough 台架的兜底
        // （与 publishInTx 的补偿 CAS 同语义）；落败说明已被并发方推进，按实际状态放行。
        listings.compareAndSet(reviewing, approved.state(), approved.version());
        throw ErrorCode.QUOTA_EXCEEDED.of("卖家在线商品数已达额度上限（" + post.onlineCount() + "/"
                + post.effectiveQuota() + "），无法通过审核上架：请驳回该商品或让卖家先清理超额在售");
    }

    /**
     * 管理员违规下架（V2 PM 审查 C 新增）：ON_SALE/LOCKED → REMOVED，必带理由。
     *
     * <p>与 {@link #review} 的区别：
     * <ul>
     *   <li>适用状态不是 REVIEWING，而是在售/锁定中的商品（管理员巡查/投诉触发）；</li>
     *   <li>决策记录固定为 {@link SecondhandListingReviewRepository.ReviewRecord.Decision#TAKEDOWN}，
     *       与卖家主动下架区分审计口径；</li>
     *   <li>LOCKED 商品仍可下架：已下单未付款的锁定单会在订单超时/取消路径里自然释放，
     *       商品下架后新买家无法再下单；已付款订单的退款/仲裁走订单域，不在此处理。</li>
     * </ul>
     */
    public SecondhandListing adminDelist(ActiveTenant admin, AdminDelistCommand command) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(command, "command");
        Invariant.check(admin.role().administrative(), ErrorCode.ACCESS_DENIED, "违规下架需要管理员身份");
        Invariant.check(command.reason() != null && !command.reason().isBlank(), ErrorCode.VALIDATION_FAILED,
                "违规下架必须写明理由");
        SecondhandListing current = listings.findById(command.listingId())
                .filter(listing -> listing.tenantId() == command.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("二手商品不存在: " + command.listingId()));
        Invariant.check(current.state() == SecondhandListing.State.ON_SALE
                        || current.state() == SecondhandListing.State.LOCKED,
                ErrorCode.CONFLICT, "只有在售或锁定中的商品可以违规下架（当前 " + current.state() + "）");
        SecondhandListing target = current.remove(current.state(), current.version(), time.now());
        ReviewCommand record = new ReviewCommand(command.tenantId(), command.listingId(),
                SecondhandListingReviewRepository.ReviewRecord.Decision.TAKEDOWN, command.reason());
        return unitOfWork.inTransaction(() -> decide(target, current, admin, record));
    }

    /** 管理员违规下架命令（reason 契约 4~200 字，领域再校验非空白）。 */
    public record AdminDelistCommand(long tenantId, PublicId listingId, String reason) {
    }

    /** 单次编排的最大条数：小程序一屏最多几十条，200 已经远超一次手势拖拽的合理批量。 */
    private static final int MAX_PROMOTE = 200;

    /**
     * 人工编排位写入（P2-3，V153）：把 {@code orderedIds} 按先后顺序落成 {@code rank}。
     *
     * <p>只编排当前在售的商品（仓储侧固定过滤 {@code ON_SALE} 且未软删）：
     * 已下架/已售出的商品即使被前端误传也不会被改，返回的实际写入行数可能小于入参个数。
     * 未出现在入参里的商品保持原 rank，"只挪几条"不会把其余商品打回未编排。
     */
    public int promoteOrder(long tenantId, java.util.List<PublicId> orderedIds) {
        Invariant.check(orderedIds != null && !orderedIds.isEmpty(), ErrorCode.VALIDATION_FAILED,
                "人工排序至少要包含一条商品");
        // 上一条 check 已保证非空：这里不再写 `orderedIds == null ? 0 : ...`。
        // 那句三元让静态分析看到"先解引用、后又判空"（SpotBugs RCN，p1），也掩盖了非空不变量。
        int count = orderedIds.size();
        Invariant.check(count <= MAX_PROMOTE, ErrorCode.VALIDATION_FAILED,
                "人工排序一次最多 " + MAX_PROMOTE + " 条，收到 " + count);
        return listings.writeCuratedRank(tenantId, orderedIds);
    }

    /** 审核落库段（CAS + 决策记录）：整段在一个工作单元里，失败即整体回滚。 */
    private SecondhandListing decide(SecondhandListing target, SecondhandListing current, ActiveTenant admin,
                                     ReviewCommand command) {
        // CAS 裁决"恰好一次"：并发双审/事件重放只有一方成功
        Invariant.check(listings.compareAndSet(target, current.state(), current.version()),
                ErrorCode.CONFLICT, "商品已被并发处理，请刷新后重试");

        reviews.insert(new SecondhandListingReviewRepository.ReviewRecord(
                PublicId.random(), command.tenantId(), command.listingId(), admin.actorId(),
                command.decision(), command.reason(), time.now()));
        return target;
    }
}
