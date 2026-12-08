package com.feige.v2.platform.port;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.ai.AiCitation;
import com.feige.v2.platform.ai.AiConversation;
import com.feige.v2.platform.ai.AiGatewayPort;
import com.feige.v2.platform.ai.AiMessage;
import com.feige.v2.platform.ai.AiUsageRecord;
import com.feige.v2.platform.moderation.ModerationItem;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.notification.NotificationFact;
import com.feige.v2.platform.search.IndexBuildRun;
import com.feige.v2.platform.search.SearchDocument;
import com.feige.v2.platform.search.SearchHit;
import com.feige.v2.platform.search.SearchPort;
import com.feige.v2.platform.search.SearchQuery;

/**
 * Task 10 / Task 11 用例共享的内存替身。
 *
 * <p>与 {@code TestDoubles}（事件平台那批）的分工：那份文件只覆盖 Outbox/Inbox/任务；
 * 这里覆盖媒体、审核、搜索、AI、通知、运营、课表与评价所需的端口，全部纯内存、无 Docker、无网络。
 *
 * <p>关键点：{@link FakeAccessGateway} 是 **content/identity 侧策略实现的教学替身**，
 * 真正的策略判定在生产里由那两个上下文提供；平台侧代码只调用端口，
 * 因此"降级路径执行同一策略"这类断言才有意义 —— ES 替身与 MySQL 镜像替身
 * 共用 {@link PolicyMatches}，任何"只在某一侧过滤"的实现都会在测试里暴露。
 */
public final class V2PlatformTestFakes {

    public static final long SCHOOL_A = 100L;
    public static final long SCHOOL_B = 200L;
    public static final long POLICY_VERSION = 7L;

    private V2PlatformTestFakes() {
    }

    public static PublicId id() {
        return PublicId.random();
    }

    // ------------------------------------------------------------------ 策略

    /** 策略判定核心：ES 替身与 MySQL 镜像替身共用，保证"同一策略"可被断言。 */
    public static final class PolicyMatches {

        private PolicyMatches() {
        }

        public static boolean matches(PolicyFilter filter, SearchDocument document) {
            if (filter.denies(document.state())) {
                return false;
            }
            if (!filter.readableSchoolIds().contains(document.tenantId())) {
                return false;
            }
            // 策略只约束"认证作者的内容"：未认证作者的内容不因读者未认证而被排除
            if (filter.verifiedOnly() && document.verifiedAuthor() && !filter.readerVerified()) {
                return false;
            }
            if (filter.sameSchoolOnly() && document.verifiedAuthor()
                    && !Objects.equals(document.authorSchoolId(), filter.readerVerificationSchoolId())) {
                return false;
            }
            return true;
        }
    }

    /** content/identity 侧策略端口的替身：按 附录A §5.2 的三档模式实现。 */
    public static final class FakeAccessGateway implements ContentAccessGateway {

        private final Map<PublicId, ContentVisibilitySnapshot> snapshots = new LinkedHashMap<>();
        private SchoolAccessPolicyMode mode = SchoolAccessPolicyMode.OFF;
        private long policyVersion = POLICY_VERSION;
        int decideCalls;

        public FakeAccessGateway withMode(SchoolAccessPolicyMode next) {
            this.mode = Objects.requireNonNull(next, "next");
            return this;
        }

        public FakeAccessGateway withPolicyVersion(long version) {
            this.policyVersion = version;
            return this;
        }

        public FakeAccessGateway register(ContentVisibilitySnapshot snapshot) {
            snapshots.put(snapshot.contentId(), snapshot);
            return this;
        }

        public int decideCalls() {
            return decideCalls;
        }

        @Override
        public AccessDecision decide(ViewerAccess viewer, ContentVisibilitySnapshot snapshot) {
            decideCalls++;
            if (snapshot == null) {
                return AccessDecision.deny(com.feige.v2.kernel.error.ErrorCode.CONTENT_VISIBILITY_DENIED);
            }
            boolean owner = viewer.actorId() != null && viewer.actorId().equals(snapshot.authorId());
            if (owner) {
                return snapshot.anonymous() ? AccessDecision.allowWithMask() : AccessDecision.allow();
            }
            switch (snapshot.visibility()) {
                case PRIVATE -> {
                    return AccessDecision.deny(com.feige.v2.kernel.error.ErrorCode.CONTENT_VISIBILITY_DENIED);
                }
                case FRIENDS_ONLY -> {
                    return AccessDecision.deny(com.feige.v2.kernel.error.ErrorCode.CONTENT_VISIBILITY_DENIED);
                }
                case SCHOOL_ONLY -> {
                    if (viewer.activeTenantId() != snapshot.contentSchoolId()) {
                        return AccessDecision.deny(com.feige.v2.kernel.error.ErrorCode.TENANT_MISMATCH);
                    }
                }
                case PUBLIC -> {
                    // 继续走认证策略
                }
                default -> {
                    return AccessDecision.deny(com.feige.v2.kernel.error.ErrorCode.CONTENT_VISIBILITY_DENIED);
                }
            }
            boolean authorVerified = snapshot.authorVerification() != null
                    && snapshot.authorVerification().verified();
            if (!authorVerified) {
                return snapshot.anonymous() ? AccessDecision.allowWithMask() : AccessDecision.allow();
            }
            return switch (mode) {
                case OFF -> snapshot.anonymous() ? AccessDecision.allowWithMask() : AccessDecision.allow();
                case VERIFIED_ONLY -> viewer.verified()
                        ? (snapshot.anonymous() ? AccessDecision.allowWithMask() : AccessDecision.allow())
                        : AccessDecision.deny(snapshot.denialCode());
                case VERIFIED_SAME_SCHOOL -> viewer.verified()
                        && Objects.equals(viewer.verificationSchoolId(), snapshot.authorVerificationSchoolId())
                        ? (snapshot.anonymous() ? AccessDecision.allowWithMask() : AccessDecision.allow())
                        : AccessDecision.deny(snapshot.denialCode());
            };
        }

