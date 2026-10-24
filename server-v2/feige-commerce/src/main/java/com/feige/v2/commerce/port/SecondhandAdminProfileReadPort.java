package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/** Tenant-scoped read model for the admin-only secondhand 360 profile. */
public interface SecondhandAdminProfileReadPort {
    Snapshot read(long tenantId, PublicId userId);

    record Snapshot(List<Listing> listings, List<Order> orders, List<Errand> errands,
                    List<Conversation> conversations, List<CreditEvent> creditEvents,
                    List<Rating> ratings) {
        public Snapshot {
            listings = List.copyOf(Objects.requireNonNull(listings, "listings"));
            orders = List.copyOf(Objects.requireNonNull(orders, "orders"));
            errands = List.copyOf(Objects.requireNonNull(errands, "errands"));
            conversations = List.copyOf(Objects.requireNonNull(conversations, "conversations"));
            creditEvents = List.copyOf(Objects.requireNonNull(creditEvents, "creditEvents"));
            ratings = List.copyOf(Objects.requireNonNull(ratings, "ratings"));
        }

        public static Snapshot empty() {
            return new Snapshot(List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        }
    }

    record Listing(PublicId id, String title, String state, Instant createdAt) {}

    /** 管理端订单行：V70 自取地点 / V73 交付事实随行透出（处置争议的上下文；历史单为 null）。 */
    record Order(PublicId id, String orderNo, String role, String state, long amountMinor, Instant createdAt,
                 String pickupAddress, String carrierCode, String trackingNo, String arbitrationCaseId) {}

    /** 管理端跑腿行：V74 物品与路线事实随行透出（历史单为 null）。 */
    record Errand(PublicId id, String role, String state, Instant createdAt,
                  String pickupPoint, String deliverToPoint, String itemType,
                  String itemDescription, Long itemValueMinor) {}
    record Conversation(PublicId id, PublicId listingId, List<Message> messages) {
        public Conversation {
            messages = List.copyOf(Objects.requireNonNull(messages, "messages"));
        }
    }
    /// 档案只给会话元数据，不给正文：IM 正文归私信域（V2AdminDirectMessageController 另有专门端点，
    /// 带自己的访问口径与 90 天生命周期），在这里再抄一份等于绕开那套口径重复采集。
    record Message(PublicId id, Instant sentAt, String readStatus, Instant readAt,
                   String contentState, boolean attachmentPresent, Instant destroyedAt) {}
    record CreditEvent(int delta, String reasonCode, String sourceRef, Instant occurredAt) {}
    record Rating(PublicId id, int score, String role, String comment, Instant createdAt) {}
}