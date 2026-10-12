package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.media.MediaModerationApplicationService;
import com.feige.v2.platform.moderation.ModerationItem;
import com.feige.v2.web.security.V2Requests;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端媒体审核台（契约 {@code GET /api/v2/admin/media/moderation-queue} 与
 * {@code POST /api/v2/admin/media/{mediaId}/moderation}）。
 *
 * <p><b>为什么单独一个控制器而不是并进 {@code V2AdminOperationController}</b>：那条类已经同时
 * 挂着媒体读侧（素材库、预览签名）与几十个其它域的路由，而审核决策的语义（队列条目 + 角色门禁 +
 * 回写媒体审核态）自成一条链。混进去会让"媒体"这个标题下同时有两种授权强度的东西，
 * 需要逐方法记谁判了什么。
 *
 * <p><b>顺序是安全设计的一部分</b>：{@link MediaModerationApplicationService#decide} 内部是
 * 「{@code moderation.decide}（鉴权 / 理由 / 状态机）→ {@code applyModerationResult}（副作用）」。
 * 反过来先改媒体审核态再判权限，被拒的请求已经在库里留下"媒体被改成 APPROVED"而调用方拿到
 * 403——越权痕迹留下来了。控制器不做补偿，只保证调用顺序，事务边界留给领域。
 *
 * <p><b>本层不写审计行</b>：{@code moderation.decide} 已在领域内落 {@code operation_audit}
 * （动作码 {@code moderation.approve} / {@code moderation.reject}，带审核人、时间、理由、前后状态）。
 * 这里再写一行就是同一次处置两条审计，{@code GET /admin/audit-logs} 会把一次审核读成两次。
 * 同理回执不回带审计行 ID：{@code OperationAuditGateway#append} 无返回值，那个 ID 在写入时生成，
 * 编一个出来等于给一行并不存在的审计出具编号——结案条目 ID 才是可追溯凭据。
 *
 * <p>队列过滤（只出 MEDIA）必须发生在 SQL 而非内存：{@code moderation_queue_item} 是内容、
 * 评论、媒体共用的表，先取一页再挑类型会让页大小被其他类型挤占并跳过目标行，
 * 管理员看到的长度与真实积压量不符。
 */
@RestController
@RequestMapping("/api/v2/admin/media")
public class V2AdminMediaModerationController {

    private final MediaModerationApplicationService mediaModeration;
    private final StudentVerificationApplicationService profiles;

    public V2AdminMediaModerationController(MediaModerationApplicationService mediaModeration,
                                             StudentVerificationApplicationService profiles) {
        this.mediaModeration = mediaModeration;
        this.profiles = profiles;
    }

    // ------------------------------------------------------------------ 待审队列

    @GetMapping("/moderation-queue")
    public AdminMediaModerationItemList listQueue(@RequestParam(name = "machineDecision", required = false)
                                                  String machineDecision,
                                                  @RequestParam(name = "cursor", required = false) String cursor,
                                                  @RequestParam(name = "limit", required = false) Integer limit,
                                                  HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        var page = mediaModeration.pendingQueue(admin, machineDecision(machineDecision),
                parseCursor(cursor), pageSize(limit));
        List<AdminMediaModerationItem> items = page.items().stream()
                .map(V2AdminMediaModerationController::toItem)
                .toList();
        // 游标是条目 ID（键集分页的键）。只在 hasMore 时给：有下一页才有"下一页从哪开始"这个事实，
        // 末页发一个指向最后一条的游标会让页面多翻一页空结果。
        String nextCursor = page.hasMore() && !page.items().isEmpty()
                ? page.items().get(page.items().size() - 1).id().value()
                : null;
        return new AdminMediaModerationItemList(items, nextCursor, page.hasMore());
    }

    // ------------------------------------------------------------------ 决策

    @PostMapping("/{mediaId}/moderation")
    public AdminMediaModerationReceipt decide(@PathVariable String mediaId,
                                              @RequestBody @Valid AdminMediaModerationDecisionRequest body,
                                              HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        // 契约声明 Idempotency-Key 必填（缺 400）。但本动作的恰好一次**不靠它**：并发两次决策由
        // 领域内队列条目的乐观锁裁决，后到者 409。幂等键在这里只当契约形状校验——真去比对它的
        // 首次结果，等于给"条目已结案"这件事再加一层可能不存在的历史。
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("媒体审核决策必须携带 Idempotency-Key 头");
        }
        PublicId id = requireMediaId(mediaId);
        long policyVersion = profiles.snapshotFor(admin.actorId(), admin.tenantId()).policyVersion();
        MediaModerationApplicationService.Decided decided = mediaModeration.decide(admin, id,
                body.decision() == Decision.APPROVE, body.reason(), admin.role(), policyVersion);
        // 媒体审核态走既有出参闸（与 audit-url 同一枚 MEDIA_MODERATION_STATE）：
        // 库里写着契约说不出来的值时宁可 500，也不要发一个页面渲染成空白的字符串。
        return new AdminMediaModerationReceipt(id.value(),
                AdminStateVocabulary.requireEmitted("AdminMediaModerationReceipt.moderationState",
                        decided.media().moderationState(), id),
                decided.item().id().value());
    }

    // ------------------------------------------------------------------ 私有

    /**
     * 队列条目 → 出参。
     *
     * <p>四枚枚举格各按契约的 required 分流：{@code machineDecision} / {@code state} /
     * {@code targetType} 是必发格（域外 500），{@code decision} 是可选格（域外<b>省略</b>——
     * OPEN 且未升级的行本来就没有人工结论，让一枚可选格把整页打死等于给一处历史脏数据
     * 拒绝服务的能力）。
     */
    private static AdminMediaModerationItem toItem(ModerationItem item) {
        return new AdminMediaModerationItem(item.id().value(), item.targetId().value(),
                AdminStateVocabulary.requireEmitted("AdminMediaModerationItem.targetType",
                        item.targetType(), item.id()),
                item.policyCode(),
                AdminStateVocabulary.requireEmitted("AdminMediaModerationItem.machineDecision",
                        item.machineDecision().name(), item.id()),
                AdminStateVocabulary.emitOrOmit("AdminMediaModerationItem.decision",
                        item.decision() == null ? null : item.decision().name()),
                AdminStateVocabulary.requireEmitted("AdminMediaModerationItem.state", item.state(), item.id()),
                item.escalationDepth(), item.reason(), item.createdAt());
    }

    /**
     * 机审结论按契约封闭枚举收口：域外的值 400，而不是放行成"筛过了但其实没有这一格"的空页
     * （与 {@code AdminStateVocabulary.requireState} 同一个道理）。
     */
    private static ModerationItem.Machine machineDecision(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        for (ModerationItem.Machine candidate : ModerationItem.Machine.values()) {
            if (candidate.name().equals(value)) {
                return candidate;
            }
        }
        throw ErrorCode.VALIDATION_FAILED.of("machineDecision 取值只能是 PASS/REVIEW/BLOCK，收到 " + value);
    }

    private static int pageSize(Integer limit) {
        if (limit == null) {
            return 20;
        }
        if (limit < 1 || limit > 100) {
            throw ErrorCode.VALIDATION_FAILED.of("limit 必须在 1~100，收到 " + limit);
        }
        return limit;
    }

    private static PublicId parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        return requireMediaId(cursor);
    }

    /** 路径与游标的 ID 校验同口径：非法即 400（管理端读路径与全站一致）。 */
    private static PublicId requireMediaId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    // ------------------------------------------------------------------ 出参形状

    /**
     * 决策入参。<b>不含 ESCALATE</b>：升级不结案也不回写媒体，从这个端点开放它会让一个永不改变
     * 媒体审核态的请求看起来像"审核已完成"。理由 {@code minLength=4} 与领域判据同值。
     */
    public record AdminMediaModerationDecisionRequest(@NotNull Decision decision,
                                                      @NotBlank @Size(min = 4, max = 500) String reason) {
    }

    public enum Decision {
        APPROVE, REJECT
    }

    public record AdminMediaModerationItem(String id, String mediaId, String targetType, String policyCode,
                                           String machineDecision, String decision, String state,
                                           int escalationDepth, String reason, Instant createdAt) {
    }

    public record AdminMediaModerationItemList(List<AdminMediaModerationItem> items, String nextCursor,
                                               boolean hasMore) {
    }

    public record AdminMediaModerationReceipt(String mediaId, String moderationState, String itemId) {
    }
}