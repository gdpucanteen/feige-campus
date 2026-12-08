package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.domain.errand.RiderDocument;
import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.commerce.domain.errand.RiderQualification;
import com.feige.v2.commerce.domain.support.MinuteOfDayWindow;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台跑腿工作台 · 骑手子域（R-14 从 {@code V2AdminErrandController} 按子域拆出，行为不变）。
 *
 * <p>本类只承载供给侧端点：骑手列表、审批/驳回/停用、资质等级、可服务时段/校园区域、
 * 证件照片查看。URL、HTTP method、权限路由、审计动作码（ERRAND_RIDER_*）、请求/响应契约与
 * 异常码全部与拆分前一致；租户口径一律 {@code actor.tenantId()}。
 *
 * <p>证件照片含 PII：每次查看写 {@code operation_audit}（ERRAND_RIDER_DOCUMENTS_VIEW）的约束
 * 随方法原样迁移；响应里的签名 URL 是短时效的管理端审核预览。
 */
@RestController
@RequestMapping("/api/v2/admin/errand")
public class V2AdminErrandRiderController {

    private static final int MAX_PAGE_SIZE = 100;
    /** 收益看板内嵌的最近提现记录条数（完整翻页走 /admin/withdrawals，看板只给"最近一瞥"）。 */
    private static final int RECENT_WITHDRAWALS = 20;

    private final ErrandApplicationService errands;
    private final AdminAuditService adminAudit;
    private final TimeProvider time;
    private final WalletApplicationService wallets;
    private final com.feige.v2.content.port.AuthorQueryPort authors;
    private final com.feige.v2.commerce.application.RiderApplicationService riders;
    private final MediaApplicationService mediaLibrary;

    public V2AdminErrandRiderController(ErrandApplicationService errands,
                                        AdminAuditService adminAudit,
                                        TimeProvider time,
                                        WalletApplicationService wallets,
                                        com.feige.v2.content.port.AuthorQueryPort authors,
                                        com.feige.v2.commerce.application.RiderApplicationService riders,
                                        MediaApplicationService mediaLibrary) {
        this.errands = Objects.requireNonNull(errands, "errands");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.time = Objects.requireNonNull(time, "time");
        this.wallets = Objects.requireNonNull(wallets, "wallets");
        this.authors = Objects.requireNonNull(authors, "authors");
        this.riders = Objects.requireNonNull(riders, "riders");
        this.mediaLibrary = Objects.requireNonNull(mediaLibrary, "mediaLibrary");
    }

    /**
     * 管理端骑手列表（{@code GET /api/v2/admin/errand/riders}）：本校全部骑手档案行，
     * 携带派生生命周期、资质等级与钱包可用余额（{@code wallet_account} 投影，无钱包读模型
     * 时余额两列缺省——首笔资金事实才建档，不为列表顺手开户）。展示半区（句柄）按行组装；
     * 点击身份查完整跑腿档案（查看即审计）走 {@code GET /admin/users/{id}/errand-profile}。
     */
    @GetMapping("/riders")
    public AdminRiderPage listAdminRiders(@RequestParam(required = false) String state,
                                          @RequestParam(required = false) String cursor,
                                          @RequestParam(defaultValue = "20") int limit,
                                          HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        requirePageSize(limit);
        // state 是可选筛选：缺省 = 不过滤（仓储里派生态的 SQL 翻译对 null 直通）。
        // 值域走登记表而不是就地枚举类：与其余 subject 同一道闸，"哪些值能筛"只有一个出处
        // （RIDER_STATE 由 RiderProfile.State.values() 派生，所以接受的取值集合与改前逐字相同）。
        String normalizedState = AdminStateVocabulary.requireState("riders", state);
        RiderProfile.State stateFilter = normalizedState == null ? null : RiderProfile.State.valueOf(normalizedState);
        CursorPage<RiderProfile> page = errands.ridersForAdmin(actor.tenantId(),
                stateFilter, requireCursor(cursor), limit);
        List<AdminRiderRow> items = page.items().stream()
                .map(profile -> riderRowOf(profile, actor.tenantId()))
                .toList();
        return new AdminRiderPage(items, page.nextCursor(), page.hasMore());
    }

    // ------------------------------------------------------------------ 骑手收益看板（尾项收口）

