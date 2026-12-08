package com.feige.v2.infrastructure.db.commerce;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.SecondhandAdminProfileReadPort;
import com.feige.v2.commerce.port.SecondhandCreditRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SecondhandTransactionRatingRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.ConversationListingLinkPort;
import com.feige.v2.social.port.DirectMessageAdminReadPort;

/** Read-only composition adapter. Every repository call carries the trusted tenant id. */
public final class JooqSecondhandAdminProfileReadPort implements SecondhandAdminProfileReadPort {
    private static final int DETAIL_LIMIT = 100;
    private static final int MESSAGE_LIMIT = 200;
    private static final int MAX_CONVERSATIONS = 200;
    private final SecondhandListingRepository listings;
    private final SecondhandOrderRepository orders;
    private final ErrandOrderRepository errands;
    private final ConversationListingLinkPort links;
    private final DirectMessageAdminReadPort messages;
    private final SecondhandCreditRepository credits;
    private final SecondhandTransactionRatingRepository ratings;

    public JooqSecondhandAdminProfileReadPort(SecondhandListingRepository listings,
                                              SecondhandOrderRepository orders,
                                              ErrandOrderRepository errands,
                                              ConversationListingLinkPort links,
                                              DirectMessageAdminReadPort messages,
                                              SecondhandCreditRepository credits,
                                              SecondhandTransactionRatingRepository ratings) {
        this.listings = Objects.requireNonNull(listings, "listings");
        this.orders = Objects.requireNonNull(orders, "orders");
        this.errands = Objects.requireNonNull(errands, "errands");
        this.links = Objects.requireNonNull(links, "links");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.credits = Objects.requireNonNull(credits, "credits");
        this.ratings = Objects.requireNonNull(ratings, "ratings");
    }

    @Override
    public Snapshot read(long tenantId, PublicId userId) {
        // 运营档案是“最近有界明细 + SQL 总计”，不沿游标遍历用户全量历史。
        List<SecondhandAdminProfileReadPort.Listing> listingRows = new ArrayList<>();
        Set<PublicId> linkedListingIds = new LinkedHashSet<>();
        listings.findPageBySeller(tenantId, userId, null, DETAIL_LIMIT).items().forEach(x -> {
            listingRows.add(new Listing(x.listingId(), x.title(), x.state().name(), x.createdAt()));
            linkedListingIds.add(x.listingId());
        });

        List<SecondhandAdminProfileReadPort.Order> orderRows = new ArrayList<>();
        for (SecondhandOrderRepository.PartyRole role : SecondhandOrderRepository.PartyRole.values()) {
            orders.findPageByParty(role, tenantId, userId, null, DETAIL_LIMIT).items().forEach(x -> {
                // 案号来自解密后的仲裁案卷（SQL 投影里没有这一格——它是密文列），
                // 由领域聚合统一给出，与客户侧订单视图同一口径。
                PublicId arbitrationCaseId = x.latestArbitrationCaseId();
                orderRows.add(new Order(x.orderId(), x.orderNo(), role.name(),
                        x.orderState().name(), x.paidAmount().minor(), x.createdAt(),
                        x.pickupAddress(), x.carrierCode(), x.trackingNo(),
                        arbitrationCaseId == null ? null : arbitrationCaseId.value()));
                linkedListingIds.add(x.listingId());
            });
        }

        List<SecondhandAdminProfileReadPort.Errand> errandRows = new ArrayList<>();
        for (ErrandOrderRepository.PartyRole role : ErrandOrderRepository.PartyRole.values()) {
            errands.findPageByParty(role, tenantId, userId, null, DETAIL_LIMIT).items().forEach(x ->
                    errandRows.add(new Errand(x.orderId(), role.name(),
                            x.status().orderState().name(), x.createdAt(),
                            x.pickUpPoint(), x.deliverToPoint(), x.itemType(),
                            x.itemDescription(), x.itemValueMinor())));
        }

        List<Conversation> conversations = new ArrayList<>();
        Set<PublicId> seenConversationIds = new LinkedHashSet<>();
        listingLoop:
        for (PublicId listingId : linkedListingIds) {
            for (PublicId conversationId : links.conversationIdsForListing(tenantId, listingId, DETAIL_LIMIT)) {
                if (!seenConversationIds.add(conversationId)) {
                    continue;
                }
                List<Message> rows = new ArrayList<>();
                // 档案只需要消息状态/时间/附件存在性，绝不读取或解密 IM 正文。
                for (DirectMessageAdminReadPort.Metadata message :
                        messages.metadataPageOf(tenantId, conversationId, MESSAGE_LIMIT)) {
                    rows.add(new Message(message.id(), message.sentAt(),
                            message.readAt() == null ? "UNREAD" : "READ", message.readAt(),
                            message.contentState(), message.attachmentPresent(), message.destroyedAt()));
                }
                conversations.add(new Conversation(conversationId, listingId, rows));
                if (conversations.size() == MAX_CONVERSATIONS) {
                    break listingLoop;
                }
            }
        }
        // 历史计分只作为审计事实读取；当前二手交易不再运行信用计分规则。
        List<SecondhandAdminProfileReadPort.CreditEvent> creditEvents =
                credits.findRecentEvents(tenantId, userId, DETAIL_LIMIT).stream()
                        .map(event -> new CreditEvent(event.delta(), event.reasonCode(), event.sourceRef(),
                                event.occurredAt()))
                        .toList();
        List<SecondhandAdminProfileReadPort.Rating> ratingRows =
                ratings.findRecentForUser(tenantId, userId, DETAIL_LIMIT).stream()
                        .map(rating -> new Rating(rating.ratingId(), rating.score(), rating.side().name(),
                                rating.comment(), rating.createdAt()))
                        .toList();
        return new Snapshot(listingRows, orderRows, errandRows, conversations, creditEvents, ratingRows);
    }
}