        @Override
        public Map<PublicId, AccessDecision> decideBatch(ViewerAccess viewer, Collection<PublicId> contentIds) {
            Map<PublicId, AccessDecision> result = new LinkedHashMap<>();
            for (PublicId contentId : contentIds) {
                ContentVisibilitySnapshot snapshot = snapshots.get(contentId);
                if (snapshot == null) {
                    continue;
                }
                result.put(contentId, decide(viewer, snapshot));
            }
            return result;
        }

        @Override
        public Optional<ContentVisibilitySnapshot> visibilitySnapshot(PublicId contentId) {
            return Optional.ofNullable(snapshots.get(contentId));
        }

        @Override
        public PolicyFilter policyFilterFor(ViewerAccess viewer) {
            Set<String> denied = Set.of("DELETED", "HIDDEN", "DRAFT", "UNDER_REVIEW", "ARCHIVED");
            return switch (mode) {
                case OFF -> new PolicyFilter(viewer.activeTenantId(), policyVersion,
                        Set.of(viewer.activeTenantId()), false, viewer.verified(), false,
                        viewer.verificationSchoolId(), viewer.actorId(), denied);
                case VERIFIED_ONLY -> new PolicyFilter(viewer.activeTenantId(), policyVersion,
                        Set.of(viewer.activeTenantId()), true, viewer.verified(), false,
                        viewer.verificationSchoolId(), viewer.actorId(), denied);
                case VERIFIED_SAME_SCHOOL -> new PolicyFilter(viewer.activeTenantId(), policyVersion,
                        Set.of(viewer.activeTenantId()), true, viewer.verified(),
                        viewer.verificationSchoolId() != null, viewer.verificationSchoolId(),
                        viewer.actorId(), denied);
            };
        }

        @Override
        public SchoolAccessPolicyMode policyMode(long tenantId) {
            return mode;
        }

        @Override
        public long currentPolicyVersion(long tenantId) {
            return policyVersion;
        }

        @Override
        public List<PublicId> exposedAuthorIds(Collection<ContentVisibilitySnapshot> items) {
            return items.stream().map(ContentVisibilitySnapshot::exposedAuthorId).toList();
        }
    }

    /** 生成一条内容快照的便捷方法。 */
    public static ContentVisibilitySnapshot snapshot(PublicId contentId, long schoolId, PublicId authorId,
                                                     VerificationStatus authorVerification,
                                                     Long authorVerificationSchoolId, boolean anonymous,
                                                     ContentVisibilitySnapshot.Visibility visibility) {
        return new ContentVisibilitySnapshot(contentId, schoolId, authorId, authorVerification,
                authorVerificationSchoolId, anonymous, anonymous ? id() : authorId, visibility, POLICY_VERSION);
    }

    // ------------------------------------------------------------------ 事件

    public static final class RecordingEvents implements DomainEventPublisher {

        private final List<DomainEventEnvelope<?>> published = new ArrayList<>();

        @Override
        public String publish(DomainEventEnvelope<?> envelope) {
            published.add(envelope);
            return envelope.eventId();
        }

        public List<DomainEventEnvelope<?>> all() {
            return List.copyOf(published);
        }

        public List<DomainEventEnvelope<?>> ofKind(EventKind kind) {
            return published.stream().filter(envelope -> envelope.kind() == kind).toList();
        }

        public int countOf(EventKind kind) {
            return ofKind(kind).size();
        }
    }

    // ------------------------------------------------------------------ 资金

    /** 账本替身：以 businessEventId 为唯一键，重复投递返回 DUPLICATE（不重复记账）。 */
    public static final class FakeSettlement implements SettlementGateway {

        private final Map<String, SettlementReceipt> rows = new LinkedHashMap<>();
        private final Map<PublicId, Long> balances = new LinkedHashMap<>();
        public int applied;
        public int duplicates;

        public FakeSettlement withBalance(PublicId account, long minor) {
            balances.merge(account, minor, Long::sum);
            return this;
        }

        /** 直接设定余额（模拟"额度只剩一点"的场景）。 */
        public void setBalance(PublicId account, long minor) {
            balances.put(account, minor);
        }

        @Override
        public SettlementReceipt settle(SettlementCommand command) {
            String key = command.businessEventId();
            if (rows.containsKey(key)) {
                duplicates++;
                return rows.get(key);
            }
            if (command.kind() == SettlementCommand.SettlementKind.AI_TOKEN_PURCHASE
                    && command.payerAccountId() != null) {
                long balance = balances.getOrDefault(command.payerAccountId(), 0L);
                if (balance < command.amount().minor()) {
                    SettlementReceipt rejected = new SettlementReceipt(key, command.kind(),
                            command.aggregateId(), command.amount().minor(), command.amount().currency(),
                            Status.REJECTED, Instant.EPOCH);
                    rows.put(key, rejected);
                    return rejected;
                }
                balances.put(command.payerAccountId(), balance - command.amount().minor());
            } else if (command.payeeAccountId() != null) {
                balances.merge(command.payeeAccountId(), command.amount().minor(), Long::sum);
            }
            SettlementReceipt receipt = new SettlementReceipt(key, command.kind(), command.aggregateId(),
                    command.amount().minor(), command.amount().currency(), Status.APPLIED, Instant.EPOCH);
            rows.put(key, receipt);
            applied++;
            return receipt;
        }

        @Override
        public Optional<SettlementReceipt> findByBusinessEventId(String businessEventId) {
            return Optional.ofNullable(rows.get(businessEventId));
        }

        public List<SettlementCommand.SettlementKind> kindsOfApplied() {
            return rows.values().stream().filter(receipt -> receipt.status() == Status.APPLIED)
                    .map(SettlementReceipt::kind).toList();
        }

        public long appliedMinor(SettlementCommand.SettlementKind kind) {
            return rows.values().stream()
                    .filter(receipt -> receipt.status() == Status.APPLIED && receipt.kind() == kind)
                    .mapToLong(SettlementReceipt::amountMinor).sum();
        }

        public long balance(PublicId account) {
            return balances.getOrDefault(account, 0L);
        }
    }

    // ------------------------------------------------------------------ AI

    public static final class FakeAiStore implements AiRecordStore {

