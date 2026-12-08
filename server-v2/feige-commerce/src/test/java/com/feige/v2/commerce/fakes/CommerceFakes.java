package com.feige.v2.commerce.fakes;

import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.security.SecureRandom;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.RiderDocument;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.commerce.domain.errand.RiderQualification;
import com.feige.v2.commerce.domain.errand.RiderSelfService;
import com.feige.v2.commerce.domain.errand.RiderStanding;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOffer;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.SecondhandOfferRepository;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.domain.trade.TradeEscrowState;
import com.feige.v2.commerce.domain.trade.TradeShippingState;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.ErrandCampusZoneRepository;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.ErrandOrderRepository.EarningsBucket;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.commerce.port.ReservationRepository;
import com.feige.v2.commerce.port.RiderDocumentRepository;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.commerce.port.RiderProfileRepository;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 状态机测试用的内存适配器：语义严格对齐真实实现应当做的事——
 * 写路径是"条件 + version CAS"（不同步就失败），幂等与结算按唯一键去重，不接数据库、消息中间件或网络。
 */
public final class CommerceFakes {

    private static final Comparator<PublicId> BY_ID = PublicId::compare;

    private CommerceFakes() {
    }

    private static <T> CursorPage<T> page(Collection<T> candidates, Function<T, PublicId> idOf, String cursor,
                                          int limit) {
        List<T> sorted = candidates.stream()
                .sorted(Comparator.comparing(idOf, BY_ID))
                .toList();
        List<T> afterCursor = cursor == null || cursor.isBlank() ? sorted : sorted.stream()
                .filter(item -> PublicId.compare(idOf.apply(item), PublicId.parse(cursor)) > 0)
                .toList();
        boolean hasMore = afterCursor.size() > limit;
        List<T> items = afterCursor.subList(0, Math.min(limit, afterCursor.size()));
        return CursorPage.of(items, hasMore && !items.isEmpty() ? idOf.apply(items.get(items.size() - 1)).value() : null);
    }

    /**
     * 管理端用户行为时间线专用翻页：ID 倒序（最新在前，UUIDv7 即创建序），
     * cursor 语义为"小于"（旧于本页末条）——与生产 {@code orderBy(ID.desc())} +
     * {@code ID < cursor} 的 keyset 翻页同口径。
     */
    private static <T> CursorPage<T> pageDesc(Collection<T> candidates, Function<T, PublicId> idOf, String cursor,
                                              int limit) {
        List<T> sorted = candidates.stream()
                .sorted(Comparator.comparing(idOf, BY_ID).reversed())
                .toList();
        List<T> beforeCursor = cursor == null || cursor.isBlank() ? sorted : sorted.stream()
                .filter(item -> PublicId.compare(idOf.apply(item), PublicId.parse(cursor)) < 0)
                .toList();
        boolean hasMore = beforeCursor.size() > limit;
        List<T> items = beforeCursor.subList(0, Math.min(limit, beforeCursor.size()));
        return CursorPage.of(items, hasMore && !items.isEmpty() ? idOf.apply(items.get(items.size() - 1)).value() : null);
    }

    /** 二手订单仓储：条件更新失败即返回 false，与 {@code UPDATE ... WHERE order_state=? AND version=?} 同语义。 */
    public static final class SecondhandOrders implements SecondhandOrderRepository {

        private final Map<PublicId, SecondhandOrder> store = new ConcurrentHashMap<>();
        private final Map<Long, Integer> giftClaimHoursByTenant = new ConcurrentHashMap<>();
        private int unscopedReads;
        private int tenantScopedReads;

        public synchronized void resetReadCalls() {
            unscopedReads = 0;
            tenantScopedReads = 0;
        }

        public synchronized int unscopedReads() {
            return unscopedReads;
        }

        public synchronized int tenantScopedReads() {
            return tenantScopedReads;
        }

        public synchronized void put(SecondhandOrder order) {
            store.put(order.orderId(), order);
        }

        /** 档案订单统计（V45）：与 jOOQ 同口径（租户+当事人，完成=COMPLETED）。 */
        @Override
        public synchronized OrderStats orderStatsFor(long tenantId, PublicId userId) {
            var mine = store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .toList();
            long buyerTotal = mine.stream().filter(o -> o.buyerId().equals(userId)).count();
            long buyerCompleted = mine.stream()
                    .filter(o -> o.buyerId().equals(userId) && o.orderState() == TradeOrderState.COMPLETED)
                    .count();
            long sellerTotal = mine.stream().filter(o -> o.sellerId().equals(userId)).count();
            long sellerCompleted = mine.stream()
                    .filter(o -> o.sellerId().equals(userId) && o.orderState() == TradeOrderState.COMPLETED)
                    .count();
            return new OrderStats(buyerTotal, buyerCompleted, sellerTotal, sellerCompleted);
        }

        @Override
        public synchronized Optional<SecondhandOrder> findById(PublicId orderId) {
            unscopedReads++;
            return Optional.ofNullable(store.get(orderId));
        }

        @Override
        public synchronized Optional<SecondhandOrder> findByIdInTenant(PublicId orderId, long tenantId) {
            tenantScopedReads++;
            return Optional.ofNullable(store.get(orderId)).filter(order -> order.tenantId() == tenantId);
        }

        @Override
        public synchronized boolean insert(SecondhandOrder order) {
            return store.putIfAbsent(order.orderId(), order) == null;
        }

        @Override
        public synchronized boolean compareAndSet(SecondhandOrder next, TradeOrderState expectedState,
                                                  long expectVersion) {
            SecondhandOrder current = store.get(next.orderId());
            if (current == null || current.orderState() != expectedState || current.version() != expectVersion) {
                return false;
            }
            store.put(next.orderId(), next);
            return true;
        }

        @Override
        public synchronized Optional<SecondhandOrder> findByOrderNo(long tenantId, String orderNo) {
            return store.values().stream()
                    .filter(order -> order.tenantId() == tenantId && order.orderNo().equals(orderNo))
                    .findFirst();
        }

        @Override
        public synchronized CursorPage<SecondhandOrder> findAwaitingPaymentBefore(Instant createdBefore,
                                                                                 String cursor, int limit) {
            return page(store.values().stream()
                    .filter(order -> order.orderState().awaitingPayment())
                    .filter(SecondhandOrder::paymentRequired)
                    .filter(order -> !order.createdAt().isAfter(createdBefore))
                    .toList(), SecondhandOrder::orderId, cursor, limit);
        }

        @Override
        public synchronized CursorPage<FreeGiftClaimCandidate> findDueFreeGiftClaims(Instant now, String cursor,
                                                                                      int limit) {
            return page(store.values().stream()
                    .filter(SecondhandOrder::freeGift)
                    .filter(order -> order.orderState().awaitingPayment())
                    .filter(order -> order.giftClaimDeadlineAt() != null)
                    .map(order -> new FreeGiftClaimCandidate(order, order.giftClaimDeadlineAt()))
                    .filter(candidate -> !candidate.deadline().isAfter(now))
                    .toList(), candidate -> candidate.order().orderId(), cursor, limit);
        }

        public synchronized void giftClaimHours(long tenantId, int hours) {
            giftClaimHoursByTenant.put(tenantId, hours);
        }

        @Override
        public synchronized CursorPage<SecondhandOrder> findShippedBefore(Instant shippedBefore, String cursor,
                                                                         int limit) {
            return page(store.values().stream()
                    .filter(order -> order.orderState() == TradeOrderState.SHIPPED)
                    .filter(order -> order.shippedAt() != null && !order.shippedAt().isAfter(shippedBefore))
                    .toList(), SecondhandOrder::orderId, cursor, limit);
        }

        @Override
        public synchronized CursorPage<SecondhandOrder> findPaidNotShippedBefore(Instant paidBefore, String cursor,
                                                                                int limit) {
            return page(store.values().stream()
                    .filter(order -> order.orderState() == TradeOrderState.PAID)
                    .filter(order -> order.shippingState() == TradeShippingState.NOT_SHIPPED)
                    .filter(order -> order.paidAt() != null && !order.paidAt().isAfter(paidBefore))
                    .toList(), SecondhandOrder::orderId, cursor, limit);
        }

        @Override
        public synchronized CursorPage<SecondhandOrder> findAwaitingSettlementBefore(Instant requestedBefore,
                                                                                    String cursor, int limit) {
            return page(store.values().stream()
                    .filter(order -> order.settlementState() == SettlementState.SETTLEMENT_REQUESTED
                            || order.settlementState() == SettlementState.SETTLEMENT_FAILED)
                    .filter(order -> order.completedAt() != null && !order.completedAt().isAfter(requestedBefore))
                    .toList(), SecondhandOrder::orderId, cursor, limit);
        }

        @Override
        public synchronized CursorPage<SecondhandOrder> findPendingRefundBefore(Instant requestedBefore, String cursor,
                                                                               int limit) {
            return page(store.values().stream()
                    .filter(order -> order.paymentState() == PaymentState.REFUND_REQUESTED)
                    .filter(order -> order.cancelledAt() != null && !order.cancelledAt().isAfter(requestedBefore))
                    .toList(), SecondhandOrder::orderId, cursor, limit);
        }

        /** 与 jOOQ 实现同口径：COMPLETED + RELEASE_READY + 未放款、签收时刻在扫描线之前（自动放款兜底扫描）。 */
        @Override
        public synchronized CursorPage<SecondhandOrder> findConfirmedAwaitingReleaseBefore(Instant receivedBefore,
                                                                                           String cursor, int limit) {
            return page(store.values().stream()
                    .filter(order -> order.orderState() == TradeOrderState.COMPLETED)
                    .filter(order -> order.escrowState() == TradeEscrowState.RELEASE_READY)
                    .filter(order -> order.settlementState() == SettlementState.NOT_SETTLED)
                    .filter(order -> order.receivedAt() != null && !order.receivedAt().isAfter(receivedBefore))
                    .toList(), SecondhandOrder::orderId, cursor, limit);
        }

        public synchronized List<SecondhandOrder> all() {
            return store.values().stream().sorted(Comparator.comparing(SecondhandOrder::orderId, BY_ID)).toList();
        }

        /** 与 jOOQ 侧同谓词：租户 + 当事人两把锁同时成立，游标按 ID 升序推进。 */
        @Override
        public synchronized CursorPage<SecondhandOrder> findPageByParty(PartyRole role, long tenantId,
                                                                        PublicId partyId, String cursor,
                                                                        int pageSize) {
            List<SecondhandOrder> mine = byParty(role, tenantId, partyId, null);
            return page(mine, SecondhandOrder::orderId, cursor, pageSize);
        }

        @Override
        public synchronized CursorPage<SecondhandOrder> findPageByParty(PartyRole role, long tenantId,
                                                                        PublicId partyId, String cursor,
                                                                        int pageSize, ListState state) {
            List<SecondhandOrder> mine = byParty(role, tenantId, partyId, state);
            return page(mine, SecondhandOrder::orderId, cursor, pageSize);
        }

        /**
         * 管理端用户行为时间线（买家视角）：与 jOOQ 侧同谓词（租户 + 买家两把锁），
         * ID 倒序（最新在前）游标翻页，cursor 语义为"小于"。
         */
        @Override
        public synchronized CursorPage<SecondhandOrder> findAdminTimelinePage(long tenantId, PublicId buyerId,
                                                                              String cursor, int limit) {
            java.util.Objects.requireNonNull(buyerId, "buyerId");
            return pageDesc(store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> buyerId.equals(order.buyerId()))
                    .toList(), SecondhandOrder::orderId, cursor, limit);
        }

