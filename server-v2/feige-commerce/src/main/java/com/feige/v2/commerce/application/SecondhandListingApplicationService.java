package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.PublishDecision;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.port.ReservationRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 二手商品的发布与浏览用例（{@code POST /api/v2/secondhand/listings}、
 * {@code GET /api/v2/secondhand/listings/{id}}）。
 *
 * <p>与 {@link TradeApplicationService} 的分工是<b>聚合边界</b>：商品只回答"什么东西、谁在卖、
 * 卖多少钱、还可不可买"，钱和履约全在订单聚合里。因此本类不存在任何触碰账户、金额事实或
 * 结算命令的方法，商品价只是下单时被比对的对象。
 *
 * <p>三条不可让的口径：
 * <ol>
 *   <li><b>卖家身份只认服务端签发的 {@link ActiveTenant#actorId()}</b>：命令对象里没有 sellerId 字段，
 *       请求体伪造他人 ID 在类型层面就无路可走；</li>
 *   <li><b>跨校一律 404 而不是 403</b>：商品 ID 是 UUIDv7，"这个 ID 在别的学校存在"本身就是
 *       可被枚举探测的事实，用 403 回答等于替攻击者确认存在性。同校但无权（草稿/已下架被别人读）
 *       才是 403；</li>
 *   <li><b>写路径全部条件更新</b>：状态迁移要求 {@code expectedState + expectVersion}，
 *       并发下的第二次下架/售出会 CAS 失败，而不是把别人的迁移覆盖掉。</li>
 * </ol>
 *
 * <p>发布走 {@code 操作者 + 动作 + 幂等键} 抢占：一次网络重试不该产生两条在架商品。
 */
public class SecondhandListingApplicationService {

    static final String ACTION_PUBLISH = "secondhand.listing-publish";

    /**
     * V2 单件模型：一张商品只有一个可售件（下单数量固定 1，见订单控制器），发布即落
     * {@code available=1} 的库存行——缺行在预占侧与"库存不足"同义，发布不落初值等于全部订单必失败。
     */
    private static final int SINGLE_UNIT_STOCK = 1;

    private static final int MAX_PUBLIC_PAGE_SIZE = 100;

    private final SecondhandListingRepository listings;
    private final com.feige.v2.commerce.port.SecondhandOrderRepository orders;
    private final ReservationRepository reservations;
    private final IdempotentCommandRepository idempotency;
    private final OrderNumberGenerator identifiers;
    private final TimeProvider time;
    /** 准入与额度策略（认证 + 在线额度）：发布是钱和公开面的入口，判定必须发生在聚合创建之前。 */
    private final SecondhandPolicyApplicationService policy;
    /** 观测端口（发布结果计数）；领域模块只见语义事件不见 Micrometer。 */
    private final com.feige.v2.kernel.observability.V2Metrics metrics;

    public SecondhandListingApplicationService(SecondhandListingRepository listings,
                                               com.feige.v2.commerce.port.SecondhandOrderRepository orders,
                                               ReservationRepository reservations,
                                               IdempotentCommandRepository idempotency,
                                               OrderNumberGenerator identifiers, TimeProvider time,
                                               SecondhandPolicyApplicationService policy,
                                               com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.listings = Objects.requireNonNull(listings, "listings");
        this.orders = Objects.requireNonNull(orders, "orders");
        this.reservations = Objects.requireNonNull(reservations, "reservations");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.identifiers = Objects.requireNonNull(identifiers, "identifiers");
        this.time = Objects.requireNonNull(time, "time");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    /**
     * 商品咨询会话的双方准入（论坛 B2 架构下沉）：卖方本人可与"已就该商品下过单"的对方
     * 互开咨询会话，其余拒绝——校验原先散在交付层，下沉到应用层后 web 不再直依赖订单仓储。
     */
    public void requireConversationParty(com.feige.v2.contracts.tenant.ActiveTenant actor, PublicId listingId,
                                         PublicId peerUserId) {
        SecondhandListing listing = detail(actor, listingId);
        PublicId actorId = actor.actorId();
        boolean actorIsSeller = listing.sellerId().equals(actorId);
        boolean peerIsSeller = listing.sellerId().equals(peerUserId);
        boolean actorIsOrderParty = orders.existsByListingAndParty(actor.tenantId(), listingId, actorId);
        boolean peerIsOrderParty = orders.existsByListingAndParty(actor.tenantId(), listingId, peerUserId);
        boolean allowed = actorIsSeller
                ? !peerIsSeller && peerIsOrderParty
                : !actorIsSeller && peerIsSeller && actorIsOrderParty;
        Invariant.check(allowed, ErrorCode.ACCESS_DENIED,
                "只能就本人发布的商品与交易对方开启会话");
    }

    // ------------------------------------------------------------------ 命令与查询入参

    /**
     * 发布命令。没有 {@code sellerId} 字段（见类注释第 1 条），也没有 {@code state}：
     * 发布即 {@code ON_SALE}，V2 不开放草稿保存，"先发一条 DRAFT 再改成在架"会多出一条可被探测的中间态。
     */
    public record PublishListing(long tenantId, String title, String description,
                                 SecondhandListing.ConditionLevel conditionLevel, Money price, String category,
                                 List<PublicId> mediaIds, SecondhandListing.ContactPolicy contactPolicy,
                                 boolean anonymous) {

        public PublishListing {
            mediaIds = List.copyOf(mediaIds == null ? List.of() : mediaIds);
        }
    }

    /** 卖家下架（或管理员违规下架）命令。 */
    public record RemoveListing(long tenantId, PublicId listingId, String approvalRef) {
    }

    /** 游标翻页参数：契约的 {@code limit} 允许 1~100，越界即 400 而不是静默钳制。 */
    public record ListingPage(String cursor, int limit) {

        public ListingPage {
            if (limit < 1 || limit > MAX_PUBLIC_PAGE_SIZE) {
                throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~" + MAX_PUBLIC_PAGE_SIZE + "，收到 " + limit);
            }
        }
    }

    // ------------------------------------------------------------------ 命令

    /**
     * 发布商品。同一幂等键重放返回首次那条商品，不产生第二条在架记录。
     *
     * @param idempotencyKey 契约 {@code Idempotency-Key} 头，缺失即 400（发布不是可静默重试的读操作）
     */
    public SecondhandListing publish(ActiveTenant actor, PublishListing command, IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        Invariant.requireNonNull(idempotencyKey, ErrorCode.VALIDATION_FAILED, "发布商品必须携带 Idempotency-Key");
        actor.requireSameTenant(command.tenantId());

        String scopedKey = idempotencyKey.scopedTo(actor.actorId(), ACTION_PUBLISH);
        Optional<IdempotentCommandRepository.Claim> existing = idempotency.lookup(scopedKey);
        if (existing.isPresent()) {
            Invariant.check(existing.get().completed(), ErrorCode.CONFLICT,
                    "同一幂等键的发布仍在执行中，请稍后以同一键重试");
            if (existing.get().tenantId() != actor.tenantId()) {
                // 他校的同一幂等键不算重放，也不能把对方商品的存在性透出去：判不存在，而不是 403。
                throw notFound(existing.get().resultId());
            }
            // 重放路径同样补种库存行：历史数据里"有商品无库存行"的断链由发布重放自愈。
            reservations.ensureStock(existing.get().resultId(), actor.tenantId(), SINGLE_UNIT_STOCK);
            return load(existing.get().resultId(), actor.tenantId());
        }
        PublicId listingId = identifiers.nextPublicId();
        Instant now = time.now();
        Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                        command.tenantId(), ACTION_PUBLISH, listingId, now, null)),
                ErrorCode.CONFLICT, "发布请求正在处理中，请以同一幂等键重试");

        // 准入与额度在占有幂等键之后判定：并发双击只有一个键能占到，超额的这次 abandon 后
        // 以明确错误码失败——不会留下"占着键但没有商品"的悬挂事实。重放路径（上方）不再复检，
        // 同一弱网重试永远返回首次那条商品。
        try {
            policy.assertCanPublish(actor);
        } catch (V2Exception e) {
            // 发布结果计数：准入拒绝按认证/额度分面（观测发布成功率与认证阻断率的直接口径）
            metrics.secondhandListingPublish(
                    e.errorCode() == ErrorCode.QUOTA_EXCEEDED ? "quota_exceeded" : "not_certified");
            idempotency.abandon(scopedKey);
            throw e;
        }

        // 审核开关读全局设置（配置驱动）：开启=REVIEWING 等管理员决策，关闭=发布即上架
        boolean reviewRequired = policy.settings(command.tenantId()).moderation().reviewEnabled();
        SecondhandListing published = SecondhandListing.publish(new SecondhandListing.NewListing(listingId,
                command.tenantId(), actor.actorId(), command.title(), command.description(),
                command.conditionLevel(), command.price(), command.category(), command.mediaIds(),
                command.contactPolicy(), command.anonymous(), reviewRequired, now));
        if (!listings.insert(published)) {
            // 主键撞车只可能是同一次发布被另一个实例抢先落库（ID 由幂等记录预生成），直接返回既有事实。
            SecondhandListing concurrent = load(published.listingId(), command.tenantId());
            reservations.ensureStock(concurrent.listingId(), command.tenantId(), SINGLE_UNIT_STOCK);
            idempotency.complete(scopedKey, concurrent.listingId(), time.now());
            return concurrent;
        }
        reservations.ensureStock(published.listingId(), command.tenantId(), SINGLE_UNIT_STOCK);

        // V41 并发收口：前置检查(count-then-act)存在窄窗口竞态——同卖家并发双发都拿到
        // "额度内"的旧计数后双双落库。落库后以服务端口径复核在线额度，超限即把自己
        // 刚插的这件 CAS 下架(ON_SALE→REMOVED)、放弃幂等占有并以 QUOTA_EXCEEDED 拒绝:
        // 不变式"在线 ≤ 有效额度"在直接上架路径恒成立;双败保守但安全(边界竞态双方都拒)。
        // REVIEWING 不计入在线额度,无需补偿。
        if (published.state() == SecondhandListing.State.ON_SALE) {
            PublishDecision.Result post = policy.publishPolicy(actor);
            if (!post.unlimited() && post.onlineCount() > post.effectiveQuota()) {
                SecondhandListing withdrawn =
                        published.remove(published.state(), published.version(), time.now());
                listings.compareAndSet(withdrawn, published.state(), published.version());
                idempotency.abandon(scopedKey);
                metrics.secondhandListingPublish("quota_exceeded");
                throw ErrorCode.QUOTA_EXCEEDED.of("在线商品数已达额度上限（并发保护，请稍后重试）");
            }
        }
        idempotency.complete(scopedKey, published.listingId(), time.now());
        metrics.secondhandListingPublish("ok");
        return published;
    }

    /**
     * 卖家下架（或平台管理员违规下架）：ON_SALE/LOCKED → REMOVED，终态不可复活。
     *
     * <p>管理员分支必须带审批引用，与订单侧强操作同一口径——否则"谁的举报点了下架"在库里没有任何痕迹
     * 能回答（商品没有 StateMove 审计，见 {@code AuditTrailPort} 需要三条状态轴的约束）。
     */
    public SecondhandListing remove(ActiveTenant actor, RemoveListing command) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        SecondhandListing current = load(command.listingId(), command.tenantId());
        boolean owner = current.sellerId().equals(actor.actorId());
        if (!owner) {
            Invariant.check(actor.role().administrative(), ErrorCode.ACCESS_DENIED, "只能下架自己的商品");
            Invariant.requireText(command.approvalRef(), ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL,
                    "管理员下架他人商品必须携带审批引用");
        }
        Instant now = time.now();
        SecondhandListing removed = current.remove(current.state(), current.version(), now);
        if (!listings.compareAndSet(removed, current.state(), current.version())) {
            SecondhandListing concurrent = load(removed.listingId(), command.tenantId());
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("下架条件更新失败，商品已被并发修改: "
                    + concurrent.state() + "/v" + concurrent.version());
        }
        return removed;
    }

    // ------------------------------------------------------------------ 查询

    /** "我发布的"：租户与卖家两个条件同时进 WHERE，跨校与越权各自被挡住。 */
    public CursorPage<SecondhandListing> myListings(ActiveTenant actor, ListingPage page) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(page, "page");
        return listings.findPageBySeller(actor.tenantId(), actor.actorId(), page.cursor(), page.limit());
    }

    /**
     * 校内浏览：只返回本校 {@code ON_SALE} 商品，可按标题模糊过滤（不区分大小写，% 与 _
     * 按字面量处理；超过契约 64 码点由调用方先行 400）。
     *
     * <p>没有"跨校浏览"入口，也没有 {@code includeRemoved} 之类的开关：商品的可见范围就是
     * 它的租户加上它自己的状态，两者都不是请求方可表达的参数。
     */
    public CursorPage<SecondhandListing> browse(ActiveTenant actor, String keyword, ListingPage page) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(page, "page");
        return listings.findPageByTenantForBrowse(actor.tenantId(),
                keyword == null || keyword.isBlank() ? null : keyword, page.cursor(), page.limit());
    }

    /**
     * 商品详情。三段语义：
     * <ul>
     *   <li>不存在或不属于当前租户 → {@code RESOURCE_NOT_FOUND}（404，不给存在性判据）；</li>
     *   <li>同校但状态为 DRAFT/REMOVED 且访客不是卖家本人也不是管理员 → {@code ACCESS_DENIED}（403）；</li>
     *   <li>其余（ON_SALE/LOCKED/SOLD）校内公开可读——LOCKED/SOLD 仍要可读，否则买家点进历史订单的
     *       商品会看到 404，而"这单曾经买过什么"是用户自己的事实。</li>
     * </ul>
     */
    public SecondhandListing detail(ActiveTenant actor, PublicId listingId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(listingId, "listingId");
        SecondhandListing listing = load(listingId, actor.tenantId());
        if (!listing.state().publiclyVisible()) {
            Invariant.check(actor.role().administrative() || listing.sellerId().equals(actor.actorId()),
                    ErrorCode.ACCESS_DENIED, "该商品当前不对校内公开: " + listing.state());
        }
        return listing;
    }

    // ------------------------------------------------------------------ 私有

    private SecondhandListing load(PublicId listingId, long tenantId) {
        return listings.findById(listingId)
                .filter(listing -> listing.tenantId() == tenantId)
                .orElseThrow(() -> notFound(listingId));
    }

    /** 返回而不是抛出：它是 {@code orElseThrow} 的供应商，抛出型写法在这里类型不成立。 */
    private static V2Exception notFound(PublicId listingId) {
        return ErrorCode.RESOURCE_NOT_FOUND.of("二手商品不存在: " + listingId);
    }
}
