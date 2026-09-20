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
        State state,
        long viewCount,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public static final String AGGREGATE_TYPE = "secondhand_listing";

    private static final int MAX_MEDIA = 9;

    /** 契约 {@code SecondhandListing.category} 与 V18 列宽同为 32。 */
    private static final int MAX_CATEGORY_CHARS = 32;

    public SecondhandListing {
        listingId = Objects.requireNonNull(listingId, "listingId");
        sellerId = Objects.requireNonNull(sellerId, "sellerId");
        title = requireTitle(title);
        description = description == null ? "" : description;
        conditionLevel = Objects.requireNonNull(conditionLevel, "conditionLevel");
        price = Objects.requireNonNull(price, "price");
        category = normalizeCategory(category);
        mediaIds = List.copyOf(mediaIds == null ? List.of() : mediaIds);
        contactPolicy = contactPolicy == null ? ContactPolicy.DM_ONLY : contactPolicy;
        state = Objects.requireNonNull(state, "state");
        // 库列是 DATETIME(6)，只保留到微秒：带纳秒尾数的 Instant 写进去会被 MySQL 截断，
        // 于是"聚合里的值"与"读回来的值"不再相等，投影回读检查会莫名其妙地失败（上一轮踩过）。
        // 在构造期归零一次，内存对象与行从此刻起是同一个值。
        createdAt = micros(Objects.requireNonNull(createdAt, "createdAt"));
        updatedAt = micros(Objects.requireNonNull(updatedAt, "updatedAt"));
        Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "商品缺少租户归属");
        Invariant.check(Money.CNY.equals(price.currency()), ErrorCode.VALIDATION_FAILED,
                "二手交易当前只支持 CNY 定价，收到 " + price.currency());
        Invariant.check(!price.isNegative(), ErrorCode.VALIDATION_FAILED, "商品价格不得为负: " + price);
        Invariant.check(mediaIds.size() <= MAX_MEDIA, ErrorCode.VALIDATION_FAILED,
                "商品图片最多 " + MAX_MEDIA + " 张，收到 " + mediaIds.size());
        Invariant.check(viewCount >= 0, ErrorCode.VALIDATION_FAILED, "浏览次数不得为负: " + viewCount);
        Invariant.check(version >= 1, ErrorCode.VALIDATION_FAILED, "商品版本必须从 1 起: " + version);
    }

    /** 发布即上架：V2 不开放草稿保存，未发布完成的商品不存在可攻击面。 */
    public static SecondhandListing publish(NewListing spec) {
        return new SecondhandListing(spec.listingId(), spec.tenantId(), spec.sellerId(), spec.title(),
                spec.description(), spec.conditionLevel(), spec.price(), spec.category(), spec.mediaIds(),
                spec.contactPolicy(), State.ON_SALE, 0L, spec.createdAt(), spec.createdAt(), 1L);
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
            Instant createdAt) {

        /** 集合分量进聚合前一律复制：商品图片清单是调用方递进来的 ArrayList，不复制就是可被改写的聚合。 */
        public NewListing {
            mediaIds = mediaIds == null ? List.of() : List.copyOf(mediaIds);
        }
    }

    /** 可售判定：下单只允许打在 ON_SALE 商品上，其余状态一律 {@code CONFLICT}。 */
    public boolean purchasable() {
        return state == State.ON_SALE;
    }

    /** 售出：订单完成结算后的终态迁移；重复迁移由条件更新拒绝。 */
    public SecondhandListing markSold(State expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, State.SOLD, "标记售出");
        return with(State.SOLD, updatedAt);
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
                category, mediaIds, contactPolicy, nextState, viewCount, createdAt,
                at == null ? updatedAt : at, version + 1);
    }

    private static String requireTitle(String title) {
        String normalized = title == null ? "" : title.strip();
        Invariant.check(normalized.length() >= 2 && normalized.length() <= 80, ErrorCode.VALIDATION_FAILED,
                "商品标题必须为 2~80 字");
        return normalized;
    }

    /** 类目是展示口径：空串归一为"未分类"（NULL），超宽直接拒绝而不是截断——截断会让两个类目撞成同名。 */
    private static String normalizeCategory(String category) {
        if (category == null || category.isBlank()) {
            return null;
        }
        String normalized = category.strip();
        Invariant.check(normalized.length() <= MAX_CATEGORY_CHARS, ErrorCode.VALIDATION_FAILED,
                "商品类目最多 " + MAX_CATEGORY_CHARS + " 字，收到 " + normalized.length());
        return normalized;
    }

    private static Instant micros(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    /** 商品生命周期（契约 {@code SecondhandListing.state}；DRAFT 保留给后续草稿能力，当前无入口）。 */
    public enum State {
        DRAFT, ON_SALE, LOCKED, SOLD, REMOVED;

        public boolean canMoveTo(State target) {
            return switch (this) {
                case DRAFT -> target == ON_SALE || target == REMOVED;
                case ON_SALE, LOCKED -> target == LOCKED || target == SOLD || target == REMOVED
                        || target == ON_SALE;
                case SOLD, REMOVED -> false;
            };
        }

        /**
         * 是否属于"校内任何人可读详情"的状态。
         *
         * <p>{@code LOCKED}/{@code SOLD} 仍然公开可读：买家从历史订单点进商品是他自己的事实，
         * 返回 404 等于告诉他"这单买的东西不存在"。只有从未对外发布过的 {@code DRAFT}
         * 与卖家主动退出的 {@code REMOVED} 收回到卖家本人（及管理员）。
         */
        public boolean publiclyVisible() {
            return this != DRAFT && this != REMOVED;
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
}
