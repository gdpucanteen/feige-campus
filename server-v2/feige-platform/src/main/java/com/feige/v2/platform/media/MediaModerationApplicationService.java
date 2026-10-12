package com.feige.v2.platform.media;

import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.moderation.ModerationApplicationService;
import com.feige.v2.platform.moderation.ModerationItem;

/**
 * 媒体审核台的应用服务：把"审核队列里的一条 MEDIA 待办"与"媒体行的审核态"接起来。
 *
 * <p><b>为什么需要这个类</b>：审核链路的每一环此前都写好了、却没有任何一处把它们串起来——
 * 上传把条目写进 {@code moderation_queue_item}（{@code MediaApplicationService.submitForModeration}），
 * 人工决策口 {@link ModerationApplicationService#decide} 能结案，回写口
 * {@link MediaApplicationService#applyModerationResult} 能把 {@code media_object.moderation_state}
 * 改成 APPROVED/REJECTED；但把三者连起来的调用者不存在。结果是：媒体永远停在 PENDING，
 * 而 {@code requireUsableEvidence} 要求 APPROVED ⇒ 租户把证据策略设为 REQUIRED 时取货/送达 100% 阻断，
 * 且错误码不区分原因（用户无法归因为"平台没人审图"）；配图、封面、课表资料、下载签名同理全线不可见。
 *
 * <p><b>为什么放在 media 包而不是 moderation 包</b>：依赖方向是 {@code media -> moderation}
 * （{@code MediaApplicationService} 本来就 import {@code ModerationItem} 与
 * {@code ModerationQueueRepository}）。把桥写在 moderation 包会反转这条边、造出包级环。
 *
 * <p><b>决策先于回写，是刻意的</b>：{@code decide} 负责鉴权（非行政角色拒绝、机审 BLOCK 只有校级/
 * 平台管理员可放行）、理由校验、状态机校验与审计留痕。**副作用必须排在鉴权之后**——否则一名
 * MODERATOR 试图放行 BLOCK 条目时，媒体已被改成 APPROVED、却收到 ACCESS_DENIED，产生"效果已发生
 * 而授权被拒"的越权痕迹。代价是一段残留窗口：若 {@code applyModerationResult} 的 CAS 因并发改同一
 * 媒体而失败（{@code OPTIMISTIC_LOCK_CONFLICT}），条目已结案而媒体仍 PENDING，需要重新送审。
 * 该窗口窄（同一请求内相邻两次调用，仅并发修改同一媒体时才踩到），且失败是响亮的、不静默。
 */
public final class MediaModerationApplicationService {

    private final ModerationApplicationService moderation;
    private final MediaApplicationService media;

    public MediaModerationApplicationService(ModerationApplicationService moderation,
                                             MediaApplicationService media) {
        this.moderation = Objects.requireNonNull(moderation, "moderation");
        this.media = Objects.requireNonNull(media, "media");
    }

    /**
     * 媒体审核台的待审队列：只含审核对象类型为 {@code MEDIA} 的 OPEN 条目。
     *
     * <p>{@code machine} 传 {@code REVIEW} 即"机审判定需人工复核"的那一批（媒体上传入队用的正是它）；
     * 传 null 表示不论机审结论全部列出。
     */
    public CursorPage<ModerationItem> pendingQueue(ActiveTenant admin, ModerationItem.Machine machine,
                                                   PublicId cursor, int limit) {
        Objects.requireNonNull(admin, "admin");
        return moderation.pendingQueueOf(admin, MediaApplicationService.TARGET_TYPE_MEDIA, machine, cursor, limit);
    }

    /**
     * 处置一条媒体待办：结案审核条目并把结论回写 {@code media_object.moderation_state}。
     *
     * @param admin         审核人（服务端签发，客户端字段一律不参与判定）
     * @param mediaId       媒体对象 id（同时是审核条目的 {@code target_id}）
     * @param approved      true = APPROVED（可分发），false = REJECTED（置隔离、永久不可分发）
     * @param reason        审核理由，至少 4 字（由 {@code decide} 校验）
     * @param role          审核人角色（由 {@code decide} 校验：非行政角色拒绝）
     * @param policyVersion 判定时的策略版本，随结论事件下发
     * @return 结案后的审核条目与回写后的媒体行（回执要向管理员交代"结掉了哪一条"，
     *         而审计行 ID 在 {@code OperationAuditGateway#append} 写入时生成、不随结果返回，
     *         所以追溯凭据是条目本身——它记录审核人、时间、理由与前后状态）
     * @throws com.feige.v2.kernel.error.V2Exception 队列中无 OPEN 条目 / 鉴权失败 / 状态迁移非法 / CAS 冲突
     */
    public Decided decide(ActiveTenant admin, PublicId mediaId, boolean approved, String reason,
                          ActorRole role, long policyVersion) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(mediaId, "mediaId");

        ModerationItem item = moderation.itemOf(MediaApplicationService.TARGET_TYPE_MEDIA, mediaId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of(
                        "媒体 " + mediaId + " 不在待审队列中（无 OPEN 条目），不能处置"));

        ModerationItem decided = moderation.decide(admin, item.id(),
                approved ? ModerationItem.Human.APPROVE : ModerationItem.Human.REJECT,
                reason, role, policyVersion);

        MediaObject updated = media.applyModerationResult(mediaId, approved);
        return new Decided(decided, updated);
    }

    /**
     * 一次处置的两份结账事实：队列条目（谁、何时、为什么、前后状态）与媒体行（现在的审核态）。
     * 合成一个返回值而不是让调用方分两次调——那会让"结案了但没回写"或"回写了但没结案"
     * 这种半完成状态有一个静默的构造路径。
     */
    public record Decided(ModerationItem item, MediaObject media) {
    }
}
