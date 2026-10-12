package com.feige.v2.bootstrap.event;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.infrastructure.search.UnavailableSearchAdapter;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.SearchMirrorStore;
import com.feige.v2.platform.search.SearchDocument;
import com.feige.v2.platform.search.SearchPort;

/**
 * 搜索索引镜像事件（feige.v2.search.queue）→ ES 索引收敛。
 *
 * <p>接四个事件：{@code search.indexUpsert} / {@code search.indexDelete}（platform 生产）
 * 与 {@code content.published} / {@code content.stateChanged}（feige-content 生产，W5 第二批）。
 * 生产者有多个、负载形状不同，但都携带 {@code contentId}——本处理器只取这一个字段（状态收敛
 * 另取 {@code toStatus} 并做封闭集校验），<b>文档本体一律以镜像（{@code search_document_content}）
 * 为事实源现取</b>（"镜像是事实来源，必须先写镜像再投递索引事件"是写路径的既定顺序），
 * 不做任何"从负载拼文档"的猜测，因此天然兼容所有生产者。
 *
 * <p>收敛语义（对齐 {@code SearchApplicationService} 的 catch-up 约定）：
 * <ul>
 *   <li>upsert：镜像有文档 → 写入读别名；镜像已没有（事件在途期间内容被删/退出索引）
 *       → 向镜像收敛执行删除，而不是报错——镜像才是真值；</li>
 *   <li>delete：直接按别名删除。</li>
 *   <li><b>配置上没有后端</b>（出厂 {@code UnavailableSearchAdapter}，{@code backend()=unconfigured}）：
 *       记账跳过索引写（summary 带 degraded 标记）。那个形态里"可重试"永远等不来 ES，
 *       每个发布事件都会 RETRY→死信刷屏；ES 接入后的收敛性由 IndexBuildRun 全量重建承担，
 *       不靠死等。</li>
 *   <li><b>真适配器暂时不可达</b>（ES 掉线）：照常上抛 {@code SearchUnavailableException}
 *       让 Inbox 回队列重试——索引收敛事件绝不伪装成已收敛（{@code unavailableBackendIsRetryable}）。
 *       此前这里用 {@code !available()} 一刀切，把"ES 掉线"也判成出厂形态记账跳过，
 *       正是两个泳道合并时被测试当场咬住的那颗洞。</li>
 * </ul>
 *
 * <p>幂等：upsert/delete 都是幂等操作，叠加 Inbox（eventId）判重，重放安全。
 */
public final class SearchIndexMirrorHandler {

    private final SearchMirrorStore mirror;
    private final SearchPort port;
    private final String readAlias;

    public SearchIndexMirrorHandler(SearchMirrorStore mirror, SearchPort port, String readAlias) {
        this.mirror = Objects.requireNonNull(mirror, "mirror");
        this.port = Objects.requireNonNull(port, "port");
        this.readAlias = Objects.requireNonNull(readAlias, "readAlias");
    }

    public String onIndexUpsert(DomainEventEnvelope<?> envelope) throws SearchPort.SearchUnavailableException {
        PublicId contentId = targetIdOf(envelope);
        // 配置上没有后端（出厂降级桩）才允许"镜像即真值"地记账跳过：那个形态里重试永远等不来 ES，
        // 只会把每次发布的原件刷进 broker 死信（x-delivery-limit 到数直投 dlq，台账无行不可重放）。
        // 真适配器掉线不走这里——照常上抛让 Inbox 回队列收敛（绝不伪装成已收敛）。
        if (configuredWithoutBackend()) {
            return "index-upsert:degraded-mirror-only:" + contentId.value();
        }
        ensurePortReachable();
        Optional<SearchDocument> document = mirror.find(contentId);
        if (document.isPresent()) {
            port.indexBatch(readAlias, List.of(document.get()));
            return "index-upsert:" + contentId.value();
        }
        // 镜像已没有这条内容：事件在途期间被删除/退出索引。真值是"不该在索引里"，向镜像收敛。
        port.delete(contentId);
        return "index-upsert-converged-delete:" + contentId.value();
    }

