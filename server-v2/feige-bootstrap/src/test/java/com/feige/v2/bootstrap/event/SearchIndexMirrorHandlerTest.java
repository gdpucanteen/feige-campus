package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.feige.v2.bootstrap.event.EventConsumerTestSupport.FakeMirror;
import com.feige.v2.bootstrap.event.EventConsumerTestSupport.FakeSearchPort;
import com.feige.v2.bootstrap.event.EventConsumerTestSupport.InMemoryDeadLetters;
import com.feige.v2.bootstrap.event.EventConsumerTestSupport.InMemoryInbox;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.event.EventBusMetrics;
import com.feige.v2.platform.event.InboxConsumerTemplate;
import com.feige.v2.platform.event.InboxEventDispatcher;
import com.feige.v2.platform.port.SearchMirrorStore;
import com.feige.v2.platform.search.SearchDocument;
import com.feige.v2.platform.search.SearchPort;
import com.feige.v2.content.domain.ContentStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 搜索镜像消费处理器：以镜像为事实源收敛 ES；ES 不可用是可重试失败（不吞、不死）；
 * 坏负载显式死信。全部经真实 {@link InboxConsumerTemplate} 三段管线验证。
 */
@DisplayName("事件处理器：搜索索引镜像（search.indexUpsert / search.indexDelete）")
class SearchIndexMirrorHandlerTest {

    private static final long TENANT = 7L;
    private static final String ALIAS = "feige_v2_content_read";

    private FakeMirror mirror;
    private FakeSearchPort port;
    private SearchIndexMirrorHandler handler;
    private InboxConsumerTemplate template;
    private InMemoryDeadLetters deadLetters;

    @BeforeEach
    void setUp() {
        mirror = new FakeMirror();
        port = new FakeSearchPort();
        handler = new SearchIndexMirrorHandler(mirror, port, ALIAS);
        deadLetters = new InMemoryDeadLetters();
        template = new InboxConsumerTemplate(new InMemoryInbox(), deadLetters,
                TimeProvider.mutable(EventConsumerTestSupport.NOW), 5, EventBusMetrics.noop());
    }

    private InboxConsumerTemplate.Result consume(String eventType,
                                                 InboxConsumerTemplate.BusinessHandler business,
                                                 DomainEventEnvelope<?> envelope) {
        return new InboxEventDispatcher(template,
                        Map.of("feige.v2.search.queue", Map.of(eventType, business)))
                .consume(new InboxEventDispatcher.DecodedEvent("feige.v2.search.queue", envelope,
                        EventConsumerTestSupport.payloadHash(envelope)));
    }

    @Test
    @DisplayName("indexUpsert：镜像有文档 → 文档按读别名写入索引（文档以镜像为准）")
    void upsertIndexesCurrentMirrorDocument() throws Exception {
        PublicId contentId = PublicId.random();
        SearchDocument stored = EventConsumerTestSupport.document(contentId, TENANT);
        mirror.put(stored);
        // 负载只携带 contentId——两个生产者的负载形状都能走这条路径
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.SEARCH_INDEX_UPSERT,
                PublicId.random().value(), TENANT, contentId, Map.of("contentId", contentId.value()));

        String summary = handler.onIndexUpsert(envelope);

