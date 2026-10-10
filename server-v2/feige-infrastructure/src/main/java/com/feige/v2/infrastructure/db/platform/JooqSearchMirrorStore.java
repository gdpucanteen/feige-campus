package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.likeContains;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.pageOf;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.max;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.sum;
import static org.jooq.impl.DSL.table;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.port.PolicyFilter;
import com.feige.v2.platform.port.SearchMirrorStore;
import com.feige.v2.platform.search.SearchDocument;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code search_document_content} 与 {@code search_hot_word} 的 jOOQ 镜像仓储（V6）。
 *
 * <p>三条边界（与 ES 查询同构，缺一就是"降级即绕过策略"的后门）：
 * <ul>
 *   <li><b>镜像只存可检索的脱敏字段</b>：正文密文永远不进本表；策略字段
 *       （author_verification / policy_version / excerpt_if_denied）随行固化，
 *       降级路径被策略拒绝时无需回源内容表就能给出占位摘要。</li>
 *   <li><b>upsert 是读模型镜像的契约</b>：镜像行由内容事实派生，主键 content_id 冲突时
 *       整行以最新派生结果覆盖（{@code ON DUPLICATE KEY UPDATE}，不是 INSERT IGNORE——
 *       唯一键冲突以外的错误照抛，绝不静默吞行）。这与事实表的"显式 1062"并不矛盾：
 *       事实表新增撞唯一键代表重复业务动作，镜像 upsert 的语义本来就是"以最新为准"。</li>
 *   <li><b>策略条件下推到 WHERE</b>：{@link #query} 把 {@link PolicyFilter} 的每一项结论
 *       落成谓词（租户、状态黑名单、学校范围、认证门槛、关键词），绝不返回全量给上层筛；
 *       readerId 的自我可见范围（作者本人的 PRIVATE 内容）在镜像上是收窄不放宽——降级检索
 *       不提供自我可见扩集，作者自己的私密内容由内容上下文直接读取，不经搜索。</li>
 * </ul>
 *
 * <p>ES 侧注意：{@code searchable_text}/{@code excerpt_if_denied} 在 schema_catalog 登记
 * 为 PII 列，任何导出/日志路径不得引用这两列。
 */
public final class JooqSearchMirrorStore implements SearchMirrorStore {

    private static final Table<?> MIRROR = table(name("search_document_content"));
    private static final Table<?> HOT_WORD = table(name("search_hot_word"));

    private static final Field<byte[]> CONTENT_ID = field(name("content_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> AUTHOR_ID = field(name("author_id"), byte[].class);
    private static final Field<String> AUTHOR_VERIFICATION = field(name("author_verification"), String.class);
    private static final Field<Long> AUTHOR_SCHOOL_ID = field(name("author_school_id"), Long.class);
    private static final Field<Long> POLICY_VERSION = field(name("policy_version"), Long.class);
    private static final Field<Boolean> ANONYMOUS = field(name("anonymous"), Boolean.class);
    private static final Field<String> SEARCHABLE_TEXT = field(name("searchable_text"), String.class);
    private static final Field<String> EXCERPT_IF_DENIED = field(name("excerpt_if_denied"), String.class);
    private static final Field<byte[]> BOARD_ID = field(name("board_id"), byte[].class);
    private static final Field<String> TOPIC_IDS = field(name("topic_ids"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<Long> ENGAGEMENT_SCORE = field(name("engagement_score"), Long.class);
    private static final Field<LocalDateTime> PUBLISHED_AT = field(name("published_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> INDEXED_AT = field(name("indexed_at"), LocalDateTime.class);
    /** V75：帖级可见性（VERIFIED_ONLY 精确放行用）；历史行 NULL 按"非 VERIFIED_ONLY"保守处理。 */
    private static final Field<String> VISIBILITY = field(name("visibility"), String.class);

    private static final Field<byte[]> HW_ID = field(name("id"), byte[].class);
    private static final Field<Long> HW_TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> HW_WORD = field(name("word"), String.class);
    private static final Field<LocalDate> HW_BUCKET_DATE = field(name("bucket_date"), LocalDate.class);
    private static final Field<Long> HW_HITS = field(name("hits"), Long.class);
    private static final Field<Boolean> HW_BLOCKED = field(name("blocked"), Boolean.class);
    private static final Field<LocalDateTime> HW_UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    /**
     * {@code ON DUPLICATE KEY UPDATE} 分支里的"当前行"计数列，必须带表名限定。
     *
     * <p>jOOQ 对 MySQL 8.0.19+ 把插入值渲染成行别名（{@code values (...) AS excluded}），此时不限定的
     * {@code hits} 同时可能是 {@code search_hot_word.hits} 与 {@code excluded.hits}，
     * MySQL 在名称解析阶段就报 {@code ERROR 1052 Column 'hits' in field list is ambiguous}——
     * 与是否真的发生主键冲突无关，空表上的第一条 insert 也过不去。
     */
    private static final Field<Long> HW_HITS_OF_ROW = field(name("search_hot_word", "hits"), Long.class);

    private static final Field<?>[] COLUMNS = {CONTENT_ID, TENANT_ID, AUTHOR_ID, AUTHOR_VERIFICATION,
            AUTHOR_SCHOOL_ID, POLICY_VERSION, ANONYMOUS, SEARCHABLE_TEXT, EXCERPT_IF_DENIED, BOARD_ID,
            TOPIC_IDS, STATE, ENGAGEMENT_SCORE, PUBLISHED_AT, INDEXED_AT, VISIBILITY};

    private static final int HOT_WORD_LIMIT_DEFAULT = 50;

    private final DSLContext dsl;
    private final Clock clock;

    public JooqSearchMirrorStore(DSLContext dsl, Clock clock) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void upsert(SearchDocument document) {
        Objects.requireNonNull(document, "document");
        upsertRow(document);
    }

    @Override
    public void upsertBatch(Collection<SearchDocument> documents) {
        Objects.requireNonNull(documents, "documents");
        // 逐条执行：镜像写入跟随内容事实的同一事务，不追求批处理吞吐；任何一条失败都整体回滚。
        for (SearchDocument document : documents) {
            upsertRow(Objects.requireNonNull(document, "document"));
        }
    }

    private void upsertRow(SearchDocument document) {
        LocalDateTime indexedAt = utc(document.indexedAt() == null ? clock.instant() : document.indexedAt());
        dsl.insertInto(MIRROR)
                .set(CONTENT_ID, bytes(document.contentId()))
                .set(TENANT_ID, document.tenantId())
                .set(AUTHOR_ID, bytes(document.authorId()))
                .set(AUTHOR_VERIFICATION, document.authorVerification() == null
                        ? VerificationStatus.UNVERIFIED.name()
                        : document.authorVerification().name())
                .set(AUTHOR_SCHOOL_ID, document.authorSchoolId())
                .set(POLICY_VERSION, document.policyVersion())
                .set(ANONYMOUS, document.anonymous())
                .set(SEARCHABLE_TEXT, document.searchableText())
                .set(EXCERPT_IF_DENIED, document.excerptIfDenied())
                .set(BOARD_ID, bytes(document.boardId()))
                .set(TOPIC_IDS, document.topicIds().isEmpty() ? null : String.join(",", document.topicIds()))
                .set(STATE, document.state())
                .set(ENGAGEMENT_SCORE, document.engagementScore())
                .set(PUBLISHED_AT, utc(document.publishedAt()))
                .set(INDEXED_AT, indexedAt)
                .set(VISIBILITY, document.visibility())
                .onDuplicateKeyUpdate()
                .set(TENANT_ID, document.tenantId())
                .set(AUTHOR_ID, bytes(document.authorId()))
                .set(AUTHOR_VERIFICATION, document.authorVerification() == null
                        ? VerificationStatus.UNVERIFIED.name()
                        : document.authorVerification().name())
                .set(AUTHOR_SCHOOL_ID, document.authorSchoolId())
                .set(POLICY_VERSION, document.policyVersion())
                .set(ANONYMOUS, document.anonymous())
                .set(SEARCHABLE_TEXT, document.searchableText())
                .set(EXCERPT_IF_DENIED, document.excerptIfDenied())
                .set(BOARD_ID, bytes(document.boardId()))
                .set(TOPIC_IDS, document.topicIds().isEmpty() ? null : String.join(",", document.topicIds()))
                .set(STATE, document.state())
                .set(ENGAGEMENT_SCORE, document.engagementScore())
                .set(PUBLISHED_AT, utc(document.publishedAt()))
                .set(INDEXED_AT, indexedAt)
                .set(VISIBILITY, document.visibility())
                .execute();
    }

    @Override
    public void delete(PublicId contentId) {
        Objects.requireNonNull(contentId, "contentId");
        dsl.deleteFrom(MIRROR).where(CONTENT_ID.eq(bytes(contentId))).execute();
    }

    @Override
    public Optional<SearchDocument> find(PublicId contentId) {
        Objects.requireNonNull(contentId, "contentId");
        return dsl.select(COLUMNS)
                .from(MIRROR)
                .where(CONTENT_ID.eq(bytes(contentId)))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public CursorPage<SearchDocument> scan(PublicId afterContentId, int limit) {
        // content_id 是 BINARY(16) 大端 == UUIDv7 时间序，直接做排序键；禁用 offset。
        Condition condition = afterContentId == null ? null : CONTENT_ID.gt(bytes(afterContentId));
        List<SearchDocument> fetched = dsl.select(COLUMNS)
                .from(MIRROR)
                .where(condition)
                .orderBy(CONTENT_ID.asc())
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, document -> document.contentId().value());
    }

    @Override
    public List<SearchDocument> query(PolicyFilteredQuery query) {
        Objects.requireNonNull(query, "query");
        PolicyFilter filter = query.filter();
        Condition condition = TENANT_ID.eq(filter.tenantId());
        if (!filter.deniedStates().isEmpty()) {
            condition = condition.and(STATE.notIn(filter.deniedStates()));
        }
        if (query.contentGate() != null) {
            // Content search's author_school_id is a gate marker, not the platform's readableSchoolIds.
            // Stale mirror rows are suppressed until re-indexed after a policy change.
            SearchMirrorStore.ContentGate gate = query.contentGate();
            condition = condition.and(POLICY_VERSION.eq(gate.policyVersion()));
            if (gate.excludeGated()) {
                // 读者整体过不了闸：被闸文档（含帖级 VERIFIED_ONLY/PRIVATE/FRIENDS_ONLY）对他一律
                // "不存在"——占位摘要召回本身就是存在性探针（SearchPolicyFilter 明令禁止）。
                // 因此这里必须是公开面**白名单**（NULL + PUBLIC + SCHOOL_ONLY），不能用
                // not in ('PRIVATE','FRIENDS_ONLY') 那种黑名单——后者把 VERIFIED_ONLY 又放了回来。
                condition = condition.and(AUTHOR_SCHOOL_ID.isNull())
                        .and(visibilityPublicReachable());
            } else if (gate.requiredVerificationSchoolId() != null) {
                // VERIFIED_SAME_SCHOOL：非闸公开文档 + 本校认证闸文档（PRIVATE/FRIENDS 永不进搜索）+ VERIFIED_ONLY。
                condition = condition.and(AUTHOR_SCHOOL_ID.isNull()
                        .and(visibilityNotPrivateOrFriends())
                        .or(AUTHOR_SCHOOL_ID.eq(gate.requiredVerificationSchoolId())
                                .and(visibilityNotPrivateOrFriends()))
                        .or(visibilityVerifiedOnly()));
            } else {
                // 策略 OFF：可见性白名单逐文档判定（V75/V79 修 existence 探针泄漏）——
                // 未认证读者只召回公开面（PUBLIC/SCHOOL_ONLY）；已认证读者额外放行帖级 VERIFIED_ONLY；
                // PRIVATE/FRIENDS_ONLY 对任何搜索读者都不可召回（作者看自己的帖子走主页信息流，不走搜索框）。
                condition = condition.and(gate.viewerVerified()
                        ? AUTHOR_SCHOOL_ID.isNull().and(visibilityVerifiedSearchable())
                        : AUTHOR_SCHOOL_ID.isNull().and(visibilityPublicReachable()));
            }
        } else {
            if (filter.sameSchoolOnly()) {
                condition = condition.and(AUTHOR_SCHOOL_ID.eq(filter.readerVerificationSchoolId()));
            }
            if (filter.readableSchoolIds().isEmpty()) {
                condition = condition.and(AUTHOR_SCHOOL_ID.isNull());
            } else {
                condition = condition.and(AUTHOR_SCHOOL_ID.isNull()
                        .or(AUTHOR_SCHOOL_ID.in(filter.readableSchoolIds())));
            }
            if (filter.verifiedOnly()) {
                condition = condition.and(AUTHOR_VERIFICATION.eq(VerificationStatus.VERIFIED.name()));
            }
        }
        if (query.boardId() != null) {
            condition = condition.and(BOARD_ID.eq(bytes(query.boardId())));
        }
        if (query.cursor() != null && !query.cursor().isBlank()) {
            // 非法游标答 400 而不是 500（论坛审查 2026-10-01 P2-13）：与内容列表游标同口径
            SearchMirrorStore.SearchCursor cursor = SearchMirrorStore.SearchCursor.parse(query.cursor())
                    .orElseThrow(() -> ErrorCode.VALIDATION_FAILED.of("搜索游标非法"));
            if (cursor.engagementScore() == null) {
                // Older ID-only cursors only work for score=0 content; do not assume an arbitrary score.
                condition = condition.and(ENGAGEMENT_SCORE.eq(0L)).and(CONTENT_ID.lt(bytes(cursor.contentId())));
            } else {
                condition = condition.and(ENGAGEMENT_SCORE.lt(cursor.engagementScore())
                        .or(ENGAGEMENT_SCORE.eq(cursor.engagementScore())
                                .and(CONTENT_ID.lt(bytes(cursor.contentId())))));
            }
        }
        if (query.keyword() != null && !query.keyword().isBlank()) {
            condition = condition.and(SEARCHABLE_TEXT.like(likeContains(query.keyword().trim())));
        }
        return dsl.select(COLUMNS)
                .from(MIRROR)
                .where(condition)
                .orderBy(ENGAGEMENT_SCORE.desc(), CONTENT_ID.desc())
                .limit(Math.max(1, query.limit()))
                .fetch(this::map);
    }

    @Override
    public long countAll() {
        Long counted = dsl.selectCount().from(MIRROR).fetchOne(0, Long.class);
        return counted == null ? 0L : counted;
    }

    @Override
    public void recordHotWord(long tenantId, String word, Instant bucketAt, long delta) {
        Objects.requireNonNull(word, "word");
        Objects.requireNonNull(bucketAt, "bucketAt");
        LocalDate bucketDate = LocalDate.ofInstant(bucketAt, ZoneOffset.UTC);
        // (tenant, word, bucket_date) 唯一；行存在则累加，不存在则建行。id 用确定性映射，
        // 同一桶永远同一行。私密内容不进热词由调用方保证（只有结果对展示者可读才调用）。
        dsl.insertInto(HOT_WORD)
                .set(HW_ID, hotWordRowId(tenantId, word, bucketDate))
                .set(HW_TENANT_ID, tenantId)
                .set(HW_WORD, word)
                .set(HW_BUCKET_DATE, bucketDate)
                .set(HW_HITS, delta)
                .set(HW_BLOCKED, false)
                .set(HW_UPDATED_AT, utc(bucketAt))
                .onDuplicateKeyUpdate()
                .set(HW_HITS, HW_HITS_OF_ROW.add(delta))
                .set(HW_UPDATED_AT, utc(bucketAt))
                .execute();
    }

    @Override
    public List<HotWord> hotWords(long tenantId, Instant bucketFrom, int limit) {
        Objects.requireNonNull(bucketFrom, "bucketFrom");
        // 聚合列显式别名：动态表没有元数据，读回按列名匹配，未命名聚合的派生列名不可依赖。
        // SQL SUM 回来是 DECIMAL，类型按 BigDecimal 声明，出口收敛成 long。
        Field<BigDecimal> hitsSum = sum(HW_HITS).as("hits");
        Field<Boolean> blockedMax = max(HW_BLOCKED).as("blocked");
        return dsl.select(HW_WORD, hitsSum, blockedMax)
                .from(HOT_WORD)
                .where(HW_TENANT_ID.eq(tenantId).and(HW_BUCKET_DATE.ge(LocalDate.ofInstant(bucketFrom,
                        ZoneOffset.UTC))))
                .groupBy(HW_WORD)
                .orderBy(hitsSum.desc(), HW_WORD.asc())
                .limit(limit > 0 ? limit : HOT_WORD_LIMIT_DEFAULT)
                .fetch(row -> new HotWord(row.get(HW_WORD),
                        row.get(hitsSum) == null ? 0L : row.get(hitsSum).longValue(),
                        Boolean.TRUE.equals(row.get(blockedMax))));
    }

    @Override
    public void blockHotWord(long tenantId, String word) {
        Objects.requireNonNull(word, "word");
        dsl.update(HOT_WORD)
                .set(HW_BLOCKED, true)
                .set(HW_UPDATED_AT, utc(clock.instant()))
                .where(HW_TENANT_ID.eq(tenantId).and(HW_WORD.eq(word)))
                .execute();
    }

    private static byte[] hotWordRowId(long tenantId, String word, LocalDate bucketDate) {
        String naturalKey = tenantId + ":" + word + ":" + bucketDate;
        return java.nio.ByteBuffer.allocate(16)
                .putLong(UUID.nameUUIDFromBytes(naturalKey.getBytes(StandardCharsets.UTF_8))
                        .getMostSignificantBits())
                .putLong(UUID.nameUUIDFromBytes(naturalKey.getBytes(StandardCharsets.UTF_8))
                        .getLeastSignificantBits())
                .array();
    }

    private SearchDocument map(Record row) {
        PublicId contentKey = requireColumn(id(row.get(CONTENT_ID)), "content_id", "SearchDocument", null);
        String topics = row.get(TOPIC_IDS);
        List<String> topicIds = topics == null || topics.isBlank()
                ? List.of()
                : List.of(topics.split(","));
        return new SearchDocument(contentKey,
                requireColumn(row.get(TENANT_ID), "tenant_id", "SearchDocument", contentKey),
                requireColumn(id(row.get(AUTHOR_ID)), "author_id", "SearchDocument", contentKey),
                VerificationStatus.fromStorage(row.get(AUTHOR_VERIFICATION)),
                row.get(AUTHOR_SCHOOL_ID),
                requireColumn(row.get(POLICY_VERSION), "policy_version", "SearchDocument", contentKey),
                Boolean.TRUE.equals(row.get(ANONYMOUS)),
                requireColumn(row.get(SEARCHABLE_TEXT), "searchable_text", "SearchDocument", contentKey),
                requireColumn(row.get(EXCERPT_IF_DENIED), "excerpt_if_denied", "SearchDocument", contentKey),
                id(row.get(BOARD_ID)),
                topicIds,
                requireColumn(row.get(STATE), "state", "SearchDocument", contentKey),
                row.get(ENGAGEMENT_SCORE) == null ? 0L : row.get(ENGAGEMENT_SCORE),
                instant(row.get(PUBLISHED_AT)),
                instant(row.get(INDEXED_AT)),
                row.get(VISIBILITY));
    }


    /** 帖级"仅认证可见"文档格（V75 列；历史行 NULL 视为非 VERIFIED_ONLY）。 */
    private static Condition visibilityVerifiedOnly() {
        return VISIBILITY.eq("VERIFIED_ONLY");
    }

    /** 公开面：历史行（NULL）+ PUBLIC + SCHOOL_ONLY（本租户内对一切读者可读）。 */
    private static Condition visibilityPublicReachable() {
        return VISIBILITY.isNull().or(VISIBILITY.in("PUBLIC", "SCHOOL_ONLY"));
    }

    /** 已认证读者的可搜索面：公开面 + 帖级 VERIFIED_ONLY；PRIVATE/FRIENDS_ONLY 永不进搜索。 */
    private static Condition visibilityVerifiedSearchable() {
        return VISIBILITY.isNull().or(VISIBILITY.in("PUBLIC", "SCHOOL_ONLY", "VERIFIED_ONLY"));
    }

    private static Condition visibilityNotPrivateOrFriends() {
        return VISIBILITY.isNull().or(VISIBILITY.notIn("PRIVATE", "FRIENDS_ONLY"));
    }
}