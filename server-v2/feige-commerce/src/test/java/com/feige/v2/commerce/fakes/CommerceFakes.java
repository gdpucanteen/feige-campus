package com.feige.v2.commerce.fakes;

import java.time.Instant;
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
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.domain.trade.TradeShippingState;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.commerce.port.ReservationRepository;
import com.feige.v2.commerce.port.RiderDocumentRepository;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.commerce.port.RiderProfileRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SettlementCommandPort;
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

    /** 二手订单仓储：条件更新失败即返回 false，与 {@code UPDATE ... WHERE order_state=? AND version=?} 同语义。 */
    public static final class SecondhandOrders implements SecondhandOrderRepository {

        private final Map<PublicId, SecondhandOrder> store = new ConcurrentHashMap<>();

        public synchronized void put(SecondhandOrder order) {
            store.put(order.orderId(), order);
        }

        @Override
        public synchronized Optional<SecondhandOrder> findById(PublicId orderId) {
            return Optional.ofNullable(store.get(orderId));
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
                    .filter(order -> !order.createdAt().isAfter(createdBefore))
                    .toList(), SecondhandOrder::orderId, cursor, limit);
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

        public synchronized List<SecondhandOrder> all() {
            return store.values().stream().sorted(Comparator.comparing(SecondhandOrder::orderId, BY_ID)).toList();
        }

        /** 与 jOOQ 侧同谓词：租户 + 当事人两把锁同时成立，游标按 ID 升序推进。 */
        @Override
        public synchronized CursorPage<SecondhandOrder> findPageByParty(PartyRole role, long tenantId,
                                                                        PublicId partyId, String cursor,
                                                                        int pageSize) {
            List<SecondhandOrder> mine = store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> role == PartyRole.BUYER
                            ? partyId.equals(order.buyerId()) : partyId.equals(order.sellerId()))
                    .toList();
            return page(mine, SecondhandOrder::orderId, cursor, pageSize);
        }
    }

    /**
     * 二手商品仓储：与 {@code JooqSecondhandListingRepository} 同语义——
     * 条件更新要求"状态 + 版本"同时命中，读路径固定带软删过滤，翻页按 ID 升序游标。
     */
    public static final class SecondhandListings implements SecondhandListingRepository {

        private final Map<PublicId, SecondhandListing> store = new ConcurrentHashMap<>();

        public synchronized void put(SecondhandListing listing) {
            store.put(listing.listingId(), listing);
        }

        @Override
        public synchronized Optional<SecondhandListing> findById(PublicId listingId) {
            return Optional.ofNullable(store.get(listingId));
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
        public synchronized CursorPage<SecondhandListing> findPageBySeller(long tenantId, PublicId sellerId,
                                                                          String cursor, int pageSize) {
            return page(store.values().stream()
                    .filter(listing -> listing.tenantId() == tenantId && sellerId.equals(listing.sellerId()))
                    .toList(), SecondhandListing::listingId, cursor, pageSize);
        }

        @Override
        public synchronized CursorPage<SecondhandListing> findPageByTenantForBrowse(long tenantId, String keyword,
                                                                                   String cursor, int pageSize) {
            return page(store.values().stream()
                    .filter(listing -> listing.tenantId() == tenantId)
                    .filter(listing -> listing.state() == SecondhandListing.State.ON_SALE)
                    .filter(listing -> keyword == null || keyword.isBlank()
                            || listing.title().toLowerCase(java.util.Locale.ROOT)
                                    .contains(keyword.trim().toLowerCase(java.util.Locale.ROOT)))
                    .toList(), SecondhandListing::listingId, cursor, pageSize);
        }

        public synchronized List<SecondhandListing> all() {
            return store.values().stream().sorted(Comparator.comparing(SecondhandListing::listingId, BY_ID)).toList();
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

        /** 测试夹具：平台侧已建好的档案行（含审批/停用事实）。生产代码没有这个入口。 */
        public synchronized void put(RiderProfile profile) {
            store.put(profile.riderId(), profile);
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

        private static RiderQualification approved(RiderQualification qualification, Instant approvedAt,
                                                   Instant suspendedUntil) {
            return new RiderQualification(qualification.level(), qualification.allowedZone(),
                    qualification.activeFrom(), qualification.activeTo(), approvedAt, PublicId.random(),
                    suspendedUntil);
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

        private final Map<PublicId, ErrandOrder> store = new ConcurrentHashMap<>();

        public synchronized void put(ErrandOrder order) {
            store.put(order.orderId(), order);
        }

        @Override
        public synchronized Optional<ErrandOrder> findById(PublicId orderId) {
            return Optional.ofNullable(store.get(orderId));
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
        public synchronized CursorPage<ErrandOrder> findPaidUnacceptedBefore(Instant paidBefore, String cursor,
                                                                            int limit) {
            return page(store.values().stream()
                    .filter(order -> order.orderState() == ErrandOrderState.PAID && order.riderId() == null)
                    .filter(order -> order.paidAt() != null && !order.paidAt().isAfter(paidBefore))
                    .toList(), ErrandOrder::orderId, cursor, limit);
        }

        @Override
        public synchronized CursorPage<ErrandOrder> findAwaitingPaymentBefore(Instant createdBefore, String cursor,
                                                                             int limit) {
            return page(store.values().stream()
                    .filter(order -> order.orderState() == ErrandOrderState.CREATED)
                    .filter(order -> !order.createdAt().isAfter(createdBefore))
                    .toList(), ErrandOrder::orderId, cursor, limit);
        }

        @Override
        public synchronized CursorPage<ErrandOrder> findDeliveredBefore(Instant deliveredBefore, String cursor,
                                                                       int limit) {
            return page(store.values().stream()
                    .filter(order -> order.orderState() == ErrandOrderState.DELIVERED)
                    .filter(order -> order.deliveredAt() != null && !order.deliveredAt().isAfter(deliveredBefore))
                    .toList(), ErrandOrder::orderId, cursor, limit);
        }

        @Override
        public synchronized CursorPage<ErrandOrder> findAwaitingSettlementBefore(Instant requestedBefore, String cursor,
                                                                                int limit) {
            return page(store.values().stream()
                    .filter(order -> order.orderState() == ErrandOrderState.COMPLETED
                            && order.settlementState() != SettlementState.SETTLED)
                    .filter(order -> order.completedAt() != null && !order.completedAt().isAfter(requestedBefore))
                    .toList(), ErrandOrder::orderId, cursor, limit);
        }

        /** 与 jOOQ 侧同谓词：租户 + 当事人两把锁同时成立，游标按 ID 升序推进。 */
        @Override
        public synchronized CursorPage<ErrandOrder> findPageByParty(PartyRole role, long tenantId, PublicId partyId,
                                                                    String cursor, int pageSize) {
            List<ErrandOrder> mine = store.values().stream()
                    .filter(order -> order.tenantId() == tenantId)
                    .filter(order -> role == PartyRole.PUBLISHER
                            ? partyId.equals(order.publisherId()) : partyId.equals(order.riderId()))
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
            Reservation reservation = perOrder == null ? null : perOrder.remove(orderId);
            if (reservation == null) {
                return false;
            }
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
            if (rejected.contains(command.businessEventId())) {
                return Outcome.REJECTED;
            }
            return accepted.putIfAbsent(command.businessEventId(), command) == null
                    ? Outcome.ACCEPTED : Outcome.DUPLICATE;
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

        public PaymentFacts recordPayment(PublicId paymentId, PublicId orderId, long tenantId, Money amount,
                                          PublicId payerAccountId, PublicId holdingAccountId, Instant at) {
            PaymentFacts recorded = new PaymentFacts(paymentId, orderId, tenantId, amount, payerAccountId,
                    holdingAccountId, at, "wx-" + paymentId.value());
            facts.put(paymentId, recorded);
            return recorded;
        }

        @Override
        public Optional<PaymentFacts> findPayment(PublicId paymentId) {
            return Optional.ofNullable(facts.get(paymentId));
        }

        @Override
        public PublicId settlementAccountOf(long tenantId, PublicId userId) {
            return settlementAccounts.computeIfAbsent(tenantId + ":" + userId.value(),
                    key -> PublicId.random());
        }

        public void bindAccount(long tenantId, PublicId userId, PublicId accountId) {
            settlementAccounts.put(tenantId + ":" + userId.value(), accountId);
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
                    null, null,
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
            claims.computeIfPresent(scopedKey, (key, claim) -> claim.completed(completedAt));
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

    /** 断言辅助：把领域异常摊成错误码，便于按 ErrorCode 穷举断言。 */
    public static ErrorCode codeOf(Throwable throwable) {
        return throwable instanceof com.feige.v2.kernel.error.V2Exception failure ? failure.errorCode()
                : ErrorCode.INTERNAL_ERROR;
    }
}