        assertThat(summary).isEqualTo("index-upsert:" + contentId.value());
        assertThat(port.indexed).containsExactly(stored);
        assertThat(port.deleted).isEmpty();
    }

    @Test
    @DisplayName("indexUpsert 但镜像已无此文档：向镜像收敛执行删除，不报错")
    void upsertConvergesToDeleteWhenMirrorLacksDocument() throws Exception {
        PublicId contentId = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.SEARCH_INDEX_UPSERT,
                PublicId.random().value(), TENANT, contentId, Map.of("contentId", contentId.value()));

        String summary = handler.onIndexUpsert(envelope);

        assertThat(summary).isEqualTo("index-upsert-converged-delete:" + contentId.value());
        assertThat(port.deleted).containsExactly(contentId);
        assertThat(port.indexed).isEmpty();
    }

    @Test
    @DisplayName("indexDelete：按读别名删除")
    void deleteRemovesFromIndex() throws Exception {
        PublicId contentId = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.SEARCH_INDEX_DELETE,
                PublicId.random().value(), TENANT, contentId, Map.of("contentId", contentId.value()));

        String summary = handler.onIndexDelete(envelope);

        assertThat(summary).isEqualTo("index-delete:" + contentId.value());
        assertThat(port.deleted).containsExactly(contentId);
    }

    @Test
    @DisplayName("负载缺 contentId：死信（不吞、不重试）")
    void missingContentIdGoesDead() {
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.SEARCH_INDEX_UPSERT,
                PublicId.random().value(), TENANT, PublicId.random(), Map.of("policyVersion", 7L));

        InboxConsumerTemplate.Result result = consume("search.indexUpsert", handler::onIndexUpsert, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.DEAD);
        assertThat(deadLetters.rows).hasSize(1);
        assertThat(deadLetters.rows.get(0).errorClass()).isEqualTo(V2Exception.class.getSimpleName());
        assertThat(port.indexed).isEmpty();
    }

    @Test
    @DisplayName("ES 不可用：可重试失败 → RETRY 回队列，绝不伪装成已收敛")
    void unavailableBackendIsRetryable() {
        PublicId contentId = PublicId.random();
        mirror.put(EventConsumerTestSupport.document(contentId, TENANT));
        port.failure = new SearchPort.SearchUnavailableException("ES 集群不可达", true);
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.SEARCH_INDEX_UPSERT,
                PublicId.random().value(), TENANT, contentId, Map.of("contentId", contentId.value()));

        InboxConsumerTemplate.Result result = consume("search.indexUpsert", handler::onIndexUpsert, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.RETRY);
        assertThat(port.indexed).isEmpty();
        assertThat(deadLetters.rows).isEmpty();
    }

    @Test
    @DisplayName("索引端口不可达时先短路，避免调用写入并进入可重试队列")
    void unreachablePortIsGuardedBeforeWrite() {
        PublicId contentId = PublicId.random();
        mirror.put(EventConsumerTestSupport.document(contentId, TENANT));
        port.reachable = false;
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.SEARCH_INDEX_UPSERT,
                PublicId.random().value(), TENANT, contentId, Map.of("contentId", contentId.value()));

        InboxConsumerTemplate.Result result = consume("search.indexUpsert", handler::onIndexUpsert, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.RETRY);
        assertThat(port.indexed).isEmpty();
        assertThat(port.deleted).isEmpty();
        assertThat(deadLetters.rows).isEmpty();
    }

    @Test
    @DisplayName("处理器可重入：同一 upsert 事件消费两次，索引内仍只有一份文档")
    void upsertIsIdempotentOnReentry() throws Exception {
        PublicId contentId = PublicId.random();
        SearchDocument stored = EventConsumerTestSupport.document(contentId, TENANT);
        mirror.put(stored);
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.SEARCH_INDEX_UPSERT,
                PublicId.random().value(), TENANT, contentId, Map.of("contentId", contentId.value()));

        handler.onIndexUpsert(envelope);
        handler.onIndexUpsert(envelope);

        assertThat(port.indexed).hasSize(2);
        assertThat(port.indexed.get(0)).isEqualTo(port.indexed.get(1));
    }

    @Test
    @DisplayName("两个生产者的负载形状（仅 contentId 相同）都能被消费：不依赖负载里的文档字段")
    void bothProducerPayloadShapesAreAccepted() throws Exception {
        PublicId contentId = PublicId.random();
        mirror.put(EventConsumerTestSupport.document(contentId, TENANT));
        // platform IndexCommand 形状
        Map<String, Object> indexCommand = Map.of("contentId", contentId.value(), "policyVersion", 7L);
        // content SearchableContent 形状（多字段，处理器只取 contentId）
        Map<String, Object> searchableContent = Map.of(
                "contentId", contentId.value(),
                "tenantId", TENANT,
                "policyVersion", 7L,
                "status", "PUBLISHED",
                "exposedAuthorId", PublicId.random().value());

        String first = handler.onIndexUpsert(EventConsumerTestSupport.envelope(EventKind.SEARCH_INDEX_UPSERT,
                PublicId.random().value(), TENANT, contentId, indexCommand));
        String second = handler.onIndexUpsert(EventConsumerTestSupport.envelope(EventKind.SEARCH_INDEX_UPSERT,
                PublicId.random().value(), TENANT, contentId, searchableContent));

        assertThat(first).isEqualTo(second);
        assertThat(port.indexed).hasSize(2);
    }

    @Test
    @DisplayName("SearchMirrorStore 是显式端口：handler 依赖它而不是应用服务门面")
    void dependsOnPortsNotFacade() {
        assertThat(SearchIndexMirrorHandler.class.getConstructors()).hasSize(1);
        assertThat(SearchIndexMirrorHandler.class.getConstructors()[0].getParameterTypes())
                .containsExactly(SearchMirrorStore.class, SearchPort.class, String.class);
    }

    // ==================== content.published / content.stateChanged（W5 第二批） ====================

    @Test
    @DisplayName("content.published：镜像有文档 → 收敛写入读别名（与 indexUpsert 同语义）")
    void contentPublishedUpsertsFromMirror() throws Exception {
        PublicId contentId = PublicId.random();
        SearchDocument stored = EventConsumerTestSupport.document(contentId, TENANT);
        mirror.put(stored);
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.CONTENT_PUBLISHED,
                PublicId.random().value(), TENANT, contentId, Map.of(
                        "contentId", contentId.value(), "exposedAuthorId", PublicId.random().value(),
                        "contentType", "POST", "revision", 1L, "policyVersion", 1L));

        String summary = handler.onContentPublished(envelope);

        assertThat(summary).isEqualTo("content-published:index-upsert:" + contentId.value());
        assertThat(port.indexed).containsExactly(stored);
    }

    @Test
    @DisplayName("content.published 但镜像已无文档：向镜像收敛删除（发布与删除竞态时镜像赢）")
    void contentPublishedConvergesWhenMirrorEmpty() throws Exception {
        PublicId contentId = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.CONTENT_PUBLISHED,
                PublicId.random().value(), TENANT, contentId, Map.of("contentId", contentId.value()));

        assertThat(handler.onContentPublished(envelope))
                .isEqualTo("content-published:converged-delete:" + contentId.value());
        assertThat(port.deleted).containsExactly(contentId);
    }

    @Test
    @DisplayName("消费侧白名单与 content 的 ContentStatus 不得漂移：每个状态都有收敛方向")
    void everyContentStatusHasAConvergenceBranch() throws Exception {
        // KNOWN_STATUSES 同样是跨模块镜像（bootstrap 允许认识两侧，platform 不允许）。
        // 漂移的后果不是报错而是静默：新状态会被当成"契约漂移"整批死信，索引从此不再收敛。
        for (ContentStatus status : ContentStatus.values()) {
            PublicId contentId = PublicId.random();
            mirror.put(EventConsumerTestSupport.document(contentId, TENANT));
            DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.CONTENT_STATE_CHANGED,
                    PublicId.random().value(), TENANT, contentId,
                    Map.of("contentId", contentId.value(), "toStatus", status.name()));

            assertThat(handler.onContentStateChanged(envelope))
                    .as("content 侧状态 %s 在消费侧没有分支：它会整批死信", status)
                    .startsWith("content-state-");
        }
    }

    @Test
    @DisplayName("content.stateChanged → PUBLISHED：收敛 upsert；→ HIDDEN：收敛删除")
    void contentStateChangedConvergesByStatus() throws Exception {
        PublicId contentId = PublicId.random();
        SearchDocument stored = EventConsumerTestSupport.document(contentId, TENANT);
        mirror.put(stored);
        DomainEventEnvelope<?> published = EventConsumerTestSupport.envelope(EventKind.CONTENT_STATE_CHANGED,
                PublicId.random().value(), TENANT, contentId, Map.of(
                        "contentId", contentId.value(), "fromStatus", "UNDER_REVIEW",
                        "toStatus", "PUBLISHED", "revision", 2L, "policyVersion", 1L,
                        "actorId", PublicId.random().value(), "reason", "review-approved"));

        assertThat(handler.onContentStateChanged(published))
                .isEqualTo("content-state-published:index-upsert:" + contentId.value());
        assertThat(port.indexed).containsExactly(stored);

        DomainEventEnvelope<?> hidden = EventConsumerTestSupport.envelope(EventKind.CONTENT_STATE_CHANGED,
                PublicId.random().value(), TENANT, contentId, Map.of(
                        "contentId", contentId.value(), "fromStatus", "PUBLISHED",
                        "toStatus", "HIDDEN", "revision", 3L, "policyVersion", 1L,
                        "actorId", PublicId.random().value(), "reason", "moderation"));

        assertThat(handler.onContentStateChanged(hidden))
                .isEqualTo("content-state-delete:HIDDEN:" + contentId.value());
        assertThat(port.deleted).containsExactly(contentId);
    }

    @Test
    @DisplayName("content.stateChanged 状态名不在封闭集：死信（拼错的状态不能悄悄删索引）")
    void contentStateChangedUnknownStatusGoesDead() {
        PublicId contentId = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.CONTENT_STATE_CHANGED,
                PublicId.random().value(), TENANT, contentId, Map.of(
                        "contentId", contentId.value(), "toStatus", "PUBLISHEDD"));

        InboxConsumerTemplate.Result result = consume("content.stateChanged", handler::onContentStateChanged, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.DEAD);
        assertThat(port.deleted).isEmpty();
        assertThat(port.indexed).isEmpty();
    }

    @Test
    @DisplayName("content.stateChanged 缺 toStatus：死信")
    void contentStateChangedMissingStatusGoesDead() {
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.CONTENT_STATE_CHANGED,
                PublicId.random().value(), TENANT, PublicId.random(), Map.of("contentId", PublicId.random().value()));

        InboxConsumerTemplate.Result result = consume("content.stateChanged", handler::onContentStateChanged, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.DEAD);
    }

    @Test
    @DisplayName("审核域负载（ModerationOutcome）：非 CONTENT 目标跳过，绝不拿 mediaId 当 contentId 动内容索引")
    void foreignTargetOutcomeIsSkipped() throws Exception {
        PublicId mediaId = PublicId.random();
        // 审核域 ModerationOutcome 的形状：没有 contentId、没有 toStatus，只有 targetType/targetId/outcomeState。
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.CONTENT_STATE_CHANGED,
                PublicId.random().value(), TENANT, mediaId, Map.of(
                        "tenantId", TENANT, "targetType", "MEDIA", "targetId", mediaId.value(),
                        "policyCode", "media.image", "decision", "APPROVE",
                        "outcomeState", "PUBLISHED", "reason", "看到真图了"));

        String summary = handler.onContentStateChanged(envelope);

        assertThat(summary).startsWith("content-state-skip-foreign-target:MEDIA:").endsWith(mediaId.value());
        assertThat(port.deleted)
                .as("mediaId 不是内容 id：按内容索引处理就是跨域写别人的索引")
                .isEmpty();
        assertThat(port.indexed).isEmpty();
    }

    @Test
    @DisplayName("审核域负载（ModerationOutcome）：CONTENT 目标按 outcomeState 收敛，id 取 targetId")
    void contentTargetOutcomeConvergesViaOutcomeState() throws Exception {
        PublicId contentId = PublicId.random();
        SearchDocument stored = EventConsumerTestSupport.document(contentId, TENANT);
        mirror.put(stored);
        DomainEventEnvelope<?> approved = EventConsumerTestSupport.envelope(EventKind.CONTENT_STATE_CHANGED,
                PublicId.random().value(), TENANT, contentId, Map.of(
                        "tenantId", TENANT, "targetType", "CONTENT", "targetId", contentId.value(),
                        "policyCode", "spam.v1", "decision", "APPROVE",
                        "outcomeState", "PUBLISHED", "reason", "复核通过"));

        assertThat(handler.onContentStateChanged(approved))
                .isEqualTo("content-state-published:index-upsert:" + contentId.value());
        assertThat(port.indexed).containsExactly(stored);

        DomainEventEnvelope<?> rejected = EventConsumerTestSupport.envelope(EventKind.CONTENT_STATE_CHANGED,
                PublicId.random().value(), TENANT, contentId, Map.of(
                        "tenantId", TENANT, "targetType", "CONTENT", "targetId", contentId.value(),
                        "policyCode", "spam.v1", "decision", "REJECT",
                        "outcomeState", "HIDDEN", "reason", "确认违规"));

        assertThat(handler.onContentStateChanged(rejected))
                .isEqualTo("content-state-delete:HIDDEN:" + contentId.value());
        assertThat(port.deleted).containsExactly(contentId);
    }
}