        public final Map<PublicId, AiConversation> conversations = new LinkedHashMap<>();
        public final Map<PublicId, AiUsageRecord> usages = new LinkedHashMap<>();
        public final List<AiMessage> messages = new ArrayList<>();
        public final List<AiCitation> citations = new ArrayList<>();
        public boolean failNextMessageLinkUpdate;
        /** Test-only fault injection: fail before the Nth citation append (1-based). */
        public int failCitationAppendAt = -1;
        public int citationAppendCalls;

        @Override
        public Optional<AiConversation> conversation(PublicId conversationId) {
            return Optional.ofNullable(conversations.get(conversationId));
        }

        @Override
        public boolean insertConversation(AiConversation conversation) {
            return conversations.putIfAbsent(conversation.id(), conversation) == null;
        }

        @Override
        public java.util.List<AiUsageRecord> usagesOfAccount(PublicId accountId, PublicId conversationId,
                                              java.time.Instant createdBefore, PublicId beforeId, int limit) {
            return usages.values().stream()
                    .filter(row -> row.accountId().equals(accountId))
                    .filter(row -> conversationId == null ||
                            (row.conversationId() != null && row.conversationId().equals(conversationId)))
                    .sorted(java.util.Comparator.comparing(AiUsageRecord::createdAt).reversed())
                    .limit(limit)
                    .toList();
        }

        @Override
        public java.util.List<AiConversation> conversationsOf(java.util.Collection<PublicId> ids) {
            return ids.stream().map(conversations::get).filter(java.util.Objects::nonNull).toList();
        }

        @Override
        public boolean insertUsage(AiUsageRecord record) {
            if (usages.values().stream().anyMatch(
                    row -> row.businessEventId().equals(record.businessEventId()))) {
                return false;
            }
            usages.put(record.id(), record);
            return true;
        }

        @Override
        public Optional<AiUsageRecord> usage(PublicId usageId) {
            return Optional.ofNullable(usages.get(usageId));
        }

        @Override
        public Optional<AiUsageRecord> usageByBusinessEventId(String businessEventId) {
            return usages.values().stream()
                    .filter(row -> row.businessEventId().equals(businessEventId)).findFirst();
        }

        @Override
        public Optional<AiMessage> messageByUsageRecordId(PublicId usageRecordId) {
            return messages.stream()
                    .filter(row -> usageRecordId.equals(row.usageRecordId()))
                    .findFirst();
        }

        @Override
        public boolean updateUsage(AiUsageRecord record, long expectedVersion) {
            if (failNextMessageLinkUpdate && record.messageId() != null) {
                failNextMessageLinkUpdate = false;
                throw new IllegalStateException("simulated crash after assistant message append");
            }
            AiUsageRecord current = usages.get(record.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            usages.put(record.id(), record);
            return true;
        }

        @Override
        public List<AiUsageRecord> staleUsages(Instant cutoff, int limit) {
            return usages.values().stream()
                    .filter(row -> row.messageId() == null)
                    .filter(row -> row.lastActivityAt().isBefore(cutoff))
                    .filter(row -> row.pendingCharge() || row.charged() || row.refundPending())
                    .sorted(Comparator.comparing(AiUsageRecord::lastActivityAt))
                    .limit(limit)
                    .toList();
        }

        @Override
        public void appendMessage(AiMessage message) {
            messages.add(message);
        }

        @Override
        public List<AiMessage> messagesOf(PublicId conversationId, int limit) {
            return messages.stream().filter(row -> row.conversationId().equals(conversationId)).limit(limit).toList();
        }

        @Override
        public boolean appendCitation(AiCitation citation) {
            citationAppendCalls++;
            if (failCitationAppendAt > 0 && citationAppendCalls == failCitationAppendAt) {
                throw new IllegalStateException("simulated citation append failure");
            }
            boolean duplicate = citations.stream().anyMatch(row ->
                    row.messageId().equals(citation.messageId())
                            && row.contentId().equals(citation.contentId()));
            if (duplicate) {
                return false;
            }
            citations.add(citation);
            return true;
        }

        @Override
        public List<AiCitation> citationsOf(Collection<PublicId> messageIds) {
            return citations.stream().filter(row -> messageIds.contains(row.messageId())).toList();
        }
    }

    /** 可编程的流式替身：脚本决定帧序列，可选"中途炸流"/"无终止帧"两种故障。 */
    public static final class FakeAiGateway implements AiGatewayPort {

        private final List<StreamChunk> script;
        private final Usage usage;
        private final boolean blowUpMidStream;
        private final boolean unavailable;
        public int openCount;
        public TurnRequest lastRequest;
        public FakeTurn lastTurn;

        public FakeAiGateway(List<StreamChunk> script, Usage usage) {
            this(script, usage, false, false);
        }

        public FakeAiGateway(List<StreamChunk> script, Usage usage, boolean blowUpMidStream,
                             boolean unavailable) {
            this.script = List.copyOf(script);
            this.usage = usage;
            this.blowUpMidStream = blowUpMidStream;
            this.unavailable = unavailable;
        }

        @Override
        public String provider() {
            return "fake-llm";
        }

        @Override
        public boolean available() {
            return !unavailable;
        }

        @Override
        public Turn open(TurnRequest request) throws ProviderUnavailableException {
            openCount++;
            this.lastRequest = request;
            if (unavailable) {
                throw new ProviderUnavailableException("供应商不可用", true);
            }
            this.lastTurn = new FakeTurn();
            return this.lastTurn;
        }

        /** 脚本里是否含 done 帧，决定"正常收尾"还是"看起来结束但没交付"。 */
        public boolean scriptEndsWithDone() {
            return !script.isEmpty() && script.get(script.size() - 1).event()
                    .equals(AiGatewayPort.StreamChunk.EVENT_DONE);
        }

        public final class FakeTurn implements Turn {

            private int cursor;
            private boolean closed;

            @Override
            public List<StreamChunk> poll(int maxChunks) {
                if (closed) {
                    return List.of();
                }
                List<StreamChunk> batch = new ArrayList<>();
                while (batch.size() < maxChunks && cursor < script.size()) {
                    StreamChunk chunk = script.get(cursor++);
                    if (blowUpMidStream && cursor > 1 && !chunk.terminal()) {
                        throw new IllegalStateException("连接被重置");
                    }
                    batch.add(chunk);
                    if (chunk.terminal()) {
                        break;
                    }
                }
                return batch;
            }

