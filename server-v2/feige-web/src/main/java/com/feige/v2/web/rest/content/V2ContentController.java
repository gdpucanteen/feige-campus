package com.feige.v2.web.rest.content;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.content.application.AuthorPresentation;
import com.feige.v2.content.application.CommandContext;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.application.ContentDetailView;
import com.feige.v2.content.application.ContentListItem;
import com.feige.v2.content.application.ContentOperationResult;
import com.feige.v2.content.application.ContentOutletService;
import com.feige.v2.content.application.ContentPartyState;
import com.feige.v2.content.application.ContentPollState;
import com.feige.v2.content.application.OutletProjection;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.content.domain.ContentRecord;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.MediaRef;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.port.MediaAccessPort;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 内容正文的交付面（契约 {@code listContents} / {@code createContent} / {@code getContent} /
 * {@code updateContent} / {@code deleteContent} / {@code repostContent}）。
 *
 * <p>本类只做四件事：取服务端签名的租户与身份快照、把契约字段绑成 DTO、调用 application service、
 * 把领域视图翻成契约形状。可见性判定、匿名别名、状态机、幂等重放、列表候选过滤全部留在
 * {@link ContentApplicationService}（写）与 {@link ContentOutletService}（读）里：
 * 交付层重复实现一份判定只会漏，而内容正文恰恰是"绕过闸门探测是否存在"的高发面。
 *
 * <p><b>写后回读</b>：POST/PATCH 的响应是完整的 {@code Content}，而
 * {@link ContentOperationResult} 只带 ID/状态/版本，缺 kind 与 createdAt 等契约必填字段。
 * 因此写完用 {@link CommandContext#viewerAccess(long)} 派生的<b>同一份</b>读者快照回读一次详情
 * （内容侧要求"写完自己回读也要过同一把策略闸门"）。多一次读取换掉的是"客户端看到的状态源
 * 与后续 GET 不一致"。
 *
 * <p><b>页大小</b>：契约 {@code limit} 允许 1~100，而 {@code ContentApplicationService.feed} /
 * {@code profileFeed} 会经 {@code ContentPolicyConfiguration.clampPageSize} 静默压到 50
 * （生产默认 maxPageSize=50）。本类不做钳制也不假装钳制，只把契约值原样传下去。
 *
 * <p><b>契约与领域的词汇差</b>（映射集中在本类底部，宁可显式折叠也不新造线上取值）：
 * <ul>
 *   <li>{@code kind}：契约 ContentKind 4 值（POST/QUESTION/PHOTO/REPOST）与领域 ContentType
 *       同名直映；POLL 已随存量核验摘除（2026-10-05），未知 kind 在 Jackson 绑定层 400；
 *       响应里的 ANNOUNCEMENT/DRAFT 在契约里没有枚举位，并入语义最近的
 *       {@code POST}——前端因此无法区分"草稿"与"帖子"，需契约补枚举；</li>
 *   <li>{@code state}：契约 ContentState 5 值缺 DRAFT/ARCHIVED。UNDER_REVIEW→PENDING_REVIEW、
 *       DRAFT→PENDING_REVIEW、HIDDEN→REMOVED、ARCHIVED→REMOVED，其余同名；</li>
 *   <li>{@code stats}：<b>详情出口已接线</b>（V-14 2026-11-02）——放行详情按事实表/评论/表态/转发
 *       四源聚合出 ContentStats 五格真实计数，端口缺席或查询降级时逐字段缺席（不填"看起来合理"的值）；
 *       <b>列表/搜索摘要出口仍恒缺席</b>：content_fact 是全库增长最快的事实表（V51 留档），
 *       列表是系统最热读路径且现不做任何事实表读，逐页五格聚合（≥4 次 IN 范围扫/页）成本
 *       不可接受——前端列表也相应不渲染计数（缺席≠假 0）。列表要补计数须先立卡做批量聚合
 *       端口并给出页级成本判据，不在本出口顺手扩散；</li>
 *   <li>{@code boardName}、{@code pollOptions}、{@code repostRoot}、{@code updatedAt}：
 *       领域出口不携带这些事实，
 *       响应里一律省略（应用配置 {@code default-property-inclusion: non_null}），
 *       不填"看起来合理"的值。{@code title} 曾经也在这一列里——那是错的：
 *       {@code content.title} 列自 V1 基线就存在，只是聚合与仓储没把它接上；</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2/contents")
public class V2ContentController {

    private final ContentApplicationService contents;
    private final ContentOutletService outlets;
    private final StudentVerificationApplicationService profiles;
    private final MediaAccessPort mediaAccess;

    public V2ContentController(ContentApplicationService contents, ContentOutletService outlets,
                               StudentVerificationApplicationService profiles, MediaAccessPort mediaAccess) {
        this.contents = Objects.requireNonNull(contents, "contents");
        this.outlets = Objects.requireNonNull(outlets, "outlets");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.mediaAccess = Objects.requireNonNull(mediaAccess, "mediaAccess");
    }

    // ------------------------------------------------------------------ 列表

    /**
     * 内容列表（契约 {@code GET /api/v2/contents}）。
     *
     * <p>作用域由查询参数决定，只有三种可表达形态：带 {@code authorId} 走用户主页
     * （{@link ContentApplicationService#profileFeed}）、带 {@code boardId} 走板块
     * （{@link ContentOutletService#list} + {@code Scope.BOARD}）、都不带走学校信息流
     * （{@link ContentApplicationService#feed}）。三者内部都是同一条 {@code canList} 过滤链，
     * 返回条数可以少于 {@code limit}——那是策略丢弃了无权条目，本类不回填也不解释。
     *
     * <p>{@code kind} 参数全作用域支持（2026-11-07 修正注释；此前注释声称"无法兑现、显式 503"，
     * 与实现相悖——{@code parseFilterKind} + 各作用域的 type 谓词重载已落地，非法值 400）。
     *
     * <p>页长口径：feed/authorHome 路径经 {@code ContentPolicyConfiguration.clampPageSize}
     * 静默压到配置上限（默认 50）；board 路径刻意不引配置依赖，仅受契约 1~100 与
     * {@link ContentListQuery} 构造期硬闸约束（上限 100）——两口径并存登记在案。
     */
    @GetMapping
    public ContentPage listContents(@RequestParam(required = false) String cursor,
                                    @RequestParam(defaultValue = "20") int limit,
                                    @RequestParam(required = false) String boardId,
                                    @RequestParam(required = false) String authorId,
                                    @RequestParam(required = false) String kind,
                                    HttpServletRequest request) {
        // 先建读者上下文：未认证一律 401，能力缺口的 503 不允许变成匿名请求的探测面。
        ViewerAccess viewer = viewer(request);
        boolean hasAuthor = notBlank(authorId);
        boolean hasBoard = notBlank(boardId);
        if (hasAuthor && hasBoard) {
            throw ErrorCode.VALIDATION_FAILED.of("authorId 与 boardId 只能二选一：列表作用域必须是单一维度");
        }
        long tenantId = viewer.activeTenantId();
        String pageCursor = blankToNull(cursor);
        ContentType type = parseFilterKind(kind);
        if (hasAuthor) {
            return pageOf(type == null
                    ? contents.profileFeed(viewer, tenantId, requireId(authorId), pageCursor, limit)
                    : contents.profileFeed(viewer, tenantId, requireId(authorId), pageCursor, limit, type));
        }
        if (hasBoard) {
            // 板块作用域在 application 层没有入口，只能直接构造查询条件；includePinned 与 feed/authorHome 同口径。
            // 这条路径也不经过 clampPageSize，因此 limit 只受契约 1~100 与 ContentListQuery 构造期校验约束。
            return pageOf(outlets.list(viewer, new ContentListQuery(ContentListQuery.Scope.BOARD, tenantId,
                    null, requireId(boardId), null, pageCursor, limit, true, type)));
        }
        return pageOf(type == null
                ? contents.feed(viewer, tenantId, pageCursor, limit)
                : contents.feed(viewer, tenantId, pageCursor, limit, type));
    }

    // ------------------------------------------------------------------ 详情

    /**
     * 作者中心「我的帖子」（契约 {@code listMyContents}）：作者本人视角，含标题、正文摘要、
     * 审核状态与驳回原因。归属只取签名账号；DELETED 软删终态不展示。
     *
     * <p>这是发布/驳回闭环的读出口：没有它，作者只能看到「发布成功」toast，却永远找不到
     * 审核中/未通过的内容，更不知道驳回原因。
     */
    @GetMapping("/mine")
    public MyContentPage listMyContents(@RequestParam(required = false) String cursor,
                                        @RequestParam(defaultValue = "20") int limit,
                                        HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        CursorPage<ContentRecord> page = contents.myContents(actor.tenantId(), actor.actorId(),
                blankToNull(cursor), limit);
        return new MyContentPage(page.items().stream().map(V2ContentController::myContentView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 本人全文读取独立于公共详情；可信账号/租户的归属检查由应用服务统一执行。 */
    @GetMapping("/mine/{id}")
    public MyContentDetailView getMyContent(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        ContentRecord record = contents.myContent(actor.tenantId(), actor.actorId(), requireId(id));
        var review = record.review();
        return new MyContentDetailView(record.id().value(), record.status().name(), record.title(),
                record.body(), review != null && !review.approved() ? review.reason() : null, record.revision());
    }

    /**
     * 内容详情（契约 {@code GET /api/v2/contents/{id}}）。
     *
     * <p>命中访问策略时领域返回<b>占位视图</b>（{@code body.allowed()==false} + 占位文案 +
     * 作者不披露）而不是抛异常，所以这里是 200 + {@code accessGranted:false}：
     * 契约的 {@code accessGranted} 就是为这条分支存在的。本类不改写成 403，也不把占位文案
     * 放进 {@code body}——那会让"正文"字段里出现一句策略提示语。
     */
    @GetMapping("/{id}")
    public ContentView getContent(@PathVariable String id, HttpServletRequest request) {
        return viewOf(outlets.detail(viewer(request), requireId(id)));
    }

    // ------------------------------------------------------------------ 写

    /**
     * 发布（契约 {@code POST /api/v2/contents}）。
     *
     * <p>{@code mediaIds} 的解析在交付层完成（ID → {@link MediaRef} 事实）：存在、归属作者、
     * 可用态（审核通过、未隔离、未删除）、仅图片、上限 9 张——任何一项不成立都是 400。
     * 解析出的引用再随命令进入领域，{@code ContentApplicationService.publish} 内部的
     * {@code requireUsable} 以同一端口复核（两层各司其职：交付层管契约形状，领域管写入纪律）。
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ContentView createContent(@RequestBody @Valid ContentCreateRequest body, HttpServletRequest request) {
        CommandContext ctx = commandContext(request);
        ContentOperationResult posted = contents.publish(ctx, new ContentCommands.Publish(
                typeOf(body.kind()), body.boardId(), body.title(), body.topicIds(), body.body(),
                attachableMedia(ctx, body.mediaIds()),
                domainVisibility(body.visibility()), Boolean.TRUE.equals(body.anonymous()), lostFactsOf(body),
                body.scheduledAt(), body.pollOptions(), body.threadRootId(), partyFactsOf(body.party())));
        return readBack(ctx, posted);
    }

    /**
     * 投票/改票（契约 {@code POST /api/v2/contents/{id}/poll/vote}，投票机制 2026-10-06）。
     * 一人一票由存储唯一键保证：重复投同一选项幂等返回同一状态；响应是投票后的完整投票态。
     */
    @PostMapping("/{id}/poll/vote")
    public ContentPollView votePoll(@PathVariable String id, @RequestBody @Valid PollVoteRequest body,
                                    HttpServletRequest request) {
        CommandContext ctx = commandContext(request);
        ContentPollState state = contents.votePoll(ctx, requireId(id), body.optionId());
        return pollViewOf(state);
    }

    /**
     * 局部修改（契约 {@code PATCH /api/v2/contents/{id}}）。
     *
     * <p>领域编辑命令只接受"正文/标题/媒体/话题"四项，且 {@code null} 一律是"这一项不改写"：
     * 可见性与状态不在编辑命令的形状里——{@code visibility} 在发布时冻结进快照（改它等于改写
     * 历史口径），{@code state} 只能由审核与管理动作迁移（见 {@code POST /api/v2/admin/contents}）；
     * 契约的 {@code ContentUpdateRequest} 干脆没有这两个字段，请求体里出现即被
     * {@code fail-on-unknown-properties} 挡成 400，不存在"收下后静默丢弃"的路径。
     *
     * <p>{@code mediaIds} 三态语义在此显式分派：<b>缺席（null）= 保留原媒体</b>——命令携带
     * {@code null}，领域不动媒体；空数组 = 显式清空——命令携带空表；非空 = 整体替换为这一批
     * （过 {@link #attachableMedia} 的归属/可用态/图片/上限校验）。缺席若也被映射成空表，
     * 一次只想改标题的 PATCH 就会把配图静默抹掉。
     * 想清空标题要显式传空串（领域把空白归一为 null），传 {@code null} 或不传都是保留原标题。
     *
     * <p>客户端回传详情中的 {@code version} 作为 {@code expectedVersion}，领域事务在写入前
     * 比对内容修订号；数据库的 lockVersion CAS 仍防止比对后的并发写入。两种冲突均返回 409。
     */
    @PatchMapping("/{id}")
    public ContentView updateContent(@PathVariable String id, @RequestBody @Valid ContentUpdateRequest body,
                                     HttpServletRequest request) {
        CommandContext ctx = commandContext(request);
        if (body.body() == null && body.title() == null && body.mediaIds() == null && body.topicIds() == null) {
            // 各项都缺省就等于一次空写：领域会把"不改写"如实执行，但 revision 仍会推进，
            // 一次误发的 PATCH 不该让内容多一个版本并重投索引事件。
            throw ErrorCode.VALIDATION_FAILED.of("body、title、mediaIds、topicIds 至少给一项：编辑用例只改写这些字段");
        }
        // 缺席 = 不改写（领域约定 null）；只有请求真的带来 mediaIds 才解析成媒体事实（含空数组清空）。
        List<MediaRef> media = body.mediaIds() == null ? null : attachableMedia(ctx, body.mediaIds());
        ContentOperationResult edited = contents.edit(ctx, requireId(id),
                new ContentCommands.Edit(body.body(), media, body.topicIds(), body.title()),
                body.expectedVersion());
        return readBack(ctx, edited);
    }

    /** 软删除：领域推进状态机、释放媒体配额、发索引删除事件；这些都不需要交付层复述。 */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteContent(@PathVariable String id, HttpServletRequest request) {
        contents.delete(commandContext(request), requireId(id));
    }

    /**
     * 重新提交审核（契约 {@code submitMyContent}）：仅 DRAFT 可提交，状态机在领域内裁决。
     * 成功后按真实状态回执（机审可已发布；未到预约时刻仍为 UNDER_REVIEW）。
     */
    @PostMapping("/{id}/submit")
    public MyContentSubmitReceipt submitMyContent(@PathVariable String id, HttpServletRequest request) {
        CommandContext ctx = commandContext(request);
        ContentOperationResult result = contents.submitForReview(ctx, requireId(id));
        return new MyContentSubmitReceipt(result.contentId().value(), result.status().name());
    }

    /**
     * 转发（契约 {@code POST /api/v2/contents/{id}/repost}）。
     *
     * <p>路径 {@code {id}} 与请求体 {@code rootContentId} 是同一件事的两个入口，必须一致：
     * 允许二者背离就等于让客户端把"附言挂在 A 上"写成"引用 B"。源内容能否被转发由内容域按
     * {@code canInteract(REPOST)} 裁决——读不到源正文的人不允许转发，本类不复制该判定。
     */
    @PostMapping("/{id}/repost")
    @ResponseStatus(HttpStatus.CREATED)
    public ContentView repostContent(@PathVariable String id, @RequestBody @Valid ContentRepostRequest body,
                                     HttpServletRequest request) {
        CommandContext ctx = commandContext(request);
        PublicId source = requireId(id);
        if (!source.equals(body.rootContentId())) {
            throw ErrorCode.VALIDATION_FAILED.of("rootContentId 必须与路径中的源内容 ID 一致");
        }
        ContentOperationResult reposted = contents.repost(ctx, new ContentCommands.Repost(source, body.comment(),
                null, List.of(), List.of(), domainVisibility(body.visibility()), false));
        return readBack(ctx, reposted);
    }

    // ------------------------------------------------------------------ 契约形状（请求）

    /**
     * 契约 {@code ContentCreateRequest}；未声明字段由 {@code fail-on-unknown-properties} 拒成 400。
     * {@code mediaIds} 上限 9（与契约 description 同口径），语义见 {@link #createContent}。
     * {@code party} 仅 kind=PARTY 可带（缺席 = 非组局；领域侧做类型-事实配对终审）。
     */
    public record ContentCreateRequest(@NotNull ContentKind kind, PublicId boardId,
                                       @Size(max = 120) String title,
                                       @NotBlank @Size(max = 20_000) String body,
                                       @Size(max = 9) List<PublicId> mediaIds,
                                       @Size(max = 10) List<PublicId> topicIds,
                                       @Size(max = 4) List<@Size(max = 64) String> pollOptions,
                                       PublicId threadRootId,
                                       Visibility visibility, Boolean anonymous,
                                       Instant scheduledAt, @Valid PartyFactsRequest party, @Valid LostAndFoundInput lostAndFound) {
    }

    /**
     * 契约 {@code PartyFactsInput}（组局 v1）：组局时间/报名截止/地点/人数上限。
     * 地点 1~128、人数 2~500、截止不晚于组局时间的终审在领域 {@code PartyFacts} 构造期；
     * "组局时间必须晚于当前时刻"用服务端时钟在应用服务裁决，交付层不复制。
     */
    public record PartyFactsRequest(@NotNull Instant partyAt, Instant signupDeadlineAt,
                                    @NotBlank @Size(max = 128) String location,
                                    @NotNull Integer capacity) {
    }

    public record LostAndFoundInput(@NotNull com.feige.v2.content.domain.LostAndFoundInfo.Orientation orientation,
                                    @NotBlank @Size(max = 80) String itemCategory, @NotNull Instant occurredAt) {}

    public record LostAndFoundView(String orientation, String itemCategory, Instant occurredAt, boolean resolved) {}

    private static com.feige.v2.content.domain.LostAndFoundInfo lostFactsOf(ContentCreateRequest body) {
        var facts = body.lostAndFound();
        if ((body.kind() == ContentKind.LOST_AND_FOUND) != (facts != null)) {
            throw ErrorCode.VALIDATION_FAILED.of("失物招领类型与失物信息必须同时提供");
        }
        return facts == null ? null : new com.feige.v2.content.domain.LostAndFoundInfo(facts.orientation(),
                facts.itemCategory().strip(), body.body(), body.boardId(), facts.occurredAt(), false, null, null);
    }

    /** 契约 {@code PollVoteRequest}：投票/改票共用（一人一票，重复投同一选项幂等）。 */
    public record PollVoteRequest(@NotNull PublicId optionId) {
    }

    /**
     * 契约 {@code ContentUpdateRequest}（{@code expectedVersion} 必填，处理口径见 {@link #updateContent}）。
     * {@code mediaIds}/{@code topicIds} 缺席 = 保留原值，空数组 = 清空，非空 = 整体替换。
     */
    public record ContentUpdateRequest(@Size(max = 20_000) String body, @Size(max = 120) String title,
                                       @Size(max = 9) List<PublicId> mediaIds,
                                       @Size(max = 10) List<PublicId> topicIds,
                                       @NotNull @Positive Long expectedVersion) {
    }

    /** 契约 {@code ContentRepostRequest}。 */
    public record ContentRepostRequest(@NotNull PublicId rootContentId, @Size(max = 2_000) String comment,
                                       Visibility visibility) {
    }

    /**
     * 契约 {@code ContentKind}（论坛 P1-17 收敛后于同日落地 QUESTION/PHOTO：ContentType 已扩列）。
     * POLL 已随存量核验摘除（2026-10-05）后又随 V57 投票机制回归；PARTY 为组局 v1（2026-10-14）。
     */
    public enum ContentKind {
        POST, QUESTION, VENT, PHOTO, LOST_AND_FOUND, REPOST, POLL, PARTY
    }

    /** 契约 {@code Visibility}。 */
    public enum Visibility {
        PUBLIC, SCHOOL_ONLY, PRIVATE, FRIENDS_ONLY
    }

    // ------------------------------------------------------------------ 契约形状（响应）
    //
    //  四条出口（列表、详情、信息流、搜索）共用这一组视图类型与映射函数：线上形状只有一份真相，
    //  不可能出现"feed 与 contents 两个页面对同一条内容给出不同字段"的漂移。

    /** 契约 {@code ContentListResponse}。 */
    public record ContentPage(List<ContentView> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 契约 {@code Content}。
     *
     * <p>{@code accessGranted=false} 时只出现 {@code excerpt}（策略占位文案）而不出现
     * {@code body}：契约对正文字段的口径就是"被策略拒绝时不下发正文，只下发 excerpt 占位"。
     * {@code title} 与正文同级脱敏——被拒时它同样不下发（契约里 title 是可选字段）。
     */
    /** 作者中心单条投影：标题/摘要/驳回原因只对本人下发；DELETED 不投影。 */
    private static MyContentView myContentView(ContentRecord record) {
        var review = record.review();
        String rejectReason = review != null && !review.approved() ? review.reason() : null;
        return new MyContentView(record.id().value(), record.type().name(), record.status().name(),
                record.title(), summaryOf(record.body()), rejectReason, record.createdAt(),
                record.publishedAt(), record.revision(), record.status() == ContentStatus.DRAFT,
                record.visibility().anonymous(), record.reviewDueAt(), record.scheduledAt(), record.publishAt(),
                review == null ? null : review.approved());
    }

    private static String summaryOf(String body) {
        if (body == null) return "";
        int max = 120;
        if (body.codePointCount(0, body.length()) <= max) return body;
        return body.substring(0, body.offsetByCodePoints(0, max)) + "…";
    }

    /** 契约 {@code MyContent}：作者中心列表项。 */
    public record MyContentView(String id, String kind, String status, String title, String summary,
                                String rejectReason, Instant createdAt, Instant publishedAt, long revision,
                                boolean canResubmit, boolean anonymous, Instant reviewDueAt, Instant scheduledAt,
                                Instant publishAt, Boolean reviewApproved) {
    }

    /** 本人编辑必要投影：不含作者标识、内部机审详情或其他业务字段。 */
    public record MyContentDetailView(String id, String status, String title, String body,
                                      String rejectReason, long revision) {
    }

    /** 契约 {@code MyContentListResponse}。 */
    public record MyContentPage(List<MyContentView> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code MyContentSubmitReceipt}：提交后的实际状态（审核中或机审已发布）。 */
    public record MyContentSubmitReceipt(String id, String state) {
    }

    public record ContentView(String id, String kind, String state, String visibility, String boardId,
                              AuthorView author, String title, String body, String excerpt, List<String> mediaIds,
                              List<TopicView> topics, ContentPollView poll, ContentPartyView party,
                              StatsView stats, String threadRootId,
                              String repostOf, boolean accessGranted, Long policyVersion, Long version,
                              Instant createdAt, Long hotScore, Boolean ownedByViewer, LostAndFoundView lostAndFound) {
    }

    /**
     * 契约 {@code ContentStats}：五格真实计数，仅详情出口下发（口径与降级边界见类注释）。
     * primitive long 保证 stats 对象一旦出现，五个格子都如实出现（无事实即 0，不缺席）。
     */
    public record StatsView(Long viewCount, Long commentCount, Long reactionCount, Long repostCount,
                            Long favoriteCount, Long viewerCount, Long newViewerCount,
                            Long actualReactionCount) {
    }

    /** 契约 {@code TopicRef}：内容挂载话题的对外投影（话题系统 v1）。 */
    public record TopicView(String id, String name) {
    }

    /** 契约 {@code ContentPollState}：投票帖读态（选项含 0 计数；myOptionId 未投缺席）。 */
    public record ContentPollView(List<PollOptionView> options, long totalVoters, String myOptionId) {
    }

    /**
     * 契约 {@code ContentPartyState}：组局读态（组局 v1）。
     * {@code viewerJoined} 与 {@code full} 是详情/写回执出口的事实，列表轻量摘要恒缺席
     * （non_null 序列化下输出里直接不出现，与契约"列表摘要不带"逐字一致）。
     */
    public record ContentPartyView(Instant partyAt, Instant signupDeadlineAt, String location,
                                   int capacity, int signedUpCount, Instant closedAt, Boolean viewerJoined,
                                   Boolean full) {
    }

    /** 契约 {@code ContentPollState.OptionState}。 */
    public record PollOptionView(String id, String label, long voteCount) {
    }

    private static ContentPollView pollViewOf(ContentPollState state) {
        if (state == null) {
            return null;
        }
        return new ContentPollView(state.options().stream()
                .map(option -> new PollOptionView(option.optionId().value(), option.label(), option.voteCount()))
                .toList(), state.totalVoters(),
                state.myOptionId() == null ? null : state.myOptionId().value());
    }

    /**
     * 组局读态 → 契约形状（组局 v1）：基础四格（时间/截止/地点/容量）+ 当前报名数；
     * {@code viewerJoined}/{@code full} 按出口传入——详情带真实值，列表摘要传 null（输出缺席）。
     */
    private static ContentPartyView partyViewOf(ContentPartyState state, boolean withViewerFacts) {
        if (state == null) {
            return null;
        }
        return new ContentPartyView(state.facts().partyAt(), state.facts().signupDeadlineAt(),
                state.facts().location(), state.facts().capacity(), state.signedUpCount(),
                state.closedAt(),
                withViewerFacts ? state.viewerJoined() : null,
                withViewerFacts ? state.full() : null);
    }

    /**
     * 契约 {@code AuthorSnapshotPublic} 的可用子集。
     *
     * <p>{@code authorId} 一律是领域给出的<b>对外标识</b>：正常内容是真实作者 ID，匿名或被策略
     * 脱敏时是稳定别名；真实 ID 在 {@link AuthorPresentation} 里已经不存在，本类无从泄露。
     * {@code verification} 由发布时固化的认证快照给出（缺省即领域没有这个事实）；
     * {@code avatarUrl} / {@code anonymous} / {@code disabled} 不在 {@link AuthorPresentation} 里，
     * 一律省略——尤其不按"多半已认证"猜一个 {@code verification}。
     */
    public record AuthorView(String authorId, String handle, boolean masked, String verification,
                             Boolean anonymous, String anonymousName, String anonymousAvatar) {
    }

    // ------------------------------------------------------------------ 映射（四条出口共用）

    /** 列表页 → 契约分页壳。 */
    public static ContentPage pageOf(CursorPage<ContentListItem> page) {
        return new ContentPage(page.items().stream().map(V2ContentController::viewOf).toList(), page.nextCursor(),
                page.hasMore());
    }

    /** 详情视图 → 契约 {@code Content}。 */
    public static ContentView viewOf(ContentDetailView detail) {
        OutletProjection projection = detail.body();
        boolean granted = projection != null && projection.allowed();
        String projected = projection == null ? null : projection.text();
        var lost = granted ? detail.lostAndFound() : null;
        return new ContentView(text(detail.contentId()), kindOf(detail.type()), stateOf(detail.status()),
                nameOf(detail.visibility()), text(detail.boardId()), authorOf(detail.author()), detail.title(),
                granted ? projected : null, granted ? null : projected,
                mediaIdsOf(detail), topicsOf(detail.topics()), pollViewOf(detail.poll()),
                partyViewOf(detail.party(), true),
                statsViewOf(detail.stats()),
                text(detail.threadRootId()),
                text(detail.sourceContentId()), granted,
                detail.policyVersion(), detail.revision(), detail.createdAt(), null,
                detail.ownedByViewer() ? Boolean.TRUE : null, lost == null ? null : new LostAndFoundView(
                        lost.orientation().name(), lost.itemCategory(), lost.occurredAt(), lost.resolved()));
    }

    /**
     * 列表项 → 契约 {@code Content}：列表只有摘要出口，因此 {@code body} 恒不出现；标题与 mediaIds 照常下发。
     * {@code stats} 恒缺席（null，non_null 序列化下不出现在响应里）——不是假 0，也不逐页聚合：
     * 成本判据登记在类注释（content_fact 是增长最快的事实表，列表是最热读路径）。
     */
    public static ContentView viewOf(ContentListItem item) {
        OutletProjection excerpt = item.excerpt();
        return new ContentView(text(item.contentId()), kindOf(item.type()), stateOf(item.status()),
                nameOf(item.visibility()), text(item.boardId()), authorOf(item.author()), item.title(),
                null, excerpt == null ? null : excerpt.text(),
                item.mediaIds().isEmpty() ? null : item.mediaIds(), topicsOf(item.topics()), null,
                partyViewOf(item.party(), false), statsViewOf(item),
                null,
                null, excerpt != null && excerpt.allowed(), item.policyVersion(), null, item.createdAt(),
                item.hotScore(), null, null);
    }

    /** 五格计数 → 契约形状：降级/缺席（null）时整个 stats 对象缺席，一旦出现则五格齐全（无事实即 0）。 */
    private static StatsView statsViewOf(com.feige.v2.content.port.ContentStatsQuery.Stats stats) {
        if (stats == null) {
            return null;
        }
        return new StatsView(stats.viewCount(), stats.commentCount(), stats.reactionCount(),
                stats.repostCount(), stats.favoriteCount(),
                stats.viewerCount(), stats.newViewerCount(), stats.actualReactionCount());
    }

    private static StatsView statsViewOf(ContentListItem item) {
        if (item.actualReactionCount() == null || item.reactionCount() == null) return null;
        return new StatsView(null, null, item.reactionCount(), null, null, null, null, item.actualReactionCount());
    }

    /** 话题投影 → 契约形状：空列表省略字段（无话题内容不带空数组噪音）。 */
    private static List<TopicView> topicsOf(List<com.feige.v2.content.application.TopicRef> topics) {
        if (topics == null || topics.isEmpty()) {
            return null;
        }
        return topics.stream().map(ref -> new TopicView(ref.id().value(), ref.name())).toList();
    }

    // ------------------------------------------------------------------ 私有

    /**
     * 契约 {@code mediaIds} → 领域 {@link MediaRef} 事实。缺席/空 = 不携带媒体（空表不触碰端口，
     * 文字帖不因"环境没接对象存储"而 503）；非空时由 {@link MediaAccessPort#requireAttachableImages}
     * 按存储事实逐条校验（存在、归属、可用、图片、上限），不过即 400。媒体能力未装配
     * （{@code feige.v2.storage.enabled=false}）时端口显式 503——收下来丢弃会让用户以为图已上传，
     * 审核看到的却是无图内容。
     */
    private List<MediaRef> attachableMedia(CommandContext ctx, List<PublicId> mediaIds) {
        if (mediaIds == null || mediaIds.isEmpty()) {
            return List.of();
        }
        return mediaAccess.requireForumImages(ctx.tenantId(), ctx.actorId(), mediaIds);
    }

    /**
     * 写命令上下文：认证状态与认证学校取身份上下文的服务端快照（不读请求体），
     * 幂等键取契约要求的 {@code Idempotency-Key} 头。
     *
     * <p>缺头直接 400：{@link CommandContext} 对幂等键做非空校验，而内容域的"重放 vs 二次执行"
     * 完全靠它区分；放一个 null 进去只会在领域深处炸成不可定位的 500。
     */
    private CommandContext commandContext(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("内容写操作必须携带 Idempotency-Key 头");
        }
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new CommandContext(actor, snapshot.status(), snapshot.verificationSchoolId(), key,
                TraceIdFilter.of(request));
    }

    /**
     * 读路径的读者快照。{@code policyVersion} 与内容侧 {@code ContentAccessPolicy.policyOf} 落在
     * 同一条学校策略记录上；一次 {@code snapshotFor} 同时给出认证状态、认证学校与策略版本，
     * 不会出现"认证状态新鲜、策略版本陈旧"的混搭视图。
     */
    private ViewerAccess viewer(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new ViewerAccess(actor.actorId(), actor.role(), actor.tenantId(), snapshot.status(),
                snapshot.verificationSchoolId(), snapshot.policyVersion(), actor.viewScope());
    }

    /**
     * 写回执：回读刚提交的行，走不带缓存的详情出口。
     *
     * <p>不用带缓存的 {@code detail} 有两个理由：一是没接 Redis 的环境里那会让一次已成功的写入
     * 返回 503；二是刚失效过的 key 立刻被同一次请求回填，回读到的应当是这一行的当前事实，
     * 而不是任何加速器里的副本。
     */
    private ContentView readBack(CommandContext ctx, ContentOperationResult result) {
        return viewOf(outlets.detailForReceipt(ctx.viewerAccess(result.policyVersion()), result.contentId()));
    }

    /** 领域 ContentType → 契约 ContentKind（词汇差见类注释）。 */
    private static String kindOf(ContentType type) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            // ANNOUNCEMENT/DRAFT 契约仍无这两个枚举位；并入 POST 是"少披露"而非"错披露"。
            case POST, ANNOUNCEMENT, DRAFT -> "POST";
            case LOST_AND_FOUND -> "LOST_AND_FOUND";
            case QUESTION -> "QUESTION";
            case VENT -> "VENT";
            case PHOTO -> "PHOTO";
            case REPOST -> "REPOST";
            case POLL -> "POLL";
            case PARTY -> "PARTY";
        };
    }

    /** 领域 ContentStatus → 契约 ContentState（契约缺 DRAFT/ARCHIVED）。 */
    private static String stateOf(ContentStatus status) {
        if (status == null) {
            return null;
        }
        return switch (status) {
            case DRAFT, UNDER_REVIEW -> "PENDING_REVIEW";
            case PUBLISHED -> "PUBLISHED";
            case HIDDEN, ARCHIVED -> "REMOVED";
            case DELETED -> "DELETED";
        };
    }

    private static String nameOf(ContentVisibilitySnapshot.Visibility visibility) {
        return visibility == null ? null : visibility.name();
    }

    /** 请求里的 ContentKind → 领域 ContentType；内容域没有对应类型的取值只能显式失败。 */
    private static ContentType typeOf(ContentKind kind) {
        return switch (kind) {
            case POST -> ContentType.POST;
            case QUESTION -> ContentType.QUESTION;
            case VENT -> ContentType.VENT;
            case LOST_AND_FOUND -> ContentType.LOST_AND_FOUND;
            case PHOTO -> ContentType.PHOTO;
            case REPOST -> ContentType.REPOST;
            case POLL -> ContentType.POLL;
            case PARTY -> ContentType.PARTY;
        };
    }

    /** 契约 {@code PartyFactsInput} → 领域 {@link PartyFacts}；缺席即非组局（null 直通）。 */
    private static com.feige.v2.content.domain.PartyFacts partyFactsOf(PartyFactsRequest request) {
        if (request == null) {
            return null;
        }
        return new com.feige.v2.content.domain.PartyFacts(request.partyAt(), request.signupDeadlineAt(),
                request.location(), request.capacity());
    }

    /**
     * 缺省可见性。契约没给 {@code visibility} 默认值，这里按"最小暴露"补 {@code SCHOOL_ONLY}，
     * 与平台内其它内容写入方（课程评价快照）的缺省口径一致——补 {@code PUBLIC} 会让一次漏传
     * 变成全校外可读。
     */
    private static ContentVisibilitySnapshot.Visibility domainVisibility(Visibility visibility) {
        return visibility == null ? ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY
                : ContentVisibilitySnapshot.Visibility.valueOf(visibility.name());
    }

    private static AuthorView authorOf(AuthorPresentation author) {
        // 领域在"拒绝读取"时连作者都不披露（exposedAuthorId 为 null）：整个 author 一起省略，
        // 而不是输出一个 authorId 为 null 的对象——契约里 authorId 是必填字段。
        if (author == null || author.exposedAuthorId() == null) {
            return null;
        }
        return new AuthorView(author.exposedAuthorId().value(), author.handle(), author.masked(),
                author.verification() == null ? null : author.verification().name(),
                author.anonymousAuthor() ? Boolean.TRUE : null,
                author.persona() == null ? null : author.persona().alias(),
                author.persona() == null ? null : author.persona().avatarKey());
    }

    private static List<String> mediaIdsOf(ContentDetailView detail) {
        List<MediaAccessPort.SignedMedia> signed = detail.media();
        if (signed == null || signed.isEmpty()) {
            return null;
        }
        return signed.stream().map(row -> row.ref().mediaId().value()).toList();
    }

    /**
     * 契约只允许客户端提交媒体 ID，媒体事实（类型、字节数）由媒体端口按存储解析（见
     * {@link #attachableMedia}）——内容域的 {@code MediaRef} 是一条事实而不是自由字符串。
     */
    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static boolean notBlank(String raw) {
        return raw != null && !raw.isBlank();
    }

    private static String blankToNull(String raw) {
        return notBlank(raw) ? raw : null;
    }

    private static ContentType parseFilterKind(String raw) {
        if (!notBlank(raw)) {
            return null;
        }
        try {
            return ContentType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("kind 不是受支持的内容类型: " + raw);
        }
    }

    private static String text(PublicId id) {
        return id == null ? null : id.value();
    }
}
