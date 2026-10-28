package com.feige.v2.bootstrap.event;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.event.DeadLetterEntry;
import com.feige.v2.platform.event.InboxEvent;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.notification.NotificationFact;
import com.feige.v2.platform.port.ContentAccessGateway;
import com.feige.v2.platform.port.DeadLetterRepository;
import com.feige.v2.platform.port.DurableJobRepository;
import com.feige.v2.platform.port.InboxRepository;
import com.feige.v2.platform.port.NotificationChannelGateway;
import com.feige.v2.platform.port.NotificationFactGateway;
import com.feige.v2.platform.port.NotificationPreferenceGateway;
import com.feige.v2.platform.port.PolicyFilter;
import com.feige.v2.platform.port.SearchMirrorStore;
import com.feige.v2.platform.search.SearchDocument;
import com.feige.v2.platform.search.SearchHit.Results;
import com.feige.v2.platform.search.SearchPort;
import com.feige.v2.platform.search.SearchQuery;

/**
 * 事件消费侧业务处理器的内存替身：只用真实应用服务 + 真实 Inbox 模板跑行为，
 * 替身只替数据库与外部渠道（与 {@code com.feige.v2.platform.TestDoubles} 同一哲学）。
 */
final class EventConsumerTestSupport {

    static final Instant NOW = Instant.parse("2026-06-01T02:00:00Z");
    static final JsonMapper MAPPER = new JsonMapper();

    private EventConsumerTestSupport() {
    }

    /** 与 RabbitEventConsumer.decode 的产物同形：负载恒为 JSON 树。 */
    static DomainEventEnvelope<JsonNode> envelope(EventKind kind, String eventId, long tenantId,
                                                  PublicId aggregateId, Map<String, Object> payload) {
        return DomainEventEnvelope.of(kind, eventId, aggregateId.value(), tenantId, NOW, "trace-test",
                MAPPER.valueToTree(payload));
    }

    static NotificationApplicationServiceWiring notificationService() {
        return new NotificationApplicationServiceWiring();
    }

    /** 通知应用服务及其可断言的替身集合。 */
    static final class NotificationApplicationServiceWiring {

        final Facts facts = new Facts();
        final Preferences preferences = new Preferences();
        final Channel websocket = new Channel();
        final TimeProvider.MutableTimeProvider clock = TimeProvider.mutable(NOW);

        NotificationApplicationService service() {
            return new NotificationApplicationService(facts, preferences, new AccessNeverUsed(),
                    new NoopJobs(), clock, List.of(websocket));
        }
    }

    static String payloadHash(DomainEventEnvelope<?> envelope) {
        return "hash-" + envelope.eventId();
    }

    static final class Facts implements NotificationFactGateway {

        final Map<String, NotificationFact> rows = new LinkedHashMap<>();
        int duplicates;

        @Override
        public boolean appendIfAbsent(NotificationFact fact) {
            NotificationFact previous = rows.putIfAbsent(fact.recipientId() + "@" + fact.dedupeKey(), fact);
            if (previous != null) {
                duplicates++;
                return false;
            }
            return true;
        }

        @Override
        public Optional<NotificationFact> findByDedupeKey(PublicId recipientId, String dedupeKey) {
            return Optional.ofNullable(rows.get(recipientId + "@" + dedupeKey));
        }

        @Override
        public Optional<NotificationFact> findById(PublicId notificationId) {
            return rows.values().stream().filter(row -> row.id().equals(notificationId)).findFirst();
        }

        @Override
        public List<NotificationFact> findBySourceEvent(String sourceEventId) {
            return rows.values().stream()
                    .filter(row -> sourceEventId.equals(row.sourceEventId())).toList();
        }

        @Override
        public void markDelivered(PublicId notificationId, String channel) {
            // 回执只影响展示，替身不保留
        }

        @Override
        public int countAdminPushesSince(PublicId recipientId, java.time.Instant since) {
            // 事件消费测试不走运营推送限流，替身恒为 0（不限流）
            return 0;
        }
    }

    static final class Preferences implements NotificationPreferenceGateway {

        final java.util.Set<String> mutedKinds = new java.util.LinkedHashSet<>();

        @Override
        public Preference of(PublicId accountId) {
            return new Preference(accountId, mutedKinds, null, null, java.time.ZoneId.of("UTC"), false, false);
        }

        @Override
        public void upsertMutedKinds(PublicId accountId, java.util.Set<String> next) {
            mutedKinds.clear();
            mutedKinds.addAll(next == null ? java.util.Set.of() : next);
        }

        @Override
        public com.feige.v2.platform.port.NotificationPreferenceGateway.UserNotificationSettings userSettingsOf(PublicId accountId) {
            return com.feige.v2.platform.port.NotificationPreferenceGateway.UserNotificationSettings.allOn();
        }