            @Override
            public Usage usage() {
                return scriptEndsWithDone() ? usage : new Usage(0, 0);
            }

            @Override
            public boolean finished() {
                return cursor >= script.size();
            }

            @Override
            public void close() {
                closed = true;
            }
        }
    }

    // ------------------------------------------------------------------ 搜索

    public static final class FakeMirrorStore implements SearchMirrorStore {

        public final Map<PublicId, SearchDocument> rows = new LinkedHashMap<>();
        public final List<String> hotWords = new ArrayList<>();
        public int queryCalls;
        public PolicyFilter lastFilter;
        /** 每次镜像查询真正返回的 ID（降级路径的"召回集"，用于断言过滤发生在查询里）。 */
        public final List<List<PublicId>> rawResultIds = new ArrayList<>();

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
            List<SearchDocument> all = rows.values().stream()
                    .filter(doc -> afterContentId == null
                            || PublicId.compare(doc.contentId(), afterContentId) > 0)
                    .sorted(Comparator.comparing(SearchDocument::contentId, PublicId::compare))
                    .toList();
            List<SearchDocument> page = all.stream().limit(limit).toList();
            String next = all.size() > page.size() && !page.isEmpty()
                    ? page.get(page.size() - 1).contentId().value() : null;
            return new CursorPage<>(page, next, next != null);
        }

        @Override
        public List<SearchDocument> query(PolicyFilteredQuery query) {
            queryCalls++;
            lastFilter = query.filter();
            List<SearchDocument> matched = rows.values().stream()
                    .filter(doc -> PolicyMatches.matches(query.filter(), doc))
                    .filter(doc -> query.keyword() == null || query.keyword().isBlank()
                            || doc.searchableText().toLowerCase().contains(query.keyword().toLowerCase()))
                    .sorted(Comparator.comparingLong(SearchDocument::engagementScore).reversed())
                    .limit(query.limit())
                    .toList();
            rawResultIds.add(matched.stream().map(SearchDocument::contentId).toList());
            return List.copyOf(matched);
        }

        @Override
        public long countAll() {
            return rows.size();
        }

        @Override
        public void recordHotWord(long tenantId, String word, Instant bucketAt, long delta) {
            hotWords.add(tenantId + ":" + word);
        }

        @Override
        public List<HotWord> hotWords(long tenantId, Instant bucketFrom, int limit) {
            Map<String, Long> counts = new LinkedHashMap<>();
            hotWords.stream().filter(entry -> entry.startsWith(tenantId + ":"))
                    .forEach(entry -> counts.merge(entry.substring(String.valueOf(tenantId).length() + 1), 1L,
                            Long::sum));
            return counts.entrySet().stream()
                    .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                    .limit(limit)
                    .map(entry -> new HotWord(entry.getKey(), entry.getValue(), false))
                    .toList();
        }

        @Override
        public void blockHotWord(long tenantId, String word) {
            hotWords.removeIf(entry -> entry.equals(tenantId + ":" + word));
        }
    }

    /** ES 替身：记录每次查询携带的策略条件，用于断言"过滤发生在查询里"。 */
    public static final class FakeSearchPort implements SearchPort {

        public final Map<PublicId, SearchDocument> indexed = new LinkedHashMap<>();
        public final List<PolicyFilter> receivedFilters = new ArrayList<>();
        public final List<String> indexNames = new ArrayList<>();
        public boolean available = true;
        public boolean failOnSearch;
        public boolean refuseFullRecall = true;
        /** 每次 ES 查询真正返回的 ID：断言"不该出现的条目根本没被召回"。 */
        public final List<List<PublicId>> rawResultIds = new ArrayList<>();
        /** 注入一条"策略不该放行却已索引"的脏数据，用于反证事后过滤。 */
        public PublicId taintedDoc;
        /** 模拟只做"先全量召回、事后过滤"的劣质 adapter：一打开就能被本测试抓到。 */
        public boolean ignoresFilter;

        @Override
        public String backend() {
            return "elasticsearch";
        }

        @Override
        public boolean available() {
            return available;
        }

        @Override
        public void ensureIndex(String indexName, int mappingVersion) {
            indexNames.add(indexName + "#" + mappingVersion);
        }

        @Override
        public void indexBatch(String indexName, List<SearchDocument> documents) {
            documents.forEach(doc -> indexed.put(doc.contentId(), doc));
        }

        @Override
        public void delete(PublicId contentId) {
            indexed.remove(contentId);
        }

        @Override
        public SearchHit.Results search(SearchQuery query) throws SearchUnavailableException {
            // 契约：策略条件必须随查询到达；缺失即视为"先召回后过滤"的反例
            if (refuseFullRecall && query.filter() == null) {
                throw new IllegalStateException("检索查询未携带策略条件：等价于全量召回");
            }
            if (failOnSearch) {
                throw new SearchUnavailableException("集群红了", true);
            }
            receivedFilters.add(query.filter());
            List<SearchDocument> candidates = new ArrayList<>(indexed.values());
            java.util.function.Predicate<SearchDocument> policy =
                    ignoresFilter ? doc -> true : doc -> PolicyMatches.matches(query.filter(), doc);
            if (taintedDoc != null) {
                SearchDocument tainted = indexed.get(taintedDoc);
                if (tainted != null) {
                    candidates.add(0, tainted);
                }
            }
            List<SearchHit> hits = candidates.stream()
                    .filter(policy)
                    .filter(doc -> query.keyword() == null || query.keyword().isBlank()
                            || doc.searchableText().toLowerCase().contains(query.keyword().toLowerCase()))
                    .sorted(Comparator.comparingLong(SearchDocument::engagementScore).reversed())
                    .limit(query.limit())
                    .map(doc -> new SearchHit(doc.contentId(), doc.tenantId(), doc.searchableText(),
                            doc.authorId(), false, doc.publishedAt(), doc.engagementScore()))
                    .toList();
            rawResultIds.add(hits.stream().map(SearchHit::contentId).toList());
            return new SearchHit.Results(hits, null, false, SearchHit.Backend.ELASTICSEARCH);
        }

