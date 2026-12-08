package com.feige.v2.web.rest.trade;

import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.BrowseHistoryApplicationService;
import com.feige.v2.commerce.application.SecondhandCatalogApplicationService;
import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.SecondhandSettingsApplicationService;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.application.SellerFollowApplicationService;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.port.ConversationListingLinkPort;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 二手社交面（V117/V118 批次）：关注卖家、浏览足迹、"我想要"拉起私聊会话、类目/成色公开读。
 *
 * <p>本类只做四件事：取服务端签发的租户与身份、绑定路径/查询参数、调用应用服务、
 * 把领域对象翻成契约形状。幂等键在写路径强制（follow/unfollow/want-chat），
 * 读路径现造键以满足 SocialCommandContext 结构。
 */
@RestController
@RequestMapping("/api/v2")
public class V2SecondhandSocialController {

    private final SellerFollowApplicationService follows;
    private final BrowseHistoryApplicationService history;
    private final SecondhandListingApplicationService listings;
    private final SecondhandCatalogApplicationService catalog;
    private final DirectMessageApplicationService messages;
    private final ConversationListingLinkPort listingLinks;
    private final StudentVerificationApplicationService profiles;
    private SecondhandSettingsApplicationService secondhandSettings;

    @org.springframework.beans.factory.annotation.Autowired
    void setSecondhandSettings(SecondhandSettingsApplicationService settings) {
        this.secondhandSettings = Objects.requireNonNull(settings, "settings");
    }

    public V2SecondhandSocialController(SellerFollowApplicationService follows,
                                        BrowseHistoryApplicationService history,
                                        SecondhandListingApplicationService listings,
                                        SecondhandCatalogApplicationService catalog,
                                        DirectMessageApplicationService messages,
                                        ConversationListingLinkPort listingLinks,
                                        StudentVerificationApplicationService profiles) {
        this.follows = Objects.requireNonNull(follows, "follows");
        this.history = Objects.requireNonNull(history, "history");
        this.listings = Objects.requireNonNull(listings, "listings");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.listingLinks = Objects.requireNonNull(listingLinks, "listingLinks");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
    }

    // ------------------------------------------------------------------ P2-1 关注卖家

    /** 关注卖家（幂等）。 */
    @PostMapping("/secondhand/sellers/{id}/follow")
    public FollowStateView follow(@PathVariable String id, HttpServletRequest request) {
        requireIdempotencyKey(request, "关注卖家");
        ActiveTenant actor = V2Requests.tenant(request);
        PublicId sellerId = requireId(id);
        return toView(follows.follow(actor, sellerId));
    }

    /** 取消关注（幂等）。 */
    @DeleteMapping("/secondhand/sellers/{id}/follow")
    public FollowStateView unfollow(@PathVariable String id, HttpServletRequest request) {
        requireIdempotencyKey(request, "取消关注");
        ActiveTenant actor = V2Requests.tenant(request);
        return toView(follows.unfollow(actor, requireId(id)));
    }

    /** 查询关注状态。 */
    @GetMapping("/secondhand/sellers/{id}/follow")
    public FollowStateView followStatus(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return toView(follows.status(actor, requireId(id)));
    }

