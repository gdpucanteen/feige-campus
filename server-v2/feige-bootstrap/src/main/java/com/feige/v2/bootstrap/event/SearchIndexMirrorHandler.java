package com.feige.v2.bootstrap.event;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.event.DomainEventEnvelope;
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
 *   <li>ES 不可用：{@link SearchPort.SearchUnavailableException} 原样上抛——在
 *       {@code InboxConsumerTemplate} 的分类里是可重试失败，事件 nack 重回队列
 *       （quorum 队列 x-delivery-limit 兜底进 DLQ）。ES 接入前后行为一致，
 *       绝不把"没写成"伪装成"已收敛"。</li>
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
        PublicId contentId = contentIdOf(envelope);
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
        PublicId contentId = contentIdOf(envelope);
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
     * <ul>
     *   <li>{@code toStatus=PUBLISHED} → 与发布同语义：向镜像收敛 upsert；</li>
     *   <li>其余状态（UNDER_REVIEW/HIDDEN/ARCHIVED/DELETED/DRAFT）→ 内容不应可检索，
     *       向索引收敛删除；</li>
     *   <li>状态名不在 content 域封闭集合内 → 生产者/消费者契约漂移，VALIDATION_FAILED 死信，
     *       绝不按"不可检索"静默处理（那会把拼错的状态名变成悄悄删索引）。</li>
     * </ul>
     */
    public String onContentStateChanged(DomainEventEnvelope<?> envelope) throws SearchPort.SearchUnavailableException {
        String toStatus = EventPayloads.requireText(EventPayloads.payloadOf(envelope), "toStatus");
        if (!KNOWN_STATUSES.contains(toStatus)) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                    .of("content.stateChanged 携带未登记的目标状态: " + toStatus);
        }
        if ("PUBLISHED".equals(toStatus)) {
            return convergeUpsert(envelope, "content-state-published");
        }
        PublicId contentId = contentIdOf(envelope);
        port.delete(contentId);
        return "content-state-delete:" + toStatus + ":" + contentId.value();
    }

    private String convergeUpsert(DomainEventEnvelope<?> envelope, String action)
            throws SearchPort.SearchUnavailableException {
        PublicId contentId = contentIdOf(envelope);
        Optional<SearchDocument> document = mirror.find(contentId);
        if (document.isPresent()) {
            port.indexBatch(readAlias, List.of(document.get()));
            return action + ":index-upsert:" + contentId.value();
        }
        port.delete(contentId);
        return action + ":converged-delete:" + contentId.value();
    }

    /** content 域 {@code ContentStatus} 的镜像白名单（封闭集合），外值即契约漂移。 */
    private static final java.util.Set<String> KNOWN_STATUSES = java.util.Set.of(
            "DRAFT", "UNDER_REVIEW", "PUBLISHED", "HIDDEN", "ARCHIVED", "DELETED");

    private static PublicId contentIdOf(DomainEventEnvelope<?> envelope) {
        return EventPayloads.parsePublicId(
                EventPayloads.requireText(EventPayloads.payloadOf(envelope), "contentId"), "contentId");
    }
}
