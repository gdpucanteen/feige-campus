package com.feige.v2.commerce.domain.trade;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 二手商品聚合（契约 {@code SecondhandListing}）。
 *
 * <p>商品与订单严格分离：本聚合只回答"什么东西、谁在卖、卖多少钱、是否还可买"，
 * 库存预占由 {@code ReservationRepository} 的预约事实表达，资金由订单聚合的担保轴表达。
 * 因此"锁库存""放款"不会在这里出现旁路方法——商品状态只随订单生命周期被动迁移。
 *
 * <p>与订单聚合同规约：不可变记录 + 迁移要求 {@code expectedState + expectVersion}，
 * 适配器据此做条件更新，并发下只有一方成功。
 *
 * <p>价格是服务端事实：{@link #price()} 是下单时唯一可信的金额来源，客户端金额只用于
 * 与它比对（不一致即 {@code CONFLICT}），绝不被当作交易金额写入订单。
 *
 * <p>{@code anonymous} 是展示口径：匿名商品在前台以服务端按 (卖家, 学校) 生成的稳定别名出现，
 * 真实 {@code sellerId} 只对卖家本人、管理员与后台审计暴露；匿名不改变权限、风控与审计归属
 * （执行文档 §1.1），因此订单、配额与信用分全部记在真实主体名下。
 */
public record SecondhandListing(
        PublicId listingId,
        long tenantId,
        PublicId sellerId,
        String title,
        String description,
        ConditionLevel conditionLevel,
        Money price,
        String category,
        List<PublicId> mediaIds,
        ContactPolicy contactPolicy,
        boolean anonymous,
        State state,
        long viewCount,
        Instant createdAt,
        Instant updatedAt,
        long version,
        String tradeLocation,
        Money originalPrice,
        TradeMode tradeMode,
        /**
         * 商品重量（克，V169）：卖家发布时填的**商品事实**，0 = 没填。
         *
         * <p>为什么它必须落库而不是"呼叫时再问"：跑腿费按公斤档位算价，买家在下单页就要看到
         * "商品 ¥50 + 预估运费 ¥5 = ¥55"这一张合票；重量不落库，买家永远只能看到一个待定的钱数。
         * 重量是卖家声明的，与"成交时临时称重"是两种口径，后者不该出现在二手交易里。
         * <p>上限 1 吨与估算端点的 {@code MAX_WEIGHT_GRAMS} 同口径：超过就不会有价。
         */
        int weightGrams,
        Instant lastConfirmedOnSaleAt,
        Instant soldOfflineAt,
        Instant saleExpiredAt,
        Instant takedownAt,
        CategoryDisclosure categoryDisclosure,
        PublicId campusId) {

    /** Field answers frozen with the listing; photo positions reference mediaIds in their submitted order. */
    public record CategoryDisclosure(String templateCode, int templateVersion, List<DisclosureAnswer> answers) {
        public CategoryDisclosure {
            answers = List.copyOf(answers == null ? List.of() : answers);
            Invariant.check(templateVersion >= 0, ErrorCode.VALIDATION_FAILED,
                    "品类披露模板版本不得为负");
            Invariant.check(templateVersion > 0 || (templateCode == null && answers.isEmpty()),
                    ErrorCode.VALIDATION_FAILED, "未绑定披露模板的商品不能保存披露字段");
        }

        public static CategoryDisclosure empty() {
            return new CategoryDisclosure(null, 0, List.of());
        }
    }

    public record DisclosureAnswer(String code, String value, List<Integer> photoPositions,
                                   String label, String displayValue) {
        public DisclosureAnswer(String code, String value, List<Integer> photoPositions) {
            this(code, value, photoPositions, null, null);
        }

        public DisclosureAnswer {
            Objects.requireNonNull(code, "code");
            photoPositions = List.copyOf(photoPositions == null ? List.of() : photoPositions);
            Invariant.check(code.matches("[A-Z][A-Z0-9_]{0,31}"), ErrorCode.VALIDATION_FAILED,
                    "披露字段编码无效: " + code);
            Invariant.check(photoPositions.size() <= MAX_MEDIA
                            && photoPositions.stream().distinct().count() == photoPositions.size(),
                    ErrorCode.VALIDATION_FAILED, "披露字段图片位置不得重复且最多 9 张");
        }
    }

    public static final String AGGREGATE_TYPE = "secondhand_listing";

    private static final int MAX_MEDIA = 9;

    /** 契约 {@code SecondhandListing.category} 与 V18 列宽同为 32。 */
    private static final int MAX_CATEGORY_CHARS = 32;

    /** 重量上限（克）：与 {@code V2SecondhandErrandFeeController#MAX_WEIGHT_GRAMS} 同口径，超了就没有价。 */
    public static final int MAX_WEIGHT_GRAMS = 1_000_000;

    public SecondhandListing(PublicId listingId, long tenantId, PublicId sellerId, String title,
            String description, ConditionLevel conditionLevel, Money price, String category,
            List<PublicId> mediaIds, ContactPolicy contactPolicy, boolean anonymous, State state,
            long viewCount, Instant createdAt, Instant updatedAt, long version, String tradeLocation,
            Money originalPrice, TradeMode tradeMode, int weightGrams, Instant lastConfirmedOnSaleAt,
            Instant soldOfflineAt, Instant saleExpiredAt, Instant takedownAt, CategoryDisclosure disclosure) {
        this(listingId, tenantId, sellerId, title, description, conditionLevel, price, category, mediaIds,
                contactPolicy, anonymous, state, viewCount, createdAt, updatedAt, version, tradeLocation,
                originalPrice, tradeMode, weightGrams, lastConfirmedOnSaleAt, soldOfflineAt, saleExpiredAt,
                takedownAt, disclosure, null);
    }

    public SecondhandListing(PublicId listingId, long tenantId, PublicId sellerId, String title,
            String description, ConditionLevel conditionLevel, Money price, String category,
            List<PublicId> mediaIds, ContactPolicy contactPolicy, boolean anonymous, State state,
            long viewCount, Instant createdAt, Instant updatedAt, long version, String tradeLocation,
            Money originalPrice, TradeMode tradeMode, int weightGrams, Instant lastConfirmedOnSaleAt,
            Instant soldOfflineAt, Instant saleExpiredAt, Instant takedownAt) {
        this(listingId, tenantId, sellerId, title, description, conditionLevel, price, category, mediaIds,
                contactPolicy, anonymous, state, viewCount, createdAt, updatedAt, version, tradeLocation,
                originalPrice, tradeMode, weightGrams, lastConfirmedOnSaleAt, soldOfflineAt, saleExpiredAt,
                takedownAt, CategoryDisclosure.empty());
    }

    public SecondhandListing(PublicId listingId, long tenantId, PublicId sellerId, String title,
            String description, ConditionLevel conditionLevel, Money price, String category,
            List<PublicId> mediaIds, ContactPolicy contactPolicy, boolean anonymous, State state,
            long viewCount, Instant createdAt, Instant updatedAt, long version,
            String tradeLocation, Money originalPrice, TradeMode tradeMode, int weightGrams) {
        this(listingId, tenantId, sellerId, title, description, conditionLevel, price, category, mediaIds,
                contactPolicy, anonymous, state, viewCount, createdAt, updatedAt, version, tradeLocation,
                originalPrice, tradeMode, weightGrams, null, null, null, null);
    }

    /**
     * 老签名（19 参）：重量 0 = 未填。
     *
     * <p>存在的理由只有一条——商品聚合在仓储、测试夹具、读模型里有二十多处按位置构造，
     * 每加一个字段就让它们全部改一遍，收益却是零。新代码请用全参构造器显式给重量。
     */
    public SecondhandListing(PublicId listingId, long tenantId, PublicId sellerId, String title,
            String description, ConditionLevel conditionLevel, Money price, String category,
            List<PublicId> mediaIds, ContactPolicy contactPolicy, boolean anonymous, State state,
            long viewCount, Instant createdAt, Instant updatedAt, long version,
            String tradeLocation, Money originalPrice, TradeMode tradeMode) {
        this(listingId, tenantId, sellerId, title, description, conditionLevel, price, category, mediaIds,
                contactPolicy, anonymous, state, viewCount, createdAt, updatedAt, version,
                tradeLocation, originalPrice, tradeMode, 0);
    }

    public SecondhandListing {
        listingId = Objects.requireNonNull(listingId, "listingId");
        sellerId = Objects.requireNonNull(sellerId, "sellerId");
        title = requireTitle(title);
        description = description == null ? "" : description;
        conditionLevel = Objects.requireNonNull(conditionLevel, "conditionLevel");
        price = Objects.requireNonNull(price, "price");
        category = normalizeCategory(category);
        mediaIds = List.copyOf(mediaIds == null ? List.of() : mediaIds);
        categoryDisclosure = Objects.requireNonNull(categoryDisclosure, "categoryDisclosure");
        int mediaCount = mediaIds.size();
        Invariant.check(categoryDisclosure.answers().stream().flatMap(answer -> answer.photoPositions().stream())
                        .allMatch(index -> index >= 0 && index < mediaCount),
                ErrorCode.VALIDATION_FAILED, "披露照片必须来自当前商品图片");
        contactPolicy = contactPolicy == null ? ContactPolicy.DM_ONLY : contactPolicy;
        // 交易地点（V76）：卖家声明的校内交易/自提参考点，选填；历史行 NULL 如实保留。
        // 长度上限由契约（120）与发布/编辑命令归一，构造器只做"空白折叠成 null"。
        tradeLocation = tradeLocation == null || tradeLocation.isBlank() ? null : tradeLocation.trim();
        state = Objects.requireNonNull(state, "state");
        // 库列是 DATETIME(6)，只保留到微秒：带纳秒尾数的 Instant 写进去会被 MySQL 截断，
        // 于是"聚合里的值"与"读回来的值"不再相等，投影回读检查会莫名其妙地失败（上一轮踩过）。
        // 在构造期归零一次，内存对象与行从此刻起是同一个值。
        createdAt = micros(Objects.requireNonNull(createdAt, "createdAt"));
        updatedAt = micros(Objects.requireNonNull(updatedAt, "updatedAt"));
        if (lastConfirmedOnSaleAt != null) lastConfirmedOnSaleAt = micros(lastConfirmedOnSaleAt);
        if (soldOfflineAt != null) {
            Invariant.check(state == State.SOLD, ErrorCode.INTERNAL_ERROR, "线下售出记录要求商品已售出");
            soldOfflineAt = micros(soldOfflineAt);
        }
        if (saleExpiredAt != null) {
            Invariant.check(state == State.REMOVED, ErrorCode.INTERNAL_ERROR, "到期隐藏记录要求商品已下架");
            saleExpiredAt = micros(saleExpiredAt);
        }
        if (takedownAt != null) {
            Invariant.check(state == State.REMOVED, ErrorCode.INTERNAL_ERROR, "违规处置记录要求商品已下架");
            takedownAt = micros(takedownAt);
        }
        Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "商品缺少租户归属");
        Invariant.check(Money.CNY.equals(price.currency()), ErrorCode.VALIDATION_FAILED,
                "二手交易当前只支持 CNY 定价，收到 " + price.currency());
        Invariant.check(!price.isNegative(), ErrorCode.VALIDATION_FAILED, "商品价格不得为负: " + price);
        // 原价（划线价，P2-3）：选填；一旦给出必须仍是 CNY 且严格高于售价——
        // 原价 <= 售价的"划线"在买家眼里就是价格造假，构造期钉死，与价格同一套不变式。
        if (originalPrice != null) {
            Invariant.check(Money.CNY.equals(originalPrice.currency()), ErrorCode.VALIDATION_FAILED,
                    "原价当前只支持 CNY，收到 " + originalPrice.currency());
            Invariant.check(originalPrice.isGreaterThan(price), ErrorCode.VALIDATION_FAILED,
                    "原价（划线价）必须高于售价: 原价 " + originalPrice + " / 售价 " + price);
        }
        Invariant.check(mediaIds.size() <= MAX_MEDIA, ErrorCode.VALIDATION_FAILED,
                "商品图片最多 " + MAX_MEDIA + " 张，收到 " + mediaIds.size());
        Invariant.check(viewCount >= 0, ErrorCode.VALIDATION_FAILED, "浏览次数不得为负: " + viewCount);
        // 重量（V169）：0 表示"卖家没填"，不接受负数；上限与估算端点同为 1_000_000g。
        Invariant.check(weightGrams >= 0 && weightGrams <= MAX_WEIGHT_GRAMS, ErrorCode.VALIDATION_FAILED,
                "商品重量必须落在 0~" + MAX_WEIGHT_GRAMS + " 克，收到 " + weightGrams);
        Invariant.check(version >= 1, ErrorCode.VALIDATION_FAILED, "商品版本必须从 1 起: " + version);
    }

    /**
     * 发布：是否先入审核队列由全局设置的审核开关决定（配置驱动，执行文档阶段 5.8）。
     * 开关关闭 = 发布即上架（V18 以来的行为）；开启 = REVIEWING，等管理员决策。
     * V2 仍不开放草稿保存：未提交的编辑不存在落库形态，"先发一条 DRAFT 再改"的可探测中间态没有入口。
     */
    public static SecondhandListing publish(NewListing spec) {
        return publish(spec, CategoryDisclosure.empty());
    }

    public static SecondhandListing publish(NewListing spec, CategoryDisclosure disclosure) {
        State initial = spec.reviewRequired() ? State.REVIEWING : State.ON_SALE;
        return new SecondhandListing(spec.listingId(), spec.tenantId(), spec.sellerId(), spec.title(),
                spec.description(), spec.conditionLevel(), spec.price(), spec.category(), spec.mediaIds(),
                spec.contactPolicy(), spec.anonymous(), initial, 0L, spec.createdAt(), spec.createdAt(), 1L,
                spec.tradeLocation(), spec.originalPrice(), spec.tradeMode(), spec.weightGrams(),
                null, null, null, null, disclosure, spec.campusId());
    }

    /**
     * 历史匿名商品由作者主动同意实名重发时，创建一条全新的商品事实。
     *
     * <p>绝不就地清除匿名标记：旧订单、消息及审计仍引用旧商品，修改旧行会把过去的匿名事实
     * 追溯性改写为实名。调用方必须在同一事务内保存不可变的来源与同意凭证。
     */
    public SecondhandListing republishAsIdentified(PublicId newListingId, Instant at, boolean reviewRequired) {
        Invariant.check(takedownAt == null, ErrorCode.CONFLICT, "违规下架商品不能直接重发");
        Invariant.check(anonymous, ErrorCode.CONFLICT, "只有历史匿名商品需要实名重发");
        Invariant.check(state == State.REMOVED, ErrorCode.CONFLICT,
                "历史匿名商品须先处于下架状态才能实名重发");
        Invariant.check(!listingId.equals(newListingId), ErrorCode.VALIDATION_FAILED,
                "实名重发必须创建新的商品 ID");
        return publish(new NewListing(newListingId, tenantId, sellerId, title, description, conditionLevel,
                price, category, mediaIds, contactPolicy, false, reviewRequired, at, tradeLocation,
                originalPrice, tradeMode, weightGrams, campusId));
    }

    public record NewListing(
            PublicId listingId,
            long tenantId,
            PublicId sellerId,
            String title,
            String description,
            ConditionLevel conditionLevel,
            Money price,
            String category,
            List<PublicId> mediaIds,
            ContactPolicy contactPolicy,
            boolean anonymous,
            boolean reviewRequired,
            Instant createdAt,
            String tradeLocation,
            Money originalPrice,
            TradeMode tradeMode,
            int weightGrams,
            PublicId campusId) {

        /** 集合分量进聚合前一律复制：商品图片清单是调用方递进来的 ArrayList，不复制就是可被改写的聚合。 */
        public NewListing {
            mediaIds = mediaIds == null ? List.of() : List.copyOf(mediaIds);
        }

        public NewListing(PublicId listingId, long tenantId, PublicId sellerId, String title, String description,
                ConditionLevel conditionLevel, Money price, String category, List<PublicId> mediaIds,
                ContactPolicy contactPolicy, boolean anonymous, boolean reviewRequired, Instant createdAt,
                String tradeLocation, Money originalPrice, TradeMode tradeMode, int weightGrams) {
            this(listingId, tenantId, sellerId, title, description, conditionLevel, price, category, mediaIds,
                    contactPolicy, anonymous, reviewRequired, createdAt, tradeLocation, originalPrice, tradeMode,
                    weightGrams, null);
        }

        /** 老签名（16 参）：重量 0 = 未填，见聚合上同款重载的说明。 */
        public NewListing(PublicId listingId, long tenantId, PublicId sellerId, String title, String description,
                ConditionLevel conditionLevel, Money price, String category, List<PublicId> mediaIds,
                ContactPolicy contactPolicy, boolean anonymous, boolean reviewRequired, Instant createdAt,
                String tradeLocation, Money originalPrice, TradeMode tradeMode) {
            this(listingId, tenantId, sellerId, title, description, conditionLevel, price, category, mediaIds,
                    contactPolicy, anonymous, reviewRequired, createdAt, tradeLocation, originalPrice, tradeMode, 0);
        }
    }

    /** 可售判定：下单只允许打在 ON_SALE 商品上，其余状态一律 {@code CONFLICT}。 */
    public boolean purchasable() {
        return state == State.ON_SALE;
    }

    /** 售出：订单完成结算后的终态迁移；重复迁移由条件更新拒绝。 */
    public SecondhandListing markSold(State expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, State.SOLD, "标记售出");
        // 结算回执重放会再次调到：SOLD 是终态，重复标记按幂等空操作返回，不推进版本
        // （旧实现每次 +1，重放次数会污染乐观锁读数）。
        if (state == State.SOLD) {
            return this;
        }
        return with(State.SOLD, updatedAt);
    }

    /**
     * 下单预占成功：ON_SALE → LOCKED。单件模型下在"下单到付款/取消"窗口内把商品从校内浏览收起，
     * 避免第二个买家在同一秒看到并下单；与 {@link com.feige.v2.commerce.port.ReservationRepository}
     * 的库存预占同事务发生，二者一荣俱荣。LOCKED 仍公开可读（买家从订单点进商品不 404）。
     */
    public SecondhandListing lock(State expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, State.LOCKED, "锁定商品");
        return with(State.LOCKED, updatedAt);
    }

    /** 订单取消/关闭/未付款超时：LOCKED → ON_SALE，把商品重新放回在售列表。 */
    public SecondhandListing releaseToOnSale(State expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, State.ON_SALE, "释放商品回在售");
        return with(State.ON_SALE, updatedAt);
    }

    /** 卖家下架：未成交商品的主动退出，已售出商品不可下架。 */
    public SecondhandListing remove(State expectedState, long expectVersion, Instant at) {
        requireConditional(expectedState, expectVersion, State.REMOVED, "下架商品");
        // 已是 REMOVED 的自环放行会让并发双下架双双"成功"（恰好一次语义破缺口）——显式拒绝
        if (state == State.REMOVED) {
            throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of("商品已下架，不可重复下架");
        }
        return with(State.REMOVED, at);
    }

    /** At most one takedown, including a listing already removed by the expiry worker. */
    public SecondhandListing takeDown(Instant at) {
        Invariant.check(takedownAt == null && (state == State.ON_SALE || state == State.LOCKED || saleExpiredAt != null),
                ErrorCode.CONFLICT, "仅在售、锁定或因到期隐藏的商品可以首次违规下架");
        return new SecondhandListing(listingId, tenantId, sellerId, title, description, conditionLevel, price,
                category, mediaIds, contactPolicy, anonymous, State.REMOVED, viewCount, createdAt, at,
                version + 1, tradeLocation, originalPrice, tradeMode, weightGrams, lastConfirmedOnSaleAt,
                soldOfflineAt, saleExpiredAt, Objects.requireNonNull(at, "at"), categoryDisclosure, campusId);
    }

    /**
     * 重新上架（P2-4）：REMOVED → ON_SALE（或 REVIEWING）。
     *
     * <p>下架曾是终态，但卖家"先收起来、过几天再卖"是二手市场的高频动作，
     * 重发一条新商品会丢掉浏览数、想要计数与卖家自己的历史记录。条件迁移与下架同一套
     * CAS 规约：{@code expectedState + expectVersion} 不匹配即并发失败。
     * {@code target} 由应用服务按租户审核开关裁决（开启=REVIEWING 重新过审，与编辑同一口径），
     * 本方法只钉死"REMOVED → 在架两态"这一条迁移。重上架后重新占在线额度，额度复核在应用服务做。
     */
    public SecondhandListing relistTo(State expectedState, long expectVersion, State target, Instant at) {
        return relistTo(expectedState, expectVersion, target, at, mediaIds, categoryDisclosure);
    }

    public SecondhandListing relistTo(State expectedState, long expectVersion, State target, Instant at,
                                      List<PublicId> media, CategoryDisclosure disclosure) {
        Invariant.check(takedownAt == null, ErrorCode.CONFLICT, "违规下架商品不能直接重新上架");
        Invariant.check(!anonymous, ErrorCode.CONFLICT,
                "历史匿名商品不能直接重新上架，请以平台账号重新发布");
        if (target != State.ON_SALE && target != State.REVIEWING) {
            throw ErrorCode.CONFLICT.of("重新上架结果只能是 ON_SALE 或 REVIEWING，收到 " + target);
        }
        // 这是 REMOVED 的专属复活通道，不经过通用 canMoveTo——订单取消的 releaseToOnSale 只接受
        // LOCKED，两条通道在聚合上必须分开，否则"下架商品被订单取消释放成在售"会漏出来。
        if (version != expectVersion) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(
                    "重新上架 版本不匹配：期望 " + expectVersion + "，实际 " + version);
        }
        if (state != expectedState || state != State.REMOVED) {
            throw ErrorCode.CONFLICT.of("重新上架要求商品状态 REMOVED，实际 " + state);
        }
        return new SecondhandListing(listingId, tenantId, sellerId, title, description, conditionLevel, price,
                category, media, contactPolicy, anonymous, target, viewCount, createdAt,
                at == null ? updatedAt : at, version + 1, tradeLocation, originalPrice, tradeMode, weightGrams,
                lastConfirmedOnSaleAt, soldOfflineAt, null, takedownAt, disclosure, campusId);
    }

    /**
     * 审核通过：REVIEWING → ON_SALE（V43）。条件迁移与下架/售出同一套 CAS 规约，
     * 并发双审只有一方成功。
     */
    public SecondhandListing approveReview(Instant at) {
        requireConditional(State.REVIEWING, version, State.ON_SALE, "审核通过");
        return with(State.ON_SALE, at);
    }

    /**
     * 审核驳回：REVIEWING → REJECTED（终态，重发走新发布）。理由必填，随决策记录落库。
     */
    public SecondhandListing rejectReview(String reason, Instant at) {
        Invariant.requireText(reason, ErrorCode.VALIDATION_FAILED, "驳回必须写明理由");
        requireConditional(State.REVIEWING, version, State.REJECTED, "审核驳回");
        return with(State.REJECTED, at);
    }

    /**
     * 申诉翻案只恢复到审核队列：REJECTED/REMOVED → REVIEWING。翻案本身不代表批准上架，
     * 后续仍由常规审核决策决定是否公开销售。
     */
    public SecondhandListing appealOverturned(State expectedState, long expectVersion, Instant at) {
        if (version != expectVersion) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(
                    "申诉翻案版本不匹配：期望 " + expectVersion + "，实际 " + version);
        }
        if (state != expectedState || (state != State.REJECTED && state != State.REMOVED)) {
            throw ErrorCode.CONFLICT.of("申诉翻案要求被驳回或违规下架的商品，实际 " + state);
        }
        return new SecondhandListing(listingId, tenantId, sellerId, title, description, conditionLevel, price,
                category, mediaIds, contactPolicy, anonymous, State.REVIEWING, viewCount, createdAt,
                at == null ? updatedAt : at, version + 1, tradeLocation, originalPrice, tradeMode, weightGrams,
                lastConfirmedOnSaleAt, soldOfflineAt, saleExpiredAt, null, categoryDisclosure, campusId);
    }

    /**
     * 卖家编辑在售商品（契约 {@code updateSecondhandListing}，V65 批次）。
     *
     * <p>只允许 {@code ON_SALE} 商品进入编辑（{@code LOCKED}/终态/审核中一律 {@code CONFLICT}）——
     * 编辑改变的是"买家此刻看到的价格与文案"，被锁定或已售出的商品没有这个"此刻"。
     * {@link EditSpec} 的字段全可空：null = 该项不修改，聚合只覆盖显式给出的分量；
     * 标题/成色/价格/图片等校验不在这里重复——合并结果直接走构造器，同一套不变式自动生效。
     *
     * <p>{@code nextState} 是审核开关的裁决结果（{@code ON_SALE} 保持在架，{@code REVIEWING}
     * 重新过审），由应用服务按租户设置计算；本方法只校验"ON_SALE → nextState"这一条迁移
     * 合法（{@code canMoveTo} 的编辑重审通道）。与下架/售出同规约：
     * {@code expectedState + expectVersion} 不匹配即并发失败，不做读—改—写。
     */
    public SecondhandListing edit(EditSpec spec, State expectedState, long expectVersion, Instant at) {
        return edit(spec, expectedState, expectVersion, at, categoryDisclosure);
    }

    public SecondhandListing edit(EditSpec spec, State expectedState, long expectVersion, Instant at,
                                  CategoryDisclosure disclosure) {
        Objects.requireNonNull(spec, "spec");
        // 编辑的入口条件由聚合自己钉死，不交给调用方：expectedState 曾是调用方递进来的当前态，
        // 于是"非 ON_SALE 一律 409"只剩 canMoveTo 一条守卫——而 LOCKED → ON_SALE 是合法的
        // （订单取消要把商品放回在售），卖家改一行描述就能替买家解锁一件已被订单锁定的商品，
        // 同一件东西随后可二次成交。REVIEWING 同理：审核开关事后关闭时 nextState 会算成 ON_SALE，
        // 卖家编辑即免审上架，绕过管理员还没做的决策。
        if (state != State.ON_SALE) {
            throw ErrorCode.CONFLICT.of("编辑商品要求商品状态 ON_SALE，实际 " + state);
        }
        // 编辑结果只能是"保持在架"或"回到审核队列"，其余目标态都不是编辑能产生的
        State next = spec.nextState();
        if (next != State.ON_SALE && next != State.REVIEWING) {
            throw ErrorCode.CONFLICT.of("编辑结果只能是 ON_SALE 或 REVIEWING，收到 " + next);
        }
        requireConditional(expectedState, expectVersion, next, "编辑商品");
        return new SecondhandListing(listingId, tenantId, sellerId,
                spec.title() != null ? spec.title() : title,
                spec.description() != null ? spec.description() : description,
                spec.conditionLevel() != null ? spec.conditionLevel() : conditionLevel,
                spec.price() != null ? spec.price() : price,
                spec.category() != null ? spec.category() : category,
                spec.mediaIds() != null ? spec.mediaIds() : mediaIds,
                spec.contactPolicy() != null ? spec.contactPolicy() : contactPolicy,
                spec.anonymous() != null ? spec.anonymous() : anonymous,
                spec.nextState(), viewCount, createdAt, at, version + 1,
                spec.tradeLocation() != null ? spec.tradeLocation() : tradeLocation,
                // 原价/交易方式是"显式给值才改"：PATCH 传 null 不改。原价的"清除"无法用 null 表达
                // （null 本身就是"不改"），所以由 clearOriginalPrice 这一个显式标志承载——清除即落 null，
                // 与"没填"在存储上同形，读视图因此不需要区分两种空。
                spec.clearOriginalPrice() ? null
                        : spec.originalPrice() != null ? spec.originalPrice() : originalPrice,
                spec.tradeMode() != null ? spec.tradeMode() : tradeMode,
                spec.weightGrams() != null ? spec.weightGrams() : weightGrams, lastConfirmedOnSaleAt, soldOfflineAt,
                saleExpiredAt, takedownAt, disclosure,
                spec.clearCampus() ? null : spec.campusId() != null ? spec.campusId() : campusId);
    }

    /**
     * 编辑命令：字段全可空（null = 不改），只有 {@code nextState} 必填——
     * 是否重审不是请求方可表达的选择，而是租户审核开关的裁决输出。
     */
    public record EditSpec(String title, String description, ConditionLevel conditionLevel, Money price,
                           String category, List<PublicId> mediaIds, ContactPolicy contactPolicy,
                           Boolean anonymous, State nextState, String tradeLocation,
                           Money originalPrice, TradeMode tradeMode, Integer weightGrams,
                           boolean clearOriginalPrice, PublicId campusId, boolean clearCampus) {

        public EditSpec(String title, String description, ConditionLevel conditionLevel, Money price,
                String category, List<PublicId> mediaIds, ContactPolicy contactPolicy, Boolean anonymous,
                State nextState, String tradeLocation, Money originalPrice, TradeMode tradeMode,
                Integer weightGrams, boolean clearOriginalPrice) {
            this(title, description, conditionLevel, price, category, mediaIds, contactPolicy, anonymous,
                    nextState, tradeLocation, originalPrice, tradeMode, weightGrams, clearOriginalPrice, null, false);
        }

        /** 集合分量进聚合前一律复制；null 语义是"不改图片"，与"清空图片"严格区分。 */
        public EditSpec {
            mediaIds = mediaIds == null ? null : List.copyOf(mediaIds);
            // 清除与设置是同一字段的两个方向，同时出现就没有确定结果：与其静默让一个赢，不如 400。
            Invariant.check(!(clearOriginalPrice && originalPrice != null), ErrorCode.VALIDATION_FAILED,
                    "清除原价与设置原价不能同时提交");
            Invariant.check(!(clearCampus && campusId != null), ErrorCode.VALIDATION_FAILED,
                    "清除校区与选择校区不能同时提交");
        }

        /**
         * 除 nextState 外一个字段都没给：编辑必须有可生效的修改，全 null 由应用层 400。
         * {@code clearOriginalPrice} 本身是一次真实修改，不能算"什么都没给"。
         */
        public boolean changesNothing() {
            return title == null && description == null && conditionLevel == null && price == null
                    && category == null && mediaIds == null && contactPolicy == null && anonymous == null
                    && tradeLocation == null && originalPrice == null && tradeMode == null
                    && weightGrams == null && !clearOriginalPrice && campusId == null && !clearCampus;
        }
    }

    private void requireConditional(State expectedState, long expectVersion, State target, String action) {
        if (version != expectVersion) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(
                    action + " 版本不匹配：期望 " + expectVersion + "，实际 " + version);
        }
        if (state != expectedState) {
            throw ErrorCode.CONFLICT.of(action + " 要求商品状态 " + expectedState + "，实际 " + state);
        }
        if (target != state && !state.canMoveTo(target)) {
            throw ErrorCode.CONFLICT.of(action + " 非法：" + state + " → " + target);
        }
    }

    private SecondhandListing with(State nextState, Instant at) {
        return new SecondhandListing(listingId, tenantId, sellerId, title, description, conditionLevel, price,
                category, mediaIds, contactPolicy, anonymous, nextState, viewCount, createdAt,
                at == null ? updatedAt : at, version + 1, tradeLocation, originalPrice, tradeMode, weightGrams,
                lastConfirmedOnSaleAt, soldOfflineAt, nextState == State.REMOVED ? saleExpiredAt : null, takedownAt,
                categoryDisclosure, campusId);
    }

    private static String requireTitle(String title) {
        String normalized = title == null ? "" : title.strip();
        // 按码点数而不是 UTF-16 长度：emoji 是两个 code unit，按 length() 判会让带表情的标题
        // 提前一半就被拒，而留言侧同一链路用的是 codePointCount（口径必须一致）
        int codePoints = normalized.codePointCount(0, normalized.length());
        Invariant.check(codePoints >= 2 && codePoints <= 80, ErrorCode.VALIDATION_FAILED,
                "商品标题必须为 2~80 字");
        return normalized;
    }

    /** 类目是展示口径：空串归一为"未分类"（NULL），超宽直接拒绝而不是截断——截断会让两个类目撞成同名。 */
    private static String normalizeCategory(String category) {
        if (category == null || category.isBlank()) {
            return null;
        }
        String normalized = category.strip();
        int codePoints = normalized.codePointCount(0, normalized.length());
        Invariant.check(codePoints <= MAX_CATEGORY_CHARS, ErrorCode.VALIDATION_FAILED,
                "商品类目最多 " + MAX_CATEGORY_CHARS + " 字，收到 " + codePoints);
        return normalized;
    }

    private static Instant micros(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    /**
     * 商品生命周期（契约 {@code SecondhandListing.state}）。DRAFT 保留给后续草稿能力，当前无入口；
     * REVIEWING/REJECTED 由审核开关（全局设置 moderation.reviewEnabled）驱动的发布路径产生。
     */
    public enum State {
        DRAFT, REVIEWING, ON_SALE, LOCKED, SOLD, REMOVED, REJECTED;

        public boolean canMoveTo(State target) {
            return switch (this) {
                case DRAFT -> target == ON_SALE || target == REMOVED;
                // 待审核：管理员通过→上架、驳回→拒绝（终态）；卖家可在审核前主动下架撤回
                case REVIEWING -> target == ON_SALE || target == REJECTED || target == REMOVED;
                // ON_SALE → ON_SALE 是编辑自环（改价/改文不换态），ON_SALE → REVIEWING 是
                // 编辑重审通道（V65 批次）：租户开启商品审核后，卖家编辑在售商品会回到审核队列，
                // 审核通过前校内列表不可见。该迁移只由 edit 用例产生，不影响下架/售出/加锁路径。
                case ON_SALE, LOCKED -> target == LOCKED || target == SOLD || target == REMOVED
                        || target == ON_SALE || (this == ON_SALE && target == REVIEWING);
                case SOLD, REMOVED, REJECTED -> false;
            };
        }

        /**
         * 是否属于"校内任何人可读详情"的状态。
         *
         * <p>{@code LOCKED}/{@code SOLD} 仍然公开可读：买家从历史订单点进商品是他自己的事实，
         * 返回 404 等于告诉他"这单买的东西不存在"。只有从未对外发布过的 {@code DRAFT}、
         * 等审核的 {@code REVIEWING}、被驳回的 {@code REJECTED} 与卖家主动退出的
         * {@code REMOVED} 收回到卖家本人（及管理员）。
         */
        public boolean publiclyVisible() {
            return this != DRAFT && this != REMOVED && this != REVIEWING && this != REJECTED;
        }

        /** 是否计入卖家在线额度：只有真实在架的两态占额度（审核中/被拒不占，见 V43）。 */
        public boolean countsTowardQuota() {
            return this == ON_SALE || this == LOCKED;
        }
    }

    /** 成色（契约枚举，展示口径，不参与资金计算）。 */
    public enum ConditionLevel {
        NEW, LIKE_NEW, GOOD, FAIR, BROKEN
    }

    /** 联系策略：是否允许未认证访客查看联系方式（隐私口径）。 */
    public enum ContactPolicy {
        DM_ONLY, DM_OR_VERIFY
    }

    /**
     * 交易方式（P2-8，展示与履约参考口径）。
     *
     * <p>枚举值语义：{@code F2F}=校内当面交易；{@code EXPRESS}=快递（运费买家自理）；
     * {@code EXPRESS_PAID}=包邮（卖家承担运费）。历史行 NULL=未指定，契约与读路径如实回 null。
     */
    public enum TradeMode {
        F2F, EXPRESS, EXPRESS_PAID
    }
}