        @Override
        public List<SearchDocument> fetch(String indexName, Collection<PublicId> contentIds) {
            return contentIds.stream().map(indexed::get).filter(Objects::nonNull).toList();
        }

        @Override
        public long docCount(String indexName) {
            return indexed.size();
        }

        @Override
        public void swapReadAlias(String aliasName, String fromIndex, String toIndex) {
            indexNames.add("alias:" + aliasName + ":" + fromIndex + "->" + toIndex);
        }
    }

    public static final class FakeBuildRuns implements SearchBuildRunRepository {

        public final Map<PublicId, IndexBuildRun> rows = new LinkedHashMap<>();

        @Override
        public void append(IndexBuildRun run) {
            rows.put(run.id(), run);
        }

        @Override
        public boolean update(IndexBuildRun run, long expectedVersion) {
            rows.put(run.id(), run);
            return true;
        }

        @Override
        public Optional<IndexBuildRun> findById(PublicId id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public Optional<IndexBuildRun> latest(String indexName, String phase) {
            return rows.values().stream().filter(run -> run.indexName().equals(indexName)
                    && run.phase().name().equals(phase)).findFirst();
        }

        @Override
        public Optional<IndexBuildRun> running(String aliasName, String phase) {
            return rows.values().stream().filter(run -> run.aliasName().equals(aliasName)
                    && run.phase().name().equals(phase) && run.running()).findFirst();
        }
    }

    // ------------------------------------------------------------------ 审核 / 举报

    public static final class FakeModerationQueue implements ModerationQueueRepository {

        public final Map<PublicId, ModerationItem> rows = new LinkedHashMap<>();
        /** 置为 true 时下一次 update 返回 false，用来验证乐观锁分支。 */
        public boolean failNextUpdate;

        @Override
        public boolean insert(ModerationItem item) {
            boolean duplicate = rows.values().stream().anyMatch(row -> row.open()
                    && row.targetType().equals(item.targetType())
                    && row.targetId().equals(item.targetId())
                    && row.policyCode().equals(item.policyCode()));
            if (duplicate) {
                return false;
            }
            rows.put(item.id(), item);
            return true;
        }

        @Override
        public Optional<ModerationItem> findById(PublicId id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public Optional<ModerationItem> findOpenByTarget(String targetType, PublicId targetId) {
            return rows.values().stream()
                    .filter(row -> row.open() && row.targetType().equals(targetType)
                            && row.targetId().equals(targetId))
                    .findFirst();
        }

        @Override
        public boolean update(ModerationItem item, long expectedVersion) {
            if (failNextUpdate) {
                failNextUpdate = false;
                return false;
            }
            ModerationItem current = rows.get(item.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            rows.put(item.id(), item);
            return true;
        }

        @Override
        public CursorPage<ModerationItem> listOpen(long tenantId, ModerationItem.Machine machine, PublicId cursor,
                                                   int limit) {
            List<ModerationItem> items = rows.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.open())
                    .filter(row -> machine == null || row.machineDecision() == machine)
                    .limit(limit)
                    .toList();
            return new CursorPage<>(items, null, false);
        }

        @Override
        public CursorPage<ModerationItem> listOpenByTargetType(long tenantId, String targetType,
                                                               ModerationItem.Machine machine, PublicId cursor,
                                                               int limit) {
            List<ModerationItem> items = rows.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.open())
                    .filter(row -> row.targetType().equals(targetType))
                    .filter(row -> machine == null || row.machineDecision() == machine)
                    .limit(limit)
                    .toList();
            return new CursorPage<>(items, null, false);
        }

        @Override
        public long countOpen(long tenantId) {
            return rows.values().stream().filter(row -> row.tenantId() == tenantId && row.open()).count();
        }

        @Override
        public List<ModerationItem> historyOf(String targetType, PublicId targetId, int limit) {
            return rows.values().stream().filter(row -> row.targetType().equals(targetType)
                    && row.targetId().equals(targetId)).limit(limit).toList();
        }
    }

    public static final class FakeReports implements ContentReportRepository {

        public final Map<PublicId, Report> rows = new LinkedHashMap<>();

        @Override
        public boolean insert(Report report) {
            boolean duplicate = rows.values().stream().anyMatch(row ->
                    row.reporterId().equals(report.reporterId())
                            && row.targetType().equals(report.targetType())
                            && row.targetId().equals(report.targetId())
                            && row.reasonCode().equals(report.reasonCode()));
            if (duplicate) {
                return false;
            }
            rows.put(report.id(), report);
            return true;
        }

        @Override
        public Optional<Report> findById(PublicId id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public boolean update(Report report, long expectedVersion) {
            Report current = rows.get(report.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            rows.put(report.id(), report);
            return true;
        }

        @Override
        public CursorPage<Report> listOpen(long tenantId, String targetType, PublicId cursor, int limit) {
            List<Report> items = rows.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.open())
                    .filter(row -> targetType == null || row.targetType().equals(targetType))
                    .limit(limit)
                    .toList();
            return new CursorPage<>(items, null, false);
        }

        @Override
        public long countOpenAgainst(String targetType, PublicId targetId) {
            return rows.values().stream().filter(row -> row.open()
                    && row.targetType().equals(targetType) && row.targetId().equals(targetId)).count();
        }
    }

    public static final class FakeAudit implements OperationAuditGateway {

        public final List<OperationAuditEntry> entries = new ArrayList<>();

        @Override
        public void append(OperationAuditEntry entry) {
            entries.add(entry);
        }

        @Override
        public CursorPage<OperationAuditEntry> listByActor(long tenantId, PublicId actorId, PublicId cursor,
                                                           int limit, AuditFilter filter) {
            return page(entries.stream()
                    .filter(entry -> Objects.equals(entry.tenantId(), tenantId)
                            && entry.actorId().equals(actorId)), filter, limit);
        }

