package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static com.feige.v2.infrastructure.db.social.SocialValues.duplicateKeyDetail;
import static com.feige.v2.infrastructure.db.social.SocialValues.id;
import static com.feige.v2.infrastructure.db.social.SocialValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireColumn;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireFreshVersion;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireInstant;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.social.SocialValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.Conversation;
import com.feige.v2.social.domain.ConversationListScope;
import com.feige.v2.social.port.ConversationRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code conversation}（V1）的 jOOQ 仓储。
 *
 * <p>参与者对按 (小 UUID, 大 UUID) 规范化后写入 {@code (participant_a, participant_b)}，
 * 因此 {@code uk_conversation_pair} 恰好挡住同一对用户的重复会话；findBetween 只需查一个方向。
 *
 * <p>聚合的三个内存态在 V1 表中没有列，刻意不持久化（已登记进端口/表不匹配清单）：
 * <ul>
 *   <li>{@code lastReadAt} 已读位点：真源是 {@code direct_message.read_at}，存第二份必然漂移；</li>
 *   <li>{@code routes} 路由令牌：属于 {@code RealtimeDeliveryPort} 的会话注册表，不是会话聚合的存储事实；</li>
 *   <li>{@code undelivered} 离线计数：由 {@code direct_message.delivered_at IS NULL} 派生。</li>
 * </ul>
 * {@code last_message_id} 同理无聚合字段，UPDATE 不碰它（避免覆盖出"没有消息的位点"）。
 */
public final class JooqConversationRepository implements ConversationRepository {

    private static final Table<?> CONVERSATION = table(name("conversation"));

