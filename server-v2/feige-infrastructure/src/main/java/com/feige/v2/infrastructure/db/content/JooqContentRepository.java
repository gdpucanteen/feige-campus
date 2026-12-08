package com.feige.v2.infrastructure.db.content;

import static com.feige.v2.infrastructure.db.content.ContentValues.bytes;
import static com.feige.v2.infrastructure.db.content.ContentValues.conflictKey;
import static com.feige.v2.infrastructure.db.content.ContentValues.encodeCursor;
import static com.feige.v2.infrastructure.db.content.ContentValues.enumOf;
import static com.feige.v2.infrastructure.db.content.ContentValues.id;
import static com.feige.v2.infrastructure.db.content.ContentValues.instant;
import static com.feige.v2.infrastructure.db.content.ContentValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.content.ContentValues.pageOf;
import static com.feige.v2.infrastructure.db.content.ContentValues.decodeCursor;
import static com.feige.v2.infrastructure.db.content.ContentValues.decodeHotCursor;
import static com.feige.v2.infrastructure.db.content.ContentValues.decodePinnedCursor;
import static com.feige.v2.infrastructure.db.content.ContentValues.decodeThreadCursor;
import static com.feige.v2.infrastructure.db.content.ContentValues.encodeHotCursor;
import static com.feige.v2.infrastructure.db.content.ContentValues.encodePinnedCursor;
import static com.feige.v2.infrastructure.db.content.ContentValues.encodeThreadCursor;
import static com.feige.v2.infrastructure.db.content.ContentValues.requireColumn;
import static com.feige.v2.infrastructure.db.content.ContentValues.requireInstant;
import static com.feige.v2.infrastructure.db.content.ContentValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.content.domain.ContentRecord;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.domain.LostAndFoundInfo;
import com.feige.v2.content.domain.MediaRef;
import com.feige.v2.content.domain.ReviewRecord;
import com.feige.v2.content.port.ContentRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code content}（V1）+ V12 补列的 jOOQ 仓储——12 个内容端口里风险最高的一个：
 * {@link Content} 是可变聚合（23 字段），全部字段必须经 {@link ContentRecord} 完整往返，
 * 任何一组字段没有落点都会变成"静默丢字段"。
 *
 * <p><b>列映射（V12 补列的来源都在迁移注释里，这里只写对应关系）</b>：
 * <ul>
 *   <li>{@code body} → {@code body_ciphertext}（AES-256-GCM，AAD 绑 {@code content:<id>:body}）；
 *       正文没有公开 getter 的原因（脱敏出口）同样要求存储侧不解密就不出聚合；</li>
 *   <li>{@code repostNote} → V12 {@code repost_note_ciphertext}；</li>
 *   <li>{@code lostAndFound} → V12 {@code lost_found_ciphertext}（JSON 密文，AAD
 *       {@code content:<id>:lost_found}）+ {@code lost_found_orientation} 明文维度（列表过滤用）；</li>
 *   <li>{@code review} → V12 {@code review_*} 六列（审核结论是审计必填事实，
 *       照 {@code content_report.detail} 先例存明文以便对账追责）；</li>
 *   <li>{@code revision}/{@code collapsed}/{@code deletedBy} → V12 同名列；</li>
 *   <li>{@code topicIds} ↔ {@code content_topic}、{@code media} ↔ {@code content_media}
 *       走 join 表，读取时按 {@code position} 稳定排序重建 {@link MediaRef}
 *       （V12 给 content_media 补了 {@code media_kind}/{@code size_bytes}/{@code duration_seconds}，
 *       没有它们 MediaRef 的非空不变量无法满足）；</li>
 *   <li>{@code title} 与聚合的 {@code ContentRecord.title()} 双向映射（明文列，V1 基线即有）；
 *       V1 的 {@code reply_policy} 在聚合里没有对应字段：写入取默认 {@code ANYONE}、读取忽略——
 *       这是有界的单向映射，契约与领域都没有"回复策略"这一维度（见交接报告）。</li>
 * </ul>
 *
 * <p><b>CAS</b>：{@link #update} 的 WHERE 必须带 {@code version = expectedLockVersion}，
 * 命中 0 行先区分"行没了"（RESOURCE_NOT_FOUND）与"被人改过"（OPTIMISTIC_LOCK_CONFLICT）；
 * 可见性快照列（visibility/anonymous/policy_version 等）按契约 immutable，不在 UPDATE SET 里，
 * 避免"编辑路径顺手改历史快照"这类口子。
 *
 * <p><b>游标</b>：BINARY(16) 存 UUIDv7 大端，{@code ORDER BY id DESC} 天然等于
 * "创建时间 + ID 倒序"（交接文档点名的稳定排序）；游标本体是本页最后一条的 PublicId，
 * Base64 化自签自验（{@link ContentValues#decodeCursor}），被策略丢弃的条目不会导致翻页漏读。
 */
public final class JooqContentRepository implements ContentRepository {

    private static final Table<?> CONTENT = table(name("content"));
    private static final Table<?> CONTENT_TOPIC = table(name("content_topic"));
    private static final Table<?> CONTENT_MEDIA = table(name("content_media"));
    private static final Table<?> FOLLOW_FACT = table(name("follow_fact"));

    private static final Field<byte[]> ID = field(name("content", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("content", "tenant_id"), Long.class);
    private static final Field<byte[]> AUTHOR_ID = field(name("content", "author_id"), byte[].class);
    private static final Field<Long> FOLLOW_TENANT_ID = field(name("follow_fact", "tenant_id"), Long.class);
    private static final Field<byte[]> FOLLOWER_ID = field(name("follow_fact", "follower_id"), byte[].class);
    private static final Field<byte[]> FOLLOWEE_ID = field(name("follow_fact", "followee_id"), byte[].class);
    private static final Field<LocalDateTime> FOLLOW_REVOKED_AT =
            field(name("follow_fact", "revoked_at"), LocalDateTime.class);
    private static final Field<String> KIND = field(name("content", "kind"), String.class);
    private static final Field<String> STATE = field(name("content", "state"), String.class);
    private static final Field<byte[]> BOARD_ID = field(name("content", "board_id"), byte[].class);
    private static final Field<String> TITLE = field(name("content", "title"), String.class);
    private static final Field<byte[]> BODY = field(name("content", "body_ciphertext"), byte[].class);
    private static final Field<byte[]> REPOST_NOTE = field(name("content", "repost_note_ciphertext"), byte[].class);
    private static final Field<byte[]> LOST_FOUND = field(name("content", "lost_found_ciphertext"), byte[].class);
    private static final Field<String> LOST_FOUND_ORIENTATION =
            field(name("content", "lost_found_orientation"), String.class);
    private static final Field<String> VISIBILITY = field(name("content", "visibility"), String.class);
    private static final Field<Boolean> ANONYMOUS = field(name("content", "anonymous"), Boolean.class);
    private static final Field<byte[]> AUTHOR_PSEUDONYM_ID =
            field(name("content", "author_pseudonym_id"), byte[].class);
    private static final Field<String> AUTHOR_VERIFICATION =
            field(name("content", "author_verification"), String.class);
    private static final Field<Long> AUTHOR_VERIFICATION_SCHOOL_ID =
            field(name("content", "author_verification_school_id"), Long.class);
    private static final Field<Long> POLICY_VERSION = field(name("content", "policy_version"), Long.class);
    private static final Field<String> REPLY_POLICY = field(name("content", "reply_policy"), String.class);
    private static final Field<Boolean> PINNED = field(name("content", "pinned"), Boolean.class);
    private static final Field<Boolean> COLLAPSED = field(name("content", "collapsed"), Boolean.class);
    private static final Field<byte[]> REPOST_OF = field(name("content", "repost_of"), byte[].class);
    private static final Field<Long> REVISION = field(name("content", "revision"), Long.class);
    private static final Field<byte[]> REVIEW_REVIEWER_ID =
            field(name("content", "review_reviewer_id"), byte[].class);
    private static final Field<String> REVIEW_OUTCOME = field(name("content", "review_outcome"), String.class);
    private static final Field<LocalDateTime> REVIEW_REVIEWED_AT =
            field(name("content", "review_reviewed_at"), LocalDateTime.class);
    private static final Field<String> REVIEW_REASON = field(name("content", "review_reason"), String.class);
    private static final Field<String> REVIEW_EVIDENCE_TYPE =
            field(name("content", "review_evidence_type"), String.class);
    private static final Field<Long> REVIEW_POLICY_VERSION =
            field(name("content", "review_policy_version"), Long.class);
    private static final Field<LocalDateTime> PUBLISHED_AT =
            field(name("content", "published_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> SCHEDULED_AT =
            field(name("content", "scheduled_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> PUBLISH_AT =
            field(name("content", "publish_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> SUBMITTED_AT =
            field(name("content", "submitted_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("content", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("content", "updated_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> DELETED_AT = field(name("content", "deleted_at"), LocalDateTime.class);
    private static final Field<byte[]> DELETED_BY = field(name("content", "deleted_by"), byte[].class);
    private static final Field<Long> VERSION = field(name("content", "version"), Long.class);
    private static final Field<byte[]> THREAD_ROOT_ID =
            field(name("content", "thread_root_id"), byte[].class);
    private static final Field<LocalDateTime> REVIEW_DUE_AT =
            field(name("content", "review_due_at"), LocalDateTime.class);
    private static final Field<String> MACHINE_DECISION =
            field(name("content", "machine_decision"), String.class);
    private static final Field<LocalDateTime> MACHINE_SCANNED_AT =
            field(name("content", "machine_scanned_at"), LocalDateTime.class);
    private static final Field<String> MACHINE_REASON =
            field(name("content", "machine_reason"), String.class);
    private static final Field<LocalDateTime> FEATURED_AT =
            field(name("content", "featured_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, AUTHOR_ID, KIND, STATE, BOARD_ID, TITLE, BODY,
            REPOST_NOTE, LOST_FOUND, LOST_FOUND_ORIENTATION, VISIBILITY, ANONYMOUS, AUTHOR_PSEUDONYM_ID,
            AUTHOR_VERIFICATION, AUTHOR_VERIFICATION_SCHOOL_ID, POLICY_VERSION, PINNED, COLLAPSED,
            REPOST_OF, REVISION, REVIEW_REVIEWER_ID, REVIEW_OUTCOME, REVIEW_REVIEWED_AT, REVIEW_REASON,
            REVIEW_EVIDENCE_TYPE, REVIEW_POLICY_VERSION, PUBLISHED_AT, SCHEDULED_AT, PUBLISH_AT, SUBMITTED_AT,
            CREATED_AT, UPDATED_AT, DELETED_AT, DELETED_BY, VERSION, THREAD_ROOT_ID,
            REVIEW_DUE_AT, MACHINE_DECISION, MACHINE_SCANNED_AT, MACHINE_REASON, FEATURED_AT};

    /**
     * 热门流热度分表达式：与 {@code JooqContentEngagementQuery} 同公式
     * （浏览 UV + 3×生效表态 + 5×在楼回复），只是在这里按候选行相关子查询整算——
     * 搜索镜像的 {@code engagement_score} 是索引时点快照（编辑/策略重索引才刷新），
     * 热门流用它会退化成时间序；三个子查询全部落在索引列（content_id/target_id）上。
     *
     * <p>浏览取 {@code count(distinct actor_id)} 且只算 {@code counted = 1}：
     * 同一个读者反复刷新只能算一个人（同人多次 VIEW 各有幂等键、会留下多条事实行，
     * 按行数计就让"自己刷自己"直接推高热度）；被策略拒绝的读取在事实表里留痕 {@code counted = 0}，
     * 它不参与任何计数，漏掉这个条件等于把"无权看"也算成"看过"。
     */
    private static final Field<Long> HOT_SCORE = field(
            "((select count(distinct f.actor_id) from content_fact f where f.content_id = content.id"
                    + " and f.kind = 'VIEW' and f.counted = 1)"
                    + " + 3 * (select count(*) from content_reaction r where r.target_id = content.id"
                    + " and r.target_type = 'CONTENT' and r.revoked_at is null)"
                    + " + 5 * (select count(*) from content_comment c where c.content_id = content.id"
                    + " and c.parent_id is not null and c.state = 'PUBLISHED'))", Long.class);

    /** 热门窗口下界：近 14 天发布。content.published_at 是 UTC DATETIME(6)，库内 UTC_TIMESTAMP 直接可比；
     *  窗口同时是性能护栏——候选行收窄到近期，热度表达式不必对全租户历史行逐行求值。 */
    private static final Field<LocalDateTime> HOT_WINDOW_SINCE =
            field("(UTC_TIMESTAMP() - INTERVAL 14 DAY)", LocalDateTime.class);

    private static final Field<byte[]> TOPIC_LINK_CONTENT =
            field(name("content_topic", "content_id"), byte[].class);
    private static final Field<Long> TOPIC_LINK_TENANT =
            field(name("content_topic", "tenant_id"), Long.class);
    private static final Field<byte[]> TOPIC_LINK_TOPIC =
            field(name("content_topic", "topic_id"), byte[].class);

    // 投票选项（V57）：选项文案为短标签，与 title 同口径存明文；顺序由 option_index 固化。
    private static final Table<?> CONTENT_POLL_OPTION = table(name("content_poll_option"));
    private static final Field<byte[]> POLL_OPTION_ID =
            field(name("content_poll_option", "id"), byte[].class);
    private static final Field<Long> POLL_OPTION_TENANT =
            field(name("content_poll_option", "tenant_id"), Long.class);
    private static final Field<byte[]> POLL_LINK_CONTENT =
            field(name("content_poll_option", "content_id"), byte[].class);
    private static final Field<Integer> POLL_OPTION_INDEX =
            field(name("content_poll_option", "option_index"), Integer.class);
    private static final Field<String> POLL_OPTION_LABEL =
            field(name("content_poll_option", "label"), String.class);
    private static final Field<java.time.LocalDateTime> POLL_OPTION_CREATED_AT =
            field(name("content_poll_option", "created_at"), java.time.LocalDateTime.class);

    private static final Field<byte[]> MEDIA_LINK_CONTENT =
            field(name("content_media", "content_id"), byte[].class);
    private static final Field<Long> MEDIA_LINK_TENANT =
            field(name("content_media", "tenant_id"), Long.class);
    private static final Field<byte[]> MEDIA_LINK_MEDIA =
            field(name("content_media", "media_id"), byte[].class);
    private static final Field<Integer> MEDIA_LINK_POSITION =
            field(name("content_media", "position"), Integer.class);
    private static final Field<String> MEDIA_LINK_KIND =
            field(name("content_media", "media_kind"), String.class);
    private static final Field<Long> MEDIA_LINK_SIZE =
            field(name("content_media", "size_bytes"), Long.class);
    private static final Field<Integer> MEDIA_LINK_DURATION =
            field(name("content_media", "duration_seconds"), Integer.class);

    static final String REPLY_POLICY_DEFAULT = "ANYONE";
    static final int MEDIA_ID_MAX_WIDTH = 64;

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqContentRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    // ---------------------------------------------------------------- 写入

    @Override
    public void insert(ContentRecord record) {
        Objects.requireNonNull(record, "record");
        if (record.lockVersion() != 1L) {
            throw new IllegalStateException("新增内容 " + record.id() + " 的 version 必须为 1，实际 "
                    + record.lockVersion());
        }
        try {
            dsl.insertInto(CONTENT)
                    .set(ID, bytes(record.id()))
                    .set(TENANT_ID, record.tenantId())
                    .set(AUTHOR_ID, bytes(record.authorId()))
                    .set(KIND, record.type().name())
                    .set(STATE, record.status().name())
                    .set(BOARD_ID, bytes(record.boardId()))
                    // 标题明文入库（V1 基线就是 VARCHAR(200) NULL），正文才走密文列。
                    .set(TITLE, record.title())
                    .set(BODY, sealBody(record))
                    .set(REPOST_NOTE, sealRepostNote(record))
                    .set(LOST_FOUND, sealLostFound(record))
                    .set(LOST_FOUND_ORIENTATION, record.lostAndFound() == null ? null
                            : record.lostAndFound().orientation().name())
                    .set(VISIBILITY, record.visibility().visibility().name())
                    .set(ANONYMOUS, record.visibility().anonymous())
                    .set(AUTHOR_PSEUDONYM_ID, bytes(record.visibility().authorPseudonymId()))
                    .set(AUTHOR_VERIFICATION, record.visibility().authorVerification().name())
                    .set(AUTHOR_VERIFICATION_SCHOOL_ID, record.visibility().authorVerificationSchoolId())
                    .set(POLICY_VERSION, record.visibility().policyVersion())
                    .set(REPLY_POLICY, REPLY_POLICY_DEFAULT)
                    .set(PINNED, record.pinned())
                    .set(COLLAPSED, record.collapsed())
                    .set(REPOST_OF, bytes(record.repostOf()))
                    .set(REVISION, record.revision())
                    .set(REVIEW_REVIEWER_ID, bytes(record.review() == null ? null : record.review().reviewerId()))
                    .set(REVIEW_OUTCOME, record.review() == null ? null : record.review().outcome().name())
                    .set(REVIEW_REVIEWED_AT, record.review() == null ? null : utc(record.review().reviewedAt()))
                    .set(REVIEW_REASON, record.review() == null ? null : record.review().reason())
                    .set(REVIEW_EVIDENCE_TYPE,
                            record.review() == null ? null : record.review().evidenceType().name())
                    .set(REVIEW_POLICY_VERSION, record.review() == null ? null : record.review().policyVersion())
                    .set(PUBLISHED_AT, utc(record.publishedAt()))
                    .set(SCHEDULED_AT, utc(record.scheduledAt()))
                    .set(PUBLISH_AT, utc(record.publishAt()))
                    .set(SUBMITTED_AT, utc(record.submittedAt()))
                    .set(CREATED_AT, utc(record.createdAt()))
                    .set(UPDATED_AT, utc(record.updatedAt()))
                    .set(DELETED_AT, utc(record.deletedAt()))
                    .set(DELETED_BY, bytes(record.deletedBy()))
                    .set(VERSION, record.lockVersion())
                    .set(THREAD_ROOT_ID, bytes(record.threadRootId()))
                    .set(REVIEW_DUE_AT, utc(record.reviewDueAt()))
                    .set(MACHINE_DECISION, record.machineDecision() == null ? null : record.machineDecision().name())
                    .set(MACHINE_SCANNED_AT, utc(record.machineScannedAt()))
                    .set(MACHINE_REASON, record.machineReason())
                    .set(FEATURED_AT, utc(record.featuredAt()))
                    .execute();
        } catch (RuntimeException ex) {
            // 不用 INSERT IGNORE：列宽溢出/非空违规不能被降级成"已存在"，只有 1062 才是冲突。
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            throw ErrorCode.CONFLICT.of("内容 " + record.id() + " 已存在："
                    + conflictKey(ex));
        }
        rewriteJoins(record);
    }

    @Override
    public void update(Content content, long expectedLockVersion) {
        Objects.requireNonNull(content, "content");
        ContentRecord record = content.toRecord();
        if (record.lockVersion() != expectedLockVersion + 1) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("内容 " + record.id() + " 乐观锁版本不连续：期望 "
                    + (expectedLockVersion + 1) + "，实际 " + record.lockVersion());
        }
        int affected = dsl.update(CONTENT)
                .set(STATE, record.status().name())
                // 标题随编辑整列覆写：清空标题（聚合给出 null）必须真的落到库里，不能只增不改。
                .set(TITLE, record.title())
                .set(BODY, sealBody(record))
                .set(REPOST_NOTE, sealRepostNote(record))
                .set(LOST_FOUND, sealLostFound(record))
                .set(LOST_FOUND_ORIENTATION, record.lostAndFound() == null ? null
                        : record.lostAndFound().orientation().name())
                .set(PINNED, record.pinned())
                .set(COLLAPSED, record.collapsed())
                .set(REVISION, record.revision())
                .set(REVIEW_REVIEWER_ID, bytes(record.review() == null ? null : record.review().reviewerId()))
                .set(REVIEW_OUTCOME, record.review() == null ? null : record.review().outcome().name())
                .set(REVIEW_REVIEWED_AT, record.review() == null ? null : utc(record.review().reviewedAt()))
                .set(REVIEW_REASON, record.review() == null ? null : record.review().reason())
                .set(REVIEW_EVIDENCE_TYPE,
                        record.review() == null ? null : record.review().evidenceType().name())
                .set(REVIEW_POLICY_VERSION, record.review() == null ? null : record.review().policyVersion())
                .set(PUBLISHED_AT, utc(record.publishedAt()))
                .set(SCHEDULED_AT, utc(record.scheduledAt()))
                .set(PUBLISH_AT, utc(record.publishAt()))
                .set(SUBMITTED_AT, utc(record.submittedAt()))
                .set(UPDATED_AT, utc(record.updatedAt()))
                .set(DELETED_AT, utc(record.deletedAt()))
                .set(DELETED_BY, bytes(record.deletedBy()))
                .set(VERSION, expectedLockVersion + 1)
                .set(REVIEW_DUE_AT, utc(record.reviewDueAt()))
                .set(MACHINE_DECISION, record.machineDecision() == null ? null : record.machineDecision().name())
                .set(MACHINE_SCANNED_AT, utc(record.machineScannedAt()))
                .set(MACHINE_REASON, record.machineReason())
                .set(FEATURED_AT, utc(record.featuredAt()))
                // CAS 谓词落在 WHERE：不匹配时 0 行，绝不整行覆盖别人的事实。
                .where(ID.eq(bytes(record.id())))
                .and(VERSION.eq(expectedLockVersion))
                .execute();
        if (affected == 0) {
            Long current = dsl.select(VERSION).from(CONTENT).where(ID.eq(bytes(record.id())))
                    .fetchOne(VERSION);
            if (current == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("内容不存在: " + record.id());
            }
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("内容 " + record.id() + " 乐观锁冲突：期望 version="
                    + expectedLockVersion + "，库内 " + current);
        }
        rewriteJoins(record);
    }

    /**
     * 定时发布到期扫描（跨租户）：过审持有中（UNDER_REVIEW + review_outcome=APPROVED）且
     * publish_at 已到的行，按 publish_at 升序限量返回。多副本重复扫描由调用方的 CAS 裁决。
     */
    @Override
    public List<ContentRecord> dueScheduledPublish(Instant now, int limit) {
        return hydrate(dsl.select(COLUMNS).from(CONTENT)
                .where(STATE.eq(ContentStatus.UNDER_REVIEW.name()))
                .and(REVIEW_OUTCOME.eq(com.feige.v2.content.domain.ReviewRecord.Outcome.APPROVED.name()))
                .and(PUBLISH_AT.isNotNull())
                .and(PUBLISH_AT.le(utc(now)))
                .orderBy(PUBLISH_AT.asc())
                .limit(Math.max(1, limit))
                .fetch());
    }

    @Override
    public List<PollOptionRow> pollOptionsOf(PublicId contentId) {
        Objects.requireNonNull(contentId, "contentId");
        return dsl.select(POLL_OPTION_ID, POLL_OPTION_INDEX, POLL_OPTION_LABEL)
                .from(CONTENT_POLL_OPTION)
                .where(POLL_LINK_CONTENT.eq(bytes(contentId)))
                .orderBy(POLL_OPTION_INDEX.asc())
                .fetch(row -> new PollOptionRow(
                        requireColumn(id(row.get(POLL_OPTION_ID)), "id", "投票选项", contentId),
                        requireColumn(row.get(POLL_OPTION_INDEX), "option_index", "投票选项", contentId),
                        requireColumn(row.get(POLL_OPTION_LABEL), "label", "投票选项", contentId)));
    }

    /** 话题与媒体 join 表按聚合现状整体重写：只在主行 CAS 成功后调用。 */
    private void rewriteJoins(ContentRecord record) {
        byte[] contentId = bytes(record.id());
        // 投票选项不是纯 join 行：content_poll_vote.option_id 引用这里的主键，计票按 option_id
        // 聚合——无脑"删了重插+换新 ID"会把已投的票全部孤儿化（fullaudit-20261006 D-FA-001）。
        // 非 POLL（选项恒空）保持"一律清空"的旧行为；POLL 在删除前先读旧行，
        // 按"同 label 保留原 ID"制定重写计划，选项完全未变时整段跳过。
        List<PlannedPollOption> optionPlan = List.of();
        boolean pollOptionsChanged = false;
        dsl.deleteFrom(CONTENT_TOPIC).where(TOPIC_LINK_CONTENT.eq(contentId)).execute();
        dsl.deleteFrom(CONTENT_MEDIA).where(MEDIA_LINK_CONTENT.eq(contentId)).execute();
        if (record.pollOptions().isEmpty()) {
            dsl.deleteFrom(CONTENT_POLL_OPTION).where(POLL_LINK_CONTENT.eq(contentId)).execute();
        } else {
            List<PollOptionRow> existingOptions = pollOptionsOf(record.id());
            optionPlan = planPollOptionRewrite(existingOptions, record.pollOptions());
            pollOptionsChanged = optionPlan.size() != existingOptions.size();
            for (int index = 0; !pollOptionsChanged && index < optionPlan.size(); index += 1) {
                pollOptionsChanged =
                        !optionPlan.get(index).optionId().equals(existingOptions.get(index).optionId());
            }
            if (pollOptionsChanged) {
                dsl.deleteFrom(CONTENT_POLL_OPTION).where(POLL_LINK_CONTENT.eq(contentId)).execute();
            }
        }
        int position = 0;
        for (PublicId topicId : record.topicIds()) {
            dsl.insertInto(CONTENT_TOPIC)
                    .set(TOPIC_LINK_TENANT, record.tenantId())
                    .set(TOPIC_LINK_CONTENT, contentId)
                    .set(TOPIC_LINK_TOPIC, bytes(topicId))
                    .execute();
        }
        if (pollOptionsChanged) {
            for (PlannedPollOption option : optionPlan) {
                dsl.insertInto(CONTENT_POLL_OPTION)
                        // 主键一律 UUIDv7：PublicId 只认 v7（v4 会在读回时炸 IllegalArgumentException）；
                        // 未变的 label 沿用原 ID，只有新出现的选项才在此处拿新 UUIDv7。
                        .set(POLL_OPTION_ID, UuidBytes.toBytes(option.optionId().uuid()))
                        .set(POLL_OPTION_TENANT, record.tenantId())
                        .set(POLL_LINK_CONTENT, contentId)
                        .set(POLL_OPTION_INDEX, option.optionIndex())
                        .set(POLL_OPTION_LABEL, option.label())
                        .set(POLL_OPTION_CREATED_AT, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC))
                        .execute();
            }
        }
        for (MediaRef media : record.media()) {
            dsl.insertInto(CONTENT_MEDIA)
                    .set(MEDIA_LINK_CONTENT, contentId)
                    .set(MEDIA_LINK_TENANT, record.tenantId())
                    .set(MEDIA_LINK_MEDIA,
                            UuidBytes.toBytes(UUID.fromString(toMediaId(media, record.id()).value())))
                    .set(MEDIA_LINK_POSITION, position++)
                    .set(MEDIA_LINK_KIND, media.kind().name())
                    .set(MEDIA_LINK_SIZE, media.sizeBytes())
                    .set(MEDIA_LINK_DURATION, media.durationSeconds())
                    .execute();
        }
    }

    // ---------------------------------------------------------------- 读取

    /** 重写计划里的一行：{@code optionIndex} 是新序位置，{@code optionId} 按"同 label 保留原 ID"落定。 */
    record PlannedPollOption(PublicId optionId, int optionIndex, String label) { }

    /**
     * 选项重写计划（纯函数）：label 是投票选项的稳定身份（领域层选项文本不可变且去重），
     * 新序列里仍存在的 label 沿用库中原 ID——{@code content_poll_vote.option_id} 的引用与
     * 按 option_id 的计票因此跨内容更新存活；只有新出现的 label 才拿新 ID。位置随新序重排。
     */
    static List<PlannedPollOption> planPollOptionRewrite(List<PollOptionRow> existing, List<String> labels) {
        Map<String, PublicId> idByLabel = new LinkedHashMap<>();
        for (PollOptionRow row : existing) {
            idByLabel.putIfAbsent(row.label(), row.optionId());
        }
        List<PlannedPollOption> plan = new ArrayList<>(labels.size());
        for (int index = 0; index < labels.size(); index += 1) {
            String label = labels.get(index);
            plan.add(new PlannedPollOption(idByLabel.getOrDefault(label, PublicId.random()), index, label));
        }
        return plan;
    }

    @Override
    public Optional<Content> findById(PublicId id) {
        return findRecordById(id).map(Content::restore);
    }

    @Override
    public Optional<ContentRecord> findRecordById(PublicId id) {
        Objects.requireNonNull(id, "id");
        Record row = dsl.select(COLUMNS).from(CONTENT).where(ID.eq(bytes(id))).limit(1).fetchOne();
        return row == null ? Optional.empty() : Optional.of(hydrate(List.of(row)).get(0));
    }

    @Override
    public List<Content> findByIds(List<PublicId> ids) {
        Objects.requireNonNull(ids, "ids");
        if (ids.isEmpty()) {
            return List.of();
        }
        List<byte[]> keys = ids.stream().distinct().map(ContentValues::bytes).toList();
        List<Record> rows = dsl.select(COLUMNS).from(CONTENT)
                .where(ID.in(keys))
                .fetch();
        // 调用方（列表出口）的入参顺序就是展示顺序，库内命中顺序不承诺任何语义。
        Map<String, ContentRecord> byId = new LinkedHashMap<>();
        for (ContentRecord record : hydrate(rows)) {
            byId.put(record.id().value(), record);
        }
        return ids.stream().map(id -> byId.get(id.value())).filter(Objects::nonNull)
                .map(Content::restore).toList();
    }

    @Override
    public CursorPage<Content> list(ContentListQuery query) {
        CursorPage<ContentRecord> page = listRecords(query);
        return new CursorPage<>(page.items().stream().map(Content::restore).toList(),
                page.nextCursor(), page.hasMore());
    }

    @Override
    public CursorPage<ContentRecord> listRecords(ContentListQuery query) {
        List<Condition> conditions = new ArrayList<>();
        conditions.add(TENANT_ID.eq(query.tenantId()));
        // 公共信息流作用域：SQL 层直接收窄为 PUBLISHED——草稿/审核中/隐藏/归档对公共读者永不开放，
        // 拉回再由应用层逐条丢弃会让页长不足、翻页漏帖（游标按被丢条目推进）。作者主页要展示
        // "我的全部内容"（含草稿/审核中），审核队列只收 UNDER_REVIEW，二者不在此收窄状态。
        boolean publicFeed = switch (query.scope()) {
            case FEED, BOARD, TOPIC, FOLLOWING -> true;
            default -> false;
        };
        switch (query.scope()) {
            // 审核队列只收审核中：其余范围不带状态过滤——可见性口径由应用层逐条判（含 HIDDEN/ARCHIVED），
            // 仓储先过滤状态会让作者主页"我的全部内容"凭空少行。
            case REVIEW_QUEUE -> conditions.add(STATE.eq(ContentStatus.UNDER_REVIEW.name()));
            case AUTHOR_HOME -> conditions.add(AUTHOR_ID.eq(bytes(Objects.requireNonNull(query.authorId()))));
            case FOLLOWING -> conditions.add(org.jooq.impl.DSL.exists(selectOne().from(FOLLOW_FACT)
                    .where(FOLLOW_TENANT_ID.eq(query.tenantId()))
                    .and(FOLLOWER_ID.eq(bytes(Objects.requireNonNull(query.authorId()))))
                    .and(FOLLOWEE_ID.eq(AUTHOR_ID))
                    .and(FOLLOW_REVOKED_AT.isNull())));
            case BOARD -> conditions.add(BOARD_ID.eq(bytes(Objects.requireNonNull(query.boardId()))));
            case TOPIC -> conditions.add(org.jooq.impl.DSL.exists(selectOne().from(CONTENT_TOPIC)
                    .where(TOPIC_LINK_CONTENT.eq(ID))
                    .and(TOPIC_LINK_TOPIC.eq(bytes(Objects.requireNonNull(query.topicId()))))));
            // 串文追加帖：thread_root_id 收窄，id 升序（UUIDv7 时间正序——串是叙事顺序）
            case THREAD -> conditions.add(THREAD_ROOT_ID.eq(bytes(Objects.requireNonNull(query.threadRootId()))));
            case FEED -> { /* 学校信息流：租户 + 已发布收窄，策略逐条判定在应用层 */ }
        }
        if (publicFeed) {
            conditions.add(STATE.eq(ContentStatus.PUBLISHED.name()));
        }
        // 作者主页/作者中心：DELETED 是软删终态，必须在 SQL 里排除——拉回应用层再丢会让
        // 整页都是已删除行、hasMore 还为 true，前端却把空 items 读成「没有帖子」。
        if (query.scope() == ContentListQuery.Scope.AUTHOR_HOME) {
            conditions.add(STATE.ne(ContentStatus.DELETED.name()));
        }
        if (query.kind() != null) {
            conditions.add(KIND.eq(query.kind().name()));
        }
        if (query.cursor() != null) {
            // 游标绑定租户+作用域+排序版本（F1）：跨流/跨租户回传在解码处即拒，进不了 SQL
            if (query.scope() == ContentListQuery.Scope.THREAD) {
                // 串文升序游标 = "大于上一页尾"（叙事正序），键必须与 ORDER BY 同源：
                // created_at 微秒 + id 的复合 keyset（只带 id 会在同毫秒跨页时漏续帖）。
                ContentValues.ThreadCursor tc =
                        decodeThreadCursor(query.cursor(), query.tenantId(), query.scope());
                conditions.add(CREATED_AT.gt(utc(tc.createdAt()))
                        .or(CREATED_AT.eq(utc(tc.createdAt())).and(ID.gt(bytes(tc.id())))));
            } else if (publicFeed) {
                // 公共列表 ORDER BY pinned DESC, collapsed ASC, id DESC 的三键 keyset（A7a 折叠沉底）：
                // 本页末行 (p, c, id) 之后 = (p=p AND c=c AND id<last) OR (p=p AND collapsed>c)
                // OR pinned<p。布尔列在 MySQL 是 tinyint，gt/lt 直接按 0/1 比较。
                ContentValues.PinnedCursor pc =
                        decodePinnedCursor(query.cursor(), query.tenantId(), query.scope());
                byte[] lastId = bytes(pc.id());
                Condition keyset = PINNED.eq(pc.pinned())
                        .and(COLLAPSED.eq(pc.collapsed()).and(ID.lt(lastId)))
                        .or(PINNED.eq(pc.pinned()).and(COLLAPSED.gt(pc.collapsed())))
                        .or(PINNED.lt(pc.pinned()));
                conditions.add(keyset);
            } else {
                // 作者主页 / 审核队列倒序游标 = "小于"（最新在前）
                PublicId cursorId = decodeCursor(query.cursor(), query.tenantId(), query.scope());
                conditions.add(ID.lt(bytes(cursorId)));
            }
        }
        // 串文叙事序 = created_at 升序 + id 决胜（fullaudit-20261006 D-FA-094）：
        // UUIDv7 同毫秒内 rand 位随机，单靠 id 升序时同毫秒发布的两帖叙事序随机翻转；
        // created_at 是 DATETIME(6) 微秒精度，正常时钟下严格区分创建次序。
        // 公共列表置顶优先 + 折叠沉底（A7a）：PINNED.desc() 让置顶帖恒在最前；
        // COLLAPSED.asc() 让被折叠（举报联动/管理端 FOLD）的帖子沉到列表尾部——"折叠是
        // 降权不是删除"自此在查询侧真正生效（此前 collapsed 列在所有读路径零消费，F10a）。
        List<org.jooq.OrderField<?>> ordering = switch (query.scope()) {
            case THREAD -> List.of(CREATED_AT.asc(), ID.asc());
            case FEED, BOARD, TOPIC, FOLLOWING -> List.of(PINNED.desc(), COLLAPSED.asc(), ID.desc());
            default -> List.of(ID.desc());
        };
        List<Record> rows = dsl.select(COLUMNS).from(CONTENT)
                .where(conditions)
                .orderBy(ordering)
                .limit(query.limit() + 1L)
                .fetch();
        CursorPage<ContentRecord> page = pageOf(hydrate(rows), query.limit(),
                record -> query.scope() == ContentListQuery.Scope.THREAD
                        ? encodeThreadCursor(query.tenantId(), query.scope(), record.createdAt(), record.id())
                        : publicFeed
                                ? encodePinnedCursor(query.tenantId(), query.scope(), record.pinned(),
                                        record.collapsed(), record.id())
                                : encodeCursor(query.tenantId(), query.scope(), record.id()));
        return page;
    }

    @Override
    public CursorPage<ContentRepository.ScoredContent> hotList(ContentListQuery query) {
        if (query.scope() != ContentListQuery.Scope.HOT) {
            throw new IllegalArgumentException("hotList 仅支持 HOT 作用域: " + query.scope());
        }
        List<Condition> conditions = new ArrayList<>();
        conditions.add(TENANT_ID.eq(query.tenantId()));
        // 与公共信息流同口径：SQL 层直接收窄 PUBLISHED——草稿/审核中/隐藏对公共读者永不开放。
        conditions.add(STATE.eq(ContentStatus.PUBLISHED.name()));
        conditions.add(PUBLISHED_AT.ge(HOT_WINDOW_SINCE));
        if (query.kind() != null) {
            conditions.add(KIND.eq(query.kind().name()));
        }
        if (query.cursor() != null) {
            // (score, collapsed, id) 三键 keyset（A7a 折叠沉底）：本页末行之后 = score 更小，
            // 或同 score 但折叠位更靠后（collapsed ASC：1 在 0 之后），或同 (score,collapsed) 但 id 更早。
            ContentValues.HotCursor cursor =
                    decodeHotCursor(query.cursor(), query.tenantId(), query.scope());
            conditions.add(HOT_SCORE.lt(cursor.score())
                    .or(HOT_SCORE.eq(cursor.score()).and(COLLAPSED.gt(cursor.collapsed())))
                    .or(HOT_SCORE.eq(cursor.score()).and(COLLAPSED.eq(cursor.collapsed())
                            .and(ID.lt(bytes(cursor.id()))))));
        }
        List<Record> rows = dsl.select(COLUMNS).select(HOT_SCORE).from(CONTENT)
                .where(conditions)
                .orderBy(HOT_SCORE.desc(), COLLAPSED.asc(), ID.desc())
                .limit(query.limit() + 1L)
                .fetch();
        List<ContentRecord> records = hydrate(rows);
        List<ContentRepository.ScoredContent> scored = new ArrayList<>(records.size());
        for (int i = 0; i < records.size(); i++) {
            Long score = rows.get(i).get(HOT_SCORE);
            scored.add(new ContentRepository.ScoredContent(Content.restore(records.get(i)),
                    score == null ? 0L : score));
        }
        CursorPage<ContentRepository.ScoredContent> page = pageOf(scored, query.limit(),
                row -> encodeHotCursor(query.tenantId(), query.scope(), row.hotScore(),
                        row.content().collapsed(), row.content().id()));
        return page;
    }

    @Override
    public CursorPage<Content> listStalePolicyVersion(long tenantId, long beforePolicyVersion, String cursor,
                                                      int limit) {
        List<Condition> conditions = new ArrayList<>();
        conditions.add(TENANT_ID.eq(tenantId));
        // 脏集合的收敛标记在镜像侧（论坛审查 2026-10-01 P1-N3）：content.policy_version 是
        // "写入当时的可见性快照"，设计上不回写，拿它当脏谓词会让脏集合永不缩小——每次投递
        // 全量重算、MAX_PAGES 之后的尾部永远抢不到。镜像行重算时会把自身版本改写为当前版本，
        // 按"镜像版本落后于目标版本"挑选，处理过的行自然缩出集合，重算可收敛。
        // 从未进过镜像的行不会被挑中：它们本来就不可被搜索召回，没有需要修复的可见性。
        conditions.add(org.jooq.impl.DSL.exists(dsl.selectOne()
                .from(table(name("search_document_content")).as("m"))
                .where(field(name("m", "tenant_id"), Long.class).eq(field(name("content", "tenant_id"), Long.class)))
                .and(field(name("m", "content_id"), byte[].class).eq(field(name("content", "id"), byte[].class)))
                .and(field(name("m", "policy_version"), Long.class).lt(beforePolicyVersion))));
        if (cursor != null) {
            // 内部巡检流也绑流键：与内容列表同一套游标规则，不接受别的流的游标
            conditions.add(ID.lt(bytes(ContentValues.decodeStreamed(cursor,
                    ContentValues.stalePolicyStreamKey(tenantId)))));
        }
        List<Record> rows = dsl.select(COLUMNS).from(CONTENT)
                .where(conditions)
                .orderBy(ID.desc())
                .limit(limit + 1L)
                .fetch();
        CursorPage<ContentRecord> page = pageOf(hydrate(rows), limit,
                record -> ContentValues.encodeStreamed(
                        ContentValues.stalePolicyStreamKey(tenantId), record.id()));
        return new CursorPage<>(page.items().stream().map(Content::restore).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 行 → 聚合记录：主行批量映射后，用两个 IN 查询批量捞 join 表（列表页不做 N+1）。
     * 任何非空不变量列被违反时给出带内容 ID 的稳定错误，而不是 NPE。
     */
    private List<ContentRecord> hydrate(List<Record> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<byte[]> ids = rows.stream().map(row -> row.get(ID)).toList();
        Map<String, List<PublicId>> topics = new LinkedHashMap<>();
        dsl.select(TOPIC_LINK_CONTENT, TOPIC_LINK_TOPIC).from(CONTENT_TOPIC)
                .where(TOPIC_LINK_CONTENT.in(ids))
                .orderBy(TOPIC_LINK_TOPIC.asc())
                .fetch()
                .forEach(row -> topics.computeIfAbsent(
                                id(row.get(TOPIC_LINK_CONTENT)).value(), key -> new ArrayList<>())
                        .add(id(row.get(TOPIC_LINK_TOPIC))));
        Map<String, List<MediaRef>> media = new LinkedHashMap<>();
        dsl.select(MEDIA_LINK_CONTENT, MEDIA_LINK_MEDIA, MEDIA_LINK_KIND, MEDIA_LINK_SIZE,
                        MEDIA_LINK_DURATION, MEDIA_LINK_POSITION)
                .from(CONTENT_MEDIA)
                .where(MEDIA_LINK_CONTENT.in(ids))
                .fetch()
                .stream()
                .sorted(java.util.Comparator.comparing(
                        (Record row) -> row.get(MEDIA_LINK_POSITION),
                        java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                .forEach(row -> media.computeIfAbsent(
                                id(row.get(MEDIA_LINK_CONTENT)).value(), key -> new ArrayList<>())
                        .add(toMediaRef(row)));
        Map<String, List<String>> pollOptions = new LinkedHashMap<>();
        dsl.select(POLL_LINK_CONTENT, POLL_OPTION_LABEL)
                .from(CONTENT_POLL_OPTION)
                .where(POLL_LINK_CONTENT.in(ids))
                .orderBy(POLL_OPTION_INDEX.asc())
                .fetch()
                .forEach(row -> pollOptions.computeIfAbsent(
                                id(row.get(POLL_LINK_CONTENT)).value(), key -> new ArrayList<>())
                        .add(row.get(POLL_OPTION_LABEL)));
        List<ContentRecord> records = new ArrayList<>(rows.size());
        for (Record row : rows) {
            records.add(mapContentRow(row,
                    topics.getOrDefault(id(row.get(ID)).value(), List.of()),
                    media.getOrDefault(id(row.get(ID)).value(), List.of()),
                    pollOptions.getOrDefault(id(row.get(ID)).value(), List.of())));
        }
        return records;
    }

    private ContentRecord mapContentRow(Record row, List<PublicId> topicIds, List<MediaRef> mediaRefs,
                                        List<String> pollOptions) {
        PublicId contentId = requireColumn(id(row.get(ID)), "id", "内容", null);
        PublicId repostOf = id(row.get(REPOST_OF));
        byte[] lostFoundBytes = row.get(LOST_FOUND);
        LostAndFoundInfo lostAndFound = lostFoundBytes == null ? null
                : openLostFound(contentId, lostFoundBytes);
        byte[] reviewReviewer = row.get(REVIEW_REVIEWER_ID);
        String reviewOutcome = row.get(REVIEW_OUTCOME);
        ReviewRecord review = reviewOutcome == null ? null
                : new ReviewRecord(requireColumn(id(reviewReviewer), "review_reviewer_id", "内容", contentId),
                        enumOf(ReviewRecord.Outcome.class, reviewOutcome, "review_outcome", contentId),
                        requireInstant(row.get(REVIEW_REVIEWED_AT), "review_reviewed_at", "内容", contentId),
                        requireColumn(row.get(REVIEW_REASON), "review_reason", "内容", contentId),
                        enumOf(ReviewRecord.EvidenceType.class,
                                requireColumn(row.get(REVIEW_EVIDENCE_TYPE), "review_evidence_type",
                                        "内容", contentId), "review_evidence_type", contentId),
                        requireColumn(row.get(REVIEW_POLICY_VERSION), "review_policy_version",
                                "内容", contentId));
        byte[] bodyBytes = requireColumn(row.get(BODY), "body_ciphertext", "内容", contentId);
        ContentVisibilitySnapshot.Visibility visibility = enumOf(ContentVisibilitySnapshot.Visibility.class,
                requireColumn(row.get(VISIBILITY), "visibility", "内容", contentId), "visibility", contentId);
        return new ContentRecord(contentId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "内容", contentId),
                requireColumn(id(row.get(AUTHOR_ID)), "author_id", "内容", contentId),
                enumOf(ContentType.class, requireColumn(row.get(KIND), "kind", "内容", contentId),
                        "kind", contentId),
                id(row.get(BOARD_ID)),
                row.get(TITLE),
                Set.copyOf(topicIds),
                mediaRefs,
                openBody(contentId, bodyBytes),
                repostOf,
                row.get(REPOST_NOTE) == null ? null : openRepostNote(contentId, row.get(REPOST_NOTE)),
                lostAndFound,
                new ContentVisibilitySnapshot(contentId,
                        requireColumn(row.get(TENANT_ID), "tenant_id", "内容", contentId),
                        requireColumn(id(row.get(AUTHOR_ID)), "author_id", "内容", contentId),
                        enumOf(com.feige.v2.contracts.access.VerificationStatus.class,
                                requireColumn(row.get(AUTHOR_VERIFICATION), "author_verification",
                                        "内容", contentId), "author_verification", contentId),
                        row.get(AUTHOR_VERIFICATION_SCHOOL_ID),
                        Boolean.TRUE.equals(row.get(ANONYMOUS)),
                        id(row.get(AUTHOR_PSEUDONYM_ID)),
                        visibility,
                        requireColumn(row.get(POLICY_VERSION), "policy_version", "内容", contentId)),
                enumOf(ContentStatus.class, requireColumn(row.get(STATE), "state", "内容", contentId),
                        "state", contentId),
                review,
                requireColumn(row.get(REVISION), "revision", "内容", contentId),
                Boolean.TRUE.equals(row.get(PINNED)),
                Boolean.TRUE.equals(row.get(COLLAPSED)),
                requireInstant(row.get(CREATED_AT), "created_at", "内容", contentId),
                requireInstant(row.get(UPDATED_AT), "updated_at", "内容", contentId),
                instant(row.get(PUBLISHED_AT)),
                instant(row.get(SUBMITTED_AT)),
                instant(row.get(DELETED_AT)),
                id(row.get(DELETED_BY)),
                requireColumn(row.get(VERSION), "version", "内容", contentId),
                instant(row.get(SCHEDULED_AT)),
                instant(row.get(PUBLISH_AT)),
                pollOptions,
                id(row.get(THREAD_ROOT_ID)),
                instant(row.get(REVIEW_DUE_AT)),
                row.get(MACHINE_DECISION) == null ? null
                        : enumOf(com.feige.v2.content.domain.MachineDecision.class,
                                row.get(MACHINE_DECISION), "machine_decision", contentId),
                instant(row.get(MACHINE_SCANNED_AT)),
                row.get(MACHINE_REASON),
                instant(row.get(FEATURED_AT)));
    }

    private MediaRef toMediaRef(Record row) {
        PublicId contentId = id(row.get(MEDIA_LINK_CONTENT));
        PublicId mediaId = requireColumn(id(row.get(MEDIA_LINK_MEDIA)), "media_id", "内容媒体", contentId);
        MediaRef.Kind kind = enumOf(MediaRef.Kind.class,
                requireColumn(row.get(MEDIA_LINK_KIND), "media_kind", "内容媒体", mediaId),
                "media_kind", mediaId);
        Long sizeBytes = requireColumn(row.get(MEDIA_LINK_SIZE), "size_bytes", "内容媒体", mediaId);
        Integer duration = row.get(MEDIA_LINK_DURATION);
        if ((kind == MediaRef.Kind.VIDEO || kind == MediaRef.Kind.AUDIO) && duration == null) {
            throw ErrorCode.INTERNAL_ERROR.of("内容媒体 " + mediaId + " 的 duration_seconds 列为 NULL，"
                    + "无法满足音视频必须声明时长的聚合不变量");
        }
        return new MediaRef(new MediaRef.PublicMediaId(mediaId.value()), kind, sizeBytes, duration);
    }

    private static MediaRef.PublicMediaId toMediaId(MediaRef media, PublicId contentId) {
        String value = media.mediaId().value();
        if (value.length() > MEDIA_ID_MAX_WIDTH) {
            throw ErrorCode.VALIDATION_FAILED.of("内容 " + contentId + " 的媒体引用超过可存储长度");
        }
        try {
            UUID.fromString(value);
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("内容 " + contentId
                    + " 携带了非 UUID 的媒体引用，无法落入 BINARY(16) 的 content_media.media_id: " + value);
        }
        return media.mediaId();
    }

    // ---------------------------------------------------------------- 密文与 AAD

    /** 密文与行的对应关系只能由这一处定义：密文搬到别的行就解不开。 */
    static String bodyAad(PublicId contentId) {
        return "content:" + contentId.value() + ":body";
    }

    static String repostNoteAad(PublicId contentId) {
        return "content:" + contentId.value() + ":repost_note";
    }

    static String lostFoundAad(PublicId contentId) {
        return "content:" + contentId.value() + ":lost_found";
    }

    byte[] sealBody(ContentRecord record) {
        return cipher.encrypt(requireColumn(record.body(), "body", "内容", record.id()),
                bodyAad(record.id()));
    }

    String openBody(PublicId contentId, byte[] ciphertext) {
        return cipher.decryptToText(ciphertext, bodyAad(contentId));
    }

    byte[] sealRepostNote(ContentRecord record) {
        return record.repostNote() == null ? null
                : cipher.encrypt(record.repostNote(), repostNoteAad(record.id()));
    }

    String openRepostNote(PublicId contentId, byte[] ciphertext) {
        return cipher.decryptToText(ciphertext, repostNoteAad(contentId));
    }

    byte[] sealLostFound(ContentRecord record) {
        return record.lostAndFound() == null ? null
                : cipher.encrypt(LostFoundJson.write(record.lostAndFound()), lostFoundAad(record.id()));
    }

    LostAndFoundInfo openLostFound(PublicId contentId, byte[] ciphertext) {
        return LostFoundJson.read(cipher.decryptToText(ciphertext, lostFoundAad(contentId)), contentId);
    }
}