        @Override
        public CursorPage<OperationAuditEntry> listVisibleToPlatformAdmin(PublicId actorId, long actorTenantId,
                                                                         PublicId cursor, int limit,
                                                                         AuditFilter filter) {
            return page(entries.stream().filter(entry -> entry.actorId().equals(actorId))
                    .filter(entry -> entry.platformLevel() || Objects.equals(entry.tenantId(), actorTenantId)),
                    filter, limit);
        }

        /** 校级按目标查：只读本租户的行；与平台管理员可见性分开。 */
        @Override
        public CursorPage<OperationAuditEntry> listByTarget(long tenantId, String targetType, PublicId targetId,
                                                            PublicId cursor, int limit, AuditFilter filter) {
            return page(entries.stream()
                    .filter(entry -> Objects.equals(entry.tenantId(), tenantId))
                    .filter(entry -> entry.targetType().equals(targetType))
                    .filter(entry -> entry.targetId().equals(targetId)),
                    filter, limit);
        }

        /** 平台管理员按目标查：本人租户行 ∪ 平台级行，并收窄到目标；与 listByTarget 的租户口径分开。 */
        @Override
        public CursorPage<OperationAuditEntry> listByTargetVisibleToPlatformAdmin(long actorTenantId, String targetType,
                                                                                  PublicId targetId, PublicId cursor,
                                                                                  int limit, AuditFilter filter) {
            return page(entries.stream()
                    .filter(entry -> entry.platformLevel() || Objects.equals(entry.tenantId(), actorTenantId))
                    .filter(entry -> entry.targetType().equals(targetType))
                    .filter(entry -> entry.targetId().equals(targetId)),
                    filter, limit);
        }

        /** 全局单行配置历史：与 jOOQ 实现同语义——按动作码取行、不按租户/操作者收窄。 */
        @Override
        public CursorPage<OperationAuditEntry> listByActionAcrossTenants(String action, String targetType,
                                                                        PublicId cursor, int limit) {
            return new CursorPage<>(entries.stream()
                    .filter(entry -> entry.action().equals(action))
                    .filter(entry -> targetType == null || targetType.isBlank()
                            || targetType.equals(entry.targetType()))
                    .limit(limit).toList(), null, false);
        }

        /** 与 jOOQ 实现同一套筛选语义：替身不筛，测试就会把"参数没穿过去"读成绿灯。 */
        private static CursorPage<OperationAuditEntry> page(java.util.stream.Stream<OperationAuditEntry> rows,
                                                            AuditFilter filter, int limit) {
            AuditFilter effective = filter == null ? AuditFilter.NONE : filter;
            return new CursorPage<>(rows
                    .filter(entry -> !effective.hasAction() || entry.action().equals(effective.action().trim()))
                    .filter(entry -> effective.from() == null
                            || !entry.occurredAt().isBefore(effective.from()))
                    .filter(entry -> effective.to() == null || entry.occurredAt().isBefore(effective.to()))
                    .filter(entry -> !effective.hasStates() || effective.states().contains(stateOf(entry)))
                    .limit(limit).toList(), null, false);
        }

        /** 结论列 → 筛选取值：库里没值（V28 之前那些行）就是 UNKNOWN，不是"匹配任何一格"。 */
        private static StateFilter stateOf(OperationAuditEntry entry) {
            Outcome outcome = entry.outcome();
            if (outcome == null) {
                return StateFilter.UNKNOWN;
            }
            return switch (outcome) {
                case ALLOWED -> StateFilter.APPLIED;
                case DENIED -> StateFilter.DENIED;
            };
        }

        @Override
        public Optional<OperationAuditEntry> findById(PublicId id) {
            return entries.stream().filter(entry -> entry.id().equals(id)).findFirst();
        }

        public List<OperationAuditEntry> withAction(String action) {
            return entries.stream().filter(entry -> entry.action().equals(action)).toList();
        }
    }

    public static final class FakeStats implements StatsCounterGateway {

        private final Map<String, Long> values = new LinkedHashMap<>();
        public int recomputeCalls;
        public int incrementCalls;

        private static String key(long tenantId, PublicId subjectId, String metric) {
            return tenantId + "|" + subjectId + "|" + metric;
        }

        @Override
        public void increment(long tenantId, String subjectType, PublicId subjectId, String metric, long delta) {
            incrementCalls++;
            values.merge(key(tenantId, subjectId, metric), delta, Long::sum);
        }

        @Override
        public void recompute(long tenantId, String subjectType, PublicId subjectId, String metric, long value) {
            recomputeCalls++;
            values.put(key(tenantId, subjectId, metric), value);
        }

        @Override
        public long value(long tenantId, String subjectType, PublicId subjectId, String metric) {
            return values.getOrDefault(key(tenantId, subjectId, metric), 0L);
        }

        @Override
        public Map<PublicId, Long> values(long tenantId, String subjectType, Collection<PublicId> subjectIds,
                                          String metric) {
            Map<PublicId, Long> result = new LinkedHashMap<>();
            subjectIds.forEach(subjectId -> result.put(subjectId, value(tenantId, subjectType, subjectId, metric)));
            return result;
        }

        @Override
        public List<CounterRow> scan(long tenantId, String subjectType, PublicId cursor, int limit) {
            return List.of();
        }
    }

    // ------------------------------------------------------------------ 通知

    /** 通知事实替身：以 {@code (recipient, dedupeKey)} 为唯一键。 */
    public static final class FakeNotificationFacts implements NotificationFactGateway {

        public final Map<String, NotificationFact> rows = new LinkedHashMap<>();
        public int appended;
        public int duplicates;

        private static String key(PublicId recipientId, String dedupeKey) {
            return recipientId + "@" + dedupeKey;
        }

        @Override
        public boolean appendIfAbsent(NotificationFact fact) {
            NotificationFact previous = rows.putIfAbsent(key(fact.recipientId(), fact.dedupeKey()), fact);
            if (previous != null) {
                duplicates++;
                return false;
            }
            appended++;
            return true;
        }

        @Override
        public Optional<NotificationFact> findByDedupeKey(PublicId recipientId, String dedupeKey) {
            return Optional.ofNullable(rows.get(key(recipientId, dedupeKey)));
        }

        @Override
        public Optional<NotificationFact> findById(PublicId notificationId) {
            return rows.values().stream()
                    .filter(row -> row.id().equals(notificationId))
                    .findFirst();
        }