    public String onIndexDelete(DomainEventEnvelope<?> envelope) throws SearchPort.SearchUnavailableException {
        PublicId contentId = targetIdOf(envelope);
        if (configuredWithoutBackend()) {
            return "index-delete:degraded-mirror-only:" + contentId.value();
        }
        ensurePortReachable();
        port.delete(contentId);
        return "index-delete:" + contentId.value();
    }

    /**
     * {@code content.published}（feige.v2.search.queue，生产者 feige-content）→ 索引收敛。
     *
     * <p>语义与 {@code search.indexUpsert} 相同：文档本体以镜像为事实源现取——镜像有则写入
     * 读别名，镜像已没有（事件在途期间被删/退出索引）则向镜像收敛删除。发布事件只是
     * "该内容此刻应可被检索"的信号，不携带文档本体，也不改变收敛方向。
     */
    public String onContentPublished(DomainEventEnvelope<?> envelope) throws SearchPort.SearchUnavailableException {
        return convergeUpsert(envelope, "content-published");
    }

    /**
     * {@code content.stateChanged}（feige.v2.search.queue）→ 按目标状态收敛索引。
     *
     * <p>本队列有<b>两个生产者、两种负载形状</b>，这里都要接住（只认字段，不认生产者）：
     * <ul>
     *   <li>feige-content 的 {@code StateChangedPayload}：有 {@code contentId} 与 {@code toStatus}；</li>
     *   <li>feige-platform 审核域的 {@code ModerationOutcome}：有 {@code targetType} / {@code targetId} /
     *       {@code outcomeState}，<b>没有</b> toStatus。</li>
     * </ul>
     *
     * <ul>
     *   <li>{@code toStatus=PUBLISHED} → 与发布同语义：向镜像收敛 upsert；</li>
     *   <li>其余状态（UNDER_REVIEW/HIDDEN/ARCHIVED/DELETED/DRAFT）→ 内容不应可检索，
     *       向索引收敛删除；</li>
     *   <li>状态名不在 content 域封闭集合内 → 生产者/消费者契约漂移，VALIDATION_FAILED 死信，
     *       绝不按"不可检索"静默处理（那会把拼错的状态名变成悄悄删索引）。</li>
     *   <li><b>非 CONTENT 的审核目标（MEDIA 等）→ 直接跳过并记账</b>：信封 id 是那个域的 id
     *       （如 mediaId），不是 contentId，按内容索引处理即跨域泄漏。</li>
     * </ul>
     */
    public String onContentStateChanged(DomainEventEnvelope<?> envelope) throws SearchPort.SearchUnavailableException {
        tools.jackson.databind.JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId targetId = targetIdOf(envelope);
        String targetType = EventPayloads.optionalText(payload, "targetType");
        // 同一个队列（content.stateChanged）有两个生产者，负载形状不同：
        //   · feige-content：StateChangedPayload（contentId/fromStatus/toStatus…，**没有 targetType**）；
        //   · feige-platform 审核域：ModerationOutcome（targetType/targetId/outcomeState…）。
        // 审核域的目标不止内容，MEDIA / COMMENT / COURSE_RATING 结案时信封里的 id 是**那个域的 id**
        // （如 mediaId），而不是 contentId。若不分流就按内容索引处理，等于拿 mediaId 当 contentId
        // 去动内容索引——跨域泄漏（当前表现为对不存在的文档做幂等删除，看似无害，但语义已错，
        // 且一旦两个 id 空间出现交集就是真删）。这里对非 CONTENT 的目标显式跳过并记账。
        if (targetType != null && !"CONTENT".equals(targetType)) {
            return "content-state-skip-foreign-target:" + targetType + ":" + targetId.value();
        }
        String toStatus = EventPayloads.optionalText(payload, "toStatus");
        if (toStatus == null) {
            // 另一个生产者的等价字段：ModerationOutcome 没有 toStatus，目标状态叫 outcomeState，
            // 值域同为 PUBLISHED/HIDDEN（见 ModerationOutcome.of 的映射）。不接这一步，CONTENT 的
            // 审核结论会因"缺 toStatus"整批死信——审核通过却永不进索引。
            toStatus = EventPayloads.requireText(payload, "outcomeState");
        }
        if (!KNOWN_STATUSES.contains(toStatus)) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                    .of("content.stateChanged 携带未登记的目标状态: " + toStatus);
        }
        if ("PUBLISHED".equals(toStatus)) {
            return convergeUpsert(envelope, "content-state-published");
        }
        if (configuredWithoutBackend()) {
            return "content-state-delete:degraded-mirror-only:" + targetId.value();
        }
        ensurePortReachable();
        port.delete(targetId);
        return "content-state-delete:" + toStatus + ":" + targetId.value();
    }

    private String convergeUpsert(DomainEventEnvelope<?> envelope, String action)
            throws SearchPort.SearchUnavailableException {
        PublicId contentId = targetIdOf(envelope);
        // ES 未接入（出厂降级桩）是系统显式支持的一等部署形态（ES_ENABLED=false → 读侧整体降级到镜像）：
        // 此时索引写无从谈起，也不允许让每个发布事件都永久 RETRY→死信刷屏。镜像即真值，记账跳过；
        // ES 接入后由 IndexBuildRun 全量重建，不丢收敛性。真适配器掉线不在此列——上抛重试收敛。
        if (configuredWithoutBackend()) {
            return action + ":degraded-mirror-only:" + contentId.value();
        }
        ensurePortReachable();
        Optional<SearchDocument> document = mirror.find(contentId);
        if (document.isPresent()) {
            port.indexBatch(readAlias, List.of(document.get()));
            return action + ":index-upsert:" + contentId.value();
        }
        port.delete(contentId);
        return action + ":converged-delete:" + contentId.value();
    }

    /**
     * 只有<b>配置上没有后端</b>（出厂 {@link UnavailableSearchAdapter}，{@code backend()=unconfigured}）
     * 才算降级形态：那个端口的重试永远等不来后端，索引事件只能按镜像记账跳过。
     * 真适配器（{@code backend()=elasticsearch}）的 {@code available()=false} 是<b>暂时</b>状态，
     * 必须让异常上抛、由 Inbox 回队列收敛——用它判定会把"ES 掉线"也吞成已处理。
     */
    private boolean configuredWithoutBackend() {
        return UnavailableSearchAdapter.BACKEND_ID.equals(port.backend());
    }

    private void ensurePortReachable() throws SearchPort.SearchUnavailableException {
        if (!port.portReachable()) {
            throw new SearchPort.SearchUnavailableException(
                    "search index port is temporarily unreachable", true);
        }
    }

    /** content 域 {@code ContentStatus} 的镜像白名单（封闭集合），外值即契约漂移。 */
    private static final java.util.Set<String> KNOWN_STATUSES = java.util.Set.of(
            "DRAFT", "UNDER_REVIEW", "PUBLISHED", "HIDDEN", "ARCHIVED", "DELETED");

    /**
     * 事件所指向的索引文档 id，取自**负载里已声明的字段**：{@code contentId}（内容域/搜索域形状）
     * 或 {@code targetId}（审核域 {@code ModerationOutcome} 形状）。
     *
     * <p><b>刻意不回落到信封的 aggregateId</b>：负载才是契约，缺字段就是生产者/消费者漂移，
     * 必须显式死信；用信封兜底等于把"生产者发错字段"变成一次静默的索引写。
     */
    private static PublicId targetIdOf(DomainEventEnvelope<?> envelope) {
        tools.jackson.databind.JsonNode payload = EventPayloads.payloadOf(envelope);
        String id = EventPayloads.optionalText(payload, "contentId");
        if (id == null) {
            id = EventPayloads.requireText(payload, "targetId");
        }
        return EventPayloads.parsePublicId(id, "contentId/targetId");
    }
}