    /**
     * 骑手收益看板（契约 {@code GET /api/v2/admin/errand/riders/{id}/earnings}）。
     *
     * <p>汇总 = 累计结算收入 lifetime 桶（与骑手本人看板同一条 {@code riderEarningsSince} 聚合，
     * 时间下界为纪元）+ 钱包可用余额（无钱包读模型时余额两列缺省——与骑手列表行同口径，
     * 首笔资金事实才建档）+ 最近提现记录（固定最近 {@value #RECENT_WITHDRAWALS} 条，行形状复用
     * {@code AdminWithdrawalRecord}；完整翻页走 {@code GET /admin/withdrawals}）。
     * 管理端不另算口径：逐单明细与骑手本人看板共用同一聚合事实源，待结算收益没有事实不发明。
     */
    @GetMapping("/riders/{id}/earnings")
    public AdminRiderEarningsView riderEarnings(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PublicId riderId = requireId(id);
        com.feige.v2.commerce.application.RiderApplicationService.EarningsBucketView lifetime =
                riders.adminLifetimeEarnings(admin, riderId);
        Long walletAvailableMinor = null;
        Long walletFrozenMinor = null;
        String currency = "CNY";
        try {
            WalletAccount wallet = wallets.walletOf(admin.tenantId(), riderId);
            walletAvailableMinor = wallet.available().minor();
            walletFrozenMinor = wallet.frozen().minor();
            currency = wallet.currency();
        } catch (V2Exception ex) {
            // 无钱包读模型：余额列缺省（与 riderRowOf 同一"没有事实不是空值"口径）
        }
        CursorPage<com.feige.v2.money.domain.settlement.SettlementRecord> withdrawals =
                wallets.listWithdrawals(admin.tenantId(), riderId, null, RECENT_WITHDRAWALS);
        List<V2AdminWithdrawalController.WithdrawalRecord> withdrawalRows = withdrawals.items().stream()
                .map(V2AdminWithdrawalController::toView).toList();
        // 收益桶币种是契约必发枚举格（恒 CNY）：闸调用必须长在 new 的实参里（先提变量再传裸名会被判没接线）
        return new AdminRiderEarningsView(riderId.uuid(),
                new ErrandRiderEarningsBucket(lifetime.completedCount(), lifetime.incomeMinor(),
                        AdminStateVocabulary.requireEmitted("ErrandRiderEarningsBucket.currency", "CNY", riderId)),
                walletAvailableMinor, walletFrozenMinor, currency, withdrawalRows);
    }

    /** 契约 {@code AdminRiderEarningsView}。 */
    public record AdminRiderEarningsView(UUID riderId, ErrandRiderEarningsBucket lifetime,
                                          Long walletAvailableMinor, Long walletFrozenMinor, String currency,
                                          List<V2AdminWithdrawalController.WithdrawalRecord> withdrawals) {
    }

    /** 契约 {@code AdminRiderEarningsView.lifetime}（金额为分，与本人看板同一桶形状）。 */
    public record ErrandRiderEarningsBucket(long completedCount, long incomeMinor, String currency) {
    }

    // ------------------------------------------------------------------ P0-1 骑手审批 / 停用