    private static final Field<byte[]> ID = field(name("conversation", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("conversation", "tenant_id"), Long.class);
    private static final Field<byte[]> PARTICIPANT_A = field(name("conversation", "participant_a"), byte[].class);
    private static final Field<byte[]> PARTICIPANT_B = field(name("conversation", "participant_b"), byte[].class);
    private static final Field<LocalDateTime> LAST_MESSAGE_AT =
            field(name("conversation", "last_message_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("conversation", "created_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("conversation", "version"), Long.class);
    /** 陌生消息请求态三列（V65）。 */
    private static final Field<Boolean> PENDING_REQUEST =
            field(name("conversation", "pending_request"), Boolean.class);
    private static final Field<Boolean> REQUEST_HIDDEN =
            field(name("conversation", "request_hidden"), Boolean.class);
    private static final Field<byte[]> OPENER_ID = field(name("conversation", "opener_id"), byte[].class);
    private static final Field<byte[]> LISTING_ID = field(name("conversation", "listing_id"), byte[].class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, PARTICIPANT_A, PARTICIPANT_B, LAST_MESSAGE_AT,
            CREATED_AT, VERSION, PENDING_REQUEST, REQUEST_HIDDEN, OPENER_ID, LISTING_ID};

    private final DSLContext dsl;

    public JooqConversationRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public void insert(Conversation conversation) {
        Objects.requireNonNull(conversation, "conversation");
        requireFreshVersion(conversation.lockVersion(), "会话", conversation.id());
        byte[] first = canonicalFirst(conversation);
        byte[] second = canonicalSecond(conversation);
        try {
            dsl.insertInto(CONVERSATION)
                    .set(ID, bytes(conversation.id()))
                    .set(TENANT_ID, conversation.tenantId())
                    .set(PARTICIPANT_A, first)
                    .set(PARTICIPANT_B, second)
                    .set(LAST_MESSAGE_AT, utc(conversation.lastMessageAt()))
                    .set(CREATED_AT, utc(conversation.createdAt()))
                    .set(VERSION, conversation.lockVersion())
                    .set(PENDING_REQUEST, conversation.pendingRequest())
                    .set(REQUEST_HIDDEN, conversation.requestHidden())
                    .set(OPENER_ID, conversation.openerId() == null ? null : bytes(conversation.openerId()))
                    .set(LISTING_ID, conversation.listingId() == null ? null : bytes(conversation.listingId()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 命中 uk_conversation_pair：同一对用户已有会话，按端口契约由 findBetween 找回，冲突必须可见。
            throw ErrorCode.CONFLICT.of("会话 " + conversation.id() + " 已存在（participant 对唯一键冲突）："
                    + duplicateKeyDetail(ex));
        }
    }

    @Override
    public void update(Conversation conversation, long expectedLockVersion) {
        Objects.requireNonNull(conversation, "conversation");
        requireNextVersion(conversation.lockVersion(), expectedLockVersion + 1, "会话", conversation.id());
        int affected = dsl.update(CONVERSATION)
                .set(LAST_MESSAGE_AT, utc(conversation.lastMessageAt()))
                .set(PENDING_REQUEST, conversation.pendingRequest())
                .set(REQUEST_HIDDEN, conversation.requestHidden())
                .set(VERSION, expectedLockVersion + 1)
                .where(ID.eq(bytes(conversation.id())))
                .and(VERSION.eq(expectedLockVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("会话 " + conversation.id()
                    + " 乐观锁冲突：期望 version=" + expectedLockVersion);
        }
    }

    /**
     * 单调推进位点（B2）：{@code CASE WHEN 无位点或更旧 THEN ? ELSE 原值 END}——
     * 并发发送后提交者不会把位点拉回，也不产生 CAS 冲突；NULL 位点（新会话）一次写齐。
     */
    @Override
    public void touchLastMessageAt(PublicId conversationId, java.time.Instant lastMessageAt) {
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(lastMessageAt, "lastMessageAt");
        LocalDateTime candidate = utc(lastMessageAt);
        dsl.update(CONVERSATION)
                .set(LAST_MESSAGE_AT, org.jooq.impl.DSL.when(LAST_MESSAGE_AT.isNull().or(LAST_MESSAGE_AT.lt(candidate)),
                                candidate)
                        .otherwise(LAST_MESSAGE_AT))
                .where(ID.eq(bytes(conversationId)))
                .execute();
    }

    @Override
    public Optional<Conversation> findById(PublicId conversationId) {
        Objects.requireNonNull(conversationId, "conversationId");
        return fetchOne(ID.eq(bytes(conversationId)));
    }

    @Override
    public Optional<Conversation> findBetween(PublicId first, PublicId second, long tenantId) {
        return findBetween(first, second, tenantId, false);
    }

    @Override
    public Optional<Conversation> findBetween(PublicId first, PublicId second, long tenantId, PublicId listingId) {
        Objects.requireNonNull(listingId, "listingId");
        return findBetween(first, second, tenantId, false, listingId);
    }

    @Override
    public Optional<Conversation> findBetweenForUpdate(PublicId first, PublicId second, long tenantId) {
        // 行锁收口两处竞态（端口契约见 ConversationRepository#findBetweenForUpdate）：
        // 请求态 3 条闸的 COUNT-then-INSERT 与并发首开的 get-or-create。锁读必须发生在
        // 发送事务内——openInTx 全程在 UnitOfWork.inTransaction 里，锁到提交才释放。
        return findBetween(first, second, tenantId, true);
    }

    @Override
    public Optional<Conversation> findBetweenForUpdate(PublicId first, PublicId second, long tenantId,
                                                       PublicId listingId) {
        return findBetween(first, second, tenantId, true, listingId);
    }

    private Optional<Conversation> findBetween(PublicId first, PublicId second, long tenantId, boolean forUpdate) {
        return findBetween(first, second, tenantId, forUpdate, null);
    }

    private Optional<Conversation> findBetween(PublicId first, PublicId second, long tenantId,
                                               boolean forUpdate, PublicId listingId) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        byte[] left = UuidBytes.toBytes(first.uuid());
        byte[] right = UuidBytes.toBytes(second.uuid());
        // 写入已按 (小, 大) 规范化；OR 另一个方向是防御历史/外部写入的行。
        Condition pair = PARTICIPANT_A.eq(left).and(PARTICIPANT_B.eq(right))
                .or(PARTICIPANT_A.eq(right).and(PARTICIPANT_B.eq(left)));
        Condition condition = TENANT_ID.eq(tenantId).and(pair)
                .and(listingId == null ? LISTING_ID.isNull() : LISTING_ID.eq(bytes(listingId)));
        if (!forUpdate) {
            return fetchOne(condition);
        }
        return dsl.select(COLUMNS).from(CONVERSATION).where(condition).limit(1)
                .forUpdate()
                .fetch(JooqConversationRepository::map).stream().findFirst();
    }

    @Override
    public CursorPage<Conversation> pageOf(PublicId participantId, long tenantId, ConversationListScope scope,
                                           java.util.Set<PublicId> peersRestrictedByViewer,
                                           String cursor, int limit, String query) {
        Objects.requireNonNull(participantId, "participantId");
        // 限制过滤（V68）：我限制了对方 → 与 TA 的会话不进收件箱、落请求视角。
        // 关系事实单源在限制仓储（调用方传集合），这里只做集合过滤——不复制关系、不查第二张表。
        java.util.Set<byte[]> restrictedBytes = peersRestrictedByViewer == null ? java.util.Set.of()
                : peersRestrictedByViewer.stream().map(SocialValues::bytes).collect(java.util.stream.Collectors.toSet());
        int bounded = Math.max(1, limit);
        // 双侧分支（V105 索引配套，IM 打磨 2026-10-24 P2-9）：(participant_x, tenant_id, id) 各自
        // 有序扫，消掉 OR 谓词下 participant_b 侧的全表扫；三视角过滤语义与单查询版逐字一致。
        // R-5：C 端列表按<b>活跃序</b>（last_message_at 降序、无消息垫底、同为 id 序）——
        // 用户心智是"最近聊过的在最上面"，创建序会让被新消息激活的老会话沉底。
        java.util.List<Conversation> fetched = unionOfParticipantSides(tenantId, participantId, scope,
                restrictedBytes, cursor, bounded + 1, true, blankToNull(query));
        return SocialValues.pageOf(fetched, bounded, JooqConversationRepository::activityCursorOf);
    }

    @Override
    public CursorPage<Conversation> adminPageOfParticipant(long tenantId, PublicId accountId, String cursor,
                                                           int limit) {
        // 治理视角（2026-10-24）：该用户参与的<b>全部</b>会话——不套用 C 端三视角的隐藏/请求过滤
        // （INBOX 会漏掉"接收方已隐藏的请求会话"，而那正是客诉取证最需要的一类）。
        // 租户谓词在这里强制，调用方无法绕过。排序保持 id 序（取证按建档序浏览，游标口径不变）。
        Objects.requireNonNull(accountId, "accountId");
        int bounded = Math.max(1, limit);
        java.util.List<Conversation> fetched = unionOfParticipantSides(tenantId, accountId, null,
                java.util.Set.of(), cursor, bounded + 1, false, null);
        return SocialValues.pageOf(fetched, bounded, conversation -> conversation.id().value());
    }

    /** 活跃序游标：{@code <epochMicros>:<uuid>}（last_message_at 为 NULL 记 0，垫底语义）。
     * 位点是<b>完整微秒</b>——DATETIME(6) 行内精度到微秒，毫秒截断会让同毫秒的更晚行在翻页时被跳过。 */
    private static String activityCursorOf(Conversation conversation) {
        long micros = 0L;
        if (conversation.lastMessageAt() != null) {
            java.time.Instant at = conversation.lastMessageAt();
            micros = at.getEpochSecond() * 1_000_000L + at.getNano() / 1_000L;
        }
        return micros + ":" + conversation.id().value();
    }

    /** 活跃序比较器：last_message_at 降序（NULL 垫底）、同刻按 id 降序（与分支 ORDER BY 逐字一致）。 */
    private static int activityCompare(Conversation left, Conversation right) {
        java.time.Instant a = left.lastMessageAt();
        java.time.Instant b = right.lastMessageAt();
        if (a == null && b != null) return 1;
        if (a != null && b == null) return -1;
        if (a != null && b != null) {
            int byTime = b.compareTo(a);
            if (byTime != 0) return byTime;
        }
        return PublicId.compare(right.id(), left.id());
    }

    /**
     * 会话列表的双侧分支（{@code scope == null} = 治理视角，不过滤）：两个分支各绑定一条
     * {@code (participant_x, tenant_id, id)} 索引做有序扫，内存归并后截页。
     * 同一用户不可能同时是 a 与 b（openInTx 拒绝自己给自己开会话），分支间不会出重行。
     * {@code byActivity}：C 端活跃序（last_message_at 复合游标）；治理视角 id 序（id 游标）。
     */
    private java.util.List<Conversation> unionOfParticipantSides(long tenantId, PublicId participantId,
                                                                 ConversationListScope scope,
                                                                 java.util.Set<byte[]> restrictedBytes,
                                                                 String cursor, int fetchLimit,
                                                                 boolean byActivity, String query) {
        byte[] participant = bytes(participantId);
        org.jooq.Select<org.jooq.Record> asSideA =
                participantSideBranch(tenantId, PARTICIPANT_A.eq(participant), PARTICIPANT_B, scope,
                        restrictedBytes, participant, cursor, fetchLimit, byActivity, query);
        org.jooq.Select<org.jooq.Record> asSideB =
                participantSideBranch(tenantId, PARTICIPANT_B.eq(participant), PARTICIPANT_A, scope,
                        restrictedBytes, participant, cursor, fetchLimit, byActivity, query);
        // 当前 jOOQ 版本的 Select（limit 之后的类型）不再暴露 orderBy，UNION 后 SQL 归并不可写；
        // 两侧各 ≤fetchLimit 行，内存按各自的排序键归并后截页，结果与单查询等价。
        // （fetch(mapper) 在该版本的重载解析歧义，显式 stream 映射同义。）
        java.util.List<Conversation> merged = new java.util.ArrayList<>(asSideA.fetch().stream()
                .map(JooqConversationRepository::map).toList());
        merged.addAll(asSideB.fetch().stream().map(JooqConversationRepository::map).toList());
        if (byActivity) {
            merged.sort(JooqConversationRepository::activityCompare);
        } else {
            merged.sort((left, right) -> PublicId.compare(right.id(), left.id()));
        }
        return merged.stream()
                .limit(fetchLimit)
                .toList();
    }

    /**
     * 单侧分支的谓词（V65 请求态三列 + V68 限制集），peer 固定为本分支的另一参与列——
     * 单查询版需要的 CASE(peerOfViewer) 在分支形态下天然消失。
     * 活跃序 keyset：cursor 是 {@code <epochMicros>:<uuid>}（{@link #activityCursorOf}），
     * epochMicros=0 表示游标行无位点（NULL 垫底区间内继续按 id 回走）。
     */
    private org.jooq.Select<org.jooq.Record> participantSideBranch(long tenantId, Condition sideCondition,
                                                                   Field<byte[]> peerColumn,
                                                                   ConversationListScope scope,
                                                                   java.util.Set<byte[]> restrictedBytes,
                                                                   byte[] participant, String cursor,
                                                                   int fetchLimit, boolean byActivity,
                                                                   String query) {
        Condition condition = TENANT_ID.eq(tenantId).and(sideCondition);
        // 服务端会话搜索（R-6b）：peer 的 display_name 包含匹配（不区分大小写）——
        // 本分支的 peer 列即对方的 account.id，JOIN 后走 account 的 display_name；
        // LIKE 通配符转义后整串包含，前端自担 trim。
        if (query != null && !query.isBlank()) {
            org.jooq.Table<?> peerAccount = table(name("account")).as("peer_account");
            String escaped = query.strip()
                    .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            condition = condition
                    .and(peerColumn.eq(field(name("peer_account", "id"), byte[].class)))
                    .and(org.jooq.impl.DSL.lower(field(name("peer_account", "display_name"), String.class))
                            .like("%" + escaped.toLowerCase(java.util.Locale.ROOT) + "%", '\\'));
        }
        // 请求态过滤（V65 列；存量行 opener_id NULL 恒视为普通会话，只出现在 INBOX）：
        // INBOX 排除"被我隐藏的请求"（隐藏只影响接收方视图，发起方始终可见自己的请求会话）。
        if (scope == ConversationListScope.INBOX) {
            condition = condition.and(PENDING_REQUEST.ne(true)
                    .or(REQUEST_HIDDEN.ne(true))
                    .or(OPENER_ID.eq(participant)));
            if (!restrictedBytes.isEmpty()) {
                condition = condition.and(peerColumn.notIn(restrictedBytes));
            }
        } else if (scope == ConversationListScope.REQUESTS || scope == ConversationListScope.HIDDEN) {
            Condition pendingRequestView = PENDING_REQUEST.eq(true)
                    .and(OPENER_ID.isNotNull().and(OPENER_ID.ne(participant)))
                    .and(scope == ConversationListScope.HIDDEN
                            ? REQUEST_HIDDEN.eq(true)
                            : REQUEST_HIDDEN.ne(true));
            // 请求视角并入被限制方（V68）：不受 pending/opener/hidden 约束，解除限制即消失
            if (scope == ConversationListScope.REQUESTS && !restrictedBytes.isEmpty()) {
                pendingRequestView = pendingRequestView.or(peerColumn.in(restrictedBytes));
            }
            condition = condition.and(pendingRequestView);
        }
        if (cursor != null && !cursor.isBlank()) {
            condition = condition.and(byActivity
                    ? activityKeyset(cursor)
                    : ID.lt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        }
        if (!byActivity) {
            return dsl.select(COLUMNS).from(CONVERSATION)
                    .where(condition)
                    .orderBy(ID.desc())
                    .limit(fetchLimit);
        }
        // MySQL 中 NULL 视为最小值：DESC 排序时无位点会话天然垫底，与比较器逐字一致
        return dsl.select(COLUMNS).from(CONVERSATION)
                .where(condition)
                .orderBy(LAST_MESSAGE_AT.desc(), ID.desc())
                .limit(fetchLimit);
    }

    /** 活跃序 keyset 谓词：{@code (位点, id) 严格落后于游标}；NULL 位点走独立的垫底分支。 */
    private Condition activityKeyset(String cursor) {
        int separator = cursor.indexOf(':');
        if (separator <= 0 || separator >= cursor.length() - 1) {
            throw ErrorCode.VALIDATION_FAILED.of("会话游标格式非法（应为 <epochMicros>:<uuid>）");
        }
        long micros;
        try {
            micros = Long.parseLong(cursor.substring(0, separator));
        } catch (NumberFormatException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("会话游标位点非法: " + cursor);
        }
        byte[] cursorId = UuidBytes.toBytes(PublicId.parse(cursor.substring(separator + 1)).uuid());
        if (micros <= 0L) {
            // 游标行本身无位点：垫底区间内继续按 id 回走
            return LAST_MESSAGE_AT.isNull().and(ID.lt(cursorId));
        }
        LocalDateTime cursorTs = java.time.Instant.ofEpochSecond(micros / 1_000_000L, (micros % 1_000_000L) * 1_000L)
                .atZone(java.time.ZoneOffset.UTC).toLocalDateTime();
        return LAST_MESSAGE_AT.isNotNull()
                .and(LAST_MESSAGE_AT.lt(cursorTs).or(LAST_MESSAGE_AT.eq(cursorTs).and(ID.lt(cursorId))));
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }

    private Optional<Conversation> fetchOne(Condition condition) {
        return dsl.select(COLUMNS).from(CONVERSATION).where(condition).limit(1)
                .fetch(JooqConversationRepository::map).stream().findFirst();
    }

    static Conversation map(Record row) {
        PublicId conversationId = requireColumn(id(row.get(ID)), "id", "会话", null);
        return Conversation.restore(conversationId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "会话", conversationId),
                requireColumn(id(row.get(PARTICIPANT_A)), "participant_a", "会话", conversationId),
                requireColumn(id(row.get(PARTICIPANT_B)), "participant_b", "会话", conversationId),
                requireInstant(row.get(CREATED_AT), "created_at", "会话", conversationId),
                SocialValues.instant(row.get(LAST_MESSAGE_AT)),
                // 表无 updated_at 列：以 created_at 还原。
                requireInstant(row.get(CREATED_AT), "created_at", "会话", conversationId),
                requireColumn(row.get(VERSION), "version", "会话", conversationId),
                Boolean.TRUE.equals(row.get(PENDING_REQUEST)),
                Boolean.TRUE.equals(row.get(REQUEST_HIDDEN)),
                row.get(OPENER_ID) == null ? null : id(row.get(OPENER_ID)),
                row.get(LISTING_ID) == null ? null : id(row.get(LISTING_ID)));
    }

    private static byte[] canonicalFirst(Conversation conversation) {
        return PublicId.compare(conversation.firstParticipant(), conversation.secondParticipant()) < 0
                ? bytes(conversation.firstParticipant())
                : bytes(conversation.secondParticipant());
    }

    private static byte[] canonicalSecond(Conversation conversation) {
        return PublicId.compare(conversation.firstParticipant(), conversation.secondParticipant()) < 0
                ? bytes(conversation.secondParticipant())
                : bytes(conversation.firstParticipant());
    }
}