    /** 我的关注卖家列表（分页）。 */
    @GetMapping("/users/me/followed-sellers")
    public FollowedSellersView myFollowedSellers(@RequestParam(required = false) String cursor,
                                                  @RequestParam(defaultValue = "20") int limit,
                                                  HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        String trimmed = blankToNull(cursor);
        if (trimmed != null && !PublicId.isValid(trimmed)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
        CursorPage<SellerFollowApplicationService.SellerCard> page =
                follows.myFollowed(actor, trimmed, clamp(limit));
        return new FollowedSellersView(page.items().stream()
                .map(card -> new FollowedSellerView(card.sellerId(), card.followedAt()))
                .toList(), page.nextCursor(), page.hasMore());
    }

    // ------------------------------------------------------------------ P2-2 浏览足迹

    /** 我的浏览足迹（分页，按 last_at 倒序）。 */
    @GetMapping("/users/browse-history")
    public BrowseHistoryView myHistory(@RequestParam(required = false) String cursor,
                                       @RequestParam(defaultValue = "20") int limit,
                                       HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        CursorPage<BrowseHistoryApplicationService.HistoryItem> page =
                history.myHistory(actor, blankToNull(cursor), clamp(limit));
        return new BrowseHistoryView(page.items().stream()
                .map(item -> new BrowseItemView(item.listingId(), item.firstAt(), item.lastAt()))
                .toList(), page.nextCursor(), page.hasMore());
    }

    /** 清空我的浏览足迹。 */
    @DeleteMapping("/users/browse-history")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clearHistory(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        history.clearAll(actor);
    }

    /**
     * 删除单条浏览足迹（契约 {@code DELETE /users/browse-history/{listingId}}，204）。
     *
     * <p>幂等：行不存在同样 204；只动本人租户内的行（tenant+user+listing 三键删除，
     * 不接受请求体/查询参数携带的任何租户或用户事实）。
     */
    @DeleteMapping("/users/browse-history/{listingId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeHistoryItem(@PathVariable String listingId, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        history.remove(actor, requireId(listingId));
    }

    // ------------------------------------------------------------------ P2-6 我想要（拉起卖家会话）

    /**
     * "我想要"：生成/复用与卖家的私聊会话并绑定商品卡片，返回会话 ID。
     *
     * <p>幂等：同一商品重复调用复用既有会话（open 本身幂等）；不能对自己发。
     * 会话与商品的绑定由 listingLinks 落库，前端进入会话即可看到商品卡片。
     */
    @PostMapping("/secondhand/listings/{id}/inquire")
    @ResponseStatus(HttpStatus.CREATED)
    public WantChatView wantChat(@PathVariable String id, HttpServletRequest request) {
        requireIdempotencyKey(request, "我想要");
        ActiveTenant actor = V2Requests.tenant(request);
        PublicId listingId = requireId(id);
        SecondhandListing listing = listings.detail(actor, listingId);
        if (listing.sellerId().equals(actor.actorId())) {
            throw ErrorCode.VALIDATION_FAILED.of("不能对自己的商品发起咨询");
        }
        SocialCommandContext ctx = socialContext(request);
        DirectMessageApplicationService.DmConversationView view =
                messages.openListingView(ctx, listing.sellerId(), listingId);
        return new WantChatView(view.conversationId().value(), listing.sellerId().value());
    }

    // ------------------------------------------------------------------ P2-5 公开类目/成色

    /** 发布页拉取类目（只回 enabled=1）。 */
    @GetMapping("/secondhand/categories")
    public CatalogView categories() {
        return new CatalogView(catalog.publicCategories().stream()
                .map(c -> new CatalogItemView(c.code(), c.name(), c.sortOrder())).toList());
    }

    /** 发布页拉取成色（只回 enabled=1）。 */
    @GetMapping("/secondhand/conditions")
    public CatalogView conditions() {
        return new CatalogView(catalog.publicConditions().stream()
                .map(c -> new CatalogItemView(c.code(), c.name(), c.sortOrder())).toList());
    }

    /** School-scoped active disclosure templates for the listing publish/edit page. */
    @GetMapping("/secondhand/category-disclosure-templates")
    public CategoryDisclosureTemplatesView categoryDisclosureTemplates(HttpServletRequest request,
                                                                        jakarta.servlet.http.HttpServletResponse response) {
        ActiveTenant actor = V2Requests.tenant(request);
        response.setHeader("Cache-Control", "private, no-store");
        var saved = secondhandSettings.find(actor.tenantId())
                .map(SecondhandSettingsApplicationService.Saved::settings)
                .orElseGet(SecondhandGlobalSettings::defaults);
        if (saved.categoryDisclosureTemplates().categories().isEmpty()) {
            return new CategoryDisclosureTemplatesView(List.of());
        }
        var names = catalog.adminCategories().stream().collect(java.util.stream.Collectors.toMap(
                SecondhandCatalogApplicationService.CategoryAdminView::code, SecondhandCatalogApplicationService.CategoryAdminView::name));
        return new CategoryDisclosureTemplatesView(saved.categoryDisclosureTemplates().categories().stream()
                .filter(SecondhandGlobalSettings.CategoryDisclosureTemplate::enabled)
                .map(template -> toDisclosureTemplateView(template, names.get(template.categoryCode()))).toList());
    }

    // ------------------------------------------------------------------ 契约形状

    public record FollowStateView(String sellerId, boolean followed) {
    }

    public record FollowedSellerView(String sellerId, java.time.Instant followedAt) {
    }

    public record FollowedSellersView(List<FollowedSellerView> items, String nextCursor, boolean hasMore) {
    }

    public record BrowseItemView(String listingId, java.time.Instant firstAt, java.time.Instant lastAt) {
    }

    public record BrowseHistoryView(List<BrowseItemView> items, String nextCursor, boolean hasMore) {
    }

    public record WantChatView(String conversationId, String sellerId) {
    }

    public record CatalogItemView(String code, String name, int sortOrder) {
    }

    public record CatalogView(List<CatalogItemView> items) {
    }

    private static CategoryDisclosureTemplateView toDisclosureTemplateView(
            SecondhandGlobalSettings.CategoryDisclosureTemplate template, String name) {
        return new CategoryDisclosureTemplateView(template.categoryCode(), name, template.version(),
                template.fields().stream().map(field -> new DisclosureFieldView(field.code(), field.label(),
                        field.type(), field.required(), field.hint(), field.maxLength(),
                        field.options().stream().map(option -> new DisclosureOptionView(option.value(), option.label()))
                                .toList(),
                        field.requiresPhoto())).toList());
    }

    public record CategoryDisclosureTemplatesView(List<CategoryDisclosureTemplateView> categories) { }

    public record CategoryDisclosureTemplateView(String categoryCode, String categoryName,
                                                 int version, List<DisclosureFieldView> fields) { }

    public record DisclosureFieldView(String code, String label,
            SecondhandGlobalSettings.DisclosureFieldType type, boolean required, String hint, int maxLength,
            List<DisclosureOptionView> options, boolean requiresPhoto) { }

    public record DisclosureOptionView(String value, String label) { }

    // ------------------------------------------------------------------ 内部

    private static FollowStateView toView(SellerFollowApplicationService.FollowState state) {
        return new FollowStateView(state.sellerId(), state.followed());
    }

    private SocialCommandContext socialContext(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            key = IdempotencyKey.of(PublicId.random().value());
        }
        ActiveTenant tenant = V2Requests.tenant(request);
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(tenant.actorId(), tenant.tenantId());
        return new SocialCommandContext(tenant, snapshot.status(), snapshot.verificationSchoolId(), key,
                snapshot.policyVersion(), TraceIdFilter.of(request));
    }

    private static void requireIdempotencyKey(HttpServletRequest request, String action) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of(action + "必须携带 Idempotency-Key 头");
        }
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }

    private static int clamp(int limit) {
        return Math.max(1, Math.min(limit, 100));
    }
}
