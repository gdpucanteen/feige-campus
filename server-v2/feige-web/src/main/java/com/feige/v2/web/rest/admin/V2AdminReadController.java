package com.feige.v2.web.rest.admin;

import java.nio.ByteBuffer;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.feige.v2.commerce.application.SecondhandCampusService;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.anon.AnonymousPersona;
import com.feige.v2.kernel.anon.AnonymousPersonaCatalog;
import com.feige.v2.kernel.anon.AnonymousPersonaGenerator;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.AdminQueryService;
import com.feige.v2.platform.operation.CrossTenantMetricCatalog;
import com.feige.v2.platform.port.AdminReadGateway;
import com.feige.v2.platform.port.AdminReadGateway.AdminFilter;
import com.feige.v2.platform.port.AdminReadGateway.AdminRow;
import com.feige.v2.platform.port.CrossTenantReadGateway;
import com.feige.v2.platform.port.OperationAuditGateway.AuditFilter;
import com.feige.v2.platform.port.OperationAuditGateway.OperationAuditEntry;
import com.feige.v2.platform.port.OperationAuditGateway.Outcome;
import com.feige.v2.platform.port.OperationAuditGateway.StateFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端读路径（契约 {@code GET /api/v2/admin/{contents,users,orders,boards,announcements,pages,
 * activities,courses,ratings,feedback,audit-logs,stats/overview}}）。
 *
 * <p>列表统一走 {@link AdminQueryService#listWithinTenant}：那是"管理端读取只能看到该看的东西"的唯一
 * 关口——校级管理员被 {@code TenantScoped.self} 强制收窄到本校，请求参数里写别的 schoolId 根本进不到
 * 查询条件。本 Controller 不重复租户判定，也不拼任何查询条件。
 *
 * <p>行视图来自通用读模型 {@link AdminRow}（subjectType + 脱敏字段表），字段以
 * {@code fields[name] = {value, masked}} 原样透出：掩码位不可逆，这正是 PII 门禁静态校验的前提。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminReadController {

    /** 契约里两条 keyword 参数（{@code /admin/courses}、{@code /admin/users}）共同的 maxLength。 */
    private static final int KEYWORD_MAX_LENGTH = 64;

    private final AdminQueryService adminQueries;
    private final AdminAuditService adminAudit;
    private final com.feige.v2.content.port.AuthorQueryPort authorQuery;
    private final SecondhandCampusService campuses;

    public V2AdminReadController(AdminQueryService adminQueries, AdminAuditService adminAudit,
                                 com.feige.v2.content.port.AuthorQueryPort authorQuery,
                                 SecondhandCampusService campuses) {
        this.adminQueries = adminQueries;
        this.adminAudit = adminAudit;
        this.authorQuery = authorQuery;
        this.campuses = campuses;
    }

    // ------------------------------------------------------------------ 队列列表

    @GetMapping("/contents")
    public AdminContentListView contents(@RequestParam(required = false) String cursor,
                                         @RequestParam(defaultValue = "20") int limit,
                                         @RequestParam(required = false) String state,
                                         @RequestParam(required = false) Boolean reviewOnly,
                                         @RequestParam(required = false) String authorId,
                                         @RequestParam(required = false) String keyword,
                                         @RequestParam(required = false) String createdFrom,
                                         @RequestParam(required = false) String createdTo,
                                         @RequestParam(required = false) String kind,
                                         @RequestParam(required = false) Boolean pinned,
                                         @RequestParam(required = false) String machine,
                                         HttpServletRequest request) {
        // authorId（V69）：用户档案页"看这个人的帖子"按 SQL 下推过滤，不再拉全量内存筛。
        // 形状守卫：非法 UUIDv7 在 AdminFilter 构造后的网关谓词里就地 400。
        Instant createdFromAt = parseContentInstant("createdFrom", createdFrom);
        Instant createdToAt = parseContentInstant("createdTo", createdTo);
        if (createdFromAt != null && createdToAt != null && !createdFromAt.isBefore(createdToAt)) {
            throw ErrorCode.VALIDATION_FAILED.of("createdFrom 必须早于 createdTo");
        }
        String normalizedKind = kind == null || kind.isBlank() ? null : kind.trim();
        if (normalizedKind != null && !AdminStateVocabulary.CONTENT_KIND.contains(normalizedKind)) {
            throw ErrorCode.VALIDATION_FAILED.of("kind 不在内容类型域内: " + normalizedKind);
        }
        String normalizedMachine = machine == null || machine.isBlank() ? null : machine.trim();
        if (normalizedMachine != null && !"NONE".equals(normalizedMachine)
                && !AdminStateVocabulary.MACHINE_DECISION.contains(normalizedMachine)) {
            throw ErrorCode.VALIDATION_FAILED.of("machine 必须是 NONE/PASS/RISKY/ERROR，收到: "
                    + normalizedMachine);
        }
        AdminFilter filter = new AdminFilter(state, requireKeyword(keyword), null, reviewOnly,
                null, authorId, null, null, null,
                createdFromAt, createdToAt, normalizedKind, pinned, normalizedMachine);
        CursorPage<AdminRow> page = page("content", cursor, limit, filter, request);
        return new AdminContentListView(page.items().stream().map(this::contentView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 内容日期筛选参数：显式按 RFC3339 Instant 解析，非法值 400 而不是静默当成"没筛"。 */
    private static Instant parseContentInstant(String name, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw.trim());
        } catch (java.time.format.DateTimeParseException invalid) {
            throw ErrorCode.VALIDATION_FAILED.of(name + " 必须是 RFC3339 时刻（如 2026-12-19T16:00:00Z）");
        }
    }

    /**
     * 契约 {@code AdminContentRecord}：state 是 {@code content.state} 原文（六值，见 AdminContentState）；
     * submittedAt 是 V22 落列的送审时刻（历史行为 null，non_null 序列化省略）；authorId 是作者账号 ID；
     * pinned/collapsed 是 V1/V12 的两个标志位列——它们不是状态，审核台只有单独拿到它们，
     * 才知道该给「折叠」还是「取消折叠」、给「置顶」还是「取消置顶」。
     * V69 增格：reviewDueAt（人工审核 SLA 到期时刻）、machineDecision/machineReason（机审结论与标签）、
     * visibility（帖级可见性，含 VERIFIED_ONLY）、createdAt（行创建时刻）。
     */
    public record AdminContentListView(List<AdminContentView> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 契约 {@code AuthorSnapshotPublic} 的形状：只有 {@code authorId} 是恒在的真事实，
     * {@code handle}/{@code verification} 都随身份域能否按账号 ID 读到该行而定（可选格）。
     * 匿名行的 {@code anonymous}/{@code anonymousName}/{@code anonymousAvatar} 由 V138 的
     * {@code anon_alias}/{@code anon_avatar_key}（存量行按 {@code author_pseudonym_id} 派生）供给；
     * 真实 {@code authorId} 在治理端保留，供详情页跳账号档案追溯。
     */
    public record AuthorSnapshotPublicView(String authorId, String handle, String verification,
                                           String anonymousName, String anonymousAvatar,
                                           Boolean anonymous) {
    }

    public record AdminContentView(String contentId, String tenantId, String kind, String state,
                                   Instant submittedAt, String title, AuthorSnapshotPublicView author,
                                   String boardId, boolean pinned, boolean collapsed,
                                   Instant reviewDueAt, String machineDecision, String machineReason,
                                   String visibility, Instant createdAt) {
    }

    private AdminContentView contentView(AdminRow row) {
        return new AdminContentView(row.recordId().value(), V2Wire.tenant(row.tenantId()),
                AdminStateVocabulary.requireEmitted("AdminContentRecord.kind", field(row, "kind"), row.recordId()),
                AdminStateVocabulary.requireEmitted("AdminContentRecord.state", row.state(), row.recordId()),
                instant(row, "submittedAt"), field(row, "title"),
                authorSnapshot(row), field(row, "boardId"),
                Boolean.TRUE.equals(boolField(row, "pinned")),
                Boolean.TRUE.equals(boolField(row, "collapsed")),
                instant(row, "reviewDueAt"),
                AdminStateVocabulary.emitOrOmit("AdminContentRecord.machineDecision",
                        field(row, "machineDecision")),
                field(row, "machineReason"),
                AdminStateVocabulary.emitOrOmit("AdminContentRecord.visibility", field(row, "visibility")),
                row.createdAt());
    }

    /**
     * 作者快照：只有 authorId 是恒在的真事实。账号行取不到时<b>整个 author 缺席</b>
     * （{@code AdminContentRecord.author} 本就可选），而不是发一枚只有别名 ID 的空壳——
     * 页面的标签表按契约建，收到空壳会把"身份侧没说"显示成"这一格是空的"，
     * 而"没这个人"与"这个人没认证"在审核台上是两种不同的事实。
     *
     * <p>{@code verification} 在契约里是<b>可选格</b>（身份域读不到该账号行时整键缺席，不是 null），
     * 所以只能走 {@code emitOrOmit}：身份侧没给就真的不发，让客户端按"未知"降级渲染。
     * 此处若用 {@code requireEmitted}（必发格口径），一行读不到认证态的数据会把整页打死，
     * 而出参门禁正是为拦住这种"可选格报错"才把它判红的。
     *
     * <p>仍要过出参闸而不是直接 {@code .name()}：出处是身份侧的 VerificationStatus 枚举，
     * 今天与契约同集，但枚举加一格而契约忘改时，这一格会被闸悄悄抹成"缺席"——
     * 这正是可选格该有的退化方向（比必发格的"整页 500"温和，但同样不该被引入）。
     */
    private AuthorSnapshotPublicView authorSnapshot(AdminRow row) {
        String accountId = field(row, "authorId");
        if (accountId == null) {
            return null;
        }
        // 到这里 authorId 必须到场（列可空 ⇒ author 整块省略；块内 required 格不许再发 null）
        String authorIdValue = AdminStateVocabulary.requirePresent(
                "AuthorSnapshotPublic.authorId", accountId, row.recordId());
        // 匿名行：真实 authorId 仍随治理列表下发（详情页要能跳用户档案追溯），
        // 展示身份换成 persona 三格；昵称/头像只从列或存量 pseudonymId 确定性派生，不拿真实 handle。
        if (Boolean.TRUE.equals(boolField(row, "anonymous"))) {
            AnonymousPersona persona = personaOf(row);
            return new AuthorSnapshotPublicView(authorIdValue, null,
                    AdminStateVocabulary.emitOrOmit("AuthorSnapshotPublic.verification", null),
                    persona == null ? null : persona.alias(),
                    AdminStateVocabulary.emitOrOmit("AuthorSnapshotPublic.anonymousAvatar",
                            persona == null ? null : persona.avatarKey()),
                    Boolean.TRUE);
        }
        PublicId authorId = PublicId.parse(authorIdValue);
        return authorQuery.findAuthor(authorId)
                .map(snapshot -> new AuthorSnapshotPublicView(authorIdValue, snapshot.handle(),
                        AdminStateVocabulary.emitOrOmit("AuthorSnapshotPublic.verification",
                                snapshot.verification() == null ? null : snapshot.verification().name()),
                        null,
                        AdminStateVocabulary.emitOrOmit("AuthorSnapshotPublic.anonymousAvatar", null),
                        null))
                .orElse(null);
    }

    /**
     * 匿名 persona 三段兜底（与 {@code JooqAnonymousPersonaAdapter#personaOfRow} 同口径）：
     * 固化列齐全 → 直接用；列未分配但存量 pseudonymId 在 → 确定性派生；否则缺席。
     * 脏数据（别名超长、头像 key 域外）一律回退到派生/缺席，绝不让一行坏列把整页打成 500。
     */
    private static AnonymousPersona personaOf(AdminRow row) {
        String alias = field(row, "anonAlias");
        String avatarKey = field(row, "anonAvatarKey");
        if (alias != null && !alias.isBlank() && AnonymousPersonaCatalog.isKnownAvatar(avatarKey)) {
            try {
                return new AnonymousPersona(alias, avatarKey);
            } catch (IllegalArgumentException ignored) {
                // 落到 pseudonymId 派生兜底
            }
        }
        String pseudonymId = field(row, "authorPseudonymId");
        if (pseudonymId == null) {
            return null;
        }
        try {
            UUID uuid = PublicId.parse(pseudonymId).uuid();
            ByteBuffer seed = ByteBuffer.allocate(16)
                    .putLong(uuid.getMostSignificantBits())
                    .putLong(uuid.getLeastSignificantBits());
            return AnonymousPersonaGenerator.legacyDerive(seed.array());
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    @GetMapping("/users")
    public AdminUserListView users(@RequestParam(required = false) String cursor,
                                   @RequestParam(defaultValue = "20") int limit,
                                   @RequestParam(required = false) String verification,
                                   @RequestParam(required = false) String keyword,
                                   HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        // keyword 只搜 account.display_name 这一列明文；phone_hmac_index 是 HMAC 掩码列，
        // 给它开 LIKE 等于把"猜完整手机号"变成一次可查询的枚举，网关的可搜列里永远没有它。
        CursorPage<AdminRow> page = adminQueries.listWithinTenant(actor, "user", parseCursor(cursor), limit,
                new AdminFilter(null, requireKeyword(keyword), null, null,
                        AdminStateVocabulary.requireVerification(verification)));
        return new AdminUserListView(page.items().stream().map(this::userView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 契约 {@code AdminUserRecord}：role 来自本校有效成员关系（子查询取最早授予），
     * verification 来自本校最新一条认证记录（无记录 = UNVERIFIED），
     * phone 是脱敏值（掩码位在导出门禁核对）。contentCount/lastActiveAt 无事实源，省略。
     *
     * <p>{@code role}/{@code verification}/{@code status} 三格都过
     * {@link AdminStateVocabulary#requireEmitted}：契约那一行说的取值是有限几枚，而网关交上来的是
     * 列里的原始串（role 是成员关系列、verification 是跨表推导的 coalesce、status 是账号状态列）。
     * 库里写进契约说不出来的拼法时（人工修数、历史导入、将来某个新状态忘了同步枚举），
     * 宁可就地把这一页报错并点名是哪个账号哪一格，也不能把那个串原样发给页面——页面的标签表
     * 按契约枚举建，收到没见过的值就渲染成空白，那是"把一格里根本没有的东西显示成有但说不清"。
     */
    public record AdminUserListView(List<AdminUserView> items, String nextCursor, boolean hasMore) {
    }

    public record AdminUserView(String userId, String tenantId, String nickname, String phone, String role,
                                String verification, String status, Instant registeredAt) {
    }

    private AdminUserView userView(AdminRow row) {
        return new AdminUserView(row.recordId().value(), V2Wire.tenant(row.tenantId()),
                field(row, "nickname"), field(row, "phone"),
                AdminStateVocabulary.requireEmitted("AdminUserRecord.role", field(row, "role"), row.recordId()),
                AdminStateVocabulary.requireEmitted("AdminUserRecord.verification",
                        field(row, "verification"), row.recordId()),
                AdminStateVocabulary.requireEmitted("AdminUserRecord.status", row.state(), row.recordId()),
                row.createdAt());
    }

    @GetMapping("/orders")
    public AdminOrderListView orders(@RequestParam(required = false) String cursor,
                                     @RequestParam(defaultValue = "20") int limit,
                                     @RequestParam(required = false) String bizType,
                                     @RequestParam(required = false) Boolean freeGift,
                                     @RequestParam(required = false) String state,
                                     HttpServletRequest request) {
        if (freeGift != null && !"SECONDHAND".equals(bizType)) {
            throw ErrorCode.VALIDATION_FAILED.of("freeGift 筛选必须同时指定 bizType=SECONDHAND");
        }
        CursorPage<AdminRow> page = page("order", cursor, limit,
                new AdminFilter(state, null, bizType, null, null, null, freeGift), request);
        return new AdminOrderListView(page.items().stream().map(this::orderView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 契约 {@code AdminOrderRecord}：secondhand ⋃ errand ⋃ VIP 支付三表联合行（bizType 区分来源）；
     * buyer/seller/rider 随来源单边为空（non_null 序列化省略）。refundedAmountMinor 同为可选：
     * 二手/VIP 带实值，跑腿单没有退款事实（省略 = 契约描述的"缺一格事实"，不是 0）。
     */
    public record AdminOrderListView(List<AdminOrderView> items, String nextCursor, boolean hasMore) {
    }

    public record AdminOrderView(String orderId, String bizType, String tenantId, String state, Long amountMinor,
                                 Long refundedAmountMinor, String currency, Instant createdAt, String buyerUserId,
                                 String sellerUserId, String riderUserId, Boolean freeGift) {
    }

    private AdminOrderView orderView(AdminRow row) {
        String giftAttribute = field(row, "freeGift");
        // 只有二手订单提供赠送事实，其他来源省略此字段。
        Boolean freeGift = switch (giftAttribute) {
            case null -> null;
            case "1", "true" -> true;
            case "0", "false" -> false;
            default -> throw new IllegalStateException("AdminOrderRecord.freeGift 非法值: " + giftAttribute);
        };
        return new AdminOrderView(row.recordId().value(),
                AdminStateVocabulary.requireEmitted("AdminOrderRecord.bizType", field(row, "bizType"), row.recordId()),
                V2Wire.tenant(row.tenantId()),
                AdminStateVocabulary.requireEmitted("AdminOrderRecord.state", row.state(), row.recordId()),
                AdminStateVocabulary.requirePresent("AdminOrderRecord.amountMinor",
                        longField(row, "amountMinor"), row.recordId()),
                // 契约可选字段：二手/VIP 实值、跑腿单 null（NON_NULL 序列化省略 = 缺一格事实，不是 0）。
                longField(row, "refundedAmountMinor"),
                AdminStateVocabulary.requirePresent("AdminOrderRecord.currency",
                        field(row, "currency"), row.recordId()),
                row.createdAt(),
                field(row, "buyerUserId"), field(row, "sellerUserId"), field(row, "riderUserId"),
                freeGift);
    }

    @GetMapping("/boards")
    public BoardListView boards(@RequestParam(required = false) String cursor,
                                @RequestParam(defaultValue = "20") int limit,
                                HttpServletRequest request) {
        return boardsView("board", cursor, limit, request);
    }

    @GetMapping("/announcements")
    public AnnouncementListView announcements(@RequestParam(required = false) String cursor,
                                              @RequestParam(defaultValue = "20") int limit,
                                              @RequestParam(required = false) String state,
                                              HttpServletRequest request) {
        return announcementsView("announcement", cursor, limit, state, request);
    }

    @GetMapping("/pages")
    public PageTemplateListView pages(@RequestParam(required = false) String cursor,
                                      @RequestParam(defaultValue = "20") int limit,
                                      @RequestParam(required = false) String state,
                                      HttpServletRequest request) {
        return pagesView("page", cursor, limit, state, request);
    }

    @GetMapping("/activities")
    public ActivityListView activities(@RequestParam(required = false) String cursor,
                                       @RequestParam(defaultValue = "20") int limit,
                                       @RequestParam(required = false) String state,
                                       HttpServletRequest request) {
        return activitiesView("activity", cursor, limit, state, request);
    }

    @GetMapping("/courses")
    public CourseListView courses(@RequestParam(required = false) String cursor,
                                  @RequestParam(defaultValue = "20") int limit,
                                  @RequestParam(required = false) String keyword,
                                  HttpServletRequest request) {
        return coursesView("course", cursor, limit, keyword, request);
    }

    @GetMapping("/ratings")
    public RatingListView ratings(@RequestParam(required = false) String cursor,
                                  @RequestParam(defaultValue = "20") int limit,
                                  @RequestParam(required = false) String state,
                                  HttpServletRequest request) {
        return ratingsView("rating", cursor, limit, state, request);
    }

    @GetMapping("/feedback")
    public FeedbackListView feedback(@RequestParam(required = false) String cursor,
                                     @RequestParam(defaultValue = "20") int limit,
                                     @RequestParam(required = false) String state,
                                     @RequestParam(defaultValue = "false") boolean responseOverdueOnly,
                                     @RequestParam(defaultValue = "false") boolean resolutionOverdueOnly,
                                     HttpServletRequest request) {
        Instant now = Instant.now();
        var filter = new AdminFilter(state, null, null, null, null, null, null,
                responseOverdueOnly ? now : null, resolutionOverdueOnly ? now : null);
        CursorPage<AdminRow> page = page("feedback", cursor, limit, filter, request);
        return new FeedbackListView(page.items().stream().map(this::feedbackView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 全部列表路由的唯一关口：先守住<b>取值域</b>（域外的状态值一律 400，见
     * {@link AdminStateVocabulary}），再交给 {@link AdminQueryService#listWithinTenant} 做租户收窄与
     * 游标翻页。{@code state}/{@code keyword}/{@code bizType} 为 null 或空白时按"不参与查询"处理，
     * 不是"筛成空集"；{@code reviewOnly=false} 同样归一成药检的 null（契约默认值就是 false）。
     *
     * <p>为什么值域在这里而不在网关：网关只认列，不知道"管理员这次筛的值是不是拼出来的"；
     * 而契约里那个枚举就是给这一格定的——两边各守一半，才有"域外的值当场失败"这条可测的边界。
     */
    private CursorPage<AdminRow> page(String subjectType, String cursor, int limit, AdminFilter filter,
                                      HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        return adminQueries.listWithinTenant(actor, subjectType, parseCursor(cursor), limit,
                normalize(subjectType, filter));
    }

    private static AdminFilter normalize(String subjectType, AdminFilter filter) {
        return new AdminFilter(AdminStateVocabulary.requireState(subjectType, filter.state()),
                requireKeyword(filter.keyword()),
                AdminStateVocabulary.requireBizType(filter.bizType()), filter.reviewOnly(),
                filter.verification(), filter.authorId(), filter.freeGift(), filter.feedbackOverdueAt(),
                filter.resolutionOverdueAt(), filter.createdFrom(), filter.createdTo(),
                filter.contentKind(), filter.pinned(), filter.machineDecision());
    }

    /** 契约给 keyword 定了 maxLength: 64；Spring 不校验查询参数长度，所以在这里收口成 400。 */
    private static String requireKeyword(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String keyword = raw.trim();
        if (keyword.length() > KEYWORD_MAX_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("keyword 最长 " + KEYWORD_MAX_LENGTH + " 字符，收到 "
                    + keyword.length());
        }
        return keyword;
    }

    // -------------------------------------------------------------- 类型化行视图（Task 11 第一批）

    /** 契约 {@code Board}：state 由 active 位推导（表上无 state 列），sortIndex 是 sort_order（NOT NULL），
     * slug 是 code，description 自 V156 起是真实列（可空）。 */
    public record BoardView(String id, String tenantId, String name, String slug, String description,
                            Boolean requiresVerification, String state, Integer sortIndex) {
    }

    public record BoardListView(List<BoardView> items, String nextCursor, boolean hasMore) {
    }

    private BoardListView boardsView(String subjectType, String cursor, int limit, HttpServletRequest request) {
        CursorPage<AdminRow> page = page(subjectType, cursor, limit, AdminFilter.none(), request);
        return new BoardListView(page.items().stream().map(this::boardView).toList(),
                page.nextCursor(), page.hasMore());
    }

    private BoardView boardView(AdminRow row) {
        return new BoardView(row.recordId().value(), V2Wire.tenant(row.tenantId()),
                AdminStateVocabulary.requirePresent("Board.name", field(row, "name"), row.recordId()),
                field(row, "code"),
                field(row, "description"),
                boolField(row, "requiresVerification"),
                AdminStateVocabulary.requireEmitted("Board.state", row.state(), row.recordId()),
                AdminStateVocabulary.requirePresent("Board.sortIndex", integer(row, "sortIndex"), row.recordId()));
    }

    /** 契约 {@code Announcement}：publishedAt/offlineAt 由 publish_at/expire_at 转 UTC 时刻。 */
    public record AnnouncementListView(List<AnnouncementView> items, String nextCursor, boolean hasMore) {
    }

    public record AnnouncementView(String id, String tenantId, String title, String audience, String state,
                                   Instant publishedAt, Instant offlineAt) {
    }

    private AnnouncementListView announcementsView(String subjectType, String cursor, int limit,
                                                   String state, HttpServletRequest request) {
        CursorPage<AdminRow> page = page(subjectType, cursor, limit, new AdminFilter(state), request);
        return new AnnouncementListView(page.items().stream().map(this::announcementView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 契约 {@code Announcement}。publishedAt/offlineAt 由 {@code publish_at}/{@code expire_at} 转 UTC 时刻，
     * 这两格<b>不接</b>到场闸：列本身就是 {@code NULL}（没发布过的公告没有发布时刻），§76 把它们从契约
     * required 里拿掉，而不是替一条没发生过的事出时间戳。
     */
    private AnnouncementView announcementView(AdminRow row) {
        return new AnnouncementView(row.recordId().value(), V2Wire.tenant(row.tenantId()),
                AdminStateVocabulary.requirePresent("Announcement.title", field(row, "title"), row.recordId()),
                AdminStateVocabulary.emitOrOmit("Announcement.audience", field(row, "audience")),
                AdminStateVocabulary.requireEmitted("Announcement.state", row.state(), row.recordId()),
                instant(row, "publishedAt"), instant(row, "offlineAt"));
    }

    /** 契约 {@code PageTemplate}：key 是方案 slug，pageKey 是逻辑页 key，version 是当前修订号（NOT NULL）。 */
    public record PageTemplateListView(List<PageTemplateView> items, String nextCursor, boolean hasMore) {
    }

    public record PageTemplateView(String id, String tenantId, String key, String pageKey, String name, Long version,
                                   Integer headRevision, Integer publishedRevision, String state) {
    }

    private PageTemplateListView pagesView(String subjectType, String cursor, int limit,
                                           String state, HttpServletRequest request) {
        CursorPage<AdminRow> page = page(subjectType, cursor, limit, new AdminFilter(state), request);
        return new PageTemplateListView(page.items().stream().map(this::pageView).toList(),
                page.nextCursor(), page.hasMore());
    }

    private PageTemplateView pageView(AdminRow row) {
        return new PageTemplateView(row.recordId().value(), V2Wire.tenant(row.tenantId()),
                // 读模型里 key 投影的是 page_template.slug（方案标识），pageKey 投影逻辑页 key
                AdminStateVocabulary.requirePresent("PageTemplate.key", field(row, "key"), row.recordId()),
                field(row, "pageKey"),
                field(row, "name"),
                AdminStateVocabulary.requirePresent("PageTemplate.version", longField(row, "version"), row.recordId()),
                AdminStateVocabulary.requirePresent("PageTemplate.headRevision", integer(row, "headRevision"), row.recordId()),
                integer(row, "publishedRevision"),
                AdminStateVocabulary.requireEmitted("PageTemplate.state", row.state(), row.recordId()));
    }

    /** 契约 {@code Activity}：startsAt/endsAt/capacity/ticketAmountMinor/currency 均为表上事实列。 */
    public record ActivityListView(List<ActivityView> items, String nextCursor, boolean hasMore) {
    }

    public record ActivityView(String id, String tenantId, String title, String location, String state,
                               Instant startsAt, Instant endsAt, Integer capacity, Long ticketAmountMinor,
                               String currency, String coverMediaId, Instant settledAt) {
    }

    private ActivityListView activitiesView(String subjectType, String cursor, int limit,
                                            String state, HttpServletRequest request) {
        CursorPage<AdminRow> page = page(subjectType, cursor, limit, new AdminFilter(state), request);
        return new ActivityListView(page.items().stream().map(this::activityView).toList(),
                page.nextCursor(), page.hasMore());
    }

    private ActivityView activityView(AdminRow row) {
        return new ActivityView(row.recordId().value(), V2Wire.tenant(row.tenantId()),
                AdminStateVocabulary.requirePresent("Activity.title", field(row, "title"), row.recordId()),
                field(row, "location"),
                AdminStateVocabulary.requireEmitted("Activity.state", row.state(), row.recordId()),
                AdminStateVocabulary.requirePresent("Activity.startsAt",
                        instant(row, "startsAt"), row.recordId()),
                AdminStateVocabulary.requirePresent("Activity.endsAt",
                        instant(row, "endsAt"), row.recordId()),
                integer(row, "capacity"),
                longField(row, "ticketAmountMinor"), field(row, "currency"), field(row, "coverMediaId"),
                instant(row, "settledAt"));
    }

    /** 契约 {@code Course}：creditBps = credit × 100（口径见 V2Wire.creditBps），无学分时不颁发。 */
    public record CourseListView(List<CourseView> items, String nextCursor, boolean hasMore) {
    }

    public record CourseView(String id, String tenantId, String code, String name, Integer creditBps) {
    }

    private CourseListView coursesView(String subjectType, String cursor, int limit, String keyword,
                                       HttpServletRequest request) {
        CursorPage<AdminRow> page = page(subjectType, cursor, limit,
                new AdminFilter(null, keyword, null, null), request);
        return new CourseListView(page.items().stream().map(this::courseView).toList(),
                page.nextCursor(), page.hasMore());
    }

    private CourseView courseView(AdminRow row) {
        String credit = field(row, "credit");
        // credit 列本身可为 NULL（教务导入前那一格常常是空的），所以这一格是契约里的可选格：不接到场闸，
        // 但折算口径必须与契约同规格——原来按 ×10000 折，3.00 学分的课在页面上读成 300.0
        Integer creditBps = credit == null ? null : V2Wire.creditBps(new java.math.BigDecimal(credit));
        return new CourseView(row.recordId().value(), V2Wire.tenant(row.tenantId()),
                AdminStateVocabulary.requirePresent("Course.code", field(row, "code"), row.recordId()),
                AdminStateVocabulary.requirePresent("Course.name", field(row, "name"), row.recordId()),
                creditBps);
    }

    /** 契约 {@code Rating}：targetType 恒为 COURSE（course_rating 表只承载课程评分）。 */
    public record RatingListView(List<RatingView> items, String nextCursor, boolean hasMore) {
    }

    public record RatingView(String id, String tenantId, String targetType, String targetId, Long scoreBps,
                             String state, Instant createdAt, String raterUserId) {
    }

    private RatingListView ratingsView(String subjectType, String cursor, int limit, String state, HttpServletRequest request) {
        CursorPage<AdminRow> page = page(subjectType, cursor, limit, new AdminFilter(state), request);
        return new RatingListView(page.items().stream().map(this::ratingView).toList(),
                page.nextCursor(), page.hasMore());
    }

    private RatingView ratingView(AdminRow row) {
        String score = field(row, "score");
        // 折算口径与处置详情同源（V2Wire.scoreBps＝×1000）：这一度写成 ×10000，把 4.5 星发成 45000，
        // 越过契约的 maximum: 10000，前端 formatBps(x,1000) 就在列表页读成 45.0 分
        Long scoreBps = score == null ? null : V2Wire.scoreBps(new java.math.BigDecimal(score));
        return new RatingView(row.recordId().value(), V2Wire.tenant(row.tenantId()),
                AdminStateVocabulary.requireEmitted("Rating.targetType", "COURSE", row.recordId()),
                // 读模型里这一格来自 course_rating.course_id（NOT NULL），不是 rating.target_id
                AdminStateVocabulary.requirePresent("Rating.targetId", field(row, "targetId"), row.recordId()),
                AdminStateVocabulary.requirePresent("Rating.scoreBps", scoreBps, row.recordId()),
                AdminStateVocabulary.requireEmitted("Rating.state", row.state(), row.recordId()),
                row.createdAt(), field(row, "raterUserId"));
    }

    /** 契约 {@code Feedback}：content/reply 是密文列，管理列表不下发（详情走专用解密出口）。 */
    public record FeedbackListView(List<FeedbackView> items, String nextCursor, boolean hasMore) {
    }

    public record FeedbackView(String id, String tenantId, String category, String state, String outcome,
                               Instant createdAt, String submitterUserId, String repliedAt,
                               String responseDeadline, String resolutionDeadline) {
    }

    private FeedbackView feedbackView(AdminRow row) {
        // category 是这一批里唯一一枚"可选 + 列上没有值域"的格：库里是用户自己写的类型文本，
        // 域外就省略而不是把整条反馈队列打成 500（口径与出处见 AdminStateVocabulary#FEEDBACK_CATEGORY）。
        return new FeedbackView(row.recordId().value(), V2Wire.tenant(row.tenantId()),
                AdminStateVocabulary.emitOrOmit("Feedback.category", field(row, "category")),
                AdminStateVocabulary.requireEmitted("Feedback.state", row.state(), row.recordId()),
                AdminStateVocabulary.emitOrOmit("Feedback.outcome", field(row, "outcome")),
                row.createdAt(), field(row, "submitterUserId"), field(row, "repliedAt"),
                field(row, "responseDeadline"), field(row, "resolutionDeadline"));
    }

    // ------------------------------------------------------------------ 字段表访问

    private static String field(AdminRow row, String name) {
        return row.fields().stream().filter(f -> f.name().equals(name)).findFirst()
                .map(com.feige.v2.platform.port.AdminReadGateway.AdminField::value).orElse(null);
    }

    private static Integer integer(AdminRow row, String name) {
        String value = field(row, name);
        return value == null ? null : Integer.valueOf(value);
    }

    private static Long longField(AdminRow row, String name) {
        String value = field(row, name);
        return value == null ? null : Long.valueOf(value);
    }

    /** 标志位列（TINYINT(1)）经通用字段表回来是 {@code "true"/"false"}；缺失就是"这一格没有事实"。 */
    private static Boolean boolField(AdminRow row, String name) {
        String value = field(row, name);
        return value == null ? null : Boolean.valueOf(value);
    }

    /** 通用行的字段值是 UTC 挂钟的 LocalDateTime 字符串；契约时刻一律带 Z。 */
    private static Instant instant(AdminRow row, String name) {
        String value = field(row, name);
        return value == null ? null
                : java.time.LocalDateTime.parse(value).atZone(java.time.ZoneOffset.UTC).toInstant();
    }

    // ------------------------------------------------------------------ 审计日志

    @GetMapping("/audit-logs")
    public AuditLogListView auditLogs(@RequestParam(required = false) String cursor,
                                      @RequestParam(defaultValue = "20") int limit,
                                      @RequestParam(required = false) String actorId,
                                      @RequestParam(required = false) String targetType,
                                      @RequestParam(required = false) String targetId,
                                      @RequestParam(required = false) String action,
                                      @RequestParam(required = false) Instant from,
                                      @RequestParam(required = false) Instant to,
                                      @RequestParam(required = false) StateFilter state,
                                      HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        // 按目标查（2026-11-28）：targetId 在场即切换到"这条内容/账号被谁动过"的核查口径，
        // 操作者筛选不参与（两种收窄维度混用会产生"看似筛过实则没筛"的读法）——两者同时给出
        // 直接 400，把话说明白而不是静默丢掉一个参数。
        if (targetId != null && !targetId.isBlank()) {
            if (actorId != null && !actorId.isBlank()) {
                throw ErrorCode.VALIDATION_FAILED.of("actorId 与 targetId 不能同时给出：按操作者查与按目标查是两种口径");
            }
            PublicId parsedTargetId = parseActorId(targetId);
            CursorPage<OperationAuditEntry> targetPage = adminAudit.listForTarget(actor,
                    targetType == null || targetType.isBlank() ? "content" : targetType,
                    parsedTargetId, parseCursor(cursor), limit,
                    new AuditFilter(action, from, to, state == null ? Set.of() : Set.of(state)));
            return new AuditLogListView(targetPage.items().stream().map(V2AdminReadController::toView).toList(),
                    targetPage.nextCursor(), targetPage.hasMore());
        }
        PublicId actorFilter = actorId == null || actorId.isBlank() ? actor.actorId() : parseActorId(actorId);
        // 直接绑端口的 StateFilter：契约的三格与 SQL 侧的三种取值是一回事，再造一个 web 枚举
        // 只是多一处会各自漂移的地方。FAILED 不在取值域里（本系统不写它），Spring 的枚举转换
        // 会把它连同任何错拼一起送进 MethodArgumentTypeMismatchException → 400，不是静默不过滤。
        CursorPage<OperationAuditEntry> page = adminAudit.listForActor(actor, actorFilter, parseCursor(cursor),
                limit, new AuditFilter(action, from, to, state == null ? Set.of() : Set.of(state)));
        return new AuditLogListView(page.items().stream().map(V2AdminReadController::toView).toList(),
                page.nextCursor(), page.hasMore());
    }

    public record AuditLogListView(List<AuditLogView> items, String nextCursor, boolean hasMore) {
    }

    public record AuditLogView(String id, String actorId, String actorRole, String tenantId, String action,
                               String targetType, String targetId, String state, String reason, String ipMasked,
                               String traceId, Instant occurredAt) {
    }

    // ------------------------------------------------------------------ 统计总览

    /** 显式时间窗上限（天）：与服务侧 requireWindow 同一闸，超过一律 400。 */
    private static final int MAX_RANGE_DAYS = 366;

    /**
     * 统计总览：本校口径（{@code scope=CURRENT_TENANT}）。跨校明细必须显式走
     * {@code CrossTenantReadGateway} 的专用入口并落 CROSS_TENANT_READ 审计——
     * 本路由不接收任何学校集合参数，客户端无法借它跨校。
     *
     * <p>时间窗（V69）：{@code from}/{@code to}（UTC Instant）显式给出时优先；
     * 都缺省时按 {@code rangeDays} 回溯。运营概况页的"今天/昨天/近7天/近30天/自定义"
     * 选择器最终都落到这两个参数上， presets 不再各自造第二套口径。
     */
    @GetMapping("/stats/overview")
    public StatsOverviewView statsOverview(@RequestParam(required = false) Integer rangeDays,
                                           @RequestParam(required = false) Instant from,
                                           @RequestParam(required = false) Instant to,
                                           @RequestParam(defaultValue = "false") boolean includeSecondhandEfficiency,
                                           @RequestParam(defaultValue = "false") boolean includeSecondhandCompletions,
                                           @RequestParam(required = false) String campusId,
                                           @RequestParam(required = false) String secondhandCategory,
                                           @RequestParam(required = false)
                                           com.feige.v2.commerce.domain.trade.SecondhandListing.TradeMode secondhandTradeMode,
                                           HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        String category = secondhandCategory == null ? null : secondhandCategory.strip();
        if (category != null && category.isEmpty()) {
            category = null;
        }
        if (category != null && category.codePointCount(0, category.length()) > 32) {
            throw ErrorCode.VALIDATION_FAILED.of("secondhandCategory 最长 32 个字符");
        }
        if (!includeSecondhandEfficiency && (category != null || secondhandTradeMode != null)) {
            throw ErrorCode.VALIDATION_FAILED.of("二手筛选要求 includeSecondhandEfficiency=true");
        }
        if (campusId != null && (!includeSecondhandEfficiency && !includeSecondhandCompletions
                || !PublicId.isValid(campusId))) {
            throw ErrorCode.VALIDATION_FAILED.of("campusId 必须为合法校区 ID，且需启用二手统计");
        }
        PublicId campus = campusId == null ? null : PublicId.parse(campusId);
        if (campus != null) campuses.requireKnown(actor.tenantId(), campus);
        String campusValue = campus == null ? null : campus.value();
        Instant resolvedTo = to != null ? to : Instant.now();
        Instant resolvedFrom;
        int effectiveRangeDays;
        if (from != null) {
            if (!resolvedTo.isAfter(from)) {
                throw ErrorCode.VALIDATION_FAILED.of("统计时间窗非法：to 必须晚于 from");
            }
            resolvedFrom = from;
            effectiveRangeDays = (int) Math.max(1,
                    java.time.Duration.between(from, resolvedTo).toDays());
            if (effectiveRangeDays > MAX_RANGE_DAYS) {
                throw ErrorCode.VALIDATION_FAILED.of("统计时间窗不得超过 " + MAX_RANGE_DAYS + " 天");
            }
        } else {
            effectiveRangeDays = rangeDays == null ? 30 : rangeDays;
            if (effectiveRangeDays < 1 || effectiveRangeDays > MAX_RANGE_DAYS) {
                throw ErrorCode.VALIDATION_FAILED.of("rangeDays 必须在 1~" + MAX_RANGE_DAYS);
            }
            resolvedFrom = resolvedTo.minus(java.time.Duration.ofDays(effectiveRangeDays));
        }
        Map<String, Long> metrics = new LinkedHashMap<>();
        for (AdminReadGateway.AdminStatRow row : adminQueries.overviewWithinTenant(actor, resolvedFrom, resolvedTo)) {
            metrics.merge(row.metric(), row.value(), Long::sum);
        }
        StatMetrics totals = new StatMetrics(metrics.get("publishedContentCount"), metrics.get("newContentCount"),
                metrics.get("activeUserCount"), metrics.get("newVerificationCount"), metrics.get("orderCount"),
                metrics.get("gmvAmountMinor"), metrics.get("refundAmountMinor"),
                metrics.getOrDefault("onlineRiderCount", 0L),
                metrics.getOrDefault("openClientErrorCount", 0L), "CNY");
        AdminReadGateway.QueuesOverview queues = adminQueries.queuesWithinTenant(actor, resolvedTo);
        AdminReadGateway.FunnelStats funnel = adminQueries.funnelWithinTenant(actor, resolvedFrom, resolvedTo);
        // 当日 DAU 的日界固定按 UTC（与 series 同一条日界规则）：窗口选择器只影响 totals/series，
        // 不影响"今天有多少人来过"这枚存量事实。
        Instant utcDayStart = resolvedTo.atZone(java.time.ZoneOffset.UTC).toLocalDate()
                .atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
        AdminReadGateway.OpsSnapshot ops = adminQueries.opsSnapshotWithinTenant(actor, utcDayStart);
        List<SeriesPoint> series = dailySeriesView(
                adminQueries.dailySeriesWithinTenant(actor, resolvedFrom, resolvedTo), totals.currency());
        Instant now = Instant.now();
        Instant asOf = resolvedTo.isAfter(now) ? now : resolvedTo;
        SecondhandEfficiencyView efficiency = null;
        if (includeSecondhandEfficiency && resolvedFrom.isBefore(asOf)) {
            String tradeMode = secondhandTradeMode == null ? null : secondhandTradeMode.name();
            var filter = new AdminReadGateway.SecondhandEfficiencyFilter(category, tradeMode, campus);
            var measurement = adminQueries.secondhandEfficiencyWithinTenant(actor, resolvedFrom, asOf, filter);
            efficiency = new SecondhandEfficiencyView(2, asOf, measurement.matureListingCount(),
                    measurement.immatureListingCount(), measurement.soldWithinSevenDaysCount(),
                    measurement.completedListingCount(), measurement.medianCompletionSeconds(),
                    measurement.fullyRefundedOrderCount(), category,
                    AdminStateVocabulary.emitOrOmit("AdminSecondhandEfficiency.tradeMode", tradeMode), campusValue);
        }
        SecondhandCompletionView completions = null;
        if (includeSecondhandCompletions && resolvedFrom.isBefore(asOf)) {
            var groups = campus == null ? adminQueries.secondhandCompletionGroupsWithinTenant(actor, resolvedFrom, asOf)
                    : adminQueries.secondhandCompletionGroupsWithinTenant(actor, resolvedFrom, asOf, campus);
            completions = new SecondhandCompletionView(asOf, campusValue, groups.stream()
                    .map(group -> new SecondhandCompletionGroupView(
                            AdminStateVocabulary.requireEmitted("AdminSecondhandCompletionGroup.deliveryMode",
                                    group.deliveryMode()),
                            AdminStateVocabulary.requireEmitted("AdminSecondhandCompletionGroup.paymentChannel",
                                    group.paymentChannel()),
                            group.paidOrderCount(), group.giftOrderCount(), group.fullyRefundedOrderCount(),
                            group.testOrderCount()))
                    .toList());
        }
        return new StatsOverviewView(resolvedTo, V2Wire.tenant(actor.tenantId()),
                AdminStateVocabulary.requireEmitted("AdminStatsOverview.scope", "CURRENT_TENANT"),
                effectiveRangeDays, resolvedFrom, totals, toQueueView(queues), toFunnelView(funnel),
                new OpsView(ops.onSaleListingCount(), ops.avgOnSalePriceMinor(), totals.currency(),
                        ops.pendingErrandAcceptCount(), ops.todayActiveUserCount()),
                series,
                List.of(new TenantStat(V2Wire.tenant(actor.tenantId()), null, totals)), false, efficiency, completions);
    }

    /**
     * 跨校统计明细（读 {@code cross_tenant_analytics_view}）：平台管理员 + 显式学校白名单。
     *
     * <p>与 {@code /stats/overview} 的边界：后者只回本校汇总，不接受学校集合；跨校必须走
     * 本入口，由 {@code AdminQueryService#crossTenantStats} 逐校校验
     * {@code viewScopeAllowed} 并落 {@code CROSS_TENANT_READ} 审计。
     */
    @GetMapping("/stats/cross-tenant")
    public CrossTenantStatsView crossTenantStats(@RequestParam List<Long> schools,
                                                 @RequestParam String metric,
                                                 @RequestParam Instant from,
                                                 @RequestParam Instant to,
                                                 HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        List<CrossTenantReadGateway.CrossMetric> rows =
                adminQueries.crossTenantStats(actor, schools, metric, from, to);
        return new CrossTenantStatsView(V2Wire.tenant(actor.tenantId()), metric, from, to,
                rows.stream().map(row -> new CrossTenantMetricView(row.metricDate(), V2Wire.tenant(row.tenantId()),
                        row.metric(), row.value())).toList(), rows.size());
    }

    /** 跨校指标字典：下拉与校验共用 {@link CrossTenantMetricCatalog} 这一份，空视图也有值。 */
    @GetMapping("/stats/cross-tenant/metrics")
    public List<String> crossTenantMetrics(HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        if (!actor.isPlatformAdmin()) {
            throw ErrorCode.ACCESS_DENIED.of("跨校统计只允许平台管理员");
        }
        return CrossTenantMetricCatalog.METRICS;
    }

    /**
     * 派生重算（W2-P-P1-001）：把事实表按天按校重算进读模型。
     *
     * <p>幂等：先删窗口内授权学校旧行再重写，重复调用结果一致。刻意做成显式触发而不是
     * 隐藏定时任务——本仓没有调度设施，多副本下自造轮询会互相踩写。
     */
    @PostMapping("/stats/cross-tenant/refresh")
    public CrossTenantRefreshView refreshCrossTenant(@RequestBody CrossTenantRefreshRequest body,
                                                     HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        // 契约把 Idempotency-Key 声明为 required（全仓写操作同一约定，见契约 (vi)）。这里不"收下就丢"：
        // 本动作的恰好一次不靠键——窗口内旧行先删再重写，同体重放结果一致；键只做形状校验，
        // 缺头 400，让客户端显式带上重试意识。
        if (com.feige.v2.web.security.V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("跨校派生重算必须携带 Idempotency-Key 头");
        }
        if (body == null || body.from() == null || body.to() == null) {
            throw ErrorCode.VALIDATION_FAILED.of("派生窗口缺失");
        }
        int rows = adminQueries.refreshCrossTenantStats(actor, body.schools(), body.from(), body.to());
        return new CrossTenantRefreshView(body.from(), body.to(), body.schools() == null ? 0 : body.schools().size(),
                rows);
    }

    public record CrossTenantRefreshRequest(List<Long> schools, LocalDate from, LocalDate to) {
    }

    public record CrossTenantRefreshView(LocalDate from, LocalDate to, int schoolCount, int rowsWritten) {
    }

    public record CrossTenantStatsView(String scopeTenantId, String metric, Instant from, Instant to,
                                       List<CrossTenantMetricView> items, int rowCount) {
    }

    public record CrossTenantMetricView(LocalDate metricDate, String tenantId, String metric, BigDecimal value) {
    }

    /**
     * 留存报表（运营报表扩展）：基于 device_session 反推每日 DAU 队列，
     * 计算次日与第 7 日留存。窗口上限 92 天（与 AdminQueryService#retentionCohortsWithinTenant 同闸）。
     *
     * <p>诚实边界：cohortDate+7 仍在未来时 retainedDay7 下发 null（不是 0），前端显示"—"；
     * 首次上线后开始累积，早期 cohort 的第 7 日留存为 null 属正常，不是故障。
     */
    @GetMapping("/stats/retention")
    public RetentionReportView statsRetention(@RequestParam(required = false) Integer rangeDays,
                                              @RequestParam(required = false) Instant from,
                                              @RequestParam(required = false) Instant to,
                                              HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        Instant resolvedTo = to != null ? to : Instant.now();
        Instant resolvedFrom;
        if (from != null) {
            if (!resolvedTo.isAfter(from)) {
                throw ErrorCode.VALIDATION_FAILED.of("留存时间窗非法：to 必须晚于 from");
            }
            resolvedFrom = from;
        } else {
            int days = rangeDays == null ? 30 : rangeDays;
            if (days < 1 || days > 92) {
                throw ErrorCode.VALIDATION_FAILED.of("rangeDays 必须在 1~92");
            }
            resolvedFrom = resolvedTo.minus(java.time.Duration.ofDays(days));
        }
        List<RetentionCohortView> cohorts = adminQueries
                .retentionCohortsWithinTenant(actor, resolvedFrom, resolvedTo)
                .stream()
                .map(row -> new RetentionCohortView(row.cohortDate(), row.cohortSize(),
                        row.retainedNextDay(), row.retainedDay7()))
                .toList();
        return new RetentionReportView(resolvedTo, V2Wire.tenant(actor.tenantId()),
                AdminStateVocabulary.requireEmitted("AdminRetentionReport.scope", "CURRENT_TENANT"),
                cohorts);
    }

    public record RetentionReportView(Instant generatedAt, String tenantId, String scope,
                                      List<RetentionCohortView> cohorts) {
    }

    public record RetentionCohortView(String cohortDate, long cohortSize, long retainedNextDay,
                                      Long retainedDay7) {
    }

    private static List<SeriesPoint> dailySeriesView(List<AdminReadGateway.DailySeriesRow> rows, String currency) {
        Map<String, Map<String, Long>> byDate = new LinkedHashMap<>();
        for (AdminReadGateway.DailySeriesRow row : rows) {
            byDate.computeIfAbsent(row.date(), key -> new LinkedHashMap<>()).put(row.metric(), row.value());
        }
        List<SeriesPoint> points = new ArrayList<>();
        for (Map.Entry<String, Map<String, Long>> entry : byDate.entrySet()) {
            Map<String, Long> values = entry.getValue();
            points.add(new SeriesPoint(entry.getKey(),
                    values.getOrDefault("newContentCount", 0L),
                    values.getOrDefault("newVerificationCount", 0L),
                    values.getOrDefault("newSessionCount", 0L),
                    values.getOrDefault("newUserCount", 0L),
                    values.getOrDefault("orderCount", 0L),
                    values.getOrDefault("gmvAmountMinor", 0L), currency,
                    values.getOrDefault("newCommentCount", 0L),
                    values.getOrDefault("errandOrderCount", 0L),
                    values.getOrDefault("errandGmvAmountMinor", 0L),
                    values.getOrDefault("secondhandOrderCount", 0L),
                    values.getOrDefault("secondhandGmvAmountMinor", 0L),
                    values.getOrDefault("secondhandPlatformRevenueMinor", 0L),
                    values.getOrDefault("errandPlatformFeeMinor", 0L),
                    values.getOrDefault("secondhandOrderCompletedCount", 0L),
                    values.getOrDefault("errandOrderCompletedCount", 0L),
                    values.getOrDefault("secondhandGiftOrderCount", 0L),
                    values.getOrDefault("secondhandGiftOrderCompletedCount", 0L),
                    values.getOrDefault("secondhandOfflineSoldListingCount", 0L)));
        }
        return List.copyOf(points);
    }

    private static QueuesView toQueueView(AdminReadGateway.QueuesOverview queues) {
        return new QueuesView(queues.pendingContentCount(), queues.overdueContentCount(),
                queues.pendingReportCount(), queues.pendingVerificationCount(),
                queues.pendingSecondhandReviewCount(), queues.openFeedbackCount(),
                queues.openRescueTaskCount(), queues.pendingApprovalCount(), queues.staleFeedbackCount());
    }

    private static FunnelView toFunnelView(AdminReadGateway.FunnelStats funnel) {
        return new FunnelView(funnel.listingCreatedCount(), funnel.orderCreatedCount(),
                funnel.orderPaidCount(), funnel.orderCompletedCount(), funnel.errandOrderCreatedCount(),
                funnel.errandOrderAcceptedCount(), funnel.errandOrderDeliveredCount(),
                funnel.errandOrderCompletedCount());
    }

    /**
     * 契约 {@code AdminStatsOverview}（V69 扩展）：from/queues/series 三格新增，
     * totals/tenants/truncated 保持既有口径不变。
     */
    public record StatsOverviewView(Instant generatedAt, String tenantId, String scope, int rangeDays,
                                    Instant from, StatMetrics totals, QueuesView queues, FunnelView funnel,
                                    OpsView ops, List<SeriesPoint> series, List<TenantStat> tenants,
                                    boolean truncated, SecondhandEfficiencyView secondhandEfficiency,
                                    SecondhandCompletionView secondhandCompletions) {
    }

    public record SecondhandCompletionView(Instant asOf, String campusId, List<SecondhandCompletionGroupView> groups) {
    }

    public record SecondhandCompletionGroupView(String deliveryMode, String paymentChannel, long paidOrderCount,
                                                long giftOrderCount, long fullyRefundedOrderCount, long testOrderCount) {
    }

    public record SecondhandEfficiencyView(int version, Instant asOf, long matureListingCount,
                                           long immatureListingCount, long soldWithinSevenDaysCount,
                                           long completedListingCount, Long medianCompletionSeconds,
                                           long fullyRefundedOrderCount, String category, String tradeMode,
                                           String campusId) {
    }

    /**
     * 运营驾驶舱存量事实（契约 {@code AdminOpsSnapshot}）：
     * 在售商品/均价、跑腿待接单、当日 DAU。三枚都不随时间窗变化。
     */
    public record OpsView(long onSaleListingCount, Long avgOnSalePriceMinor, String currency,
                          long pendingErrandAcceptCount, long todayActiveUserCount) {
    }

    /** 转化漏斗（M3）：窗口内各步独立事实数；转化率由页面按相邻两步计算。 */
    public record FunnelView(long listingCreatedCount, long orderCreatedCount, long orderPaidCount,
                             long orderCompletedCount, long errandOrderCreatedCount,
                             long errandOrderAcceptedCount, long errandOrderDeliveredCount,
                             long errandOrderCompletedCount) {
    }

    /**
     * 待办队列的存量计数（存量口径不看时间窗）。
     * pendingContentCount 与 overdueContentCount 是包含关系（超时 ⊆ 待审核）；
     * staleFeedbackCount ⊆ openFeedbackCount（未结工单中首次响应逾期的子集）。
     */
    public record QueuesView(long pendingContentCount, long overdueContentCount, long pendingReportCount,
                             long pendingVerificationCount, long pendingSecondhandReviewCount,
                             long openFeedbackCount, long openRescueTaskCount, long pendingApprovalCount,
                             long staleFeedbackCount) {
    }

    /** 按天序列点（UTC 日界）；没发生事实的日期由前端补零。运营报表扩展格均为 0（无事实即 0，不下发 null）。 */
    public record SeriesPoint(String date, long newContentCount, long newVerificationCount,
                              long newSessionCount, long newUserCount, long orderCount, long gmvAmountMinor,
                              String currency,
                              long newCommentCount, long errandOrderCount, long errandGmvAmountMinor,
                              long secondhandOrderCount, long secondhandGmvAmountMinor,
                              long secondhandPlatformRevenueMinor, long errandPlatformFeeMinor,
                              long secondhandOrderCompletedCount, long errandOrderCompletedCount,
                              long secondhandGiftOrderCount, long secondhandGiftOrderCompletedCount,
                              long secondhandOfflineSoldListingCount) {
    }

    public record StatMetrics(Long publishedContentCount, Long newContentCount, Long activeUserCount,
                              Long newVerificationCount, Long orderCount, Long gmvAmountMinor,
                              Long refundAmountMinor, Long onlineRiderCount, Long openClientErrorCount,
                              String currency) {
    }

    public record TenantStat(String tenantId, String tenantName, StatMetrics metrics) {
    }

    // ------------------------------------------------------------------ 私有

    private static AuditLogView toView(OperationAuditEntry entry) {
        // state 是"门禁对本次动作的结论"，来自 operation_audit.outcome（V28）：
        //   ALLOWED → APPLIED；DENIED → DENIED；列里是 NULL → UNKNOWN。
        // NULL 只有一种含义：这行写在 V28 之前，结论不可考。**不许**把它折进 APPLIED——
        // 那等于替一次可能被拒掉的动作出具"已生效"证明（前端 capability 登记过的那条就是这个坑）。
        // 动作的业务结局（结算命令幂等重放 NO_OP、资金侧 REJECTED）在 after_summary 里，不占用这一格。
        return new AuditLogView(entry.id().value(), entry.actorId().value(),
                AdminStateVocabulary.emitOrOmit("AuditLog.actorRole",
                        entry.actorRole() == null ? null : entry.actorRole().name()),
                V2Wire.tenant(entry.tenantId()), entry.action(),
                entry.targetType(), entry.targetId() == null ? null : entry.targetId().value(),
                AdminStateVocabulary.requireEmitted("AuditLog.state", stateOf(entry), entry.id()), entry.reason(),
                entry.ipPrefix(), entry.traceId(), entry.occurredAt());
    }

    /** 三态映射收在这里：新增取值必须同时改契约 {@code AuditLog.state} 的枚举与页面文案表。 */
    private static String stateOf(OperationAuditEntry entry) {
        if (entry.outcome() == null) {
            return "UNKNOWN";
        }
        return entry.outcome() == Outcome.DENIED ? "DENIED" : "APPLIED";
    }

    private static PublicId parseCursor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return PublicId.parse(raw);
        } catch (IllegalArgumentException malformed) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
    }

    /**
     * 契约把 {@code actorId} 声明成 {@code UuidV7}：填错要回 400，不能回 500。
     * 裸 {@code PublicId.parse} 抛的是 {@code IllegalArgumentException}，落进兜底分支就成了
     * {@code INTERNAL_ERROR}——调用方（管理端审计页）当时只能自己在前端补一道形状守卫，
     * 那是替服务端圆场（§26 W7 登记过）。
     */
    private static PublicId parseActorId(String raw) {
        try {
            return PublicId.parse(raw);
        } catch (IllegalArgumentException malformed) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("标识必须是合法的 UUIDv7");
        }
    }
}