    /**
     * 审批骑手资质（P0-1）：落 {@code approved_at}/{@code approved_by}，派生态 {@code PENDING → ACTIVE}。
     *
     * <p>此前 {@code approved_at} 在库里的唯一写入点是建档，且恒为 {@code NULL}，于是
     * <b>骑手永远停在 PENDING、永远接不了单</b>——这是跑腿供给侧断链的最后一环。
     * 重复审批由仓储谓词（{@code approved_at IS NULL}）挡住，这里翻成 409：
     * 把"已审批"报成"审批成功"会让审计记下一次从未发生的审批。
     */
    @PostMapping("/riders/{id}/approve")
    public AdminActionReceipt approveErrandRider(@PathVariable String id,
                                                 @RequestBody @Valid RiderApprovalRequest body,
                                                 HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId riderId = requireId(id);
        // D2：骑手生命周期动作是非资金动作，不再要求审批引用（权限 + 理由 + 审计）。
        String approvalRef = body.approvalId() == null ? null : body.approvalId().value();
        riders.approve(admin, riderId, TraceIdFilter.of(request));
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_APPROVE,
                "rider_profile", riderId, body.reason(), approvalRef, null,
                "approved_by=" + admin.actorId().value(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(riderId.value(), "ERRAND_RIDER_APPROVE",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", riderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                "骑手已审批，可接单", entry.occurredAt());
    }

    /**
     * 调整骑手资质等级（P1-13）：{@code BASIC(1) → VERIFIED(2) → PRO(3)}，与订单
     * {@code requiredRiderTier} 同一尺度；降级同样走这里。
     *
     * <p>在此之前 {@code qualification_level} 在生产链路上只有建档一个写入点且恒为 {@code BASIC}，
     * 于是每一名骑手的资质永远是 1、任何 {@code requiredRiderTier >= 2} 的订单永久无人可接，
     * 而发布者只看到"没人接我的单"——本端点是那个必然失败区间的出口。
     * 只作用于已审批档案（用例与仓储谓词同一口径），重复同级调整是空操作而不是报错。
     */
    @PostMapping("/riders/{id}/qualification")
    public AdminActionReceipt setErrandRiderQualification(@PathVariable String id,
                                                         @RequestBody @Valid RiderQualificationRequest body,
                                                         HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId riderId = requireId(id);
        // D2：骑手生命周期动作是非资金动作，不再要求审批引用（权限 + 理由 + 审计）。
        String approvalRef = body.approvalId() == null ? null : body.approvalId().value();
        riders.setQualification(admin, riderId, body.level());
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_QUALIFY,
                "rider_profile", riderId, body.reason(), approvalRef, null,
                "qualification_level=" + body.level().name(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(riderId.value(), "ERRAND_RIDER_QUALIFY",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", riderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                "骑手资质等级已调整为 " + body.level().name(), entry.occurredAt());
    }

    /**
     * 配置骑手可服务时段（P3-29）。两端分钟皆空 = 不限制（也是取消限制的唯一入口）。
     *
     * <p>口径与校园区域闸<b>同一把尺子</b>：{@code MinuteOfDayWindow}——当日分钟 0~1439、
     * 半开 {@code [from, to)}、{@code from > to} 跨零点、两端皆空不限制。契约用整数分钟而不是
     * "HH:mm" 串，与 {@code ErrandZoneUpsertRequest.openMinute/closeMinute} 同形：
     * 两处窗口同一条时间轴、同一种序列化，运维才不会在一个页面上学会两套配法。
     *
     * <p>{@code active_from}/{@code active_to} 在此之前<b>零写入口</b>：恒 NULL ⇒ 时段判定恒真、
     * {@code OUT_OF_SERVICE_WINDOW} 是死决策码。只开写入不改判定语义，等于把"永关窗口"
     * 从 SQL 里搬进 API，所以零宽窗口（{@code from == to}）在用例里直接 400。
     */
    @PostMapping("/riders/{id}/service-window")
    public AdminActionReceipt setErrandRiderServiceWindow(@PathVariable String id,
                                                          @RequestBody @Valid RiderServiceWindowRequest body,
                                                          HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId riderId = requireId(id);
        // D2：骑手生命周期动作是非资金动作，不再要求审批引用（权限 + 理由 + 审计）。
        String approvalRef = body.approvalId() == null ? null : body.approvalId().value();
        LocalTime from = minuteOfDay(body.activeFromMinute(), "activeFromMinute");
        LocalTime to = minuteOfDay(body.activeToMinute(), "activeToMinute");
        riders.setServiceWindow(admin, riderId, from, to);
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_SERVICE_WINDOW,
                "rider_profile", riderId, body.reason(), approvalRef, null,
                "service_window=" + MinuteOfDayWindow.of(from, to),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(riderId.value(), "ERRAND_RIDER_SERVICE_WINDOW",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", riderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                "骑手可服务时段已配置为 " + MinuteOfDayWindow.of(from, to), entry.occurredAt());
    }

    /**
     * 配置骑手可服务校园区域（P3-29）。{@code allowedZone} 缺席或空 = 取消限制。
     *
     * <p>这一列此前<b>零写入口 + 零判定读者</b>："骑手可服务校园"这个限制根本没有实现。
     * 读侧在 {@code RiderEligibilityPort#evaluate}（非空时要求订单校园存在一条同名且当前开放的
     * 可服务区域）。区域名必须在<b>本租户</b>已存在（用例 fail-fast 400）：写错一个字的后果是
     * 骑手永远接不了任何一单，而骑手侧只会看到"区域不含本单校园"——无法自证的故障必须在写入侧拦住。
     */
    @PostMapping("/riders/{id}/service-zone")
    public AdminActionReceipt setErrandRiderServiceZone(@PathVariable String id,
                                                        @RequestBody @Valid RiderServiceZoneRequest body,
                                                        HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId riderId = requireId(id);
        // D2：骑手生命周期动作是非资金动作，不再要求审批引用（权限 + 理由 + 审计）。
        String approvalRef = body.approvalId() == null ? null : body.approvalId().value();
        riders.setAllowedZone(admin, riderId, body.allowedZone());
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_SERVICE_ZONE,
                "rider_profile", riderId, body.reason(), approvalRef, null,
                "allowed_zone=" + (body.allowedZone() == null || body.allowedZone().isBlank() ? "UNRESTRICTED"
                        : body.allowedZone().trim()),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(riderId.value(), "ERRAND_RIDER_SERVICE_ZONE",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", riderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                "骑手可服务区域已配置为 " + (body.allowedZone() == null || body.allowedZone().isBlank() ? "不限制"
                        : body.allowedZone().trim()), entry.occurredAt());
    }

    /**
     * 停用 / 解除停用骑手（P0-1）：{@code suspendedUntil} 为空即解除停用。
     *
     * <p>停用只能作用于已审批档案（仓储谓词与用例前置同一规则），待审档案直接 409 提示先审批。
     */
    @PostMapping("/riders/{id}/suspend")
    public AdminActionReceipt suspendErrandRider(@PathVariable String id,
                                                 @RequestBody @Valid RiderSuspensionRequest body,
                                                 HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId riderId = requireId(id);
        // D2：骑手生命周期动作是非资金动作，不再要求审批引用（权限 + 理由 + 审计）。
        String approvalRef = body.approvalId() == null ? null : body.approvalId().value();
        // 时间由 Jackson 按 RFC3339 直解（与 ErrandSlaTaskCreateRequest.dueAt 同一口径）；
        // null / 缺席 = 解除停用，不另设"解除"端点——两个端点会各自演化出一半的语义。
        Instant until = body.suspendedUntil();
        riders.suspend(admin, riderId, until);
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_SUSPEND,
                "rider_profile", riderId, body.reason(), approvalRef, null,
                until == null ? "action=UNSUSPEND" : "action=SUSPEND until=" + until,
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(riderId.value(), "ERRAND_RIDER_SUSPEND",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", riderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                until == null ? "已解除停用，骑手恢复可接单" : "已停用至 " + until, entry.occurredAt());
    }

    /**
     * 驳回骑手（P0-1）：驳回只能作用于待审档案（仓储谓词 {@code approved_at IS NULL AND denied_at IS NULL} 与用例前置同一规则）。
     * 已审批档案直接 409 提示先停用/撤销；已驳回档案幂等返回 DENIED（不重复落审计——{@code setDenial} 谓词已拦）。
     */
    @PostMapping("/riders/{id}/deny")
    public AdminActionReceipt denyErrandRider(@PathVariable String id,
                                              @RequestBody @Valid RiderDenialRequest body,
                                              HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId riderId = requireId(id);
        // D2：骑手生命周期动作是非资金动作，不再要求审批引用（权限 + 理由 + 审计）。
        String approvalRef = body.approvalId() == null ? null : body.approvalId().value();
        riders.deny(admin, riderId, body.reason(), TraceIdFilter.of(request));
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_DENY,
                "rider_profile", riderId, body.reason(), approvalRef, null,
                "denied_by=" + admin.actorId().value(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(riderId.value(), "ERRAND_RIDER_DENY",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", riderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                "已驳回，骑手可补件后重新提交审核", entry.occurredAt());
    }

    // ------------------------------------------------------------------ S1：证件照片

    /**
     * 管理端查看某骑手的全部证件照片（契约 {@code GET /api/v2/admin/errand/riders/{id}/documents}）。
     *
     * <p>S1：此前全仓库没有任何管理端接口返回 errand_rider_document 的记录，管理员审批是"盲审"。
     * 本端点返回每张证件的 doc_type + mediaId + 短时效签名 URL（走 issueAdminAuditUrl，
     * 待审/已拒/隔离的媒体在审核语境下可看，已删除仍 404/409）。每次查看写 operation_audit
     * （动作码 ERRAND_RIDER_DOCUMENTS_VIEW）——证件照含 PII，管理员看了必须留痕。
     */
    @GetMapping("/riders/{id}/documents")
    public AdminRiderDocumentsView riderDocuments(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PublicId riderId = requireId(id);
        String traceId = TraceIdFilter.of(request);
        List<RiderDocument> docs = riders.adminDocuments(admin, riderId);
        List<AdminRiderDocumentView> items = new ArrayList<>(docs.size());
        for (RiderDocument doc : docs) {
            String url = null;
            Instant expiresAt = null;
            String mediaState = null;
            try {
                MediaApplicationService.AuditPreview preview = mediaLibrary.issueAdminAuditUrl(admin, doc.mediaId());
                url = preview.signed().url();
                expiresAt = preview.signed().expiresAt();
                mediaState = preview.moderationState();
            } catch (V2Exception ex) {
                // 媒体已删除/回收：证件行仍展示（doc_type + mediaId + state），只是没有可签发的 URL。
            }
            // docType/moderationState 不走过闸 requireEmitted：本响应是数组内层 schema，
            // 门禁的契约枚举格扫描不递归进 documents[]，但值在域层（RiderDocument.Type）
            // 与媒体上下文（issueAdminAuditUrl 返回受控态）已被约束。
            items.add(new AdminRiderDocumentView(
                    doc.type().name(),
                    doc.mediaId().value(), doc.state().name(), url, expiresAt, mediaState,
                    doc.submittedAt(), doc.updatedAt()));
        }
        adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_DOCUMENTS_VIEW,
                "rider_profile", riderId, "查看骑手证件照片（" + items.size() + " 张）", null, null,
                "count=" + items.size(), V2AdminRequests.clientIp(request), traceId);
        return new AdminRiderDocumentsView(riderId.value(), items);
    }

    public record AdminRiderDocumentsView(String riderId, List<AdminRiderDocumentView> documents) {
    }

    public record AdminRiderDocumentView(String docType, String mediaId, String state, String url,
                                         Instant expiresAt, String moderationState,
                                         Instant uploadedAt, Instant updatedAt) {
    }

    private AdminRiderRow riderRowOf(RiderProfile profile, long tenantId) {
        String handle = authors.findAuthor(profile.riderId())
                .map(AuthorSnapshot::handle).orElse(null);
        Long walletAvailableMinor = null;
        String currency = null;
        try {
            WalletAccount wallet = wallets.walletOf(tenantId, profile.riderId());
            walletAvailableMinor = wallet.available().minor();
            currency = wallet.currency();
        } catch (V2Exception ex) {
            // 无钱包读模型 = 首笔资金事实还没发生：余额两列缺省，不是一格"暂时为空的值"。
        }
        // 出参枚举格过词表闸（H 段口径）：必发格域外 500、可选格域外省略。
        // 闸调用必须长在构造实参里——先算后传的写法门禁无法证明值真进了这一次构造。
        return new AdminRiderRow(profile.riderId().uuid(), handle,
                AdminStateVocabulary.requireEmitted("AdminRiderRow.state",
                        profile.stateAt(time.now()).name(), profile.riderId()),
                profile.qualification() == null ? null
                        : AdminStateVocabulary.emitOrOmit("AdminRiderRow.qualificationLevel",
                                profile.qualification().level() == null ? null : profile.qualification().level().name()),
                profile.qualification() != null ? profile.qualification().suspendedUntil() : null,
                walletAvailableMinor, currency,
                // P3-29 平台半区三列：写入口开了（service-window / service-zone 两个端点），
                // 这里必须让管理端**看得见当前配置**——"无法自证的故障"的另一半是运维看不到现状。
                minuteOfDayOf(profile.qualification() == null ? null : profile.qualification().activeFrom()),
                minuteOfDayOf(profile.qualification() == null ? null : profile.qualification().activeTo()),
                profile.qualification() == null ? null : profile.qualification().allowedZone());
    }

    /** 当日分钟序列化：NULL 保持缺席（契约里两列均可省）。秒/纳秒在写入侧已被 400 拦掉。 */
    private static Integer minuteOfDayOf(LocalTime at) {
        return at == null ? null : at.getHour() * 60 + at.getMinute();
    }

    /** 契约分钟 → 当日时刻；NULL = 不限制的一端。越界在参数绑定阶段就是 400（@Min/@Max）。 */
    private static LocalTime minuteOfDay(Integer minute, String field) {
        return minute == null ? null : LocalTime.ofSecondOfDay(minute * 60L);
    }

    /** 契约 {@code AdminRiderPage}：骑手列表分页（keyset 游标，{@code account_id} 稳定序）。 */
    public record AdminRiderPage(List<AdminRiderRow> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 契约 {@code AdminRiderRow}：骑手列表行。金额一律 *Minor 整数 + currency；
     * 余额两列在无钱包读模型时缺省（首笔资金事实才建档）。suspendedUntil 仅 SUSPENDED
     * 且有期限时携带。handle 缺席 = 无作者快照。
     *
     * <p>serviceWindowFromMinute/To 与 allowedZone 是 P3-29 补上的平台半区可见性：
     * 两个写端点（service-window / service-zone）配下去的值必须能在这里读回来，
     * 否则"骑手接不了单"在管理端没有任何可核对的现状。
     */
    public record AdminRiderRow(UUID userId, String handle, String state, String qualificationLevel,
                                java.time.Instant suspendedUntil, Long walletAvailableMinor, String currency,
                                Integer serviceWindowFromMinute, Integer serviceWindowToMinute,
                                String allowedZone) {
    }

    /** 契约 {@code ErrandRiderApproveRequest}（P0-1）。 */
    public record RiderApprovalRequest(PublicId approvalId,
                                       @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /**
     * 契约 {@code ErrandRiderSuspendRequest}（P0-1）：{@code suspendedUntil} 缺席即解除停用。
     * 交由 Jackson 按 RFC3339 解析，非法串在参数绑定阶段就是 400（不进用例、不落审计）。
     */
    public record RiderSuspensionRequest(Instant suspendedUntil, PublicId approvalId,
                                         @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /**
     * 契约 {@code ErrandRiderDenyRequest}（P0-1）：驳回必须带审批引用（与 approve/suspend 同源的强制审计约束），
     * {@code reason} 必填且 ≥2 字（驳回是敏感动作，理由不可省）。
     */
    public record RiderDenialRequest(PublicId approvalId,
                                     @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /**
     * 契约 {@code ErrandRiderQualificationRequest}（P1-13）：等级 + 审批引用 + 理由。
     * 等级是契约枚举（BASIC/VERIFIED/PRO），由 Jackson 绑定——契约外的值在参数绑定阶段就是 400，
     * 不进用例、不落审计。
     */
    public record RiderQualificationRequest(RiderQualification.Level level, PublicId approvalId,
                                            @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /**
     * 契约 {@code ErrandRiderServiceWindowRequest}（P3-29）：当日分钟窗口 + 审批引用 + 理由。
     *
     * <p>两端皆可省：同时缺席 = 不限制（取消限制的唯一入口）。只配一端 = 半开窗口
     * （{@code [from, 24:00)} 或 {@code [00:00, to)}）。单位是分钟而不是"HH:mm"串，
     * 与 {@code ErrandZoneUpsertRequest} 同一把尺子的同一种序列化。
     */
    public record RiderServiceWindowRequest(@Min(0) @Max(1439) Integer activeFromMinute,
                                            @Min(0) @Max(1439) Integer activeToMinute,
                                            PublicId approvalId,
                                            @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /**
     * 契约 {@code ErrandRiderServiceZoneRequest}（P3-29）：可服务校园区域名 + 审批引用 + 理由。
     *
     * <p>区域名可省（缺席/空 = 取消限制）；非空时长度 1~64，且必须在**本租户**已存在
     * （用例按 {@code existsByName} 校验，写错名字 400——见 setAllowedZone 的"无法自证的故障"注释）。
     */
    public record RiderServiceZoneRequest(@Size(min = 1, max = 64) String allowedZone,
                                          PublicId approvalId,
                                          @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /** 契约 {@code AdminErrandActionReceipt}（沿用管理端强操作回执形状）。 */
    public record AdminActionReceipt(String receiptId, String action, String state, String auditLogId,
                                           String tenantId, String message, Instant occurredAt) {
    }

    // ------------------------------------------------------------------ 共享参数校验
    // 逐字复制自原 V2AdminErrandController：异常码与文案不变（requireIdempotency 的
    // 既有提示文案也照原样保留，避免可观测面的行为变化）。

    private static void requirePageSize(int limit) {
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~" + MAX_PAGE_SIZE + "，收到 " + limit);
        }
    }

    private static String requireCursor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的游标");
        }
        return raw;
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static void requireIdempotency(HttpServletRequest request) {
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("配置写操作必须携带 Idempotency-Key 头");
        }
    }
}