        @Override
        public void upsertUserSettings(PublicId accountId,
                                       com.feige.v2.platform.port.NotificationPreferenceGateway.UserNotificationSettings settings) {
            // event consumer 测试不关心用户设置页的写入
        }

        @Override
        public Optional<String> pushToken(PublicId accountId) {
            return Optional.of("token-" + accountId.value());
        }

        @Override
        public Optional<String> phoneNumberForSms(PublicId accountId) {
            return Optional.of("+8613800000000");
        }
    }

    static final class Channel implements NotificationChannelGateway {

        final List<NotificationDelivery> sent = new ArrayList<>();

        @Override
        public NotificationDelivery.Channel channel() {
            return NotificationDelivery.Channel.WEBSOCKET;
        }

        @Override
        public void deliver(NotificationDelivery delivery) {
            sent.add(delivery);
        }
    }

    /** 这些处理器的命令不带 contentId，策略判定不应被触发：触发即测试失败。 */
    static final class AccessNeverUsed implements ContentAccessGateway {

        @Override
        public AccessDecision decide(ViewerAccess viewer, ContentVisibilitySnapshot snapshot) {
            throw new IllegalStateException("事件消费路径不应触发内容策略判定");
        }

        @Override
        public Map<PublicId, AccessDecision> decideBatch(ViewerAccess viewer, Collection<PublicId> contentIds) {
            throw new IllegalStateException("事件消费路径不应触发内容策略判定");
        }

        @Override
        public Optional<ContentVisibilitySnapshot> visibilitySnapshot(PublicId contentId) {
            throw new IllegalStateException("事件消费路径不应触发内容策略判定");
        }

        @Override
        public PolicyFilter policyFilterFor(ViewerAccess viewer) {
            throw new IllegalStateException("事件消费路径不应触发内容策略判定");
        }

        @Override
        public SchoolAccessPolicyMode policyMode(long tenantId) {
            throw new IllegalStateException("事件消费路径不应触发内容策略判定");
        }

        @Override
        public long currentPolicyVersion(long tenantId) {
            throw new IllegalStateException("事件消费路径不应触发内容策略判定");
        }

        @Override
        public List<PublicId> exposedAuthorIds(Collection<ContentVisibilitySnapshot> snapshots) {
            throw new IllegalStateException("事件消费路径不应触发内容策略判定");
        }
    }

    static final class NoopJobs implements DurableJobRepository {

        @Override
        public boolean appendIfAbsent(com.feige.v2.platform.jobs.DurableJob job) {
            return true;
        }

        @Override
        public List<com.feige.v2.platform.jobs.DurableJob> claimDue(String jobType, String workerId, Instant now,
                                                                    int limit,
                                                                    java.time.Duration lease) {
            return List.of();
        }

        @Override
        public boolean update(com.feige.v2.platform.jobs.DurableJob job, long expectedVersion) {
            return true;
        }

        @Override
        public Optional<com.feige.v2.platform.jobs.DurableJob> findByBusinessKey(String jobType, String businessKey) {
            return Optional.empty();
        }

        @Override
        public long countStalled(Instant now) {
            return 0;
        }
    }

    static final class InMemoryInbox implements InboxRepository {

        final Map<String, InboxEvent> rows = new LinkedHashMap<>();

        private static String key(String eventId, String group) {
            return eventId + "@" + group;
        }

        @Override
        public Optional<InboxEvent> find(String eventId, String consumerGroup) {
            return Optional.ofNullable(rows.get(key(eventId, consumerGroup)));
        }

        @Override
        public boolean insertIfAbsent(InboxEvent event) {
            return rows.putIfAbsent(key(event.eventId(), event.consumerGroup()), event) == null;
        }

        @Override
        public boolean update(InboxEvent event, int expectedAttempts) {
            rows.put(key(event.eventId(), event.consumerGroup()), event);
            return true;
        }

        /** V24 对齐端口新方法：FAILED 行重置回 RECEIVED、attempts 归零；PROCESSED/不存在返回 false。 */
        @Override
        public boolean resetForReplay(String eventId, String consumerGroup) {
            InboxEvent row = rows.get(key(eventId, consumerGroup));
            if (row == null || row.state() == InboxEvent.State.PROCESSED) {
                return false;
            }
            try {
                row.retry();
                return true;
            } catch (com.feige.v2.kernel.error.V2Exception ex) {
                return false;
            }
        }
    }

    static final class InMemoryDeadLetters implements DeadLetterRepository {

        final List<DeadLetterEntry> rows = new ArrayList<>();

        @Override
        public void append(DeadLetterEntry entry) {
            rows.add(entry);
        }

        @Override
        public Optional<DeadLetterEntry> find(String id) {
            return rows.stream().filter(entry -> entry.id().equals(id)).findFirst();
        }

