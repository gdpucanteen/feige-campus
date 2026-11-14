package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.PublishDecision;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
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
    /** 显式事务边界：发布是多步写，必须同提交同回滚。 */
    private final com.feige.v2.kernel.tx.UnitOfWork unitOfWork;

    /** 二手发布总开关（forum_setting commerce.secondhandPublishEnabled）：缺省=允许（既有单测行为不变）。 */
    private java.util.function.BooleanSupplier publishEnabled = () -> true;

    /** 卖家售后欠款台账（V177）：有未清偿欠款时不许再挂新商品。未接线 = 不拦（旧行为）。 */
    private SecondhandSellerDebtService sellerDebts;

    /** 交付层（组合器）装配后接线：与订单写路径共享同一个欠款服务实例。 */
    public void setSellerDebts(SecondhandSellerDebtService sellerDebts) {
        this.sellerDebts = sellerDebts;
    }

    /** 二手发布总开关注入（2026-10-28 backlog）：热读 forum_setting。false 时 publish 如实拒绝。 */
    public void setPublishEnabled(java.util.function.BooleanSupplier publishEnabled) {
        this.publishEnabled = Objects.requireNonNull(publishEnabled, "publishEnabled");
    }

    /**
     * 降价通知扇出（2026-11-07）：默认空实现，单测与未接线的装配不感知；
     * 生产装配通过 {@link #setPriceDropNotifier} 注入"想要者仓储 + 通知端口"。
     * 刻意后置注入而非进构造器：与 {@code trades.setMetrics} 同一口径，不动既有 9 参构造签名。
     */
    private PriceDropNotifier priceDropNotifier = (listing, oldPrice, newPrice) -> { };

    /** 降价通知扇出口：实现负责排除卖家本人、按想要者逐条发通知（尽力而为旁路）。 */
    public interface PriceDropNotifier {
        void onPriceDropped(SecondhandListing listing, com.feige.v2.kernel.money.Money oldPrice,
                            com.feige.v2.kernel.money.Money newPrice);
    }

    public void setPriceDropNotifier(PriceDropNotifier priceDropNotifier) {
        this.priceDropNotifier = Objects.requireNonNull(priceDropNotifier, "priceDropNotifier");
    }

    public SecondhandListingApplicationService(SecondhandListingRepository listings,
                                               com.feige.v2.commerce.port.SecondhandOrderRepository orders,
                                               ReservationRepository reservations,
                                               IdempotentCommandRepository idempotency,
                                               OrderNumberGenerator identifiers, TimeProvider time,
                                               SecondhandPolicyApplicationService policy,
                                               com.feige.v2.kernel.observability.V2Metrics metrics,
                                               com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        this.listings = Objects.requireNonNull(listings, "listings");
        this.orders = Objects.requireNonNull(orders, "orders");
        this.reservations = Objects.requireNonNull(reservations, "reservations");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.identifiers = Objects.requireNonNull(identifiers, "identifiers");
        this.time = Objects.requireNonNull(time, "time");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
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
                                 boolean anonymous, String tradeLocation, Long originalPriceMinor,
                                 SecondhandListing.TradeMode tradeMode, Integer weightGrams) {

        public PublishListing {
            mediaIds = List.copyOf(mediaIds == null ? List.of() : mediaIds);
        }

        /** 老签名（12 参）：重量 null = 卖家没填，落库为 0。 */
        public PublishListing(long tenantId, String title, String description,
                SecondhandListing.ConditionLevel conditionLevel, Money price, String category,
                List<PublicId> mediaIds, SecondhandListing.ContactPolicy contactPolicy, boolean anonymous,
                String tradeLocation, Long originalPriceMinor, SecondhandListing.TradeMode tradeMode) {
            this(tenantId, title, description, conditionLevel, price, category, mediaIds, contactPolicy,
                    anonymous, tradeLocation, originalPriceMinor, tradeMode, null);
        }

        /** 落库值：null（没填）= 0，负数与超上限交给聚合构造器拒（同一套不变式只在一处）。 */
        public int weightGramsOrZero() {
            return weightGrams == null ? 0 : weightGrams;
        }
    }

    /** 卖家下架（或管理员违规下架）命令。 */
    public record RemoveListing(long tenantId, PublicId listingId, String approvalRef) {
    }

    /** 卖家重新上架命令（P2-4）：下架商品回 ON_SALE（或 REVIEWING，审核开关裁决）。 */
    public record RelistListing(long tenantId, PublicId listingId) {
    }

    /** 卖家删除命令（P2-4）：REMOVED 商品软删（deleted_at），仅卖家本人。 */
    public record DeleteListing(long tenantId, PublicId listingId) {
    }

    /**
     * 卖家编辑命令（契约 {@code SecondhandListingUpdateRequest}，V65 批次）：字段全可空，
     * null = 不改。没有 nextState 字段——是否重审由本服务按租户审核开关计算，
     * 请求方无权选择"编辑后要不要过审"。
     */
    public record UpdateListing(long tenantId, PublicId listingId, String title, String description,
                                SecondhandListing.ConditionLevel conditionLevel, Long priceAmountMinor,
                                String currency, String category, java.util.List<PublicId> mediaIds,
                                SecondhandListing.ContactPolicy contactPolicy, Boolean anonymous,
                                String tradeLocation, Long originalPriceMinor,
                                SecondhandListing.TradeMode tradeMode, Integer weightGrams) {

        /** 老签名（14 参）：重量 null = 不改。 */
        public UpdateListing(long tenantId, PublicId listingId, String title, String description,
                SecondhandListing.ConditionLevel conditionLevel, Long priceAmountMinor, String currency,
                String category, java.util.List<PublicId> mediaIds,
                SecondhandListing.ContactPolicy contactPolicy, Boolean anonymous, String tradeLocation,
                Long originalPriceMinor, SecondhandListing.TradeMode tradeMode) {
            this(tenantId, listingId, title, description, conditionLevel, priceAmountMinor, currency, category,
                    mediaIds, contactPolicy, anonymous, tradeLocation, originalPriceMinor, tradeMode, null);
        }

        /** null = 不修改媒体；非 null 时防御性拷贝（SpotBugs EI_EXPOSE_REP/REP2）。 */
        public UpdateListing {
            mediaIds = mediaIds == null ? null : java.util.List.copyOf(mediaIds);
        }

        @Override
        public java.util.List<PublicId> mediaIds() {
            return mediaIds == null ? null : java.util.List.copyOf(mediaIds);
        }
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
        // 二手发布总开关（commerce.secondhandPublishEnabled）：0=关闭发布。在任何参数校验/占幂等键/落商品/
        // 额度复核之前短路如实抛 CONFLICT，绝不占着键没商品。默认 true=行为不变。
        if (!publishEnabled.getAsBoolean()) {
            throw ErrorCode.CONFLICT.of("二手商品发布当前关闭，请稍后再试");
        }
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        Invariant.requireNonNull(idempotencyKey, ErrorCode.VALIDATION_FAILED, "发布商品必须携带 Idempotency-Key");
        // 欠款闸门（V177，V179 起只对历史行生效）：未清偿的售后欠款没结清之前不许发布新商品。
        // 否则"卖了不还、换一件接着卖"就是最省事的逃债路径（设计文档 §12.2 的三道前置拦截之一）。
        // V179 停止记账后新订单不再产生欠款，这道闸只剩拦截改造前已入账的历史欠款。
        // 放在占幂等键之前：被拒的这次不占键，结清后同一键可直接重试。
        if (sellerDebts != null) {
            com.feige.v2.kernel.money.Money owed =
                    sellerDebts.outstandingOfSeller(actor.tenantId(), actor.actorId(),
                            com.feige.v2.kernel.money.Money.CNY);
            Invariant.check(!owed.isPositive(), ErrorCode.CONFLICT,
                    "你有 " + owed + " 的历史二手售后欠款未结清（改造前已记账，买家退款尚未到账），结清前不能发布新商品");
        }
        actor.requireSameTenant(command.tenantId());
        String scopedKey = idempotencyKey.scopedTo(actor.actorId(), ACTION_PUBLISH);
        // 发布链是"占幂等键 → insert 商品 → ensureStock → 额度复核 → 补偿/结算"的多步写，
        // 任一半独立提交都会留下残局：占着键却没商品、或有商品却没结算键。整个占键→结算段共用一个事务。
        return unitOfWork.inTransaction(() -> publishInTx(actor, command, scopedKey));
    }

    private SecondhandListing publishInTx(ActiveTenant actor, PublishListing command, String scopedKey) {
        String fingerprint = RequestFingerprint.of(command.tenantId(), command.title(), command.description(),
                command.conditionLevel(), command.price(), command.category(), command.mediaIds(),
                command.contactPolicy(), command.anonymous(), command.tradeLocation(),
                command.originalPriceMinor(), command.tradeMode(), command.weightGrams());
        Optional<IdempotentCommandRepository.Claim> existing = idempotency.lookup(scopedKey);
        if (existing.isPresent()) {
            Invariant.check(existing.get().completed(), ErrorCode.CONFLICT,
                    "同一幂等键的发布仍在执行中，请稍后以同一键重试");
            if (existing.get().tenantId() != actor.tenantId()) {
                // 他校的同一幂等键不算重放，也不能把对方商品的存在性透出去：判不存在，而不是 403。
                throw notFound(existing.get().resultId());
            }
            RequestFingerprint.requireSame(existing.get(), fingerprint);
            // 重放路径同样补种库存行：历史数据里"有商品无库存行"的断链由发布重放自愈。
            reservations.ensureStock(existing.get().resultId(), actor.tenantId(), SINGLE_UNIT_STOCK);
            return load(existing.get().resultId(), actor.tenantId());
        }
        PublicId listingId = identifiers.nextPublicId();
        Instant now = time.now();
        Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                        command.tenantId(), ACTION_PUBLISH, listingId, now, null, fingerprint)),
                ErrorCode.CONFLICT, "发布请求正在处理中，请以同一幂等键重试");

        // 准入与额度在占有幂等键之后判定：并发双击只有一个键能占到，超额的这次以明确错误码失败。
        // 事务边界下，抛错即回滚本次占有——失败后同一键可立即重试，不留下悬挂的键。
        try {
            policy.assertCanPublish(actor);
        } catch (V2Exception e) {
            // 发布结果计数：准入拒绝按认证/额度分面（观测发布成功率与认证阻断率的直接口径）
            if (e.errorCode() == ErrorCode.QUOTA_EXCEEDED) {
                metrics.quotaExceeded("secondhand");
            }
            metrics.secondhandListingPublish(
                    e.errorCode() == ErrorCode.QUOTA_EXCEEDED ? "quota_exceeded" : "not_certified");
            throw e;
        }

        // 审核开关读全局设置（配置驱动）：开启=REVIEWING 等管理员决策，关闭=发布即上架
        boolean reviewRequired = policy.settings(command.tenantId()).moderation().reviewEnabled();
        SecondhandListing published = SecondhandListing.publish(new SecondhandListing.NewListing(listingId,
                command.tenantId(), actor.actorId(), command.title(), command.description(),
                command.conditionLevel(), command.price(), command.category(), command.mediaIds(),
                command.contactPolicy(), command.anonymous(), reviewRequired, now, command.tradeLocation(),
                command.originalPriceMinor() == null ? null
                        : Money.ofMinor(command.originalPriceMinor(), Money.CNY),
                command.tradeMode(), command.weightGramsOrZero()));
        if (!listings.insert(published)) {
            // 主键撞车只可能是同一次发布被另一个实例抢先落库（ID 由幂等记录预生成），直接返回既有事实。
            SecondhandListing concurrent = load(published.listingId(), command.tenantId());
            reservations.ensureStock(concurrent.listingId(), command.tenantId(), SINGLE_UNIT_STOCK);
            idempotency.complete(scopedKey, concurrent.listingId(), time.now());
            return concurrent;
        }
        reservations.ensureStock(published.listingId(), command.tenantId(), SINGLE_UNIT_STOCK);

        // V41 并发收口：前置检查(count-then-act)存在窄窗口竞态——同卖家并发双发都拿到
        // "额度内"的旧计数后双双落库。落库后以服务端口径复核在线额度，超限即放弃本次发布并以
        // QUOTA_EXCEEDED 拒绝；事务边界下"放弃"= 抛错回滚（把自己的插入一并抹掉，不留残行），
        // 下面额外的 CAS 下架是给无事务台架的兜底，也让"已被并发方推进"的边界可判。
        // REVIEWING 不计入在线额度,无需补偿。
        if (published.state() == SecondhandListing.State.ON_SALE) {
            PublishDecision.Result post = policy.publishPolicy(actor);
            if (!post.unlimited() && post.onlineCount() > post.effectiveQuota()) {
                SecondhandListing withdrawn =
                        published.remove(published.state(), published.version(), time.now());
                if (listings.compareAndSet(withdrawn, published.state(), published.version())) {
                    // CAS 成功：确实把自己刚插入的这件撤下来了 → 以超额拒绝（真实事务下抛错即回滚整段）。
                    idempotency.abandon(scopedKey);
                    metrics.quotaExceeded("secondhand");
                    metrics.secondhandListingPublish("quota_exceeded");
                    throw ErrorCode.QUOTA_EXCEEDED.of("在线商品数已达额度上限（并发保护，请稍后重试）");
                }
                // CAS 落败 = 这件刚发布的商品已被并发方推进（如被下单锁为 LOCKED）：它已是真实成交事实，
                // 不能当作"超额失败"抹掉——按实际状态放行并结算幂等键（而不是无条件 abandon + 报超额）。
                SecondhandListing actual = load(published.listingId(), command.tenantId());
                idempotency.complete(scopedKey, actual.listingId(), time.now());
                metrics.secondhandListingPublish("ok");
                return actual;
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
        return unitOfWork.inTransaction(() -> {
            SecondhandListing current = load(command.listingId(), command.tenantId());
            boolean owner = current.sellerId().equals(actor.actorId());
            if (!owner) {
                Invariant.check(actor.role().administrative(), ErrorCode.ACCESS_DENIED, "只能下架自己的商品");
                Invariant.requireText(command.approvalRef(), ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL,
                        "管理员下架他人商品必须携带审批引用");
            }
            Instant now = time.now();
            // 卖家本人不得下架已被下单锁单（LOCKED）的商品：买家正在付款窗口，此时下架会让订单
            // 侧后续的 markSold(LOCKED)/releaseToOnSale(LOCKED) 全部 CAS 失败，付款确认断链。
            // 管理员违规下架（带 approvalRef）不在此限——那是监管强操作，订单侧另有对账。
            if (owner && current.state() == SecondhandListing.State.LOCKED) {
                throw ErrorCode.CONFLICT.of("商品已有进行中的订单，请等待买家付款或取消后再下架");
            }
            SecondhandListing removed = current.remove(current.state(), current.version(), now);
            if (!listings.compareAndSet(removed, current.state(), current.version())) {
                SecondhandListing concurrent = load(removed.listingId(), command.tenantId());
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("下架条件更新失败，商品已被并发修改: "
                        + concurrent.state() + "/v" + concurrent.version());
            }
            return removed;
        });
    }

    /**
     * 卖家重新上架（P2-4）：REMOVED → ON_SAE/REVIEWING。
     *
     * <p>只允许卖家本人（下架是卖家自己的决定，没有"他人帮我上架"的场景）；目标态按租户审核开关
     * 裁决（开启 = REVIEWING 重新过审，与编辑同一口径）。回到 ON_SALE 会重新占在线额度：
     * CAS 落库后以服务端口径复核，超限即回退为 REMOVED 并 QUOTA_EXCEEDED（与发布同一补偿形状）。
     */
    public SecondhandListing relist(ActiveTenant actor, RelistListing command) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> {
            SecondhandListing current = load(command.listingId(), command.tenantId());
            Invariant.check(current.sellerId().equals(actor.actorId()), ErrorCode.ACCESS_DENIED,
                    "只能重新上架自己的商品");
            SecondhandListing.State target = policy.settings(command.tenantId()).moderation().reviewEnabled()
                    ? SecondhandListing.State.REVIEWING
                    : SecondhandListing.State.ON_SALE;
            Instant now = time.now();
            SecondhandListing relisted = current.relistTo(current.state(), current.version(), target, now);
            if (!listings.compareAndSet(relisted, current.state(), current.version())) {
                SecondhandListing concurrent = load(relisted.listingId(), command.tenantId());
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("重新上架条件更新失败，商品已被并发修改: "
                        + concurrent.state() + "/v" + concurrent.version());
            }
            // 回到 ON_SALE 才占额度；REVIEWING 不计入在线额度，无需复核。
            if (target == SecondhandListing.State.ON_SALE) {
                PublishDecision.Result post = policy.publishPolicy(actor);
                if (!post.unlimited() && post.onlineCount() > post.effectiveQuota()) {
                    SecondhandListing withdrawn =
                            relisted.remove(relisted.state(), relisted.version(), now);
                    if (listings.compareAndSet(withdrawn, relisted.state(), relisted.version())) {
                        metrics.quotaExceeded("secondhand");
                        throw ErrorCode.QUOTA_EXCEEDED.of("在线商品数已达额度上限（并发保护，请稍后重试）");
                    }
                    // CAS 落败 = 刚上架的商品已被并发方推进（被下单锁定等），按实际状态放行。
                    return load(relisted.listingId(), command.tenantId());
                }
            }
            return relisted;
        });
    }

    /**
     * 卖家删除自己的下架商品（P2-4）：软删（{@code deleted_at}），只允许 REMOVED 状态。
     *
     * <p>软删后全部读路径的 {@code deleted_at IS NULL} 固定过滤自动生效，商品从"我发布的"等所有视图
     * 消失；删除是物理不可见而不是状态机迁移，因此不占用 ON_SALE 额度复核。他人商品 403；
     * 非 REMOVED（在售/已售/审核中）商品 409——在售商品请先下架，已售历史不可删（成交事实要留痕）。
     */
    public SecondhandListing delete(ActiveTenant actor, DeleteListing command) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> {
            SecondhandListing current = load(command.listingId(), command.tenantId());
            Invariant.check(current.sellerId().equals(actor.actorId()), ErrorCode.ACCESS_DENIED,
                    "只能删除自己的商品");
            Invariant.check(current.state() == SecondhandListing.State.REMOVED, ErrorCode.CONFLICT,
                    "只有已下架的商品可以删除，当前状态: " + current.state());
            if (!listings.softDelete(current.listingId(), command.tenantId(),
                    SecondhandListing.State.REMOVED, current.version(), time.now())) {
                SecondhandListing concurrent = load(command.listingId(), command.tenantId());
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("删除条件更新失败，商品已被并发修改: "
                        + concurrent.state() + "/v" + concurrent.version());
            }
            return current;
        });
    }

    /**
     * 卖家编辑自己的在售商品（契约 {@code updateSecondhandListing}，V65 批次）。
     *
     * <p>判定次序固定：<b>owner 校验先于状态校验</b>——非 owner 一律 {@code ACCESS_DENIED}（403，
     * 不开放管理员通道：编辑是卖家本人对商品事实的改写，管理面没有这个入口）；非 {@code ON_SALE}
     * 商品 {@code CONFLICT}（409）。全字段 null 的命令 400：PATCH 的"不改"必须显式缺席，
     * 空请求体静默成功会让客户端把"什么都没改"当成"改成功了"。
     *
     * <p>编辑是否触发重审是租户审核开关的裁决输出：开启 = 商品回到 {@code REVIEWING}
     * （校内列表暂不可见，审核通过后再上架），关闭 = 保持 {@code ON_SALE}。写路径走
     * {@link SecondhandListingRepository#updateFields} 的条件更新，CAS 失败即
     * {@code OPTIMISTIC_LOCK_CONFLICT}——并发编辑/下架/成交必有一方失败。
     *
     * <p>幂等键必填（契约强制），但本用例不再做键占有：编辑是条件更新，同一命令重放要么命中
     * 同一版本再次生效（同一结果），要么 CAS 失败（409）——不存在"重放产生第二条事实"的形态，
     * 这与发布（每次执行都造新聚合）必须占键是两种不同的幂等需求。
     */
    public SecondhandListing update(ActiveTenant actor, UpdateListing command, IdempotencyKey key) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        Invariant.requireNonNull(key, ErrorCode.VALIDATION_FAILED, "编辑商品必须携带 Idempotency-Key");
        actor.requireSameTenant(command.tenantId());
        return unitOfWork.inTransaction(() -> {
            SecondhandListing current = load(command.listingId(), command.tenantId());
            Invariant.check(current.sellerId().equals(actor.actorId()), ErrorCode.ACCESS_DENIED, "只能编辑自己的商品");
            // nextState 先于聚合校验计算：先读开关再进聚合，聚合只认"ON_SALE → nextState"这一条迁移。
            SecondhandListing.State nextState = policy.settings(command.tenantId()).moderation().reviewEnabled()
                    ? SecondhandListing.State.REVIEWING
                    : SecondhandListing.State.ON_SALE;
            SecondhandListing edited = current.edit(specOf(current, command, nextState),
                    SecondhandListing.State.ON_SALE, current.version(), time.now());
            if (!listings.updateFields(edited, current.state(), current.version())) {
                SecondhandListing concurrent = load(edited.listingId(), command.tenantId());
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("编辑条件更新失败，商品已被并发修改: "
                        + concurrent.state() + "/v" + concurrent.version());
            }
            // 降价通知想要者（2026-11-07）：只在"确实降价"且"改完仍在售可见"时扇出。
            // 走重审（REVIEWING）的不发——想要者此刻点进去也买不到；涨价/无价差不发。
            // 通知是尽力而为旁路，扇出失败不能回滚已落库的编辑。
            if (edited.state() == SecondhandListing.State.ON_SALE
                    && edited.price().minor() < current.price().minor()) {
                try {
                    priceDropNotifier.onPriceDropped(edited, current.price(), edited.price());
                } catch (RuntimeException fanOutFailed) {
                    metrics.secondhandListingPublish("price_drop_notify_failed");
                }
            }
            return edited;
        });
    }

    /** 命令 → 编辑规格：只覆盖非 null 字段；价格按当前币种（契约更新请求不带 currency，改价即改分值）。 */
    private static SecondhandListing.EditSpec specOf(SecondhandListing current, UpdateListing command,
                                                     SecondhandListing.State nextState) {
        Money price = command.priceAmountMinor() == null ? null
                : Money.ofMinor(command.priceAmountMinor(),
                        command.currency() == null ? current.price().currency() : command.currency());
        Money originalPrice = command.originalPriceMinor() == null ? null
                : Money.ofMinor(command.originalPriceMinor(),
                        command.currency() == null ? current.price().currency() : command.currency());
        SecondhandListing.EditSpec spec = new SecondhandListing.EditSpec(command.title(), command.description(),
                command.conditionLevel(), price, command.category(), command.mediaIds(), command.contactPolicy(),
                command.anonymous(), nextState, command.tradeLocation(), originalPrice, command.tradeMode(),
                command.weightGrams());
        Invariant.check(!spec.changesNothing(), ErrorCode.VALIDATION_FAILED,
                "编辑商品至少携带一个待修改字段");
        return spec;
    }

    // ------------------------------------------------------------------ 查询

    /** "我发布的"：租户与卖家两个条件同时进 WHERE，跨校与越权各自被挡住。 */
    public CursorPage<SecondhandListing> myListings(ActiveTenant actor, ListingPage page) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(page, "page");
        return listings.findPageBySeller(actor.tenantId(), actor.actorId(), page.cursor(), page.limit());
    }

    /**
     * 校内浏览：只返回本校 {@code ON_SALE} 商品，可按标题/类目/成色/价格区间过滤（V65 扩展：
     * 过滤条件收进 {@link SecondhandListingRepository.ListingFilter}，keyword 与 category 都是
     * 不区分大小写子串、% 与 _ 按字面量处理，keyword 超过契约 64 码点由调用方先行 400；
     * 价格区间 min > max 在 filter 构造期即 400）。
     *
     * <p>没有"跨校浏览"入口，也没有 {@code includeRemoved} 之类的开关：商品的可见范围就是
     * 它的租户加上它自己的状态，两者都不是请求方可表达的参数。
     */
    public CursorPage<SecondhandListing> browse(ActiveTenant actor, SecondhandListingRepository.ListingFilter filter,
                                                ListingPage page) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(page, "page");
        Objects.requireNonNull(filter, "filter");
        return listings.findPageByTenantForBrowse(actor.tenantId(), filter, page.cursor(), page.limit());
    }

    /**
     * 用户主页在售橱窗（契约 {@code GET /users/{id}/listings}，V65 批次）：该卖家在本校的
     * {@code ON_SALE} 且<b>非匿名</b>商品。匿名过滤固定在端口内——把匿名商品挂回实名主页
     * 等于去匿名化，不是请求方可表达的选项。
     *
     * <p>作者存在性与租户归属（404/403 语义）由交付层依据作者事实裁决后进入本查询：
     * 查询本身只对"同租户 + 橱窗口径"负责。
     */
    public CursorPage<SecondhandListing> showcase(ActiveTenant viewer, PublicId sellerUserId, ListingPage page) {
        Objects.requireNonNull(viewer, "viewer");
        Objects.requireNonNull(sellerUserId, "sellerUserId");
        Objects.requireNonNull(page, "page");
        return listings.findPageBySellerForShowcase(viewer.tenantId(), sellerUserId, page.cursor(), page.limit());
    }

    /**
     * 订单视图封面批量取（订单卡缩略图的 N+1 收口）：租户谓词在端口内固定成立，
     * 交付层每页一次批量查询。无图/已软删的商品在返回 map 中缺席，交付层按"无图占位"渲染。
     */
    public java.util.Map<PublicId, PublicId> coverMediaIdsIn(long tenantId, java.util.Collection<PublicId> listingIds) {
        return listings.coverMediaIdsIn(tenantId, listingIds);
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

    /**
     * 详情页浏览计数：读路径副作用，单条原子 UPDATE。失败（商品刚被下架/删除）静默吞掉——
     * 浏览数是展示口径，绝不能因为计数写失败让详情读 500。卖家本人查看自己的商品也计数，
     * 保持管道最小（任务要求）；如需"自己看不计"是产品口径，不在本修复范围。
     */
    // 可选（UV/新用户维度 V149，2026-11-06）：null = 不记浏览用户（切片装配零感知）。
    private volatile com.feige.v2.commerce.port.ListingViewPort listingViewPort;

    /** 独立浏览用户端口：装配期注入；未注入时浏览只记 PV 列，不加 UV 维度。 */
    public void setListingViewPort(com.feige.v2.commerce.port.ListingViewPort port) {
        this.listingViewPort = port;
    }

    /** 详情页浏览计数：PV 原子 +1 + UV 一人一行（V149）；两者失败都静默——展示性维度。 */
    public void recordView(com.feige.v2.contracts.tenant.ActiveTenant actor, PublicId listingId) {
        try {
            listings.incrementViewCount(listingId);
        } catch (RuntimeException ignored) {
            // 计数失败不影响详情读取
        }
        if (actor != null && listingViewPort != null) {
            try {
                listingViewPort.record(actor.tenantId(), listingId, actor.actorId(), time.now());
            } catch (RuntimeException ignored) {
                // UV 失败同样不影响详情读取；缺口由对账发现
            }
        }
    }

    /**
     * 想要计数批量（V65：列表响应 wantCount 的 N+1 收口）：委托仓储的一条 GROUP BY，
     * 不在清单里的商品由调用方按 0 兜底。
     */
    public java.util.Map<PublicId, Long> wantCountsIn(long tenantId, java.util.Collection<PublicId> listingIds) {
        return listings.wantCountsIn(tenantId, listingIds);
    }

    /**
     * "同租户行存在"判据（不带公开可见性）：取消想要等"收回我自己制造的意图"的用例，
     * 只需确认商品在本校存在即可，不能因商品已被下架（REMOVED）而对本校非卖家访客 403——
     * 否则弱网里挂着的取消请求会被永久挡住（见 {@link SecondhandListingWantApplicationService#unwant}）。
     * 跨租户仍按 404 处理（不泄露他校商品存在性）。
     */
    public void requireExists(ActiveTenant actor, PublicId listingId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(listingId, "listingId");
        load(listingId, actor.tenantId());
    }

    // ------------------------------------------------------------------ 管理端用户时间线（二手面）

    /** 时间线单行：{@code role}=SELLER（卖家商品）/ BUYER（买家订单），{@code state} 为领域原始状态名。 */
    public record SecondhandTimelineRow(String id, String role, String title, Money price,
                                        String state, Instant createdAt) {
    }

    public record SecondhandTimelinePage(List<SecondhandTimelineRow> items, String nextCursor, boolean hasMore) {

        /** 防御性拷贝：时间线分页是只读快照（SpotBugs EI_EXPOSE_REP/REP2）。 */
        public SecondhandTimelinePage {
            items = List.copyOf(items);
        }

        @Override
        public List<SecondhandTimelineRow> items() {
            return List.copyOf(items);
        }
    }

    /**
     * 管理端用户行为时间线的二手面（契约 {@code adminUserTimeline}）：合并卖家商品与买家订单、
     * 按创建时刻倒序取前 limit 条。下一页游标取本页末条 id（UUIDv7 即时间序，对两个源同时成立）；
     * 任一合并源还有后续行即"有更多"。读用例不进事务。
     */
    public SecondhandTimelinePage adminUserTimeline(long tenantId, PublicId userId, String cursor, int limit) {
        CursorPage<SecondhandListing> listings =
                this.listings.findAdminTimelinePage(tenantId, Objects.requireNonNull(userId, "userId"), cursor, limit);
        CursorPage<SecondhandOrder> orders =
                this.orders.findAdminTimelinePage(tenantId, userId, cursor, limit);
        record Merged(SecondhandTimelineRow row, Instant createdAt) {
        }
        List<Merged> merged = new java.util.ArrayList<>();
        for (SecondhandListing l : listings.items()) {
            merged.add(new Merged(new SecondhandTimelineRow(l.listingId().value(), "SELLER", l.title(),
                    l.price(), l.state().name(), l.createdAt()), l.createdAt()));
        }
        for (SecondhandOrder o : orders.items()) {
            merged.add(new Merged(new SecondhandTimelineRow(o.orderId().value(), "BUYER", o.itemTitle(),
                    o.price(), o.orderState().name(), o.createdAt()), o.createdAt()));
        }
        merged.sort(java.util.Comparator.comparing(Merged::createdAt).reversed());
        List<SecondhandTimelineRow> items = merged.stream().limit(limit).map(Merged::row).toList();
        String nextCursor = (listings.nextCursor() != null || orders.nextCursor() != null)
                && !items.isEmpty() ? items.get(items.size() - 1).id() : null;
        return new SecondhandTimelinePage(items, nextCursor, listings.hasMore() || orders.hasMore());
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