        /** 共同过滤：租户 + 角色视角（+ 可选派生状态），与生产 SQL 同口径。 */
        private List<SecondhandOrder> byParty(PartyRole role, long tenantId, PublicId partyId, ListState state) {
            return store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> role == PartyRole.BUYER
                            ? partyId.equals(order.buyerId()) : partyId.equals(order.sellerId()))
                    .filter(order -> state == null || order.orderState() == toDomainState(state))
                    .toList();
        }

        /** ListState（契约端口侧镜像）→ 领域 TradeOrderState：同名直映。 */
        private static TradeOrderState toDomainState(ListState state) {
            return java.util.Arrays.stream(TradeOrderState.values())
                    .filter(domain -> domain.name().equals(state.name()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("未知派生状态: " + state));
        }
    }

    /**
     * 二手商品仓储：与 {@code JooqSecondhandListingRepository} 同语义——
     * 条件更新要求"状态 + 版本"同时命中，读路径固定带软删过滤，翻页按 ID 升序游标。
     */
    public static final class SecondhandListings implements SecondhandListingRepository {

        private final Map<PublicId, SecondhandListing> store = new ConcurrentHashMap<>();
        private int unscopedReads;
        private int tenantScopedReads;

        public synchronized void resetReadCalls() {
            unscopedReads = 0;
            tenantScopedReads = 0;
        }

        public synchronized int unscopedReads() {
            return unscopedReads;
        }

        public synchronized int tenantScopedReads() {
            return tenantScopedReads;
        }

        /** 软删集合（P2-4）：与真库 deleted_at IS NULL 同口径，所有读路径固定排除。 */
        private final Set<PublicId> deleted = ConcurrentHashMap.newKeySet();

        public synchronized void put(SecondhandListing listing) {
            store.put(listing.listingId(), listing);
        }

        /** 人工编排位（V153）：与端口同口径——步长 10，只认本租户、未软删、在售的行。 */
        private final Map<PublicId, Integer> curatedRank = new ConcurrentHashMap<>();

        @Override
        public synchronized int writeCuratedRank(long tenantId, java.util.List<PublicId> orderedIds) {
            int written = 0;
            for (PublicId id : orderedIds) {
                SecondhandListing listing = store.get(id);
                if (listing == null || deleted.contains(id) || listing.tenantId() != tenantId
                        || listing.state() != SecondhandListing.State.ON_SALE) {
                    continue;
                }
                written++;
                curatedRank.put(id, 10 * written);
            }
            return written;
        }

        @Override
        public synchronized Optional<SecondhandListing> findById(PublicId listingId) {
            unscopedReads++;
            return Optional.ofNullable(store.get(listingId)).filter(item -> !deleted.contains(listingId));
        }

        @Override
        public synchronized Optional<SecondhandListing> findByIdInTenant(PublicId listingId, long tenantId) {
            tenantScopedReads++;
            return Optional.ofNullable(store.get(listingId))
                    .filter(item -> !deleted.contains(listingId) && item.tenantId() == tenantId);
        }

        @Override
        public synchronized boolean insert(SecondhandListing listing) {
            return store.putIfAbsent(listing.listingId(), listing) == null;
        }

        @Override
        public synchronized boolean compareAndSet(SecondhandListing next, SecondhandListing.State expectedState,
                                                 long expectVersion) {
            SecondhandListing current = store.get(next.listingId());
            if (current == null || current.state() != expectedState || current.version() != expectVersion) {
                return false;
            }
            store.put(next.listingId(), next);
            return true;
        }

        @Override
        public synchronized boolean incrementViewCount(PublicId listingId) {            SecondhandListing current = store.get(listingId);
            if (current == null) {
                return false;
            }
            // 假库没有 viewCount 字段构造器（领域对象不可变），这里只返回 true 表示"计数管道可达"，
            // 单测不断言具体浏览数。
            return true;
        }

        @Override
        public synchronized CursorPage<SecondhandListing> findPageBySeller(long tenantId, PublicId sellerId,
                                                                          String cursor, int pageSize) {
            return findPageBySeller(tenantId, sellerId, null, cursor, pageSize);
        }

        @Override
        public synchronized CursorPage<SecondhandListing> findPageBySeller(long tenantId, PublicId sellerId,
                                                                          SellerState state, String cursor, int pageSize) {
            String prefix = state == null ? "" : state.name() + "|";
            String idCursor = cursor == null || cursor.isBlank() ? null
                    : state != null && cursor.startsWith(prefix) ? cursor.substring(prefix.length()) : cursor;
            return page(store.values().stream()
                    .filter(listing -> !deleted.contains(listing.listingId()))
                    .filter(listing -> listing.tenantId() == tenantId && sellerId.equals(listing.sellerId()))
                    .filter(listing -> state == null
                            || state == SellerState.REMOVED && listing.state() == SecondhandListing.State.REMOVED
                            || state == SellerState.ON_SALE && (listing.state() == SecondhandListing.State.ON_SALE
                                    || listing.state() == SecondhandListing.State.LOCKED
                                    || listing.state() == SecondhandListing.State.REVIEWING))
                    .toList(), SecondhandListing::listingId, idCursor, pageSize);
        }

        @Override
        public synchronized CursorPage<SecondhandListing> findPageByTenantForBrowse(long tenantId,
                                                                                   ListingFilter filter,
                                                                                   String cursor, int pageSize) {
            String keyword = filter == null ? null : filter.keyword();
            String category = filter == null ? null : filter.category();
            SecondhandListing.ConditionLevel conditionLevel = filter == null ? null : filter.conditionLevel();
            Long minPrice = filter == null ? null : filter.minPriceMinor();
            Long maxPrice = filter == null ? null : filter.maxPriceMinor();
            ListingFilter filterRef = filter == null ? new ListingFilter(null, null, null, null, null, null) : filter;
            List<SecondhandListing> candidates = store.values().stream()
                    .filter(listing -> !deleted.contains(listing.listingId()))
                    .filter(listing -> listing.tenantId() == tenantId)
                    .filter(listing -> listing.state() == SecondhandListing.State.ON_SALE)
                    .filter(listing -> !listing.anonymous())
                    .filter(listing -> keyword == null || keyword.isBlank()
                            || listing.title().toLowerCase(java.util.Locale.ROOT)
                                    .contains(keyword.trim().toLowerCase(java.util.Locale.ROOT)))
                    .filter(listing -> category == null || category.isBlank()
                            || (listing.category() != null && listing.category().toLowerCase(java.util.Locale.ROOT)
                                    .contains(category.trim().toLowerCase(java.util.Locale.ROOT))))
                    .filter(listing -> conditionLevel == null || listing.conditionLevel() == conditionLevel)
                    .filter(listing -> minPrice == null
                            || listing.price().minor() >= minPrice)
                    .filter(listing -> maxPrice == null
                            || listing.price().minor() <= maxPrice)
                    .toList();
            if (filterRef.sort() == Sort.LATEST) {
                return page(candidates, SecondhandListing::listingId, cursor, pageSize);
            }
            // P1 复合键游标（与真库 (key, id) 同语义）：fake 无评分事实，RATING_DESC 评分统一 0，
            // 排序退化为 id 倒序——价格排序的翻页不重不漏由分页正确性用例直接覆盖。
            return compositePage(candidates, filterRef.sort(), cursor, pageSize);
        }

        /** (排序键, id) 双键集游标：与 jOOQ 侧字典序谓词同一口径，供分页正确性用例演练。 */
        private static CursorPage<SecondhandListing> compositePage(List<SecondhandListing> candidates,
                                                                   Sort sort, String cursor,
                                                                   int limit) {
            boolean ascending = sort == Sort.PRICE_ASC;
            final long cursorKey;
            final PublicId cursorId;
            if (cursor != null && !cursor.isBlank()) {
                int sep = cursor.indexOf('|');
                if (sep <= 0 || !PublicId.isValid(cursor.substring(sep + 1))) {
                    throw ErrorCode.VALIDATION_FAILED.of("复合游标形状非法: " + cursor);
                }
                cursorKey = Long.parseLong(cursor.substring(0, sep));
                cursorId = PublicId.parse(cursor.substring(sep + 1));
            } else {
                cursorKey = 0L;
                cursorId = null;
            }
            Comparator<SecondhandListing> byKeyAsc =
                    Comparator.comparingLong((SecondhandListing l) -> sortKeyOf(sort, l));
            Comparator<SecondhandListing> order = ascending
                    ? byKeyAsc.thenComparing(SecondhandListing::listingId, BY_ID)
                    : byKeyAsc.reversed().thenComparing(SecondhandListing::listingId, BY_ID.reversed());
            List<SecondhandListing> sorted = candidates.stream().sorted(order).toList();
            List<SecondhandListing> after = sorted.stream()
                    .filter(listing -> cursorId == null || positionAfter(sort, sortKeyOf(sort, listing),
                            listing.listingId(), cursorKey, cursorId, ascending))
                    .toList();
            boolean hasMore = after.size() > limit;
            List<SecondhandListing> items = after.subList(0, Math.min(limit, after.size())).stream().toList();
            String nextCursor = null;
            if (hasMore && !items.isEmpty()) {
                nextCursor = sortKeyOf(sort, items.get(items.size() - 1)) + "|"
                        + items.get(items.size() - 1).listingId().value();
            }
            return CursorPage.of(items, nextCursor);
        }

        private static long sortKeyOf(Sort sort, SecondhandListing listing) {
            // RATING_DESC 在 fake 里无评分事实：键恒 0，退化为 id 序（与真库 COALESCE(0) 同形）。
            return sort == Sort.RATING_DESC ? 0L : listing.price().minor();
        }

        /** 双键位置比较：升序 (key↑, id↑)，降序 (key↓, id↓)。after = 在游标严格之后。 */
        private static boolean positionAfter(Sort sort, long key, PublicId id,
                                             long cursorKey, PublicId cursorId, boolean ascending) {
            int keyCmp = ascending ? Long.compare(key, cursorKey) : Long.compare(cursorKey, key);
            if (keyCmp != 0) {
                return keyCmp > 0;
            }
            int idCmp = ascending ? PublicId.compare(id, cursorId) : PublicId.compare(cursorId, id);
            return idCmp > 0;
        }

        @Override
        public synchronized boolean softDelete(PublicId listingId, long tenantId,
                                               SecondhandListing.State expectedState, long expectVersion,
                                               java.time.Instant at) {
            SecondhandListing current = store.get(listingId);
            if (current == null || current.tenantId() != tenantId || current.state() != expectedState
                    || current.version() != expectVersion || deleted.contains(listingId)) {
                return false;
            }
            deleted.add(listingId);
            return true;
        }

        /** 橱窗（V65 在途批次）：ON_SALE、非匿名、未软删（内存 fake 无软删行），ID 升序。 */
        @Override
        public synchronized CursorPage<SecondhandListing> findPageBySellerForShowcase(long tenantId,
                                                                                      PublicId sellerId,
                                                                                      String cursor, int pageSize) {
            return page(store.values().stream()
                    .filter(listing -> !deleted.contains(listing.listingId()))
                    .filter(listing -> listing.tenantId() == tenantId && sellerId.equals(listing.sellerId()))
                    .filter(listing -> listing.state() == SecondhandListing.State.ON_SALE)
                    .filter(listing -> !listing.anonymous())
                    .toList(), SecondhandListing::listingId, cursor, pageSize);
        }

        /** 编辑条件更新（V65 在途批次）：与 compareAndSet 同谓词并覆盖价格。 */
        @Override
        public synchronized boolean updateFields(SecondhandListing next, SecondhandListing.State expectedState,
                                                 long expectVersion) {
            return compareAndSet(next, expectedState, expectVersion);
        }

        /** 想要计数批量（内存 fake 无想要事实，恒 0；want 用例用 jOOQ 适配器覆盖）。 */
        @Override
        public synchronized java.util.Map<PublicId, Long> wantCountsIn(long tenantId,
                                                                       java.util.Collection<PublicId> listingIds) {
            return java.util.Map.of();
        }


        /** 订单卡封面批量（内存 fake 直接取商品 mediaIds 首个；空 mediaIds 或不在清单内的商品不出条目）。 */
        @Override
        public synchronized java.util.Map<PublicId, PublicId> coverMediaIdsIn(long tenantId,
                                                                              java.util.Collection<PublicId> listingIds) {
            java.util.Map<PublicId, PublicId> covers = new java.util.HashMap<>();
            for (PublicId listingId : listingIds) {
                SecondhandListing listing = store.get(listingId);
                if (listing == null || listing.tenantId() != tenantId) continue;
                if (listing.mediaIds() == null || listing.mediaIds().isEmpty()) continue;
                covers.put(listingId, listing.mediaIds().get(0));
            }
            return covers;
        }

        public synchronized List<SecondhandListing> all() {
            return store.values().stream().sorted(Comparator.comparing(SecondhandListing::listingId, BY_ID)).toList();
        }

        /** 配额口径（V41）：仅 ON_SALE/LOCKED 计入在线数，与 jOOQ 适配器同一判定。 */
        @Override
        public synchronized long countOnlineBySeller(long tenantId, PublicId sellerId) {
            return store.values().stream()
                    .filter(listing -> listing.tenantId() == tenantId && sellerId.equals(listing.sellerId()))
                    .filter(listing -> listing.state() == SecondhandListing.State.ON_SALE
                            || listing.state() == SecondhandListing.State.LOCKED)
                    .count();
        }

        /** 管理端按状态分页（V43 审核队列）：租户+状态过滤，ID 升序。 */
        @Override
        public synchronized CursorPage<SecondhandListing> findPageByState(long tenantId,
                                                                          SecondhandListing.State state,
                                                                          String cursor, int pageSize) {
            return page(store.values().stream()
                    .filter(listing -> listing.tenantId() == tenantId && listing.state() == state)
                    .toList(), SecondhandListing::listingId, cursor, pageSize);
        }

        /** 卖家在线清单（V46）：ON_SALE/LOCKED，created_at 升序（旧→新）。 */
        @Override
        public synchronized java.util.List<SecondhandListing> findOnlineBySellerOrdered(long tenantId,
                                                                                        PublicId sellerId,
                                                                                        int limit) {
            return store.values().stream()
                    .filter(listing -> listing.tenantId() == tenantId && sellerId.equals(listing.sellerId()))
                    .filter(listing -> listing.state() == SecondhandListing.State.ON_SALE
                            || listing.state() == SecondhandListing.State.LOCKED)
                    .sorted(java.util.Comparator.comparing(SecondhandListing::createdAt)
                            .thenComparing(SecondhandListing::listingId, BY_ID))
                    .limit(limit)
                    .toList();
        }

        /**
         * 锁定读（多副本配额守卫）：单线程内存台架没有并发事务，等价于普通读。
         *
         * <p>真实的串行化语义（后到事务等先到事务提交后再读）只能由 jOOQ 的
         * {@code SELECT ... FOR UPDATE} 在真库上证明；台架负责的是服务层"按锁定读结果重算超额量"
         * 这条编排逻辑——见 {@code SecondhandQuotaGuardApplicationServiceTest} 的陈旧副本用例。
         */
        @Override
        public synchronized java.util.List<SecondhandListing> lockOnlineBySellerOrdered(long tenantId,
                                                                                        PublicId sellerId,
                                                                                        int limit) {
            return findOnlineBySellerOrdered(tenantId, sellerId, limit);
        }

        /** 卖家在线计数分组（V46）。 */
        @Override
        public synchronized java.util.List<SellerOnlineCount> countOnlineGroupBySeller(long tenantId) {
            var bySeller = new java.util.LinkedHashMap<PublicId, Long>();
            store.values().stream()
                    .filter(listing -> listing.tenantId() == tenantId)
                    .filter(listing -> listing.state() == SecondhandListing.State.ON_SALE
                            || listing.state() == SecondhandListing.State.LOCKED)
                    .forEach(listing -> bySeller.merge(listing.sellerId(), 1L, Long::sum));
            return bySeller.entrySet().stream()
                    .map(entry -> new SellerOnlineCount(entry.getKey(), entry.getValue()))
                    .toList();
        }

        /** 有在线商品的租户枚举（V46）。 */
        @Override
        public synchronized java.util.List<Long> tenantsWithOnline() {
            return store.values().stream()
                    .filter(listing -> listing.state() == SecondhandListing.State.ON_SALE
                            || listing.state() == SecondhandListing.State.LOCKED)
                    .map(SecondhandListing::tenantId)
                    .distinct()
                    .toList();
        }

        /** 档案状态统计（V45）：与 jOOQ 同口径（GROUP BY state 语义，未软删全量）。 */
        @Override
        public synchronized com.feige.v2.commerce.port.SecondhandListingRepository.ListingStats listingStatsFor(
                long tenantId, PublicId sellerId) {
            var mine = store.values().stream()
                    .filter(listing -> listing.tenantId() == tenantId && sellerId.equals(listing.sellerId()))
                    .toList();
            return new com.feige.v2.commerce.port.SecondhandListingRepository.ListingStats(
                    mine.size(),
                    mine.stream().filter(l -> l.state() == SecondhandListing.State.ON_SALE).count(),
                    mine.stream().filter(l -> l.state() == SecondhandListing.State.REVIEWING).count(),
                    mine.stream().filter(l -> l.state() == SecondhandListing.State.REJECTED).count(),
                    mine.stream().filter(l -> l.state() == SecondhandListing.State.SOLD).count());
        }

        /**
         * 管理端用户行为时间线（卖家视角）：与 jOOQ 侧同谓词（租户 + 卖家，含已售/已下架全部状态；
         * 内存 fake 无软删行，生产的 {@code DELETED_AT IS NULL} 恒成立），ID 倒序、cursor"小于"语义。
         */
        @Override
        public synchronized CursorPage<SecondhandListing> findAdminTimelinePage(long tenantId, PublicId sellerId,
                                                                                String cursor, int limit) {
            java.util.Objects.requireNonNull(sellerId, "sellerId");
            return pageDesc(store.values().stream()
                    .filter(listing -> listing.tenantId() == tenantId && sellerId.equals(listing.sellerId()))
                    .toList(), SecondhandListing::listingId, cursor, limit);
        }
    }

    /** 档案访问审计假件（V45）：内存 append-only。 */
    public static final class ProfileAccessAudit
            implements com.feige.v2.commerce.port.SecondhandProfileAccessAuditRepository {

        private final java.util.List<AccessRecord> records = new java.util.concurrent.CopyOnWriteArrayList<>();

        @Override
        public void insert(AccessRecord record) {
            records.add(record);
        }

        public java.util.List<AccessRecord> all() {
            return java.util.List.copyOf(records);
        }
    }

    /** 商品审核记录假件（V43）：内存 append-only。 */
    public static final class ListingReviews implements com.feige.v2.commerce.port.SecondhandListingReviewRepository {

        private final java.util.List<ReviewRecord> records = new java.util.concurrent.CopyOnWriteArrayList<>();

        @Override
        public void insert(ReviewRecord record) {
            records.add(record);
        }

        public java.util.List<ReviewRecord> all() {
            return java.util.List.copyOf(records);
        }

        @Override
        public java.util.Optional<ReviewRecord> findLatestForListing(long tenantId, PublicId listingId) {
            return records.stream().filter(row -> row.tenantId() == tenantId && row.listingId().equals(listingId))
                    .max(java.util.Comparator.comparing(ReviewRecord::decisionAt));
        }
    }

    /** 二手全局设置假件：默认无行（策略服务回落文档默认口径），put 可注入指定版本。 */
    public static final class SecondhandSettings implements SecondhandGlobalSettingRepository {

        private Saved saved;

        public void put(long version, SecondhandGlobalSettings settings) {
            saved = new Saved(version, settings, PublicId.random(), Instant.now());
        }

        @Override
        public Optional<Saved> find(long tenantId) {
            return Optional.ofNullable(saved);
        }

        @Override
        public Optional<Saved> save(long tenantId, SecondhandGlobalSettings settings, PublicId updatedBy,
                                    Integer expectedVersion, Instant at) {
            long current = saved == null ? 0 : saved.version();
            if (!java.util.Objects.equals(expectedVersion, (int) current)) {
                return Optional.empty();
            }
            saved = new Saved(current + 1, settings, updatedBy, at);
            return Optional.of(saved);
        }
    }

    /** 会员权益假件：只保内存事实，激活/绑定走与真仓储相同的唯一键语义（payment 一比一）。 */
    public static final class MembershipEntitlements implements SecondhandMembershipEntitlementRepository {

        private final Map<PublicId, Entitlement> store = new ConcurrentHashMap<>();

        @Override
        public boolean insert(Entitlement entitlement) {
            boolean uniquePayment = entitlement.paymentOrderId() == null
                    || store.values().stream().noneMatch(e -> entitlement.paymentOrderId().equals(e.paymentOrderId()));
            return uniquePayment && store.putIfAbsent(entitlement.entitlementId(), entitlement) == null;
        }

        @Override
        public boolean compareAndSet(Entitlement next, Entitlement.State expectedState, long expectedVersion) {
            Entitlement current = store.get(next.entitlementId());
            if (current == null || current.state() != expectedState || current.version() != expectedVersion) {
                return false;
            }
            store.put(next.entitlementId(), next);
            return true;
        }

        @Override
        public Optional<Entitlement> findById(PublicId entitlementId) {
            return Optional.ofNullable(store.get(entitlementId));
        }

        @Override
        public Optional<Entitlement> findByPaymentOrderId(long tenantId, PublicId paymentOrderId) {
            return store.values().stream()
                    .filter(e -> e.tenantId() == tenantId && paymentOrderId.equals(e.paymentOrderId()))
                    .findFirst();
        }

        @Override
        public Optional<Entitlement> findActive(long tenantId, PublicId userId, Instant now) {
            return store.values().stream()
                    .filter(e -> e.tenantId() == tenantId && e.userId().equals(userId) && e.effectiveAt(now))
                    .findFirst();
        }

        @Override
        public Optional<Entitlement> findPending(long tenantId, PublicId userId) {
            return store.values().stream()
                    .filter(e -> e.tenantId() == tenantId && e.userId().equals(userId)
                            && e.state() == Entitlement.State.PENDING)
                    .findFirst();
        }

        public Optional<Entitlement> any(PublicId entitlementId) {
            return findById(entitlementId);
        }
    }

    /** 认证快照假件：certified=true 时对任意租户返回生效认证（跨校场景由用例自选闭包）。 */
    public static final class Verifications implements StudentVerificationSnapshotPort {

        private final boolean certified;

        public Verifications(boolean certified) {
            this.certified = certified;
        }

        @Override
        public Snapshot snapshot(PublicId accountId, long tenantId) {
            return certified
                    ? new Snapshot(com.feige.v2.contracts.access.VerificationStatus.VERIFIED, (long) tenantId, true)
                    : new Snapshot(com.feige.v2.contracts.access.VerificationStatus.UNVERIFIED, null, true);
        }
    }

    /**
     * 骑手档案仓储（只覆盖自助半区的写路径）。
     *
     * <p>{@link #insert} 会把平台半区<b>钉成</b> BASIC / 未审批 / 未停用——那正是 jOOQ 适配器
     * 写死在 SQL 里的行为。fake 不这么做的话，"自助建档给自己审批通过"这条最该被测的规则
     * 就会因为测试替身太配合而永远测不到。
     */
    public static final class RiderProfiles implements RiderProfileRepository {

        private final Map<PublicId, RiderProfile> store = new ConcurrentHashMap<>();

        /** V91：培训考试通过时刻，独立于 RiderProfile 记录（未进聚合，与生产列同口径）。 */
        private final Map<PublicId, Instant> trainingPassedAt = new ConcurrentHashMap<>();
        private final Map<PublicId, TrainingAttemptFact> trainingAttempts = new ConcurrentHashMap<>();

        public record TrainingAttemptFact(String examVersion, int score, String answerFactsJson, Instant attemptedAt) {
        }

        /** 测试夹具：平台侧已建好的档案行（含审批/停用事实）。生产代码没有这个入口。 */
        public synchronized void put(RiderProfile profile) {
            store.put(profile.riderId(), profile);
        }

        /** 测试夹具：清空全部档案行（"没有档案行"分支的回归用）。 */
        public synchronized void clearAll() {
            store.clear();
        }

        /** 测试夹具：模拟管理员审批通过，同时递增整行版本（两侧共用一个 version 列）。 */
        public synchronized void approve(PublicId riderId, Instant approvedAt) {
            update(riderId, profile -> new RiderProfile(profile.selfService(), approved(profile.qualification(),
                    approvedAt, profile.qualification().suspendedUntil())), true);
        }

        /** 测试夹具：模拟平台停用（同样递增版本）。 */
        public synchronized void suspend(PublicId riderId, Instant suspendedUntil) {
            update(riderId, profile -> new RiderProfile(profile.selfService(), approved(profile.qualification(),
                    profile.qualification().approvedAt(), suspendedUntil)), true);
        }

        @Override
        public synchronized Optional<RiderProfile> findByRider(long tenantId, PublicId riderId) {
            return Optional.ofNullable(store.get(riderId)).filter(profile -> profile.tenantId() == tenantId);
        }

        @Override
        public synchronized CursorPage<RiderProfile> findAdminPage(long tenantId, RiderProfile.State state,
                                                                   Instant stateEvaluatedAt, String cursor, int limit) {
            // fake 的 keyset 分页：account_id 字符串升序 + 严格大于；派生态用 stateAt 在同一时刻判定。
            java.util.List<RiderProfile> matched = store.values().stream()
                    .filter(profile -> profile.tenantId() == tenantId)
                    .filter(profile -> state == null || profile.stateAt(stateEvaluatedAt) == state)
                    .filter(profile -> cursor == null || cursor.isBlank()
                            || profile.riderId().value().compareTo(cursor) > 0)
                    .sorted(java.util.Comparator.comparing(profile -> profile.riderId().value()))
                    .toList();
            java.util.List<RiderProfile> items = matched.size() > limit
                    ? java.util.List.copyOf(matched.subList(0, limit)) : matched;
            String nextCursor = matched.size() > limit ? items.get(items.size() - 1).riderId().value() : null;
            return new CursorPage<>(items, nextCursor, matched.size() > limit);
        }

        @Override
        public synchronized boolean insert(RiderSelfService selfService) {
            return store.putIfAbsent(selfService.riderId(),
                    new RiderProfile(selfService, new RiderQualification(RiderQualification.Level.BASIC, null, null,
                            null, null, null, null))) == null;
        }

        @Override
        public synchronized boolean compareAndSet(RiderSelfService next, RiderProfile.State expectedState,
                                                  long expectVersion, Instant stateEvaluatedAt) {
            RiderProfile current = store.get(next.riderId());
            if (current == null || current.version() != expectVersion
                    || current.stateAt(stateEvaluatedAt) != expectedState) {
                return false;
            }
            // 平台半区原样保留：写路径的对象类型里就没有那些字段。
            store.put(next.riderId(), new RiderProfile(next, current.qualification()));
            return true;
        }

        @Override
        public synchronized boolean setApproval(long tenantId, PublicId riderId, PublicId approvedBy,
                                                Instant approvedAt, long expectVersion) {
            RiderProfile current = store.get(riderId);
            if (current == null || current.tenantId() != tenantId || current.version() != expectVersion
                    // 与生产谓词同口径：approved_at IS NULL —— 已审批的行不再受影响（重复审批 409）
                    || current.qualification().approvedAt() != null) {
                return false;
            }
            store.put(riderId, new RiderProfile(withVersion(current.selfService(), current.version() + 1),
                    approved(current.qualification(), approvedAt, current.qualification().suspendedUntil())));
            return true;
        }

        @Override
        public synchronized boolean setSuspension(long tenantId, PublicId riderId, Instant suspendedUntil,
                                                  long expectVersion) {
            RiderProfile current = store.get(riderId);
            if (current == null || current.tenantId() != tenantId || current.version() != expectVersion
                    // 与生产谓词同口径：approved_at IS NOT NULL —— 待审档案不可停用
                    || current.qualification().approvedAt() == null) {
                return false;
            }
            store.put(riderId, new RiderProfile(withVersion(current.selfService(), current.version() + 1),
                    approved(current.qualification(), current.qualification().approvedAt(), suspendedUntil)));
            return true;
        }

        private synchronized void update(PublicId riderId, java.util.function.UnaryOperator<RiderProfile> mutation,
                                         boolean bumpVersion) {
            RiderProfile current = store.get(riderId);
            if (current == null) {
                throw new IllegalStateException("测试夹具里没有该骑手档案行: " + riderId);
            }
            RiderProfile mutated = mutation.apply(current);
            store.put(riderId, bumpVersion
                    ? new RiderProfile(withVersion(mutated.selfService(), current.version() + 1),
                            mutated.qualification())
                    : mutated);
        }

        /** 整行只有一个 version 列（两半区共用），所以平台侧改动也必须推进它。 */
        private static RiderSelfService withVersion(RiderSelfService selfService, long version) {
            return new RiderSelfService(selfService.riderId(), selfService.tenantId(), selfService.serviceAreas(),
                    selfService.vehicleType(), selfService.online(), selfService.acceptedTermsVersion(),
                    selfService.updatedAt(), version);
        }

        private static RiderQualification withLevel(RiderQualification qualification,
                                                  RiderQualification.Level level) {
            return new RiderQualification(level, qualification.allowedZone(),
                    qualification.activeFrom(), qualification.activeTo(),
                    qualification.approvedAt(), qualification.approvedBy(), qualification.suspendedUntil(),
                    qualification.deniedAt(), qualification.deniedBy(), qualification.deniedReason());
        }

        private static RiderQualification withWindow(RiderQualification qualification, LocalTime activeFrom,
                                                     LocalTime activeTo) {
            return new RiderQualification(qualification.level(), qualification.allowedZone(),
                    activeFrom, activeTo, qualification.approvedAt(), qualification.approvedBy(),
                    qualification.suspendedUntil(), qualification.deniedAt(), qualification.deniedBy(),
                    qualification.deniedReason());
        }

        private static RiderQualification withZone(RiderQualification qualification, String allowedZone) {
            return new RiderQualification(qualification.level(), allowedZone,
                    qualification.activeFrom(), qualification.activeTo(),
                    qualification.approvedAt(), qualification.approvedBy(), qualification.suspendedUntil(),
                    qualification.deniedAt(), qualification.deniedBy(), qualification.deniedReason());
        }

        private static RiderQualification approved(RiderQualification qualification, Instant approvedAt,
                                                   Instant suspendedUntil) {
            return new RiderQualification(qualification.level(), qualification.allowedZone(),
                    qualification.activeFrom(), qualification.activeTo(), approvedAt, PublicId.random(),
                    suspendedUntil);
        }

        @Override
        public synchronized boolean setQualification(long tenantId, PublicId riderId,
                                                     RiderQualification.Level level, long expectVersion) {
            RiderProfile current = store.get(riderId);
            if (current == null || current.tenantId() != tenantId || current.version() != expectVersion
                    // 与生产谓词同口径：approved_at IS NOT NULL —— 待审档案不可调等级（领域层另有 409 兜底）
                    || current.qualification().approvedAt() == null) {
                return false;
            }
            store.put(riderId, new RiderProfile(withVersion(current.selfService(), current.version() + 1),
                    withLevel(current.qualification(), level)));
            return true;
        }

        /**
         * P3-29：可服务时段写入。谓词与生产同口径（approved_at IS NOT NULL + version CAS），
         * 两端皆 null = 取消限制——与 {@code JooqRiderProfileRepository} 的 SET 行为一致。
         */
        @Override
        public synchronized boolean setServiceWindow(long tenantId, PublicId riderId, LocalTime activeFrom,
                                                     LocalTime activeTo, long expectVersion) {
            RiderProfile current = store.get(riderId);
            if (current == null || current.tenantId() != tenantId || current.version() != expectVersion
                    || current.qualification().approvedAt() == null) {
                return false;
            }
            store.put(riderId, new RiderProfile(withVersion(current.selfService(), current.version() + 1),
                    withWindow(current.qualification(), activeFrom, activeTo)));
            return true;
        }

        /**
         * P3-29：可服务区域写入。null/空串归一成 NULL（与生产适配器同一口径：
         * "取消限制"与"从未配置"在库里是同一种事实，读侧只判一种形态）。
         */
        @Override
        public synchronized boolean setAllowedZone(long tenantId, PublicId riderId, String allowedZone,
                                                   long expectVersion) {
            RiderProfile current = store.get(riderId);
            if (current == null || current.tenantId() != tenantId || current.version() != expectVersion
                    || current.qualification().approvedAt() == null) {
                return false;
            }
            String zone = allowedZone == null || allowedZone.isBlank() ? null : allowedZone.trim();
            store.put(riderId, new RiderProfile(withVersion(current.selfService(), current.version() + 1),
                    withZone(current.qualification(), zone)));
            return true;
        }

        @Override
        public synchronized boolean setDenial(long tenantId, PublicId riderId, PublicId deniedBy,
                                              String deniedReason, Instant deniedAt, long expectVersion) {
            RiderProfile current = store.get(riderId);
            if (current == null || current.tenantId() != tenantId || current.version() != expectVersion
                    // 与生产谓词同口径：approved_at IS NULL AND denied_at IS NULL —— 已审批/已驳回的行不再受影响
                    || current.qualification().approvedAt() != null
                    || current.qualification().deniedAt() != null) {
                return false;
            }
            store.put(riderId, new RiderProfile(withVersion(current.selfService(), current.version() + 1),
                    denied(current.qualification(), deniedAt, deniedBy, deniedReason)));
            return true;
        }

        @Override
        public synchronized boolean clearDenial(long tenantId, PublicId riderId, Instant clearedAt,
                                                long expectVersion) {
            RiderProfile current = store.get(riderId);
            if (current == null || current.tenantId() != tenantId || current.version() != expectVersion
                    // 与生产谓词同口径：denied_at IS NOT NULL —— 未驳回档案本就 0 行
                    || current.qualification().deniedAt() == null) {
                return false;
            }
            store.put(riderId, new RiderProfile(withVersion(current.selfService(), current.version() + 1),
                    denied(current.qualification(), null, null, null)));
            return true;
        }

        private static RiderQualification denied(RiderQualification qualification, Instant deniedAt,
                                                 PublicId deniedBy, String deniedReason) {
            return new RiderQualification(qualification.level(), qualification.allowedZone(),
                    qualification.activeFrom(), qualification.activeTo(),
                    qualification.approvedAt(), qualification.approvedBy(), qualification.suspendedUntil(),
                    deniedAt, deniedBy, deniedReason);
        }

        // ------------------------------------------------------------------ 规则培训考试（V91）

        @Override
        public synchronized Optional<Instant> findTrainingPassedAt(long tenantId, PublicId riderId) {
            // 以培训事实 map 为准：标记过即视为已通过。无档案行但 map 有值在生产不可能发生
            // （markTrainingPassed 要求行存在），测试双里这样放宽是为了让"先建材料后建档"的用例不被门禁误挡。
            RiderProfile profile = store.get(riderId);
            if (profile != null && profile.tenantId() != tenantId) {
                return Optional.empty();
            }
            return Optional.ofNullable(trainingPassedAt.get(riderId));
        }

        @Override
        public synchronized Optional<Instant> recordTrainingAttempt(long tenantId, PublicId riderId,
                                                                     String examVersion, int score,
                                                                     String answerFactsJson, Instant attemptedAt,
                                                                     boolean passed) {
            RiderProfile profile = store.get(riderId);
            if (profile == null || profile.tenantId() != tenantId) {
                return Optional.empty();
            }
            Instant existingPass = trainingPassedAt.get(riderId);
            if (existingPass != null) return Optional.of(existingPass);
            trainingAttempts.put(riderId,
                    new TrainingAttemptFact(examVersion, score, answerFactsJson, attemptedAt));
            if (passed) trainingPassedAt.put(riderId, attemptedAt);
            // 与生产一致：写事实也推进整行版本（自助半区 version +1）。
            store.put(riderId, new RiderProfile(
                    withVersion(profile.selfService(), profile.version() + 1), profile.qualification()));
            return passed ? Optional.of(attemptedAt) : Optional.empty();
        }

        public synchronized Optional<TrainingAttemptFact> trainingAttempt(PublicId riderId) {
            return Optional.ofNullable(trainingAttempts.get(riderId));
        }

        /** 测试夹具：直接把某骑手置为"已通过培训考试"。 */
        public synchronized void markTrainingPassedForTest(PublicId riderId, Instant passedAt) {
            trainingPassedAt.put(riderId, passedAt);
        }
    }

    /** 骑手材料仓储：{@code (riderId, type)} 唯一一行，写路径全部走版本 CAS。 */
    public static final class RiderDocuments implements RiderDocumentRepository {

        private final Map<String, RiderDocument> store = new ConcurrentHashMap<>();

        @Override
        public synchronized List<RiderDocument> findByRider(long tenantId, PublicId riderId) {
            return store.values().stream()
                    .filter(document -> riderId.equals(document.riderId()) && document.tenantId() == tenantId)
                    .sorted(Comparator.comparing((RiderDocument document) -> document.type().name()))
                    .toList();
        }

        @Override
        public synchronized Optional<RiderDocument> find(long tenantId, PublicId riderId, RiderDocument.Type type) {
            return Optional.ofNullable(store.get(key(riderId, type))).filter(d -> d.tenantId() == tenantId);
        }

        @Override
        public synchronized boolean insert(RiderDocument document) {
            return store.putIfAbsent(key(document.riderId(), document.type()), document) == null;
        }

        @Override
        public synchronized boolean compareAndSet(RiderDocument next, long expectVersion) {
            RiderDocument current = store.get(key(next.riderId(), next.type()));
            if (current == null || current.version() != expectVersion) {
                return false;
            }
            store.put(key(next.riderId(), next.type()), next);
            return true;
        }

        public synchronized int size() {
            return store.size();
        }

        private static String key(PublicId riderId, RiderDocument.Type type) {
            return riderId.value() + '/' + type.name();
        }
    }

    public static final class ErrandOrders implements ErrandOrderRepository {
        @Override
        public Optional<ContactParties> contactParties(long tenantId, PublicId orderId) {
            return findByIdInTenant(orderId, tenantId).map(order -> new ContactParties(order.publisherId(),
                    order.riderId(), order.orderState(), order.completedAt(), order.policy().phoneVisibleMinutes()));
        }

        @Override
        public Optional<AdminOrderSummary> adminSummary(long tenantId, PublicId id) {
            return findByIdInTenant(id, tenantId).map(ErrandOrders::summary);
        }

        @Override
        public Optional<AdminFulfillmentText> adminFulfillmentText(long tenantId, PublicId id) {
            return findByIdInTenant(id, tenantId).map(row -> new AdminFulfillmentText(row.pickUpPoint(),
                    row.deliverToPoint(), row.itemDescription()));
        }

        @Override
        public CursorPage<AdminOrderSummary> adminSummaryPage(long tenantId, AdminFilter filter, String cursor, int limit) {
            return summaries(findAdminPage(tenantId, filter, cursor, limit));
        }

        @Override
        public CursorPage<AdminOrderSummary> rescueSummaryPage(long tenantId, String reason, String cursor,
                int limit, Instant now, java.time.Duration retryDelay) {
            return summaries(findRescueQueue(tenantId, reason, cursor, limit, now, retryDelay));
        }

        private static CursorPage<AdminOrderSummary> summaries(CursorPage<ErrandOrder> page) {
            return new CursorPage<>(page.items().stream().map(ErrandOrders::summary).toList(), page.nextCursor(), page.hasMore());
        }

        private static AdminOrderSummary summary(ErrandOrder row) {
            var source = row.source();
            return new AdminOrderSummary(row.orderId(), row.orderNo(), row.orderState().name(),
                    row.completion() == null ? null : row.completion().method().name(), row.blockReason().name(),
                    row.riskLevel().name(), row.dispute().status().name(), row.autoCompleteDeadlineAt(), row.deliveredAt(),
                    row.completedAt(), row.publisherId(), row.riderId(), row.fee().minor(), row.fee().currency(),
                    row.closeKind() == null ? null : row.closeKind().name(), row.createdAt(), row.version(),
                    row.itemType(), row.itemValueMinor(), row.serviceWindowEnd(), source == null ? "NONE" : source.kind(),
                    source == null ? null : source.sourceOrderId(), source == null ? null : source.pricingRevision());
        }

        private final Map<PublicId, ErrandOrder> store = new ConcurrentHashMap<>();
        public int forUpdateLookups;

        public synchronized void put(ErrandOrder order) {
            store.put(order.orderId(), order);
        }

        /** 测试观测点：当前落库订单条数（不参与生产契约）。 */
        public synchronized int size() {
            return store.size();
        }

        @Override
        public synchronized Optional<ErrandOrder> findById(PublicId orderId) {
            return Optional.ofNullable(store.get(orderId));
        }

        /** S8 并发验收观察点：生产邀约/拒绝写必须先锁定同租户订单行。 */
        @Override
        public synchronized Optional<ErrandOrder> findByIdInTenantForUpdate(PublicId orderId, long tenantId) {
            forUpdateLookups++;
            return ErrandOrderRepository.super.findByIdInTenant(orderId, tenantId);
        }

        @Override
        public synchronized boolean insert(ErrandOrder order) {
            return store.putIfAbsent(order.orderId(), order) == null;
        }

        @Override
        public synchronized boolean compareAndSet(ErrandOrder next, ErrandOrderState expectedState,
                                                  long expectVersion) {
            ErrandOrder current = store.get(next.orderId());
            if (current == null || current.orderState() != expectedState || current.version() != expectVersion) {
                return false;
            }
            store.put(next.orderId(), next);
            return true;
        }

        @Override
        public synchronized Optional<ErrandOrder> findByOrderNo(long tenantId, String orderNo) {
            return store.values().stream()
                    .filter(order -> order.tenantId() == tenantId && order.orderNo().equals(orderNo))
                    .findFirst();
        }

        /** 与 jOOQ 侧同事实源：按 {@code acceptedAt} 计，含接单后又被取消的单，否则配额可被刷穿。 */
        @Override
        public synchronized int countAcceptedBetween(long tenantId, PublicId riderId, Instant from, Instant to) {
            return (int) store.values().stream()
                    .filter(order -> order.tenantId() == tenantId && riderId.equals(order.riderId()))
                    .filter(order -> order.acceptedAt() != null
                            && !order.acceptedAt().isBefore(from) && order.acceptedAt().isBefore(to))
                    .count();
        }

        @Override
        public synchronized Map<ErrandOrderState, Integer> countByStates(long tenantId,
                                                                          Set<ErrandOrderState> states) {
            Map<ErrandOrderState, Integer> counts = new LinkedHashMap<>();
            store.values().stream().filter(order -> order.tenantId() == tenantId)
                    .filter(order -> states.contains(order.orderState()))
                    .forEach(order -> counts.merge(order.orderState(), 1, Integer::sum));
            return Map.copyOf(counts);
        }

        /** 催单旁路状态（P1）：urge_count/last_urge_at 不在聚合 record 上，fake 用旁路 map 存。 */
        private final Map<PublicId, java.time.Instant> lastUrgeAtByOrder = new ConcurrentHashMap<>();
        private final Map<PublicId, Integer> urgeCountByOrder = new ConcurrentHashMap<>();

        @Override
        public synchronized Optional<UrgeFacts> findUrgeFacts(long tenantId, PublicId orderId) {
            ErrandOrder order = store.get(orderId);
            if (order == null || order.tenantId() != tenantId) {
                return Optional.empty();
            }
            return Optional.of(new UrgeFacts(orderId, tenantId, order.publisherId(), order.riderId(),
                    order.orderState().name(), urgeCountByOrder.getOrDefault(orderId, 0),
                    lastUrgeAtByOrder.get(orderId)));
        }

        @Override
        public synchronized boolean casUrge(long tenantId, PublicId orderId, List<String> fulfillmentStates,
                                            Instant now, java.time.Duration cooldown) {
            ErrandOrder order = store.get(orderId);
            if (order == null || order.tenantId() != tenantId
                    || !fulfillmentStates.contains(order.orderState().name())) {
                return false;
            }
            Instant last = lastUrgeAtByOrder.get(orderId);
            if (last != null && last.plus(cooldown).isAfter(now)) {
                return false;
            }
            urgeCountByOrder.merge(orderId, 1, Integer::sum);
            lastUrgeAtByOrder.put(orderId, now);
            return true;
        }

        @Override
        public synchronized EarningsBucket riderEarningsSince(long tenantId, PublicId riderId, Instant from) {
            List<ErrandOrder> hits = store.values().stream()
                    .filter(o -> o.tenantId() == tenantId && riderId.equals(o.riderId()))
                    .filter(o -> o.orderState().name().startsWith("COMPLETED"))
                    .filter(o -> o.completedAt() != null && !o.completedAt().isBefore(from))
                    .toList();
            long income = hits.stream()
                    .mapToLong(o -> o.riderEarning() == null ? 0L : o.riderEarning().minor())
                    .sum();
            return new EarningsBucket(hits.size(), income);
        }

        /** 与 jOOQ 侧同谓词：PAID 且无骑手 + 付款时刻 + 本单快照接单窗口越线（V147 按行算）。 */
        @Override
        public synchronized CursorPage<ErrandOrder> findAcceptanceOverdue(Instant now, String cursor, int limit) {
            return page(store.values().stream()
                    .filter(order -> order.orderState() == ErrandOrderState.PAID && order.riderId() == null)
                    .filter(order -> reached(order.acceptanceDeadline(), now))
                    .toList(), ErrandOrder::orderId, cursor, limit);
        }

        @Override
        public synchronized CursorPage<ErrandOrder> findAwaitingPaymentBefore(Instant createdBefore, String cursor,
                                                                             int limit) {
            return page(store.values().stream()
                    .filter(order -> order.orderState() == ErrandOrderState.UNPAID)
                    .filter(order -> !order.createdAt().isAfter(createdBefore))
                    .toList(), ErrandOrder::orderId, cursor, limit);
        }

        /** 与 jOOQ 侧同谓词：ACCEPTED 且有骑手 + 接单时刻 + 本单快照取货窗口越线（P1-15 PICKUP_TIMEOUT）。 */
        @Override
        public synchronized CursorPage<ErrandOrder> findPickupOverdue(Instant now, String cursor, int limit) {
            return page(store.values().stream()
                    .filter(order -> order.orderState() == ErrandOrderState.ACCEPTED && order.riderId() != null)
                    .filter(order -> reached(order.pickupDeadline(), now))
                    .toList(), ErrandOrder::orderId, cursor, limit);
        }

        /** 与 jOOQ 侧同谓词：PICKED_UP 且有骑手 + 取货时刻 + 本单快照送达窗口越线（P1-15 DELIVERY_TIMEOUT）。 */
        @Override
        public synchronized CursorPage<ErrandOrder> findDeliveryOverdue(Instant now, String cursor, int limit) {
            return page(store.values().stream()
                    .filter(order -> order.orderState() == ErrandOrderState.PICKED_UP && order.riderId() != null)
                    .filter(order -> reached(order.deliveryDeadline(), now))
                    .toList(), ErrandOrder::orderId, cursor, limit);
        }

        /** 含头：截止时刻本身即到期（与 SQL 的 {@code <=} 一致）；截止缺席不算到期。 */
        private static boolean reached(Instant deadline, Instant now) {
            return deadline != null && !deadline.isAfter(now);
        }

        /** 与 jOOQ 侧同谓词：待确认 + 服务端截止时间到期，按截止时间扫描（V4 CONFIRMATION_TIMEOUT）。 */
        @Override
        public synchronized CursorPage<ErrandOrder> findAwaitingConfirmationBefore(Instant deadlineBefore,
                                                                                   String cursor, int limit) {
            return page(store.values().stream()
                    .filter(order -> order.orderState() == ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION)
                    .filter(order -> order.autoCompleteDeadlineAt() != null
                            && !order.autoCompleteDeadlineAt().isAfter(deadlineBefore))
                    .toList(), ErrandOrder::orderId, cursor, limit);
        }

        /**
         * 与 jOOQ 侧同谓词（P1-5）：完成态的收益放款（未入账，按完成时间扫）+ 中止单的在途退款
         * （CANCELLED 且 REFUND_REQUESTED 且有在途工单，按取消时间扫）。
         *
         * <p>替身必须镜像真实仓储的语义：漏掉退款那半边，任何"退款命令没投出去"的回归都会在单测里
         * 看起来是绿的，而生产上那笔退款永远不会重投。
         */
        @Override
        public synchronized CursorPage<ErrandOrder> findAwaitingSettlementBefore(Instant requestedBefore, String cursor,
                                                                                int limit) {
            return page(store.values().stream()
                    .filter(order -> earningDue(order, requestedBefore) || refundDue(order, requestedBefore))
                    .toList(), ErrandOrder::orderId, cursor, limit);
        }

        private static boolean earningDue(ErrandOrder order, Instant requestedBefore) {
            return order.orderState().completed()
                    && order.settlementState() != SettlementState.SETTLED
                    && order.completedAt() != null && !order.completedAt().isAfter(requestedBefore);
        }

        private static boolean refundDue(ErrandOrder order, Instant requestedBefore) {
            return order.orderState() == ErrandOrderState.CANCELLED
                    && order.paymentState() == PaymentState.REFUND_REQUESTED
                    && order.pendingRefundTicket() != null
                    && order.cancelledAt() != null && !order.cancelledAt().isAfter(requestedBefore);
        }

        /** 与 jOOQ 侧同谓词：租户 + 当事人两把锁同时成立，游标按 ID 升序推进。 */
        @Override
        public synchronized CursorPage<ErrandOrder> findPageByParty(PartyRole role, long tenantId, PublicId partyId,
                                                                    String cursor, int pageSize) {
            return findPageByParty(role, tenantId, partyId, cursor, pageSize, null);
        }

        /** 与 jOOQ 侧同谓词：租户 + 当事人及可选状态筛选。 */
        @Override
        public synchronized CursorPage<ErrandOrder> findPageByParty(PartyRole role, long tenantId, PublicId partyId,
                                                                    String cursor, int pageSize,
                                                                    ErrandOrderState state) {
            List<ErrandOrder> mine = store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> role == PartyRole.PUBLISHER
                            ? partyId.equals(order.publisherId()) : partyId.equals(order.riderId()))
                    .filter(order -> state == null || order.orderState() == state)
                    .toList();
            return page(mine, ErrandOrder::orderId, cursor, pageSize);
        }

        /** 与 jOOQ 侧同谓词：本校 + PAID + 尚无骑手。 */
        @Override
        public synchronized CursorPage<ErrandOrder> findOpenPool(long tenantId, String cursor, int pageSize) {
            return page(store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> order.orderState() == ErrandOrderState.PAID && order.riderId() == null)
                    .toList(), ErrandOrder::orderId, cursor, pageSize);
        }

        /** 与 jOOQ 侧同谓词：本校 +（PAID 无骑手 ∪ ACCEPTED/PICKED_UP/DELIVERED_AWAITING_CONFIRMATION）
         *  + 关键词对取货点/物品描述做大小写不敏感包含匹配。 */
        @Override
        public synchronized CursorPage<ErrandOrder> findVisibleTasks(long tenantId, String keyword, String cursor,
                                                                      int pageSize) {
            return findVisibleTasks(tenantId, keyword, cursor, pageSize, true);
        }

        @Override
        public synchronized CursorPage<ErrandOrder> findVisibleTasks(long tenantId, String keyword, String cursor,
                                                                      int pageSize,
                                                                      boolean includeAwaitingAcceptance) {
            List<ErrandOrder> matched = store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> (includeAwaitingAcceptance && order.orderState() == ErrandOrderState.PAID
                            && order.riderId() == null)
                            || order.orderState() == ErrandOrderState.ACCEPTED
                            || order.orderState() == ErrandOrderState.PICKED_UP
                            || order.orderState() == ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION)
                    .filter(order -> {
                        if (keyword == null || keyword.isBlank()) {
                            return true;
                        }
                        String needle = keyword.toLowerCase();
                        return (order.pickUpPoint() != null
                                && order.pickUpPoint().toLowerCase().contains(needle))
                                || (order.itemDescription() != null
                                && order.itemDescription().toLowerCase().contains(needle));
                    })
                    .toList();
            return page(matched, ErrandOrder::orderId, cursor, pageSize);
        }

        /** 与 jOOQ 侧同谓词：租户 + 各筛选条件"给了才比"，按 ID 升序游标翻页。 */
        @Override
        public synchronized CursorPage<ErrandOrder> findAdminPage(long tenantId, AdminFilter filter,
                                                                  String cursor, int limit) {
            java.util.Objects.requireNonNull(filter, "filter");
            List<ErrandOrder> matched = store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> filter.state() == null || filter.state().equals(order.orderState().name()))
                    .filter(order -> filter.blockReason() == null
                            || filter.blockReason().equals(order.blockReason().name()))
                    .filter(order -> filter.riskLevel() == null
                            || filter.riskLevel().equals(order.riskLevel().name()))
                    .filter(order -> !Boolean.TRUE.equals(filter.disputeOpen())
                            || "OPEN".equals(order.dispute().status().name()))
                    .filter(order -> !Boolean.TRUE.equals(filter.pendingConfirmation())
                            || (order.orderState() == ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION
                            && order.autoCompleteDeadlineAt() != null && filter.now() != null
                            && !order.autoCompleteDeadlineAt()
                            .isAfter(filter.now().plus(java.time.Duration.ofHours(24)))))
                    .filter(order -> filter.sourceKind() == null
                            || ("NONE".equals(filter.sourceKind())
                            ? order.source() == null
                            : order.source() != null && filter.sourceKind().equals(order.source().kind())))
                    .filter(order -> filter.sourceOrderId() == null
                            || (order.source() != null
                            && filter.sourceOrderId().equals(order.source().sourceOrderId())))
                    // V155 关单方式：NONE = 这单没被关（closeKind 为空），其余按等值，与 jOOQ 同语义
                    .filter(order -> filter.closeKind() == null
                            || ("NONE".equals(filter.closeKind())
                            ? order.closeKind() == null
                            : order.closeKind() != null
                            && filter.closeKind().equals(order.closeKind().name())))
                    .toList();
            return page(matched, ErrandOrder::orderId, cursor, limit);
        }

        /**
         * 与 jOOQ 侧同谓词与同游标语义：阻断单按截止时间升序（NULL 最后），游标是
         * {@code <deadlineEpochMillis>|<id>}（无截止为 {@code n|<id>}）的复合 keyset。
         */
        @Override
        public synchronized CursorPage<ErrandOrder> findRescueQueue(long tenantId, String blockReason,
                                                                    String cursor, int limit, Instant now, java.time.Duration settlementRetryDelay) {
            List<ErrandOrder> blocked = store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> order.blockReason() != null && !"NONE".equals(order.blockReason().name()))
                    .filter(order -> blockReason == null || blockReason.equals(order.blockReason().name()))
                    .sorted(Comparator
                            .comparing(ErrandOrder::autoCompleteDeadlineAt,
                                    Comparator.nullsLast(Comparator.naturalOrder()))
                            .thenComparing(ErrandOrder::orderId, BY_ID))
                    .toList();
            List<ErrandOrder> afterCursor = cursor == null || cursor.isBlank() ? blocked : blocked.stream()
                    .filter(order -> afterRescueCursor(order, cursor))
                    .toList();
            boolean hasMore = afterCursor.size() > limit;
            List<ErrandOrder> items = afterCursor.subList(0, Math.min(limit, afterCursor.size()));
            return CursorPage.of(items, hasMore && !items.isEmpty() ? rescueCursorOf(items.get(items.size() - 1))
                    : null);
        }

        private static boolean afterRescueCursor(ErrandOrder order, String cursor) {
            int separator = cursor.indexOf('|');
            if (separator <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的救援队列游标");
            }
            String deadlinePart = cursor.substring(0, separator);
            PublicId cursorId;
            try {
                cursorId = PublicId.parse(cursor.substring(separator + 1));
            } catch (IllegalArgumentException malformed) {
                throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的救援队列游标");
            }
            java.time.Instant cursorDeadline = "n".equals(deadlinePart) ? null
                    : java.time.Instant.ofEpochMilli(Long.parseLong(deadlinePart));
            java.time.Instant deadline = order.autoCompleteDeadlineAt();
            if (cursorDeadline == null) {
                return deadline == null && PublicId.compare(order.orderId(), cursorId) > 0;
            }
            if (deadline == null) {
                return true;
            }
            int byDeadline = deadline.compareTo(cursorDeadline);
            return byDeadline > 0 || (byDeadline == 0 && PublicId.compare(order.orderId(), cursorId) > 0);
        }

        private static String rescueCursorOf(ErrandOrder order) {
            return (order.autoCompleteDeadlineAt() == null ? "n"
                    : String.valueOf(order.autoCompleteDeadlineAt().toEpochMilli()))
                    + "|" + order.orderId().value();
        }

        /**
         * 管理端用户行为时间线（发布者或骑手视角）：与 jOOQ 侧同谓词（租户 + 任一侧当事人，
         * riderId 为 NULL 时 SQL 的 {@code RIDER_ID = ?} 不命中，fake 同步守卫），
         * ID 倒序（最新在前）游标翻页，cursor 语义为"小于"。
         */
        @Override
        public synchronized CursorPage<ErrandOrder> findAdminTimelinePage(long tenantId, PublicId userId,
                                                                           String cursor, int limit) {
            java.util.Objects.requireNonNull(userId, "userId");
            return pageDesc(store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> userId.equals(order.publisherId())
                            || (order.riderId() != null && userId.equals(order.riderId())))
                    .toList(), ErrandOrder::orderId, cursor, limit);
        }

        /** 与 jOOQ 侧同谓词：租户 + 当事人（任一侧）两把锁，ID 倒序取前 limit 条。 */
        @Override
        public synchronized java.util.List<ErrandOrder> findRecentByParty(long tenantId, PublicId partyId,
                                                                          int limit) {
            return store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> partyId.equals(order.publisherId())
                            || (order.riderId() != null && partyId.equals(order.riderId())))
                    .sorted(Comparator.comparing(ErrandOrder::orderId, BY_ID).reversed())
                    .limit(limit)
                    .toList();
        }

        /** 与 jOOQ 侧同谓词：租户 + 当事人（角色选列）的一次 count。 */
        @Override
        public synchronized int countByParty(long tenantId, PublicId partyId, PartyRole role) {
            return (int) store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> role == PartyRole.PUBLISHER
                            ? partyId.equals(order.publisherId()) : partyId.equals(order.riderId()))
                    .count();
        }

        /** 与 jOOQ 侧同谓词：租户 + 来源 + 仍占着来源单（{@link ErrandOrderState#occupiesSource()}），主键降序取第一张。 */
        @Override
        public synchronized java.util.Optional<ErrandOrder> findActiveBySource(long tenantId, String sourceKind,
                                                                               PublicId sourceOrderId) {
            return store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> order.source() != null
                            && sourceKind.equals(order.source().kind())
                            && sourceOrderId.equals(order.source().sourceOrderId()))
                    .filter(order -> order.orderState().occupiesSource())
                    .max(Comparator.comparing(ErrandOrder::orderId, BY_ID));
        }

        /** 与 jOOQ 侧同谓词：租户 + 来源，主键降序取第一张（不判状态）。 */
        @Override
        public synchronized java.util.Optional<ErrandOrder> findLatestBySource(long tenantId, String sourceKind,
                                                                              PublicId sourceOrderId) {
            return store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> order.source() != null
                            && sourceKind.equals(order.source().kind())
                            && sourceOrderId.equals(order.source().sourceOrderId()))
                    .max(Comparator.comparing(ErrandOrder::orderId, BY_ID));
        }

        @Override
        public synchronized java.util.Optional<ErrandOrder> findPickedUpBySource(long tenantId, String sourceKind,
                                                                                PublicId sourceOrderId) {
            return store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> order.source() != null && sourceKind.equals(order.source().kind())
                            && sourceOrderId.equals(order.source().sourceOrderId()))
                    .filter(order -> order.pickedUpAt() != null || order.deliveredAt() != null
                            || order.completedAt() != null || order.orderState().pickedUpOrLater())
                    .max(Comparator.comparing(ErrandOrder::orderId, BY_ID));
        }

        /** 与 jOOQ 侧同谓词：总数那一组再叠加三种完成态。 */
        @Override
        public synchronized int countCompletedByParty(long tenantId, PublicId partyId, PartyRole role) {
            return (int) store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> role == PartyRole.PUBLISHER
                            ? partyId.equals(order.publisherId()) : partyId.equals(order.riderId()))
                    .filter(order -> order.orderState().completed())
                    .count();
        }

        @Override
        public synchronized java.util.Optional<ErrandOrder> findUnresolvedRefundBySource(long tenantId,
                String sourceKind, PublicId sourceOrderId) {
            return store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> order.source() != null && sourceKind.equals(order.source().kind())
                            && sourceOrderId.equals(order.source().sourceOrderId()))
                    .filter(order -> order.paymentState() == PaymentState.REFUND_REQUESTED
                            || order.orderState() == ErrandOrderState.CANCELLED && !order.coveredBySource()
                            && !order.sellerAdvance() && order.paidAmount().isGreaterThan(order.refundedAmount()))
                    .max(Comparator.comparing(ErrandOrder::orderId, BY_ID));
        }

        public synchronized List<ErrandOrder> all() {
            return store.values().stream().sorted(Comparator.comparing(ErrandOrder::orderId, BY_ID)).toList();
        }
    }

    /** 库存预约：数量不足直接拒绝，同一 (商品, 订单) 幂等返回首次预约。 */
    public static final class Reservations implements ReservationRepository {

        private final Map<PublicId, Integer> available = new ConcurrentHashMap<>();
        private final Map<PublicId, Map<PublicId, Reservation>> held = new ConcurrentHashMap<>();
        private int reservationIdSequence;

        public synchronized void stock(PublicId listingId, int quantity) {
            available.merge(listingId, quantity, Integer::sum);
        }

        /** 与 jOOQ 侧同语义：已有行原样保留，重放发布不得叠加余量。 */
        @Override
        public synchronized void ensureStock(PublicId listingId, long tenantId, int quantity) {
            available.putIfAbsent(listingId, quantity);
        }

        @Override
        public synchronized int availableStock(PublicId listingId, long tenantId) {
            return available.getOrDefault(listingId, 0);
        }

        @Override
        public synchronized boolean compareAndSetAvailable(PublicId listingId, long tenantId,
                                                           int expectedAvailable, int quantity) {
            return available.replace(listingId, expectedAvailable, quantity);
        }

        @Override
        public synchronized Map<PublicId, Integer> availableStock(long tenantId, List<PublicId> listingIds) {
            Map<PublicId, Integer> result = new LinkedHashMap<>();
            for (PublicId id : listingIds) {
                if (available.containsKey(id)) result.put(id, available.get(id));
            }
            return Map.copyOf(result);
        }

        @Override
        public synchronized int activeReservations(PublicId listingId, long tenantId) {
            return (int) held.getOrDefault(listingId, Map.of()).values().stream()
                    .filter(reservation -> !reservation.consumed()).count();
        }

        @Override
        public synchronized Optional<Reservation> hold(Ticket ticket) {
            Map<PublicId, Reservation> perOrder = held.computeIfAbsent(ticket.listingId(), id -> new LinkedHashMap<>());
            Reservation existing = perOrder.get(ticket.orderId());
            if (existing != null) {
                return Optional.of(existing);
            }
            int stock = available.getOrDefault(ticket.listingId(), 0);
            if (stock < ticket.quantity()) {
                return Optional.empty();
            }
            available.put(ticket.listingId(), stock - ticket.quantity());
            Reservation reservation = new Reservation(PublicId.random(), ticket.listingId(), ticket.orderId(),
                    ticket.quantity(), Instant.parse("2099-01-01T00:00:00Z"), false);
            perOrder.put(ticket.orderId(), reservation);
            return Optional.of(reservation);
        }

        @Override
        public synchronized boolean release(PublicId listingId, PublicId orderId, String reason) {
            Map<PublicId, Reservation> perOrder = held.get(listingId);
            Reservation reservation = perOrder == null ? null : perOrder.get(orderId);
            // 与 jOOQ 侧同语义：只有 ACTIVE 行可释放；已消费（付款后）的预约走 restoreConsumed。
            if (reservation == null || reservation.consumed()) {
                return false;
            }
            perOrder.remove(orderId);
            available.merge(listingId, reservation.quantity(), Integer::sum);
            return true;
        }

        @Override
        public synchronized boolean restoreConsumed(PublicId listingId, PublicId orderId, String reason) {
            Map<PublicId, Reservation> perOrder = held.get(listingId);
            Reservation reservation = perOrder == null ? null : perOrder.get(orderId);
            if (reservation == null || !reservation.consumed()) {
                return false;
            }
            perOrder.remove(orderId);
            available.merge(listingId, reservation.quantity(), Integer::sum);
            return true;
        }

        @Override
        public synchronized boolean consume(PublicId listingId, PublicId orderId) {
            Map<PublicId, Reservation> perOrder = held.get(listingId);
            Reservation reservation = perOrder == null ? null : perOrder.get(orderId);
            if (reservation == null || reservation.consumed()) {
                return false;
            }
            perOrder.put(orderId, new Reservation(reservation.reservationId(), listingId, orderId,
                    reservation.quantity(), reservation.expiresAt(), true));
            return true;
        }

        @Override
        public synchronized Optional<Reservation> find(PublicId listingId, PublicId orderId) {
            Map<PublicId, Reservation> perOrder = held.get(listingId);
            return perOrder == null ? Optional.empty() : Optional.ofNullable(perOrder.get(orderId));
        }

        public synchronized int available(PublicId listingId) {
            return available.getOrDefault(listingId, 0);
        }
    }

    /** 结算命令端口：以 {@code businessEventId} 为唯一键去重，与资金账本的唯一索引行为一致。 */
    public static final class Settlements implements SettlementCommandPort {

        private final Map<String, SettlementCommand> accepted = new ConcurrentHashMap<>();
        private final List<SettlementCommand> submissions = Collections.synchronizedList(new ArrayList<>());
        private final Set<String> rejected = ConcurrentHashMap.newKeySet();
        private final Map<String, String> queueStates = new ConcurrentHashMap<>();

        public void reject(String businessEventId) {
            rejected.add(businessEventId);
        }

        /** 解除拒绝，用于验证"资金上下文恢复后按同一幂等键重投只成功一次"。 */
        public void allow(String businessEventId) {
            rejected.remove(businessEventId);
        }

        @Override
        public synchronized Outcome submit(SettlementCommand command) {
            submissions.add(command);
            SettlementCommand existing = accepted.get(command.businessEventId());
            if (existing != null && !command.hasSameSettlementPayloadAs(existing)) {
                throw com.feige.v2.kernel.error.ErrorCode.IDEMPOTENT_KEY_REUSED.of(
                        "结算幂等键被不同资金载荷复用: " + command.businessEventId());
            }
            if (existing == null && rejected.contains(command.businessEventId())) {
                return Outcome.REJECTED;
            }
            if (existing != null && !rejected.contains(command.businessEventId())) {
                return Outcome.DUPLICATE;
            }
            rejected.remove(command.businessEventId());
            accepted.put(command.businessEventId(), command);
            queueStates.put(command.businessEventId(), "PENDING");
            return Outcome.ACCEPTED;
        }

        @Override
        public synchronized List<SettlementCommand> claimPending(String workerId, int batch) {
            java.util.Set<String> seenAggregates = new java.util.HashSet<>();
            return accepted.values().stream()
                    .filter(command -> "PENDING".equals(queueStates.get(command.businessEventId())))
                    .sorted(Comparator.comparing(SettlementCommand::requestedAt)
                            .thenComparing(SettlementCommand::businessEventId))
                    .filter(command -> seenAggregates.add(
                            command.tenantId() + ":" + command.aggregateId().value()))
                    .limit(batch)
                    .toList();
        }

        @Override
        public synchronized boolean releaseClaim(String workerId, String businessEventId) {
            return true;
        }

        @Override
        public synchronized boolean markApplied(String businessEventId) {
            return queueStates.replace(businessEventId, "PENDING", "APPLIED");
        }

        @Override
        public synchronized boolean markRejected(String businessEventId, String reason) {
            boolean rejectedNow = queueStates.replace(businessEventId, "PENDING", "REJECTED");
            if (rejectedNow) {
                // submit 对已入队且被 worker 拒绝的命令按生产端口语义复位重排，而不是同步返回 REJECTED。
                rejected.add(businessEventId);
            }
            return rejectedNow;
        }

        public String queueState(String businessEventId) {
            return queueStates.get(businessEventId);
        }

        public List<SettlementCommand> submissions() {
            return List.copyOf(submissions);
        }

        public Collection<SettlementCommand> accepted() {
            return Map.copyOf(accepted).values();
        }

        public List<SettlementCommand> acceptedOf(SettlementCommand.SettlementKind kind) {
            return accepted.values().stream().filter(command -> command.kind() == kind).toList();
        }

        public int submissionCount(SettlementCommand.SettlementKind kind) {
            return (int) submissions.stream().filter(command -> command.kind() == kind).count();
        }
    }

    /** 支付事实：只有登记过的事实才可被消费，未登记的支付通知一律当作伪造。 */
    public static final class Payments implements PaymentQueryPort {

        private final Map<PublicId, PaymentFacts> facts = new ConcurrentHashMap<>();
        private final Map<String, PublicId> settlementAccounts = new ConcurrentHashMap<>();
        private final java.util.Set<String> liveSecondhand = ConcurrentHashMap.newKeySet();

        public void markLiveSecondhand(long tenantId, PublicId orderId) {
            liveSecondhand.add(tenantId + ":" + orderId.value());
        }

        public boolean hasLiveSecondhandPayment(long tenantId, PublicId orderId) {
            return liveSecondhand.contains(tenantId + ":" + orderId.value());
        }

        public PaymentFacts recordPayment(PublicId paymentId, PublicId orderId, long tenantId, Money amount,
                                          PublicId payerAccountId, PublicId holdingAccountId, Instant at) {
            // 旧签名兼容入口：既有测试都是二手交易链路，默认 SECONDHAND。
            return recordPayment(paymentId, orderId, tenantId, amount, payerAccountId, holdingAccountId, at,
                    com.feige.v2.contracts.money.PaymentBizType.SECONDHAND);
        }

        public PaymentFacts recordPayment(PublicId paymentId, PublicId orderId, long tenantId, Money amount,
                                          PublicId payerAccountId, PublicId holdingAccountId, Instant at,
                                          com.feige.v2.contracts.money.PaymentBizType bizType) {
            PaymentFacts recorded = new PaymentFacts(paymentId, orderId, tenantId, amount, payerAccountId,
                    holdingAccountId, at, "wx-" + paymentId.value(), bizType);
            facts.put(paymentId, recorded);
            return recorded;
        }

        @Override
        public Optional<PaymentFacts> findPayment(PublicId paymentId) {
            return Optional.ofNullable(facts.get(paymentId));
        }

        @Override
        public PublicId settlementAccountOf(long tenantId, PublicId userId) {
            // 复核路径只认钱包科目、CNY（与生产 JooqPaymentQuery 同口径）。
            return accountOf(tenantId, userId, SettlementPurpose.WALLET, Money.CNY);
        }

        @Override
        public PublicId ensureSettlementAccount(long tenantId, PublicId userId, SettlementPurpose purpose,
                                                String currency) {
            return accountOf(tenantId, userId, purpose, currency);
        }

        /**
         * 键含用途与币种：收益账户与钱包账户是两个不同的账户（P2-32 分账），
         * 且同一 (kind, owner, currency) 在库里唯一—— fake 必须同键同账户。
         */
        private PublicId accountOf(long tenantId, PublicId userId, SettlementPurpose purpose, String currency) {
            return settlementAccounts.computeIfAbsent(
                    tenantId + ":" + userId.value() + ":" + purpose.name() + ":" + currency,
                    key -> PublicId.random());
        }

        public void bindAccount(long tenantId, PublicId userId, PublicId accountId) {
            settlementAccounts.put(
                    tenantId + ":" + userId.value() + ":" + SettlementPurpose.WALLET.name() + ":" + Money.CNY,
                    accountId);
        }
    }

    /** 骑手资质：默认合格，测试显式改变判定，用来验证接单与入账两处校验。 */
    public static final class Riders implements RiderEligibilityPort {

        private final Map<PublicId, RiderEligibility.Decision> decisions = new ConcurrentHashMap<>();
        private final int riderTier;
        private final int maxDistanceMeters;

        public Riders(int riderTier, int maxDistanceMeters) {
            this.riderTier = riderTier;
            this.maxDistanceMeters = maxDistanceMeters;
        }

        public void decide(PublicId riderId, RiderEligibility.Decision decision) {
            decisions.put(riderId, decision);
        }

        /** 内存台架无并发，行锁无语义（生产实现 JooqRiderEligibility 真取 FOR UPDATE）。 */
        @Override
        public void lockForAccept(PublicId riderId) {
            // no-op：无行级锁的台架
        }

        @Override
        public RiderEligibility evaluate(Request request) {
            RiderEligibility.Decision decision = decisions.getOrDefault(request.riderId(),
                    RiderEligibility.Decision.ELIGIBLE);
            return new RiderEligibility(request.riderId(), request.orderId(), request.tenantId(), request.campusId(),
                    riderTier, request.requiredTier(), request.distanceMeters(), maxDistanceMeters,
                    request.serviceWindowStart(), request.serviceWindowEnd(), request.serviceAt(),
                    request.serviceAt(), decision, decision == RiderEligibility.Decision.ELIGIBLE
                    ? null : "测试注入的资质判定");
        }

        /** 与订单无关的状态核验：沿用同一份注入判定，配额给一个够用的常数。 */
        @Override
        public RiderStanding evaluateStanding(StandingRequest request) {
            RiderEligibility.Decision decision = decisions.getOrDefault(request.riderId(),
                    RiderEligibility.Decision.ELIGIBLE);
            return new RiderStanding(request.riderId(), request.tenantId(), true, decision, riderTier,
                    null, null, true, request.acceptedCountToday(), 10, maxDistanceMeters,
                    null, null, null,
                    decision == RiderEligibility.Decision.ELIGIBLE ? null : "测试注入的资质判定",
                    request.serviceAt());
        }
    }

    public static final class Notifications implements NotificationPort {

        private final List<Notice> sent = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void notify(Notice notice) {
            sent.add(notice);
        }

        public List<Notice> all() {
            return List.copyOf(sent);
        }

        public List<Notice> sent() {
            return List.copyOf(sent);
        }

        public List<String> templates() {
            return sent.stream().map(Notice::templateKey).collect(Collectors.toList());
        }
    }

    public static final class Idempotency implements IdempotentCommandRepository {

        private final Map<String, Claim> claims = new ConcurrentHashMap<>();

        @Override
        public Optional<Claim> lookup(String scopedKey) {
            return Optional.ofNullable(claims.get(scopedKey));
        }

        @Override
        public boolean tryClaim(Claim claim) {
            return claims.putIfAbsent(claim.scopedKey(), claim) == null;
        }

        @Override
        public void complete(String scopedKey, PublicId resultId, Instant completedAt) {
            claims.computeIfPresent(scopedKey, (key, claim) -> new Claim(key, claim.actorId(), claim.tenantId(),
                    claim.action(), resultId, claim.claimedAt(), completedAt, claim.requestFingerprint()));
        }

        @Override
        public void abandon(String scopedKey) {
            claims.remove(scopedKey);
        }

        public int size() {
            return claims.size();
        }
    }

    public static final class Events implements DomainEventPublisher {

        private final List<DomainEventEnvelope<?>> published = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void publish(DomainEventEnvelope<?> event) {
            published.add(event);
        }

        public List<DomainEventEnvelope<?>> all() {
            return List.copyOf(published);
        }

        public List<DomainEventEnvelope<?>> ofKind(EventKind kind) {
            return published.stream()
                    .filter(event -> event.eventType().equals(kind.eventType()))
                    .toList();
        }

        public int countOf(EventKind kind) {
            return ofKind(kind).size();
        }
    }

    public static final class Audit implements AuditTrailPort {

        private final List<StateMove> moves = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void record(StateMove move) {
            moves.add(move);
        }

        public List<StateMove> all() {
            return List.copyOf(moves);
        }

        public List<StateMove> withAction(String action) {
            return moves.stream().filter(move -> move.action().equals(action)).toList();
        }

        public List<StateMove> forAggregate(PublicId aggregateId) {
            return moves.stream().filter(move -> move.aggregateId().equals(aggregateId)).toList();
        }
    }

    /** 确定性标识与订单号生成，便于断言幂等键与事件 ID 稳定。 */
    public static final class Identifiers implements OrderNumberGenerator {

        private static final long BASE_MILLIS = 1_800_000_000_000L;

        private long sequence;

        @Override
        public synchronized String nextOrderNo(long tenantId, Channel channel, Instant at) {
            return (channel == Channel.SECONDHAND ? "SH" : "ER") + "-" + tenantId + "-" + (++sequence);
        }

        @Override
        public synchronized PublicId nextPublicId() {
            return PublicId.random(BASE_MILLIS + ++sequence, new SecureRandom());
        }
    }

    /**
     * 证据媒体事实：可编程的 {@link ErrandEvidenceMediaPort} 替身。
     *
     * <p>测试用 {@link #publish} 登记媒体事实（同租户/上传人/审核通过/未删除/未隔离逐项可配），
     * 未登记的媒体在 {@code requireUsableEvidence} 一律 {@code MEDIA_REJECTED}——
     * 与真实 media_object 直读同语义：读不到行就是"媒体不存在或不属于当前租户"。
     */
    public static final class EvidenceMedia implements com.feige.v2.commerce.port.ErrandEvidenceMediaPort {

        private record Row(long tenantId, PublicId ownerId, String sha256, boolean moderationApproved,
                           boolean deleted, boolean moderationRejected) {
        }

        private final Map<PublicId, Row> store = new ConcurrentHashMap<>();

        /** 测试夹具：登记一条可用的媒体事实（审核通过、未删除、未隔离）。 */
        public synchronized void publish(long tenantId, PublicId mediaId, PublicId ownerId, String sha256) {
            store.put(mediaId, new Row(tenantId, ownerId, sha256, true, false, false));
        }

        /** 测试夹具：登记一条任意形状的媒体事实（可注入"未审核/已删除"等拒绝路径）。 */
        public synchronized void publish(long tenantId, PublicId mediaId, PublicId ownerId, String sha256,
                                         boolean moderationApproved, boolean deleted) {
            store.put(mediaId, new Row(tenantId, ownerId, sha256, moderationApproved, deleted, false));
        }

        /** 测试夹具：登记一条审核被拒的媒体事实（ER-4：证据回写应落 REJECTED）。 */
        public synchronized void publishRejected(long tenantId, PublicId mediaId, PublicId ownerId,
                                                 String sha256) {
            store.put(mediaId, new Row(tenantId, ownerId, sha256, false, false, true));
        }

        /** 测试夹具：把已登记的媒体事实改成"审核通过"（模拟审核后台出结论）。 */
        public synchronized void approve(PublicId mediaId) {
            Row row = store.get(mediaId);
            if (row != null) {
                store.put(mediaId, new Row(row.tenantId(), row.ownerId(), row.sha256(), true, row.deleted(),
                        false));
            }
        }

        /** 测试夹具：把已登记的媒体事实改成"审核拒绝"。 */
        public synchronized void reject(PublicId mediaId) {
            Row row = store.get(mediaId);
            if (row != null) {
                store.put(mediaId, new Row(row.tenantId(), row.ownerId(), row.sha256(), false, row.deleted(),
                        true));
            }
        }

        @Override
        public synchronized MediaFacts requireUsableEvidence(long tenantId, PublicId mediaId, PublicId uploaderId) {
            Row row = store.get(mediaId);
            if (row == null || row.tenantId() != tenantId) {
                throw ErrorCode.MEDIA_REJECTED.of("媒体对象不存在或不属于当前租户: " + mediaId.value());
            }
            if (!row.ownerId().equals(uploaderId) || !row.moderationApproved() || row.deleted()) {
                throw ErrorCode.MEDIA_REJECTED.of("媒体不能作为跑腿证据: " + mediaId.value());
            }
            return new MediaFacts(mediaId, row.ownerId(), row.sha256(), true, false, false);
        }

        @Override
        public synchronized Optional<MediaFacts> findFacts(long tenantId, PublicId mediaId) {
            Row row = store.get(mediaId);
            if (row == null || row.tenantId() != tenantId) {
                return Optional.empty();
            }
            return Optional.of(new MediaFacts(mediaId, row.ownerId(), row.sha256(), row.moderationApproved(),
                    row.deleted(), row.moderationRejected()));
        }
    }

    /** 阶段证据仓储：语义对齐 jOOQ 侧——租户隔离、(order,media) 唯一、全表判媒体复用。 */
    public static final class ErrandEvidence implements com.feige.v2.commerce.port.ErrandEvidenceRepository {

        private final Map<PublicId, com.feige.v2.commerce.domain.errand.ErrandEvidence> store =
                new ConcurrentHashMap<>();

        @Override
        public synchronized boolean insert(com.feige.v2.commerce.domain.errand.ErrandEvidence evidence) {
            return store.putIfAbsent(evidence.id(), evidence) == null;
        }

        /**
         * 与 jOOQ 侧同语义：{@code version = 现存版本 + 1} 才写得进去，否则抛
         * {@code OPTIMISTIC_LOCK_CONFLICT}（行不存在同判）。
         *
         * <p>此前这里是无条件 {@code put}——版本对不上也照样覆盖。那让"调用方忘了递增版本"
         * 这类缺陷在应用服务层测试里完全不可见（保留期收窄的 CAS 跳过分支从来没被覆盖过）。
         * 唯一调用点是 {@code ErrandEvidenceService#restrictExpiredEvidence}，所以收紧不会
         * 影响别的用例，只会让"版本没涨"的写入立刻失败。
         */
        @Override
        public synchronized com.feige.v2.commerce.domain.errand.ErrandEvidence update(
                com.feige.v2.commerce.domain.errand.ErrandEvidence evidence) {
            com.feige.v2.commerce.domain.errand.ErrandEvidence current = store.get(evidence.id());
            if (current == null || current.tenantId() != evidence.tenantId()
                    || current.version() != evidence.version() - 1) {
                throw com.feige.v2.kernel.error.ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(
                        "证据 " + evidence.id() + " 已被并发修改，请重读后重试");
            }
            store.put(evidence.id(), evidence);
            return evidence;
        }

        @Override
        public synchronized Optional<com.feige.v2.commerce.domain.errand.ErrandEvidence> findById(long tenantId,
                                                                                                  PublicId evidenceId) {
            return Optional.ofNullable(store.get(evidenceId))
                    .filter(evidence -> evidence.tenantId() == tenantId);
        }

        @Override
        public synchronized Optional<com.feige.v2.commerce.domain.errand.ErrandEvidence> findByMedia(long tenantId,
                                                                                                     PublicId orderId,
                                                                                                     PublicId mediaId) {
            return store.values().stream()
                    .filter(evidence -> evidence.tenantId() == tenantId && evidence.orderId().equals(orderId)
                            && evidence.mediaId().equals(mediaId))
                    .findFirst();
        }

        /** 与 jOOQ 同口径：全表判（跨订单/跨租户复用都算已复用）。 */
        @Override
        public synchronized boolean existsForMedia(PublicId mediaId) {
            return store.values().stream().anyMatch(evidence -> evidence.mediaId().equals(mediaId));
        }

        @Override
        public synchronized List<com.feige.v2.commerce.domain.errand.ErrandEvidence> findByOrder(long tenantId,
                                                                                                  PublicId orderId,
                com.feige.v2.commerce.domain.errand.ErrandEvidenceStage stage) {
            return store.values().stream()
                    .filter(evidence -> evidence.tenantId() == tenantId && evidence.orderId().equals(orderId))
                    .filter(evidence -> stage == null || evidence.stage() == stage)
                    .sorted(Comparator.comparing(
                            com.feige.v2.commerce.domain.errand.ErrandEvidence::id, BY_ID))
                    .toList();
        }

        @Override
        public synchronized int countAccepted(long tenantId, PublicId orderId,
                com.feige.v2.commerce.domain.errand.ErrandEvidenceStage stage, PublicId riderId) {
            return (int) findByOrder(tenantId, orderId, stage).stream()
                    .filter(evidence -> evidence.uploadedBy().equals(riderId))
                    .filter(evidence -> evidence.status()
                            == com.feige.v2.commerce.domain.errand.ErrandEvidenceStatus.ACCEPTED)
                    .count();
        }

        @Override
        public synchronized int countPendingOrAccepted(long tenantId, PublicId orderId,
                com.feige.v2.commerce.domain.errand.ErrandEvidenceStage stage, PublicId riderId) {
            return (int) findByOrder(tenantId, orderId, stage).stream()
                    .filter(evidence -> evidence.uploadedBy().equals(riderId))
                    .filter(evidence -> evidence.status()
                            == com.feige.v2.commerce.domain.errand.ErrandEvidenceStatus.PENDING
                            || evidence.status()
                                    == com.feige.v2.commerce.domain.errand.ErrandEvidenceStatus.ACCEPTED)
                    .count();
        }

        @Override
        public synchronized CursorPage<com.feige.v2.commerce.domain.errand.ErrandEvidence> scanByReviewStatus(
                long tenantId, com.feige.v2.commerce.domain.errand.ErrandEvidenceStage stage, String reviewStatus,
                String cursor, int limit) {
            List<com.feige.v2.commerce.domain.errand.ErrandEvidence> matched = store.values().stream()
                    .filter(evidence -> evidence.tenantId() == tenantId && evidence.stage() == stage
                            && evidence.status().name().equals(reviewStatus))
                    .sorted(Comparator.comparing(
                            com.feige.v2.commerce.domain.errand.ErrandEvidence::id, BY_ID))
                    .toList();
            return page(matched,
                    com.feige.v2.commerce.domain.errand.ErrandEvidence::id, cursor, limit);
        }

        /**
         * 保留期收口输入侧（P2-34）：与 jOOQ 侧同口径——{@code visibility = PARTICIPANTS}
         * 且 {@code expires_at} 非空且已到，按 {@code expiresAt} 升序。跨租户（无 tenant 谓词）。
         *
         * <p>谓词写全三条件而不是复用领域方法 {@code expiredAt}：替身要独立镜像 SQL 语义，
         * 否则领域谓词写错时替身跟着一起错，用例反而全绿。
         */
        @Override
        public synchronized List<com.feige.v2.commerce.domain.errand.ErrandEvidence> scanExpiredParticipants(
                Instant now, int limit) {
            return store.values().stream()
                    .filter(item -> com.feige.v2.commerce.domain.errand.ErrandEvidence.VISIBILITY_PARTICIPANTS
                            .equals(item.visibility()))
                    .filter(item -> item.expiresAt() != null && !now.isBefore(item.expiresAt()))
                    .sorted(Comparator.comparing(
                            com.feige.v2.commerce.domain.errand.ErrandEvidence::expiresAt))
                    .limit(limit)
                    .toList();
        }

        public synchronized List<com.feige.v2.commerce.domain.errand.ErrandEvidence> all() {
            return store.values().stream()
                    .sorted(Comparator.comparing(
                            com.feige.v2.commerce.domain.errand.ErrandEvidence::id, BY_ID))
                    .toList();
        }

        /**
         * 审核回写输入侧（ER-4）：与 jOOQ 侧同口径——{@code review_status = PENDING}，
         * 按 {@code createdAt} 升序（先提交的先回写），跨租户（无 tenant 谓词）。
         */
        @Override
        public synchronized List<com.feige.v2.commerce.domain.errand.ErrandEvidence> scanPending(int limit) {
            return store.values().stream()
                    .filter(item -> item.status()
                            == com.feige.v2.commerce.domain.errand.ErrandEvidenceStatus.PENDING)
                    .sorted(Comparator.comparing(
                                    com.feige.v2.commerce.domain.errand.ErrandEvidence::createdAt)
                            .thenComparing(com.feige.v2.commerce.domain.errand.ErrandEvidence::id, BY_ID))
                    .limit(limit)
                    .toList();
        }
    }

    /** 定位轨迹仓储：一单一行（PK order_id），写入全走 version CAS，与 jOOQ 侧同语义。 */
    public static final class ErrandLocations implements com.feige.v2.commerce.port.ErrandLocationRepository {

        private final Map<PublicId, com.feige.v2.commerce.domain.errand.ErrandLocationTrack> store =
                new ConcurrentHashMap<>();

        @Override
        public synchronized boolean insert(com.feige.v2.commerce.domain.errand.ErrandLocationTrack track) {
            return store.putIfAbsent(track.orderId(), track) == null;
        }

        @Override
        public synchronized boolean compareAndSet(com.feige.v2.commerce.domain.errand.ErrandLocationTrack next,
                                                  long expectVersion) {
            com.feige.v2.commerce.domain.errand.ErrandLocationTrack current = store.get(next.orderId());
            if (current == null || current.version() != expectVersion) {
                return false;
            }
            store.put(next.orderId(), next);
            return true;
        }

        /** 中转交接改挂骑手：与 jOOQ 侧同口径——order_id + tenant_id + version 三命中才推进。 */
        @Override
        public synchronized boolean transferRider(com.feige.v2.commerce.domain.errand.ErrandLocationTrack next,
                                                  long expectVersion) {
            com.feige.v2.commerce.domain.errand.ErrandLocationTrack current = store.get(next.orderId());
            if (current == null || current.tenantId() != next.tenantId() || current.version() != expectVersion) {
                return false;
            }
            store.put(next.orderId(), next);
            return true;
        }

        @Override
        public synchronized Optional<com.feige.v2.commerce.domain.errand.ErrandLocationTrack> find(long tenantId,
                                                                                                   PublicId orderId) {
            return Optional.ofNullable(store.get(orderId))
                    .filter(track -> track.tenantId() == tenantId);
        }

        @Override
        public synchronized CursorPage<com.feige.v2.commerce.domain.errand.ErrandLocationTrack> findExpiredBefore(
                Instant threshold, String cursor, int limit) {
            return page(store.values().stream()
                    .filter(track -> track.firstPoint() != null
                            && !track.retentionExpiresAt().isAfter(threshold))
                    .toList(), com.feige.v2.commerce.domain.errand.ErrandLocationTrack::orderId, cursor, limit);
        }

        @Override
        public synchronized CursorPage<com.feige.v2.commerce.domain.errand.ErrandLocationTrack> findStaleBefore(
                Instant lastReportBefore, String cursor, int limit) {
            return page(store.values().stream()
                    .filter(track -> track.status()
                            == com.feige.v2.commerce.domain.errand.ErrandLocationStatus.ACTIVE)
                    .filter(track -> track.lastReportAt() != null
                            && !track.lastReportAt().isAfter(lastReportBefore))
                    .toList(), com.feige.v2.commerce.domain.errand.ErrandLocationTrack::orderId, cursor, limit);
        }

        /** 匿名化：只清坐标（首末点置 null），状态事实保留；CAS 防覆盖并发推进。 */
        @Override
        public synchronized boolean eraseCoordinates(long tenantId, PublicId orderId, long expectVersion) {
            com.feige.v2.commerce.domain.errand.ErrandLocationTrack current = store.get(orderId);
            if (current == null || current.tenantId() != tenantId || current.version() != expectVersion) {
                return false;
            }
            store.put(orderId, new com.feige.v2.commerce.domain.errand.ErrandLocationTrack(orderId,
                    current.tenantId(), current.riderId(), current.consentVersion(),
                    current.consentTextVersion(), current.consentedAt(), null, null, current.status(),
                    current.anomalyReason(), current.lastReportAt(), current.retentionExpiresAt(),
                    expectVersion + 1));
            return true;
        }

        /** 整行删除（骑手放弃接单，P2-31）：与 jOOQ 侧同口径——按 order_id 删，租户不符即无操作。 */
        @Override
        public synchronized boolean deleteByOrder(long tenantId, PublicId orderId) {
            com.feige.v2.commerce.domain.errand.ErrandLocationTrack current = store.get(orderId);
            if (current == null || current.tenantId() != tenantId) {
                return false;
            }
            store.remove(orderId);
            return true;
        }
    }

    /** 收货码仓储：一单一行，错误计数/重置全走条件更新（attempts+version 同时命中才推进）。 */
    public static final class ErrandReceiptCodes
            implements com.feige.v2.commerce.port.ErrandReceiptCodeRepository {

        private final Map<PublicId, ReceiptCode> store = new ConcurrentHashMap<>();

        @Override
        public synchronized boolean insert(ReceiptCode code) {
            return store.putIfAbsent(code.orderId(), code) == null;
        }

        @Override
        public Optional<Status> status(long tenantId, PublicId orderId) {
            return find(tenantId, orderId).map(row -> new Status(row.attempts(), row.maxAttempts(),
                    row.lockedUntil(), row.resetCount()));
        }

        @Override
        public synchronized Optional<ReceiptCode> find(long tenantId, PublicId orderId) {
            return Optional.ofNullable(store.get(orderId)).filter(code -> code.tenantId() == tenantId);
        }

        @Override
        public synchronized boolean exists(long tenantId, PublicId orderId) {
            return find(tenantId, orderId).isPresent();
        }

        @Override
        public synchronized boolean recordFailedAttempt(long tenantId, PublicId orderId, int expectedAttempts,
                                                        Instant at, Instant lockedUntil, long expectVersion) {
            ReceiptCode current = store.get(orderId);
            if (current == null || current.tenantId() != tenantId
                    || current.attempts() != expectedAttempts || current.version() != expectVersion) {
                return false;
            }
            // 与 JooqErrandReceiptCodeRepository 同口径：本次触顶锁定即清零计数（P2-25），
            // 锁定期满后是一整轮新机会，而不是「解锁即再锁」。
            int nextAttempts = lockedUntil == null ? expectedAttempts + 1 : 0;
            store.put(orderId, new ReceiptCode(orderId, tenantId, current.hash(), current.saltVersion(),
                    current.displayCiphertext(), current.maxAttempts(), nextAttempts, lockedUntil,
                    current.resetCount(), at, current.generatedAt(), expectVersion + 1));
            return true;
        }

        @Override
        public synchronized boolean markVerified(long tenantId, PublicId orderId, int expectedAttempts, Instant at,
                                                 long expectVersion) {
            ReceiptCode current = store.get(orderId);
            if (current == null || current.tenantId() != tenantId
                    || current.attempts() != expectedAttempts || current.version() != expectVersion) {
                return false;
            }
            store.put(orderId, new ReceiptCode(orderId, tenantId, current.hash(), current.saltVersion(),
                    current.displayCiphertext(), current.maxAttempts(), current.attempts(),
                    current.lockedUntil(), current.resetCount(), at, current.generatedAt(),
                    expectVersion + 1));
            return true;
        }

        @Override
        public synchronized boolean reset(long tenantId, PublicId orderId, String nextHash, String saltVersion, byte[] displayCiphertext,
                                          int maxAttempts, Instant at, long expectVersion) {
            ReceiptCode current = store.get(orderId);
            if (current == null || current.tenantId() != tenantId || current.version() != expectVersion) {
                return false;
            }
            store.put(orderId, new ReceiptCode(orderId, tenantId, nextHash, saltVersion,
                    displayCiphertext, maxAttempts, 0, null, current.resetCount() + 1, null, at,
                    expectVersion + 1));
            return true;
        }

        public synchronized Optional<ReceiptCode> peek(PublicId orderId) {
            return Optional.ofNullable(store.get(orderId));
        }
    }

    /** 争议/售后明细仓储：(orderId, kind) 唯一一行，裁决更新走 version CAS。 */
    public static final class ErrandDisputes implements com.feige.v2.commerce.port.ErrandDisputeRepository {

        private record Row(com.feige.v2.commerce.domain.errand.ErrandOrder.Dispute dispute, long tenantId,
                           PublicId orderId, String kind, PublicId resolvedBy, long version) {
        }

        private final Map<String, Row> store = new ConcurrentHashMap<>();

        @Override
        public synchronized boolean insert(com.feige.v2.commerce.domain.errand.ErrandOrder.Dispute dispute,
                                           PublicId orderId, long tenantId, String kind) {
            return store.putIfAbsent(key(orderId, kind),
                    new Row(dispute, tenantId, orderId, kind, null, 1L)) == null;
        }

        @Override
        public synchronized boolean update(com.feige.v2.commerce.domain.errand.ErrandOrder.Dispute dispute,
                                           PublicId orderId, long tenantId, String kind, PublicId resolvedBy) {
            // 与生产适配器同一互斥条件：只有打开中的争议可被裁决，并发裁决只有一个命中。
            Row current = store.get(key(orderId, kind));
            if (current == null || current.tenantId() != tenantId
                    || current.dispute().status() != com.feige.v2.commerce.domain.errand.ErrandDisputeStatus.OPEN) {
                return false;
            }
            store.put(key(orderId, kind), new Row(dispute, tenantId, orderId, kind, resolvedBy,
                    current.version() + 1));
            return true;
        }

        @Override
        public synchronized Optional<com.feige.v2.commerce.domain.errand.ErrandOrder.Dispute> find(long tenantId,
                                                                                                   PublicId orderId,
                                                                                                   String kind) {
            Row row = store.get(key(orderId, kind));
            return row == null || row.tenantId() != tenantId
                    ? Optional.empty() : Optional.of(row.dispute());
        }

        @Override
        public synchronized Optional<DisputeDetail> findDetail(long tenantId, PublicId orderId, String kind) {
            Row row = store.get(key(orderId, kind));
            if (row == null || row.tenantId() != tenantId) {
                return Optional.empty();
            }
            return Optional.of(new DisputeDetail(row.dispute(), row.kind(), row.resolvedBy()));
        }

        /** 与 jOOQ 侧同谓词：租户 + opened_by 的一次 count（含已结）。 */
        @Override
        public synchronized int countOpenedBy(long tenantId, PublicId openedBy) {
            return (int) store.values().stream()
                    .filter(row -> row.tenantId() == tenantId)
                    .filter(row -> openedBy.equals(row.dispute().openedBy()))
                    .count();
        }

        public synchronized int size() {
            return store.size();
        }

        private static String key(PublicId orderId, String kind) {
            return orderId.value() + '/' + kind;
        }
    }

    /** 手机号展示窗口仓储：upsert 语义与 jOOQ 侧一致——已有行原样保留（首窗不因重放被推后）。 */
    public static final class ErrandPhoneWindows
            implements com.feige.v2.commerce.port.ErrandPhoneWindowRepository {

        private final Map<PublicId, Window> store = new ConcurrentHashMap<>();

        @Override
        public synchronized boolean upsert(Window window) {
            return store.putIfAbsent(window.orderId(), window) == null;
        }

        @Override
        public synchronized Optional<Window> find(long tenantId, PublicId orderId) {
            return Optional.ofNullable(store.get(orderId)).filter(window -> window.tenantId() == tenantId);
        }
    }

    /**
     * SLA 救援任务替身：{@code insert} 复刻真实侧 {@code uk_sla_task_dedupe} 的
     * "(tenant_id, order_id, kind) 唯一键冲突 ⇒ false"，使服务层的 find-existing 兜底分支
     * 真的会被走到（无条件 put 会让"重复告警不重复建任务"这条断言变成摆设）。
     */
    public static final class ErrandSlaTasks
            implements com.feige.v2.commerce.port.ErrandSlaTaskRepository {

        private final Map<String, SlaTaskRow> store = new ConcurrentHashMap<>();

        @Override
        public java.util.List<SlaTaskRow> openForOrders(long tenantId, java.util.List<PublicId> orderIds) {
            return store.values().stream().filter(row -> row.tenantId() == tenantId
                    && row.status() == SlaTaskStatus.OPEN && orderIds.contains(row.orderId())).toList();
        }

        @Override
        public synchronized boolean insert(SlaTaskRow row) {
            if (findByDedupe(row.tenantId(), row.orderId(), row.kind()).filter(task -> task.status() == SlaTaskStatus.OPEN).isPresent()) return false;
            return store.putIfAbsent(row.id().value(), row) == null;
        }

        @Override
        public synchronized boolean compareAndSet(SlaTaskRow next, long expectRowVersion) {
            SlaTaskRow current = store.get(next.id().value());
            if (current == null || current.rowVersion() != expectRowVersion) {
                return false;
            }
            store.put(next.id().value(), next);
            return true;
        }

        @Override
        public Optional<SlaTaskRow> findSummary(long tenantId, PublicId id) {
            return find(tenantId, id).map(SlaTaskRow::withoutResult);
        }

        @Override
        public synchronized Optional<SlaTaskRow> find(long tenantId, PublicId id) {
            return Optional.ofNullable(store.get(id.value())).filter(row -> row.tenantId() == tenantId);
        }

        @Override
        public synchronized Optional<SlaTaskRow> findByDedupe(long tenantId, PublicId orderId,
                                                             com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind kind) {
            return store.values().stream().filter(row -> row.tenantId() == tenantId && row.orderId().equals(orderId)
                    && row.kind() == kind).sorted(Comparator.comparing(row -> row.status() != SlaTaskStatus.OPEN)).findFirst();
        }

        @Override
        public CursorPage<SlaTaskRow> history(SlaTaskRow anchor, PublicId before, int limit, boolean includeResult) {
            var rows = store.values().stream()
                    .filter(row -> row.tenantId() == anchor.tenantId() && row.orderId().equals(anchor.orderId())
                            && row.kind() == anchor.kind())
                    .filter(row -> before == null || row.id().value().compareTo(before.value()) < 0)
                    .sorted(java.util.Comparator.comparing((SlaTaskRow row) -> row.id().value()).reversed())
                    .limit((long) limit + 1).map(row -> includeResult ? row : row.withoutResult()).toList();
            var items = rows.subList(0, Math.min(rows.size(), limit));
            return CursorPage.of(items, rows.size() > limit ? items.getLast().id().value() : null);
        }

        @Override
        public CursorPage<SlaTaskRow> page(long tenantId,
                                                        com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskStatus status,
                                                        com.feige.v2.commerce.domain.errand.ErrandSlaLayer layer,
                                                        com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind kind,
                                                        String cursor, int limit, boolean includeResult) {
            var result = page(tenantId, status, layer, kind, cursor, limit);
            return includeResult ? result : new CursorPage<>(result.items().stream().map(SlaTaskRow::withoutResult).toList(),
                    result.nextCursor(), result.hasMore());
        }

        @Override
        public synchronized CursorPage<SlaTaskRow> page(long tenantId,
                                                        com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskStatus status,
                                                        com.feige.v2.commerce.domain.errand.ErrandSlaLayer layer,
                                                        com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind kind,
                                                        String cursor, int limit) {
            List<SlaTaskRow> rows = store.values().stream()
                    .filter(row -> row.tenantId() == tenantId)
                    .filter(row -> status == null || row.status() == status)
                    .filter(row -> layer == null || row.layer() == layer)
                    .filter(row -> kind == null || row.kind() == kind)
                    .sorted(Comparator.comparing(SlaTaskRow::createdAt).thenComparing(row -> row.id().value()))
                    .toList();
            return CommerceFakes.page(rows, SlaTaskRow::id, cursor, limit);
        }

        public synchronized List<SlaTaskRow> all() {
            return List.copyOf(store.values());
        }

        private static String dedupeKey(long tenantId, PublicId orderId,
                                        com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind kind) {
            return tenantId + "|" + orderId.value() + "|" + kind;
        }
    }

    /**
     * 风险申诉替身：只需要 {@code ErrandSlaTaskService} 构造用的非空实现——
     * 本替身服务于"超时自动开任务"的用例，申诉面不在这里判定。
     */
    public static final class ErrandRiskAppeals
            implements com.feige.v2.commerce.port.ErrandRiskAppealRepository {

        private final Map<String, AppealRow> store = new ConcurrentHashMap<>();

        @Override
        public synchronized boolean insert(AppealRow row) {
            return store.putIfAbsent(row.id().value(), row) == null;
        }

        @Override
        public synchronized boolean compareAndSet(AppealRow next, long expectRowVersion) {
            AppealRow current = store.get(next.id().value());
            if (current == null || current.rowVersion() != expectRowVersion) {
                return false;
            }
            store.put(next.id().value(), next);
            return true;
        }

        @Override
        public synchronized Optional<AppealRow> find(long tenantId, PublicId appealId) {
            return Optional.ofNullable(store.get(appealId.value()))
                    .filter(row -> row.tenantId() == tenantId);
        }

        @Override
        public synchronized Optional<AppealRow> findByOrder(long tenantId, PublicId orderId) {
            return store.values().stream().filter(row -> row.tenantId() == tenantId
                    && row.orderId().equals(orderId)).findFirst();
        }

        @Override
        public List<AppealSummary> summaries(long tenantId, AppealStatus status) {
            return list(tenantId, status).stream().map(row -> new AppealSummary(row.id(), row.orderId(),
                    row.appealedBy(), row.status(), row.resolvedBy(), row.resolvedAt(),
                    row.createdAt(), row.updatedAt(), row.rowVersion())).toList();
        }

        @Override
        public synchronized List<AppealRow> list(long tenantId,
                                                 com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealStatus status) {
            return store.values().stream()
                    .filter(row -> row.tenantId() == tenantId)
                    .filter(row -> status == null || row.status() == status)
                    .toList();
        }
    }

    /**
     * 收货码编解码替身：generate 恒定 "4321"（断言可写死），hash 用可逆标记
     * {@code hash:<code>}，matches 只比对前缀——比 BCrypt 快三个数量级，且能直接构造
     * "错误码计数与锁定"路径（喂一个确定不匹配的四位码即可）。
     */
    public static final class ReceiptCodes implements com.feige.v2.commerce.port.ReceiptCodeCodec {

        private final String deterministic;

        public ReceiptCodes() {
            this("4321");
        }

        public ReceiptCodes(String deterministic) {
            this.deterministic = deterministic;
        }

        @Override
        public String generate() {
            return deterministic;
        }

        @Override
        public String hash(String plainCode) {
            return "hash:" + plainCode;
        }

        @Override
        public boolean matches(String plainCode, String hash) {
            return com.feige.v2.commerce.port.ReceiptCodeCodec.isWellFormed(plainCode)
                    && ("hash:" + plainCode).equals(hash);
        }

        @Override
        public String saltVersion() {
            return "fake-bcrypt-1";
        }
    }

    /**
     * 展示密文替身：{@code enc:<明文>} 的可逆标记（UTF-8 字节落 ReceiptCode.displayCiphertext）。
     * 真实实现是 AES-GCM + AAD 绑订单；替身只服务"发布者能看到原码、他人看不到"的行为断言。
     */
    public static final class DisplayCipher implements
            com.feige.v2.commerce.application.ErrandReceiptCodeService.DisplayCipher {

        private static final String PREFIX = "enc:";

        @Override
        public byte[] encrypt(PublicId orderId, String plain) {
            return (PREFIX + plain).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }

        @Override
        public Optional<String> decrypt(PublicId orderId, byte[] ciphertext) {
            if (ciphertext == null) {
                return Optional.empty();
            }
            String text = new String(ciphertext, java.nio.charset.StandardCharsets.UTF_8);
            return text.startsWith(PREFIX) ? Optional.of(text.substring(PREFIX.length())) : Optional.empty();
        }
    }

    /** 断言辅助：把领域异常摊成错误码，便于按 ErrorCode 穷举断言。 */
    public static ErrorCode codeOf(Throwable throwable) {
        return throwable instanceof com.feige.v2.kernel.error.V2Exception failure ? failure.errorCode()
                : ErrorCode.INTERNAL_ERROR;
    }

    // ------------------------------------------------------------------ 二手互动批次（V65 在途）

    /**
     * "想要"事实假件（V65 批次）：与 {@code JooqSecondhandListingWantRepository} 同语义——
     * (tenant, listing, user) 唯一，重复插入返回 false，取消删行，计数由事实推导。
     */
    public static final class SecondhandListingWants
            implements com.feige.v2.commerce.port.SecondhandListingWantRepository {

        private final Map<String, Instant> store = new ConcurrentHashMap<>();
        private final Map<String, int[]> daily = new ConcurrentHashMap<>();
        private final Map<String, Instant> lastWant = new ConcurrentHashMap<>();

        private static String key(long tenantId, PublicId listingId, PublicId userId) {
            return tenantId + ":" + listingId.value() + ":" + userId.value();
        }

        @Override
        public synchronized com.feige.v2.commerce.port.SecondhandListingWantRepository.Admission reserveWant(
                long tenantId, PublicId listingId, PublicId userId, Instant at,
                boolean unlimited, Integer dailyLimit, int cooldownSeconds) {
            if (store.containsKey(key(tenantId, listingId, userId))) {
                return com.feige.v2.commerce.port.SecondhandListingWantRepository.Admission.ALREADY_WANTED;
            }
            String userKey = tenantId + ":" + userId.value() + ":" + at.atZone(java.time.ZoneOffset.UTC).toLocalDate();
            int used = daily.getOrDefault(userKey, new int[] {0})[0];
            if (!unlimited && used >= dailyLimit) {
                return com.feige.v2.commerce.port.SecondhandListingWantRepository.Admission.DAILY_LIMIT;
            }
            Instant last = lastWant.get(tenantId + ":" + userId.value());
            if (cooldownSeconds > 0 && last != null
                    && java.time.Duration.between(last, at).getSeconds() < cooldownSeconds) {
                return com.feige.v2.commerce.port.SecondhandListingWantRepository.Admission.COOLDOWN;
            }
            daily.put(userKey, new int[] {used + 1});
            lastWant.put(tenantId + ":" + userId.value(), at);
            return com.feige.v2.commerce.port.SecondhandListingWantRepository.Admission.ALLOWED;
        }

        @Override
        public synchronized boolean insertWant(long tenantId, PublicId listingId, PublicId userId, Instant at) {
            return store.putIfAbsent(key(tenantId, listingId, userId), at) == null;
        }

        @Override
        public synchronized boolean deleteWant(long tenantId, PublicId listingId, PublicId userId) {
            return store.remove(key(tenantId, listingId, userId)) != null;
        }

        @Override
        public synchronized boolean existsWant(long tenantId, PublicId listingId, PublicId userId) {
            return store.containsKey(key(tenantId, listingId, userId));
        }

        @Override
        public synchronized long countWant(long tenantId, PublicId listingId) {
            String prefix = tenantId + ":" + listingId.value() + ":";
            return store.keySet().stream().filter(key -> key.startsWith(prefix)).count();
        }

        @Override
        public synchronized java.util.List<PublicId> wantUserIds(long tenantId, PublicId listingId) {
            String prefix = tenantId + ":" + listingId.value() + ":";
            return store.keySet().stream().filter(key -> key.startsWith(prefix))
                    .map(key -> PublicId.parse(key.substring(prefix.length())))
                    .sorted().toList();
        }

        public synchronized int size() {
            return store.size();
        }
    }

    /**
     * 商品留言假件（V65 批次）：与 jOOQ 适配器同语义——读路径固定 PUBLISHED + 租户谓词，
     * 软删的 WHERE 限定 PUBLISHED（对已删留言再删影响 0 行返回 false）。
     */
    public static class SecondhandListingComments
            implements com.feige.v2.commerce.port.SecondhandListingCommentRepository {

        private final Map<PublicId, com.feige.v2.commerce.domain.trade.SecondhandListingComment> store =
                new ConcurrentHashMap<>();

        public synchronized void put(com.feige.v2.commerce.domain.trade.SecondhandListingComment comment) {
            store.put(comment.id(), comment);
        }

        @Override
        public synchronized boolean insert(com.feige.v2.commerce.domain.trade.SecondhandListingComment comment) {
            return store.putIfAbsent(comment.id(), comment) == null;
        }

        @Override
        public synchronized CursorPage<com.feige.v2.commerce.domain.trade.SecondhandListingComment>
                findPageByListing(long tenantId, PublicId listingId, String cursor, int pageSize) {
            return page(store.values().stream()
                    .filter(comment -> comment.tenantId() == tenantId && comment.listingId().equals(listingId))
                    .filter(comment -> comment.state()
                            == com.feige.v2.commerce.domain.trade.SecondhandListingComment.State.PUBLISHED)
                    .toList(), com.feige.v2.commerce.domain.trade.SecondhandListingComment::id, cursor, pageSize);
        }

        @Override
        public synchronized CursorPage<com.feige.v2.commerce.domain.trade.SecondhandListingComment>
                findPublicPageByListing(long tenantId, PublicId listingId, String cursor, int pageSize) {
            return page(store.values().stream()
                    .filter(comment -> comment.tenantId() == tenantId && comment.listingId().equals(listingId))
                    .filter(comment -> comment.state()
                            == com.feige.v2.commerce.domain.trade.SecondhandListingComment.State.PUBLISHED)
                    .filter(comment -> !comment.anonymous())
                    .toList(), com.feige.v2.commerce.domain.trade.SecondhandListingComment::id, cursor, pageSize);
        }

        @Override
        public synchronized CursorPage<com.feige.v2.commerce.domain.trade.SecondhandListingComment>
                findLegacyAnonymousPageByAuthor(long tenantId, PublicId authorId, String cursor, int pageSize) {
            return page(store.values().stream()
                    .filter(comment -> comment.tenantId() == tenantId && comment.authorId().equals(authorId))
                    .filter(comment -> comment.anonymous() && comment.state()
                            == com.feige.v2.commerce.domain.trade.SecondhandListingComment.State.PUBLISHED)
                    .toList(), com.feige.v2.commerce.domain.trade.SecondhandListingComment::id, cursor, pageSize);
        }

        @Override
        public synchronized CursorPage<com.feige.v2.commerce.port.SecondhandListingCommentRepository.LegacyCommentNotice>
                findLegacyAnonymousNoticePage(String cursor, int pageSize) {
            return page(store.values().stream()
                    .filter(comment -> comment.anonymous() && comment.state()
                            == com.feige.v2.commerce.domain.trade.SecondhandListingComment.State.PUBLISHED)
                    .map(comment -> new com.feige.v2.commerce.port.SecondhandListingCommentRepository
                            .LegacyCommentNotice(comment.tenantId(), comment.authorId(), comment.listingId(), comment.id()))
                    .toList(), com.feige.v2.commerce.port.SecondhandListingCommentRepository.LegacyCommentNotice::commentId,
                    cursor, pageSize);
        }

        /** 按主键取行，不限状态（与 jOOQ 适配器同语义：删除用例需要看到 DELETED 行）。 */
        @Override
        public synchronized Optional<com.feige.v2.commerce.domain.trade.SecondhandListingComment> findById(
                PublicId commentId) {
            return Optional.ofNullable(store.get(commentId));
        }

        @Override
        public synchronized boolean softDelete(PublicId commentId, long tenantId, Instant at) {
            com.feige.v2.commerce.domain.trade.SecondhandListingComment current = store.get(commentId);
            if (current == null || current.tenantId() != tenantId || current.state()
                    != com.feige.v2.commerce.domain.trade.SecondhandListingComment.State.PUBLISHED) {
                return false;
            }
            store.put(commentId, new com.feige.v2.commerce.domain.trade.SecondhandListingComment(
                    current.id(), current.tenantId(), current.listingId(), current.authorId(), current.body(),
                    current.anonymous(), current.verification(),
                    com.feige.v2.commerce.domain.trade.SecondhandListingComment.State.DELETED, current.createdAt()));
            return true;
        }

        @Override
        public synchronized Optional<Instant> lastAuthoredAt(long tenantId, PublicId authorId) {
            return store.values().stream()
                    .filter(comment -> comment.tenantId() == tenantId && comment.authorId().equals(authorId))
                    .map(com.feige.v2.commerce.domain.trade.SecondhandListingComment::createdAt)
                    .max(Comparator.naturalOrder());
        }

        @Override
        public synchronized long countAuthoredSince(long tenantId, PublicId authorId, Instant since) {
            return store.values().stream()
                    .filter(comment -> comment.tenantId() == tenantId && comment.authorId().equals(authorId))
                    .filter(comment -> !comment.createdAt().isBefore(since))
                    .count();
        }

        @Override
        public synchronized <T> T withAuthorCadenceLock(long tenantId, PublicId authorId,
                                                         java.util.function.Supplier<T> action) {
            return action.get();
        }

        public synchronized List<com.feige.v2.commerce.domain.trade.SecondhandListingComment> all() {
            return store.values().stream().sorted(Comparator.comparing(
                    com.feige.v2.commerce.domain.trade.SecondhandListingComment::id, BY_ID)).toList();
        }
    }

    /** 卖家概览假件：可编程的成交计数与评分聚合（ROUND(AVG) 语义的均值换算）。 */
    public static final class SecondhandSellerSummaries
            implements com.feige.v2.commerce.port.SecondhandSellerSummaryRepository {

        private final Map<String, Long> soldCounts = new ConcurrentHashMap<>();
        private final Map<String, List<Integer>> ratingScores = new ConcurrentHashMap<>();
        private SecondhandGlobalSettings.SellerCountPolicy lastPolicy;

        public SecondhandGlobalSettings.SellerCountPolicy lastPolicy() { return lastPolicy; }

        public void putSold(long tenantId, PublicId sellerId, long count) {
            soldCounts.put(tenantId + ":" + sellerId.value(), count);
        }

        public void putRating(long tenantId, PublicId rateeId, int score) {
            ratingScores.computeIfAbsent(tenantId + ":" + rateeId.value(), ignored -> new ArrayList<>()).add(score);
        }

        @Override
        public synchronized long countSold(long tenantId, PublicId sellerUserId,
                SecondhandGlobalSettings.SellerCountPolicy policy) {
            lastPolicy = policy;
            return soldCounts.getOrDefault(tenantId + ":" + sellerUserId.value(), 0L);
        }

        @Override
        public SoldCountPreview previewSoldCount(long tenantId,
                SecondhandGlobalSettings.SellerCountPolicy current,
                SecondhandGlobalSettings.SellerCountPolicy proposed) {
            return new SoldCountPreview(0, 0, 0);
        }

        @Override
        public synchronized RatingAggregate ratingAggregateFor(long tenantId, PublicId rateeUserId) {
            List<Integer> scores = ratingScores.getOrDefault(tenantId + ":" + rateeUserId.value(), List.of());
            if (scores.isEmpty()) {
                return new RatingAggregate(0L, null);
            }
            double average = scores.stream().mapToInt(Integer::intValue).average().orElse(0d);
            return new RatingAggregate(scores.size(), (int) Math.round(average));
        }
    }

    /** 二手用户归属学校假件：可编程的 home_school 映射（缺登记 = 用户不存在；null = 行存在但归属缺失）。 */
    public static final class SecondhandSellerDirectory
            implements com.feige.v2.commerce.port.SecondhandSellerDirectoryPort {

        /** home_school_id 允许 NULL（历史脏数据），所以不能用 ConcurrentHashMap。 */
        private final Map<String, Long> homeSchools = new java.util.HashMap<>();

        public synchronized void put(PublicId userId, Long homeSchoolId) {
            homeSchools.put(userId.value(), homeSchoolId);
        }

        @Override
        public synchronized HomeSchool findHomeSchool(PublicId userId) {
            if (!homeSchools.containsKey(userId.value())) {
                return HomeSchool.missing();
            }
            return new HomeSchool(true, homeSchools.get(userId.value()));
        }
    }

    /**
     * 地址簿假件（V70）：与 jOOQ 适配器同语义——(tenant, account) 双键私有、读路径恒过滤软删行、
     * CAS 更新按版本判定、电话"密文"只是原样持有（假件不做真加密，加解密纪律由 jOOQ 适配器测试负责）。
     * 列表排序与 SQL 一致：默认在前、最近使用在前、其余按创建时间倒序。
     */
    public static final class AddressBookEntries
            implements com.feige.v2.commerce.port.AddressBookRepository {

        private final Map<PublicId, com.feige.v2.commerce.domain.address.AddressBookEntry> store =
                new ConcurrentHashMap<>();

        public synchronized void put(com.feige.v2.commerce.domain.address.AddressBookEntry entry) {
            store.put(entry.id(), entry);
        }

        public synchronized int size() {
            return store.size();
        }

        @Override
        public synchronized List<com.feige.v2.commerce.domain.address.AddressBookEntry> listActive(
                long tenantId, PublicId accountId) {
            java.util.Comparator<com.feige.v2.commerce.domain.address.AddressBookEntry> ordering =
                    (left, right) -> {
                        if (left.isDefault() != right.isDefault()) {
                            return left.isDefault() ? -1 : 1;
                        }
                        int byUsed = java.util.Comparator.nullsLast(
                                        java.util.Comparator.<Instant>naturalOrder())
                                .compare(right.lastUsedAt(), left.lastUsedAt());
                        if (byUsed != 0) {
                            return byUsed;
                        }
                        return right.createdAt().compareTo(left.createdAt());
                    };
            return store.values().stream()
                    .filter(entry -> entry.tenantId() == tenantId
                            && entry.accountId().equals(accountId) && entry.active())
                    .sorted(ordering)
                    .toList();
        }

        @Override
        public synchronized java.util.Optional<com.feige.v2.commerce.domain.address.AddressBookEntry> findActive(
                long tenantId, PublicId accountId, PublicId id) {
            com.feige.v2.commerce.domain.address.AddressBookEntry entry = store.get(id);
            if (entry == null || entry.tenantId() != tenantId || !entry.accountId().equals(accountId)
                    || !entry.active()) {
                return java.util.Optional.empty();
            }
            return java.util.Optional.of(entry);
        }

        @Override
        public synchronized void insert(com.feige.v2.commerce.domain.address.AddressBookEntry entry) {
            store.put(entry.id(), entry);
        }

        @Override
        public synchronized boolean update(com.feige.v2.commerce.domain.address.AddressBookEntry entry,
                                           long expectedVersion) {
            com.feige.v2.commerce.domain.address.AddressBookEntry existing = store.get(entry.id());
            if (existing == null || existing.version() != expectedVersion || !existing.active()) {
                return false;
            }
            store.put(entry.id(), entry);
            return true;
        }

        @Override
        public synchronized void clearDefaultsExcept(long tenantId, PublicId accountId, PublicId exceptId,
                                                     Instant at) {
            store.values().forEach(entry -> {
                if (entry.tenantId() == tenantId && entry.accountId().equals(accountId)
                        && entry.active() && !entry.id().equals(exceptId) && entry.isDefault()) {
                    store.put(entry.id(), withDefault(entry, false, entry.version()));
                }
            });
        }

        @Override
        public synchronized void promoteFirstToDefault(long tenantId, PublicId accountId, Instant at) {
            List<com.feige.v2.commerce.domain.address.AddressBookEntry> survivors = listActive(tenantId, accountId);
            if (survivors.isEmpty() || survivors.get(0).isDefault()) {
                return;
            }
            com.feige.v2.commerce.domain.address.AddressBookEntry first = survivors.get(0);
            store.put(first.id(), withDefault(first, true, first.version()));
        }

        @Override
        public synchronized void touchUsed(long tenantId, PublicId accountId, PublicId id, Instant at) {
            com.feige.v2.commerce.domain.address.AddressBookEntry entry = store.get(id);
            if (entry != null && entry.tenantId() == tenantId && entry.accountId().equals(accountId)
                    && entry.active()) {
                store.put(id, new com.feige.v2.commerce.domain.address.AddressBookEntry(
                        entry.id(), entry.tenantId(), entry.accountId(), entry.pointName(), entry.doorDetail(),
                        entry.contactName(), entry.phone(), entry.isDefault(), at, entry.version(),
                        entry.createdAt(), entry.updatedAt(), entry.deletedAt()));
            }
        }

        @Override
        public synchronized boolean softDelete(long tenantId, PublicId accountId, PublicId id, Instant at) {
            com.feige.v2.commerce.domain.address.AddressBookEntry entry = store.get(id);
            if (entry == null || entry.tenantId() != tenantId || !entry.accountId().equals(accountId)
                    || !entry.active()) {
                return false;
            }
            store.put(id, new com.feige.v2.commerce.domain.address.AddressBookEntry(
                    entry.id(), entry.tenantId(), entry.accountId(), entry.pointName(), entry.doorDetail(),
                    entry.contactName(), entry.phone(), false, entry.lastUsedAt(), entry.version(),
                    entry.createdAt(), at, at));
            return true;
        }

        @Override
        public synchronized long countActive(long tenantId, PublicId accountId) {
            return listActive(tenantId, accountId).size();
        }

        private static com.feige.v2.commerce.domain.address.AddressBookEntry withDefault(
                com.feige.v2.commerce.domain.address.AddressBookEntry entry, boolean isDefault, long version) {
            return new com.feige.v2.commerce.domain.address.AddressBookEntry(
                    entry.id(), entry.tenantId(), entry.accountId(), entry.pointName(), entry.doorDetail(),
                    entry.contactName(), entry.phone(), isDefault, entry.lastUsedAt(), version,
                    entry.createdAt(), entry.updatedAt(), entry.deletedAt());
        }
    }

    /**
     * 校园服务区域仓储假件（P3-29）。
     *
     * <p>刻意把 {@code existsByName} 实现成<b>全租户任一校园</b>的名字集合判定——与生产
     * {@code EXISTS} 谓词同口径（不要求该名字在骑手所在校园也存在，骑手档案没有校园列）。
     * {@code findByCampus} 按 {@code (tenantId, campusId)} 过滤，供接单闸的判定测试使用。
     */
    public static final class ErrandCampusZones implements ErrandCampusZoneRepository {

        private final Map<String, ZoneRow> store = new LinkedHashMap<>();

        /** 测试夹具：直接放一行区域（含停用行——闸要能区分"没配置"与"配置了但全停用"）。 */
        public synchronized void put(ZoneRow row) {
            store.put(row.id().value(), row);
        }

        public synchronized void clear() {
            store.clear();
        }

        @Override
        public synchronized boolean insert(ZoneRow row) {
            boolean clash = store.values().stream().anyMatch(existing -> existing.tenantId() == row.tenantId()
                    && existing.campusId().equals(row.campusId()) && existing.name().equals(row.name()));
            if (clash) {
                return false;
            }
            store.put(row.id().value(), row);
            return true;
        }

        @Override
        public synchronized boolean compareAndSet(ZoneRow next, long expectRowVersion) {
            ZoneRow current = store.get(next.id().value());
            if (current == null || current.rowVersion() != expectRowVersion) {
                return false;
            }
            store.put(next.id().value(), next);
            return true;
        }

        @Override
        public synchronized Optional<ZoneRow> find(long tenantId, PublicId id) {
            return Optional.ofNullable(store.get(id.value())).filter(row -> row.tenantId() == tenantId);
        }

        @Override
        public synchronized List<ZoneRow> findByCampus(long tenantId, PublicId campusId) {
            return store.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.campusId().equals(campusId))
                    .sorted(java.util.Comparator.comparing(ZoneRow::name)).toList();
        }

        @Override
        public synchronized List<ZoneRow> findAllByTenant(long tenantId, int limit) {
            return store.values().stream().filter(row -> row.tenantId() == tenantId)
                    .sorted(java.util.Comparator.comparing((ZoneRow row) -> row.campusId().value())
                            .thenComparing(row -> row.id().value())).limit(limit).toList();
        }

        @Override
        public synchronized CursorPage<ZoneRow> page(long tenantId, PublicId campusId, String cursor, int limit) {
            List<ZoneRow> rows = store.values().stream()
                    .filter(row -> row.tenantId() == tenantId)
                    .filter(row -> campusId == null || row.campusId().equals(campusId))
                    .sorted(java.util.Comparator.comparing((ZoneRow row) -> row.campusId().value())
                            .thenComparing(row -> row.id().value()))
                    .toList();
            List<ZoneRow> items = rows.size() > limit ? rows.subList(0, limit) : rows;
            boolean hasMore = rows.size() > limit;
            return new CursorPage<>(items, hasMore ? items.get(items.size() - 1).id().value() : null, hasMore);
        }

        @Override
        public synchronized boolean existsByName(long tenantId, String name) {
            return store.values().stream()
                    .anyMatch(row -> row.tenantId() == tenantId && row.name().equals(name));
        }
    }

    /**
     * 二手议价仓储假件：CAS 语义（version+期望状态双条件）与 {@code uk_offer_active}
     * 唯一键语义（同商品同买家有效报价只能插一条）都与真库一致，服务层测试才能复现并发缺口。
     */
    public static final class SecondhandOffers implements SecondhandOfferRepository {
        @Override
        public Optional<SecondhandOffer> activeExclusive(long tenantId, PublicId listingId, Instant now) {
            return store.values().stream().filter(offer -> exclusiveActive(offer, tenantId, now)
                    && offer.listingId().equals(listingId)).findFirst();
        }

        @Override
        public int activeExclusiveUnits(long tenantId, PublicId buyerId, Instant now) {
            return (int) store.values().stream().filter(offer -> exclusiveActive(offer, tenantId, now)
                    && offer.buyerId().equals(buyerId)).count();
        }

        @Override
        public boolean cancelledExclusiveAfter(long tenantId, PublicId buyerId, PublicId listingId, Instant cutoff) {
            return store.values().stream().anyMatch(offer -> offer.tenantId() == tenantId
                    && offer.listingId().equals(listingId) && offer.buyerId().equals(buyerId)
                    && offer.exclusiveReservation() && offer.state() == SecondhandOffer.State.CANCELLED
                    && offer.updatedAt().isAfter(cutoff));
        }

        private static boolean exclusiveActive(SecondhandOffer offer, long tenantId, Instant now) {
            return offer.tenantId() == tenantId && offer.exclusiveReservation()
                    && offer.state() == SecondhandOffer.State.ACCEPTED && !offer.expired(now);
        }


        private final Map<PublicId, SecondhandOffer> store = new ConcurrentHashMap<>();

        public synchronized void put(SecondhandOffer offer) {
            store.put(offer.id(), offer);
        }

        public synchronized int size() {
            return store.size();
        }

        @Override
        public synchronized Optional<SecondhandOffer> findById(long tenantId, PublicId offerId) {
            return Optional.ofNullable(store.get(offerId)).filter(offer -> offer.tenantId() == tenantId);
        }

        @Override
        public synchronized Optional<SecondhandOffer> findActive(long tenantId, PublicId listingId, PublicId buyerId) {
            return store.values().stream()
                    .filter(offer -> offer.tenantId() == tenantId && offer.listingId().equals(listingId)
                            && offer.buyerId().equals(buyerId))
                    .filter(offer -> offer.state() == SecondhandOffer.State.PENDING
                            || offer.state() == SecondhandOffer.State.ACCEPTED)
                    .findFirst();
        }

        @Override
        public synchronized boolean insert(SecondhandOffer offer) {
            // 真库 uk_offer_active 拦"同商品同买家已有有效报价"；假件复刻这一裁决。
            boolean hasActive = store.values().stream().anyMatch(existing -> existing.tenantId() == offer.tenantId()
                    && existing.listingId().equals(offer.listingId()) && existing.buyerId().equals(offer.buyerId())
                    && (existing.state() == SecondhandOffer.State.PENDING
                            || existing.state() == SecondhandOffer.State.ACCEPTED));
            if (hasActive) {
                return false;
            }
            return store.putIfAbsent(offer.id(), offer) == null;
        }

        @Override
        public synchronized boolean update(SecondhandOffer offer, long expectedVersion,
                                           SecondhandOffer.State expectedState) {
            SecondhandOffer current = store.get(offer.id());
            if (current == null || current.version() != expectedVersion || current.state() != expectedState) {
                return false;
            }
            store.put(offer.id(), offer);
            return true;
        }

        @Override
        public synchronized CursorPage<SecondhandOffer> pageForBuyer(long tenantId, PublicId buyerId,
                                                                     SecondhandOffer.State state, PublicId cursor,
                                                                     int limit) {
            return pageFiltered(offer -> offer.tenantId() == tenantId && offer.buyerId().equals(buyerId)
                    && (state == null || offer.state() == state), cursor, limit);
        }

        @Override
        public synchronized CursorPage<SecondhandOffer> pageForSeller(long tenantId, PublicId sellerId,
                                                                      SecondhandOffer.State state, PublicId cursor,
                                                                      int limit) {
            return pageFiltered(offer -> offer.tenantId() == tenantId && offer.sellerId().equals(sellerId)
                    && (state == null || offer.state() == state), cursor, limit);
        }

        @Override
        public synchronized int expireStale(long tenantId, Instant now) {
            int changed = 0;
            for (Map.Entry<PublicId, SecondhandOffer> entry : store.entrySet()) {
                SecondhandOffer offer = entry.getValue();
                if (offer.tenantId() == tenantId
                        && (offer.state() == SecondhandOffer.State.PENDING
                                || offer.state() == SecondhandOffer.State.ACCEPTED)
                        && offer.expiresAt().isBefore(now)) {
                    entry.setValue(offer.expire(now));
                    changed++;
                }
            }
            return changed;
        }

        private synchronized CursorPage<SecondhandOffer> pageFiltered(
                java.util.function.Predicate<SecondhandOffer> predicate, PublicId cursor, int limit) {
            List<SecondhandOffer> rows = store.values().stream()
                    .filter(predicate)
                    .sorted(java.util.Comparator.comparing((SecondhandOffer offer) -> offer.id().value()).reversed())
                    .toList();
            List<SecondhandOffer> window = cursor == null ? rows
                    : rows.stream().dropWhile(offer -> !offer.id().equals(cursor)).skip(1).toList();
            List<SecondhandOffer> items = window.size() > limit ? window.subList(0, limit) : window;
            boolean hasMore = window.size() > limit;
            return new CursorPage<>(items, hasMore ? items.get(items.size() - 1).id().value() : null, hasMore);
        }
    }
}