        @Override
        public List<NotificationFact> findBySourceEvent(String sourceEventId) {
            return rows.values().stream().filter(row -> Objects.equals(row.sourceEventId(), sourceEventId)).toList();
        }

        @Override
        public void markDelivered(PublicId notificationId, String channel) {
            // 投递回执只影响展示，替身无需保留
        }

        @Override
        public int countAdminPushesSince(PublicId recipientId, java.time.Instant since) {
            return (int) rows.values().stream()
                    .filter(row -> row.recipientId().equals(recipientId))
                    .filter(row -> row.createdAt() != null && !row.createdAt().isBefore(since))
                    .filter(row -> row.sourceEventId() != null
                            && row.sourceEventId().startsWith(NotificationFact.ADMIN_PUSH_EVENT_PREFIX))
                    .count();
        }

        @Override
        public java.util.Map<String, Long> unreadInboxCountsByKind(PublicId recipientId, long tenantId) {
            // 与 Jooq 的 INBOX_ROW 同口径：社交动作词表（字面量，避免 platform 测试依赖 social 模块）
            java.util.Set<String> socialKinds = java.util.Set.of("COMMENT", "REPLY", "LIKE", "COLLECT", "REPOST",
                    "FOLLOW", "REPORT", "MENTION", "DIRECT_MESSAGE", "SYSTEM");
            java.util.Map<String, Long> counts = new java.util.LinkedHashMap<>();
            rows.values().stream()
                    .filter(row -> row.recipientId().equals(recipientId) && row.tenantId() == tenantId)
                    .filter(row -> row.readAt() == null)
                    .filter(row -> !socialKinds.contains(row.kind()) && !row.kind().startsWith("SOCIAL"))
                    .forEach(row -> counts.merge(row.kind(), 1L, Long::sum));
            return counts;
        }

        public int size() {
            return rows.size();
        }
    }

    public static final class FakePreferences implements NotificationPreferenceGateway {

        private final Map<PublicId, Preference> byAccount = new LinkedHashMap<>();
        private final Map<PublicId, UserNotificationSettings> userSettings = new LinkedHashMap<>();
        public Set<PublicId> withoutPhone = new LinkedHashSet<>();

        public FakePreferences put(PublicId account, Preference preference) {
            byAccount.put(account, preference);
            return this;
        }

        @Override
        public Preference of(PublicId accountId) {
            return byAccount.getOrDefault(accountId, Preference.allOn(accountId));
        }

        @Override
        public void upsertMutedKinds(PublicId accountId, Set<String> mutedKinds) {
            // 全量替换退订集合；缺失行视为首次配置，其余偏好列按全开默认补齐（与端口契约一致）
            Preference base = byAccount.getOrDefault(accountId, Preference.allOn(accountId));
            byAccount.put(accountId, new Preference(accountId, mutedKinds, base.quietStart(),
                    base.quietEnd(), base.quietZone(), base.smsDisabled(), base.pushDisabled()));
        }

        @Override
        public UserNotificationSettings userSettingsOf(PublicId accountId) {
            return userSettings.getOrDefault(accountId, UserNotificationSettings.allOn());
        }

        @Override
        public void upsertUserSettings(PublicId accountId, UserNotificationSettings settings) {
            userSettings.put(accountId, settings);
        }

        @Override
        public Optional<String> pushToken(PublicId accountId) {
            return withoutPhone.contains(accountId) ? Optional.empty() : Optional.of("token-" + accountId);
        }

        @Override
        public Optional<String> phoneNumberForSms(PublicId accountId) {
            return Optional.of("+8613800000000");
        }
    }

    /** 可控失败/记录的渠道替身。 */
    public static final class FakeChannel implements NotificationChannelGateway {

        private final NotificationDelivery.Channel channel;
        private final ChannelException failure;
        private final RuntimeException hardFailure;
        public final List<NotificationDelivery> sent = new ArrayList<>();

        public FakeChannel(NotificationDelivery.Channel channel) {
            this(channel, null, null);
        }

        public FakeChannel(NotificationDelivery.Channel channel, ChannelException failure) {
            this(channel, failure, null);
        }

        /** 非受检异常：模拟渠道实现自身 bug，也必须被通知链路吞掉。 */
        public static FakeChannel withHardFailure(NotificationDelivery.Channel channel, String message) {
            return new FakeChannel(channel, null, new IllegalStateException(message));
        }

        private FakeChannel(NotificationDelivery.Channel channel, ChannelException failure,
                            RuntimeException hardFailure) {
            this.channel = channel;
            this.failure = failure;
            this.hardFailure = hardFailure;
        }

        @Override
        public NotificationDelivery.Channel channel() {
            return channel;
        }

        @Override
        public void deliver(NotificationDelivery delivery) throws ChannelException {
            if (failure != null) {
                throw failure;
            }
            if (hardFailure != null) {
                throw hardFailure;
            }
            sent.add(delivery);
        }
    }

    // ------------------------------------------------------------------ 运营 / 管理端

    public static final class FakeAdminRead implements AdminReadGateway {

        public final List<AdminRow> table = new ArrayList<>();
        public final List<TenantScoped> receivedScopes = new ArrayList<>();
        /** 总览指标由用例自己种：替身不猜网关的七个口径各自该怎么数。 */
        public final List<AdminStatRow> overview = new ArrayList<>();

        @Override
        public OpsSnapshot opsSnapshot(TenantScoped scope, Instant dayStart) {
            return new OpsSnapshot(0, null, 0, 0);
        }

        @Override
        public java.util.Set<String> subjectTypes() {
            return java.util.Set.copyOf(new java.util.LinkedHashSet<>(
                    table.stream().map(AdminRow::subjectType).toList()));
        }

        @Override
        public AdminReadGateway.QueuesOverview queueOverview(TenantScoped scope, Instant now) {
            return new AdminReadGateway.QueuesOverview(0, 0, 0, 0, 0, 0, 0, 0, 0);
        }

        @Override
        public AdminReadGateway.FunnelStats funnel(TenantScoped scope, Instant from, Instant to) {
            return new AdminReadGateway.FunnelStats(0, 0, 0, 0, 0, 0, 0, 0);
        }