        @Override
        public List<DeadLetterEntry> findOpen(int limit) {
            return rows.stream().limit(limit).toList();
        }

        @Override
        public boolean update(DeadLetterEntry entry, long expectedVersion) {
            return true;
        }
    }

    static final class FakeMirror implements SearchMirrorStore {

        final Map<PublicId, SearchDocument> rows = new LinkedHashMap<>();

        void put(SearchDocument document) {
            rows.put(document.contentId(), document);
        }

        @Override
        public void upsert(SearchDocument document) {
            rows.put(document.contentId(), document);
        }

        @Override
        public void upsertBatch(Collection<SearchDocument> documents) {
            documents.forEach(this::upsert);
        }

        @Override
        public void delete(PublicId contentId) {
            rows.remove(contentId);
        }

        @Override
        public Optional<SearchDocument> find(PublicId contentId) {
            return Optional.ofNullable(rows.get(contentId));
        }

        @Override
        public CursorPage<SearchDocument> scan(PublicId afterContentId, int limit) {
            throw new IllegalStateException("镜像消费路径不做全量扫描");
        }

        @Override
        public List<SearchDocument> query(PolicyFilteredQuery query) {
            throw new IllegalStateException("镜像消费路径不做检索");
        }

        @Override
        public long countAll() {
            return rows.size();
        }

        @Override
        public void recordHotWord(long tenantId, String word, Instant bucketAt, long delta) {
            throw new IllegalStateException("镜像消费路径不写热词");
        }

        @Override
        public List<HotWord> hotWords(long tenantId, Instant bucketFrom, int limit) {
            throw new IllegalStateException("镜像消费路径不读热词");
        }

        @Override
        public void blockHotWord(long tenantId, String word) {
            throw new IllegalStateException("镜像消费路径不改热词");
        }
    }

    static final class FakeSearchPort implements SearchPort {

        final List<SearchDocument> indexed = new ArrayList<>();
        final List<PublicId> deleted = new ArrayList<>();
        SearchPort.SearchUnavailableException failure;
        boolean reachable = true;

        @Override
        public String backend() {
            return "fake";
        }

        @Override
        public boolean available() {
            return reachable && failure == null;
        }

        @Override
        public void ensureIndex(String indexName, int mappingVersion) {
            // 替身无索引语义
        }

        @Override
        public void indexBatch(String indexName, List<SearchDocument> documents)
                throws SearchPort.SearchUnavailableException {
            if (failure != null) {
                throw failure;
            }
            indexed.addAll(documents);
        }

        @Override
        public void delete(PublicId contentId) throws SearchPort.SearchUnavailableException {
            if (failure != null) {
                throw failure;
            }
            deleted.add(contentId);
        }

        @Override
        public Results search(SearchQuery query) {
            throw new IllegalStateException("镜像消费路径不做检索");
        }

        @Override
        public List<SearchDocument> fetch(String indexName, Collection<PublicId> contentIds) {
            return List.of();
        }

        @Override
        public long docCount(String indexName) {
            return indexed.size();
        }

        @Override
        public void swapReadAlias(String aliasName, String fromIndex, String toIndex) {
            // 替身无别名语义
        }
    }

    static SearchDocument document(PublicId contentId, long tenantId) {
        return new SearchDocument(contentId, tenantId, PublicId.random(), VerificationStatus.VERIFIED,
                100L, 7L, false, "可检索文本 " + contentId.value(), "摘录占位", PublicId.random(), List.of(),
                "PUBLISHED", 0L, NOW, NOW);
    }

    /** StatsCounterGateway 替身：记录 increment 调用供断言。 */
    static final class FakeStatsCounters implements com.feige.v2.platform.port.StatsCounterGateway {

        record Increment(long tenantId, String subjectType, PublicId subjectId, String metric, long delta) {
        }

        final List<Increment> increments = new ArrayList<>();

        @Override
        public void increment(long tenantId, String subjectType, PublicId subjectId, String metric, long delta) {
            increments.add(new Increment(tenantId, subjectType, subjectId, metric, delta));
        }

        @Override
        public void recompute(long tenantId, String subjectType, PublicId subjectId, String metric, long value) {
            throw new IllegalStateException("统计消费路径不做重算");
        }

        @Override
        public long value(long tenantId, String subjectType, PublicId subjectId, String metric) {
            return 0;
        }

        @Override
        public Map<PublicId, Long> values(long tenantId, String subjectType, java.util.Collection<PublicId> subjectIds,
                                          String metric) {
            return Map.of();
        }

        @Override
        public java.util.List<CounterRow> scan(long tenantId, String subjectType, PublicId cursor, int limit) {
            return List.of();
        }
    }
}