        @Override
        public SecondhandEfficiency secondhandEfficiency(TenantScoped scope, Instant from, Instant asOf,
                                                         SecondhandEfficiencyFilter filter) {
            return new SecondhandEfficiency(0, 0, 0, 0, null, 0);
        }

        @Override
        public List<SecondhandCompletionGroup> secondhandCompletionGroups(TenantScoped scope, Instant from, Instant asOf) {
            return List.of();
        }

        @Override
        public List<AdminReadGateway.DailySeriesRow> dailySeries(TenantScoped scope, Instant from, Instant to) {
            return List.of();
        }

        @Override
        public List<AdminReadGateway.RetentionCohortRow> retentionCohorts(TenantScoped scope, Instant cohortFrom,
                                                                          Instant to) {
            return List.of();
        }

        @Override
        public List<AdminStatRow> overviewMetrics(TenantScoped scope, Instant from, Instant to) {
            receivedScopes.add(scope);
            return overview.stream().filter(row -> scope.contains(row.tenantId())).toList();
        }

        @Override
        public CursorPage<AdminRow> list(TenantScoped scope, String subjectType, PublicId cursor, int limit,
                                         AdminFilter filter) {
            receivedScopes.add(scope);
            String wanted = filter == null ? null : filter.state();
            List<AdminRow> rows = wanted == null || wanted.isBlank() ? filter(scope, subjectType)
                    : filter(scope, subjectType).stream()
                            .filter(row -> wanted.trim().equals(row.state())).toList();
            return new CursorPage<>(rows.stream().limit(limit).toList(), null, false);
        }

        @Override
        public List<AdminStatRow> stats(TenantScoped scope, String subjectType, Instant from, Instant to) {
            receivedScopes.add(scope);
            return filter(scope, subjectType).stream()
                    .map(row -> new AdminStatRow(row.tenantId(), subjectType, "count", 1L))
                    .toList();
        }

        @Override
        public List<AdminRow> exportBatch(TenantScoped scope, String subjectType, PublicId cursor, int limit) {
            receivedScopes.add(scope);
            return filter(scope, subjectType).stream().limit(limit).toList();
        }

        private List<AdminRow> filter(TenantScoped scope, String subjectType) {
            return table.stream()
                    .filter(row -> row.subjectType().equals(subjectType))
                    .filter(row -> scope.contains(row.tenantId()))
                    .toList();
        }
    }

    public static final class FakeCrossTenant implements CrossTenantReadGateway {

        public final List<CrossMetric> table = new ArrayList<>();
        public List<Long> lastRequestedSchools = List.of();
        public int calls;

        @Override
        public List<CrossMetric> metrics(LocalDate from, LocalDate to, List<Long> tenantIds, String metric) {
            calls++;
            lastRequestedSchools = List.copyOf(tenantIds);
            return table.stream()
                    .filter(row -> tenantIds.contains(row.tenantId()) && metric.equals(row.metric()))
                    .filter(row -> !row.metricDate().isBefore(from) && !row.metricDate().isAfter(to))
                    .toList();
        }

        @Override
        public List<String> availableMetrics() {
            return List.of("dau", "gmv_minor");
        }
    }

    /** 派生写侧的测试替身：只记录入参，不碰数据库。 */
    public static final class FakeCrossTenantRollup implements CrossTenantRollupGateway {

        public List<Long> lastSchools = List.of();
        public LocalDate lastFrom;
        public LocalDate lastTo;
        public int calls;
        public int rowsWritten;

        @Override
        public List<String> metrics() {
            return List.of("dau", "gmv_minor");
        }

        @Override
        public int rebuild(LocalDate from, LocalDate to, List<Long> tenantIds) {
            calls++;
            lastFrom = from;
            lastTo = to;
            lastSchools = List.copyOf(tenantIds);
            return rowsWritten;
        }
    }

    public static final class FakeExportJobs implements AdminExportJobRepository {

        public final Map<PublicId, ExportJob> rows = new LinkedHashMap<>();

        @Override
        public boolean insert(ExportJob job) {
            rows.put(job.id(), job);
            return true;
        }

        @Override
        public Optional<ExportJob> findById(PublicId id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public boolean update(ExportJob job, String expectedState) {
            ExportJob current = rows.get(job.id());
            if (current == null || !current.state().equals(expectedState)
                    || (ExportJob.STATE_RUNNING.equals(expectedState)
                    && !java.util.Objects.equals(current.leaseToken(), job.leaseToken()))) {
                return false;
            }
            rows.put(job.id(), job);
            return true;
        }

        @Override
        public List<ExportJob> listRecent(Long tenantId, int limit) {
            return rows.values().stream().limit(limit).toList();
        }

        @Override
        public List<ExportJob> listByState(String state, int limit) {
            return rows.values().stream()
                    .filter(job -> job.state().equals(state))
                    .sorted(java.util.Comparator.comparing(ExportJob::createdAt))
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<ExportJob> listExpiredDownloads(Instant now, int limit) {
            return rows.values().stream()
                    .filter(job -> ExportJob.STATE_DONE.equals(job.state()))
                    .filter(job -> job.downloadUrlExpiresAt() != null
                            && !job.downloadUrlExpiresAt().isAfter(now))
                    .sorted(java.util.Comparator.comparing(ExportJob::downloadUrlExpiresAt))
                    .limit(limit)
                    .toList();
        }
    }

    /** 媒体命令幂等的内存假体：同键 putIfAbsent，指纹比较交给消费方（与真库唯一索引口径一致）。 */
    public static final class FakeMediaIdempotencyLog implements MediaIdempotencyLog {

        public final Map<String, RecordedResult> rows = new LinkedHashMap<>();

        @Override
        public Optional<RecordedResult> find(String scopedKey) {
            return Optional.ofNullable(rows.get(scopedKey));
        }

        @Override
        public void record(String scopedKey, String requestFingerprint, String resultRef, Instant occurredAt) {
            rows.putIfAbsent(scopedKey, new RecordedResult(requestFingerprint, resultRef, occurredAt));
        }
    }
}
