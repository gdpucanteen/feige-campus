package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.duplicateKeyDetail;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.row;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.ai.AiCitation;
import com.feige.v2.platform.ai.AiConversation;
import com.feige.v2.platform.ai.AiMessage;
import com.feige.v2.platform.ai.AiUsageRecord;
import com.feige.v2.platform.port.AiRecordStore;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code ai_conversation / ai_message / ai_rag_citation / ai_usage_record} 四表 jOOQ 仓储（V7+V17）。
 *
 * <p>端口契约的关键落点：
 * <ul>
 *   <li><b>计量事实幂等</b>：{@code uk_ai_usage_event (business_event_id)} 的显式 1062 →
 *       {@link #insertUsage} 抛 CONFLICT（同一回合两条计量事实是调用方 bug；重放应先走
 *       {@link #usageByBusinessEventId} 判重再决定插入或复用）；</li>
 *   <li><b>回补状态迁移是 version CAS</b>（V17 补列）：{@code WHERE id=? AND version=?} 查影响行数，
 *       重放两次失败天然只有一次生效；</li>
 *   <li><b>消息/引用密文</b>（AAD 绑 {@code ai_message:&lt;id&gt;:content} /
 *       {@code ai_rag_citation:&lt;id&gt;:excerpt}）；引用 {@code policy_version} 非空随行固化。</li>
 * </ul>
 */
public final class JooqAiRecordStore implements AiRecordStore {

    private static final Table<?> CONVERSATION = table(name("ai_conversation"));
    private static final Table<?> MESSAGE = table(name("ai_message"));
    private static final Table<?> CITATION = table(name("ai_rag_citation"));
    private static final Table<?> USAGE = table(name("ai_usage_record"));

    private static final Field<byte[]> C_ID = field(name("id"), byte[].class);
    private static final Field<Long> C_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> C_ACCOUNT = field(name("account_id"), byte[].class);
    private static final Field<String> C_TITLE = field(name("title"), String.class);
    private static final Field<Boolean> C_SCHOOL_CONTEXT = field(name("school_context"), Boolean.class);
    private static final Field<String> C_STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> C_CREATED = field(name("created_at"), LocalDateTime.class);
    private static final Field<Long> C_VERSION = field(name("version"), Long.class);
    // V24: 会话场景与上下文绑定
    private static final Field<String> C_SCENE = field(name("scene"), String.class);
    private static final Field<String> C_CTX_TYPE = field(name("context_target_type"), String.class);
    private static final Field<byte[]> C_CTX_ID = field(name("context_target_id"), byte[].class);

    private static final Field<byte[]> M_ID = field(name("id"), byte[].class);
    private static final Field<Long> M_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> M_CONVERSATION = field(name("conversation_id"), byte[].class);
    private static final Field<String> M_ROLE = field(name("role"), String.class);
    private static final Field<byte[]> M_CONTENT = field(name("content_ciphertext"), byte[].class);
    private static final Field<byte[]> M_USAGE_RECORD = field(name("usage_record_id"), byte[].class);
    private static final Field<LocalDateTime> M_CREATED = field(name("created_at"), LocalDateTime.class);

    private static final Field<byte[]> Q_ID = field(name("id"), byte[].class);
    private static final Field<Long> Q_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> Q_MESSAGE = field(name("message_id"), byte[].class);
    private static final Field<byte[]> Q_CONTENT = field(name("content_id"), byte[].class);
    private static final Field<Long> Q_POLICY_VERSION = field(name("policy_version"), Long.class);
    private static final Field<byte[]> Q_EXCERPT = field(name("excerpt_ciphertext"), byte[].class);
    private static final Field<LocalDateTime> Q_CREATED = field(name("created_at"), LocalDateTime.class);

    private static final Field<byte[]> U_ID = field(name("id"), byte[].class);
    private static final Field<Long> U_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> U_ACCOUNT = field(name("account_id"), byte[].class);
    private static final Field<String> U_PROVIDER = field(name("provider"), String.class);
    private static final Field<String> U_MODEL = field(name("model"), String.class);
    private static final Field<Integer> U_PROMPT = field(name("prompt_tokens"), Integer.class);
    private static final Field<Integer> U_COMPLETION = field(name("completion_tokens"), Integer.class);
    private static final Field<Long> U_CHARGED = field(name("charged_minor"), Long.class);
    private static final Field<String> U_CURRENCY = field(name("currency"), String.class);
    private static final Field<String> U_STATE = field(name("state"), String.class);
    private static final Field<String> U_BUSINESS_EVENT = field(name("business_event_id"), String.class);
    private static final Field<String> U_FAILURE = field(name("failure_reason"), String.class);
    private static final Field<LocalDateTime> U_CREATED = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> U_ACTIVITY = field(name("last_activity_at"), LocalDateTime.class);
    private static final Field<Long> U_VERSION = field(name("version"), Long.class);
    // V24: 用量归属会话
    private static final Field<byte[]> U_CONVERSATION = field(name("conversation_id"), byte[].class);
    // V24: 用量关联的消息（updateUsage CAS 写路径引用；W5 补声明的缺失行）
    private static final Field<byte[]> U_MESSAGE = field(name("message_id"), byte[].class);
    private static final Field<byte[]> U_WALLET = field(name("wallet_account_id"), byte[].class);
    private static final Field<String> U_REQUEST_FINGERPRINT = field(name("request_fingerprint"), String.class);

    private static final Field<?>[] CONVERSATION_COLUMNS = {C_ID, C_TENANT, C_ACCOUNT, C_TITLE,
            C_SCHOOL_CONTEXT, C_STATE, C_CREATED, C_VERSION, C_SCENE, C_CTX_TYPE, C_CTX_ID};
    private static final Field<?>[] MESSAGE_COLUMNS = {M_ID, M_TENANT, M_CONVERSATION, M_ROLE, M_CONTENT,
            M_USAGE_RECORD, M_CREATED};
    private static final Field<?>[] CITATION_COLUMNS = {Q_ID, Q_TENANT, Q_MESSAGE, Q_CONTENT,
            Q_POLICY_VERSION, Q_EXCERPT, Q_CREATED};
    private static final Field<?>[] USAGE_COLUMNS = {U_ID, U_TENANT, U_ACCOUNT, U_PROVIDER, U_MODEL,
            U_PROMPT, U_COMPLETION, U_CHARGED, U_CURRENCY, U_STATE, U_BUSINESS_EVENT, U_FAILURE,
            U_CREATED, U_ACTIVITY, U_VERSION, U_CONVERSATION, U_MESSAGE, U_WALLET, U_REQUEST_FINGERPRINT};

    private static final String UK_AI_USAGE_EVENT = "uk_ai_usage_event";
    private static final int FAILURE_REASON_MAX = 512;

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqAiRecordStore(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    // ------------------------------------------------------------ conversation

    @Override
    public Optional<AiConversation> conversation(PublicId conversationId) {
        return dsl.select(CONVERSATION_COLUMNS)
                .from(CONVERSATION)
                .where(C_ID.eq(bytes(conversationId)))
                .limit(1)
                .fetch(this::mapConversation)
                .stream()
                .findFirst();
    }

    @Override
    public boolean insertConversation(AiConversation conversation) {
        Objects.requireNonNull(conversation, "conversation");
        try {
            dsl.insertInto(CONVERSATION)
                    .set(C_ID, bytes(conversation.id()))
                    .set(C_TENANT, conversation.tenantId())
                    .set(C_ACCOUNT, bytes(conversation.accountId()))
                    .set(C_TITLE, conversation.title())
                    .set(C_SCHOOL_CONTEXT, conversation.schoolContext())
                    .set(C_STATE, conversation.state())
                    .set(C_CREATED, utc(conversation.createdAt()))
                    .set(C_VERSION, conversation.version())
                    .set(C_SCENE, conversation.scene())
                    .set(C_CTX_TYPE, conversation.contextTargetType())
                    .set(C_CTX_ID, bytes(conversation.contextTargetId()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            throw ErrorCode.CONFLICT.of("AI 会话 id 冲突: " + duplicateKeyDetail(ex));
        }
        return true;
    }

    // ------------------------------------------------------------ usage record

    @Override
    public boolean insertUsage(AiUsageRecord record) {
        Objects.requireNonNull(record, "record");
        try {
            usageInsert(record).execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // uk_ai_usage_event：一个回合只允许一条计量事实，重放必须先 usageByBusinessEventId 判重
            throw ErrorCode.CONFLICT.of("AI 计量事实重复（business_event_id 已存在）: "
                    + duplicateKeyDetail(ex));
        }
        return true;
    }

    @Override
    public Optional<AiUsageRecord> usage(PublicId usageId) {
        return dsl.select(USAGE_COLUMNS)
                .from(USAGE)
                .where(U_ID.eq(bytes(usageId)))
                .limit(1)
                .fetch(this::mapUsage)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<AiUsageRecord> usageByBusinessEventId(String businessEventId) {
        Objects.requireNonNull(businessEventId, "businessEventId");
        return dsl.select(USAGE_COLUMNS)
                .from(USAGE)
                .where(U_BUSINESS_EVENT.eq(businessEventId))
                .limit(1)
                .fetch(this::mapUsage)
                .stream()
                .findFirst();
    }

    @Override
    public boolean updateUsage(AiUsageRecord record, long expectedVersion) {
        Objects.requireNonNull(record, "record");
        requireNextVersion(record.version(), expectedVersion + 1, "AiUsageRecord", record.id());
        // 回补状态迁移的 CAS：重放两次失败只有一次生效，二次回补天然不可能
        return dsl.update(USAGE)
                .set(U_STATE, record.state())
                .set(U_CHARGED, record.chargedMinor())
                .set(U_PROMPT, record.promptTokens())
                .set(U_COMPLETION, record.completionTokens())
                .set(U_FAILURE, record.failureReason() == null ? null
                        : PlatformValues.truncate(record.failureReason(), FAILURE_REASON_MAX))
                .set(U_MESSAGE, bytes(record.messageId()))
                .set(U_ACTIVITY, utc(record.lastActivityAt()))
                .set(U_VERSION, record.version())
                .where(U_ID.eq(bytes(record.id())))
                .and(U_TENANT.eq(record.tenantId()))
                .and(U_VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    // ------------------------------------------------------------ message / citation

    @Override
    public void appendMessage(AiMessage message) {
        Objects.requireNonNull(message, "message");
        try {
            dsl.insertInto(MESSAGE)
                    .set(M_ID, bytes(message.id()))
                    .set(M_TENANT, message.tenantId())
                    .set(M_CONVERSATION, bytes(message.conversationId()))
                    .set(M_ROLE, message.role())
                    .set(M_CONTENT, cipher.encrypt(message.content(), contentAad(message.id())))
                    .set(M_USAGE_RECORD, bytes(message.usageRecordId()))
                    .set(M_CREATED, utc(requireColumn(message.createdAt(), "created_at",
                            "AiMessage", message.id())))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // uk_ai_message_usage_record arbitrates concurrent completion of one charged usage.
            // The application layer then reads the canonical assistant row and retries the link CAS.
            throw ErrorCode.CONFLICT.of("AI assistant message duplicate: " + duplicateKeyDetail(ex));
        }
    }

    @Override
    public Optional<AiMessage> messageByUsageRecordId(PublicId usageRecordId) {
        Objects.requireNonNull(usageRecordId, "usageRecordId");
        return dsl.select(MESSAGE_COLUMNS)
                .from(MESSAGE)
                .where(M_USAGE_RECORD.eq(bytes(usageRecordId)))
                .and(M_ROLE.eq(AiMessage.ROLE_ASSISTANT))
                .orderBy(M_CREATED.asc(), M_ID.asc())
                .limit(1)
                .fetch(this::mapMessage)
                .stream()
                .findFirst();
    }

    @Override
    public List<AiMessage> messagesOf(PublicId conversationId, int limit) {
        return dsl.select(MESSAGE_COLUMNS)
                .from(MESSAGE)
                .where(M_CONVERSATION.eq(bytes(conversationId)))
                .orderBy(M_CREATED)
                .limit(limit)
                .fetch(this::mapMessage);
    }

    @Override
    public boolean appendCitation(AiCitation citation) {
        Objects.requireNonNull(citation, "citation");
        try {
            dsl.insertInto(CITATION)
                    .set(Q_ID, bytes(citation.id()))
                    .set(Q_TENANT, citation.tenantId())
                    .set(Q_MESSAGE, bytes(citation.messageId()))
                    .set(Q_CONTENT, bytes(citation.contentId()))
                    .set(Q_POLICY_VERSION, citation.policyVersion())
                    .set(Q_EXCERPT, cipher.encrypt(citation.excerpt(), excerptAad(citation.id())))
                    .set(Q_CREATED, utc(requireColumn(citation.createdAt(), "created_at",
                            "AiCitation", citation.id())))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // "同一条 message + content 只允许一条"目前只有 PRIMARY 载体；重放按冲突拒绝
            throw ErrorCode.CONFLICT.of("AI 引用重复: " + duplicateKeyDetail(ex));
        }
        return true;
    }

    @Override
    public List<AiCitation> citationsOf(Collection<PublicId> messageIds) {
        if (messageIds == null || messageIds.isEmpty()) {
            return List.of();
        }
        return dsl.select(CITATION_COLUMNS)
                .from(CITATION)
                .where(Q_MESSAGE.in(messageIds.stream().map(PlatformValues::bytes).toList()))
                .orderBy(Q_CREATED)
                .limit(1000)
                .fetch(this::mapCitation);
    }

    // ------------------------------------------------------------ mapping

    private org.jooq.InsertSetMoreStep<?> usageInsert(AiUsageRecord record) {
        return dsl.insertInto(USAGE)
                .set(U_ID, bytes(record.id()))
                .set(U_TENANT, record.tenantId())
                .set(U_ACCOUNT, bytes(record.accountId()))
                .set(U_PROVIDER, record.provider())
                .set(U_MODEL, record.model())
                .set(U_PROMPT, record.promptTokens())
                .set(U_COMPLETION, record.completionTokens())
                .set(U_CHARGED, record.chargedMinor())
                .set(U_CURRENCY, record.currency())
                .set(U_STATE, record.state())
                .set(U_BUSINESS_EVENT, record.businessEventId())
                .set(U_FAILURE, record.failureReason() == null ? null
                        : PlatformValues.truncate(record.failureReason(), FAILURE_REASON_MAX))
                .set(U_CREATED, utc(record.createdAt()))
                .set(U_ACTIVITY, utc(record.lastActivityAt()))
                .set(U_VERSION, record.version())
                .set(U_CONVERSATION, bytes(record.conversationId()))
                .set(U_MESSAGE, bytes(record.messageId()))
                .set(U_WALLET, bytes(record.walletAccountId()))
                .set(U_REQUEST_FINGERPRINT, record.requestFingerprint());
    }

    private AiConversation mapConversation(Record row) {
        PublicId conversationId = requireColumn(id(row.get(C_ID)), "id", "AiConversation", null);
        return new AiConversation(conversationId,
                requireColumn(row.get(C_TENANT), "tenant_id", "AiConversation", conversationId),
                requireColumn(id(row.get(C_ACCOUNT)), "account_id", "AiConversation", conversationId),
                row.get(C_TITLE),
                Boolean.TRUE.equals(row.get(C_SCHOOL_CONTEXT)),
                requireColumn(row.get(C_STATE), "state", "AiConversation", conversationId),
                requireInstant(row.get(C_CREATED), "created_at", "AiConversation", conversationId),
                requireColumn(row.get(C_VERSION), "version", "AiConversation", conversationId),
                row.get(C_SCENE),
                row.get(C_CTX_TYPE),
                id(row.get(C_CTX_ID)));
    }

    private AiMessage mapMessage(Record row) {
        PublicId messageId = requireColumn(id(row.get(M_ID)), "id", "AiMessage", null);
        byte[] content = requireColumn(row.get(M_CONTENT), "content_ciphertext", "AiMessage", messageId);
        return new AiMessage(messageId,
                requireColumn(row.get(M_TENANT), "tenant_id", "AiMessage", messageId),
                requireColumn(id(row.get(M_CONVERSATION)), "conversation_id", "AiMessage", messageId),
                requireColumn(row.get(M_ROLE), "role", "AiMessage", messageId),
                new String(cipher.decrypt(content, contentAad(messageId)), StandardCharsets.UTF_8),
                id(row.get(M_USAGE_RECORD)),
                requireInstant(row.get(M_CREATED), "created_at", "AiMessage", messageId));
    }

    private AiCitation mapCitation(Record row) {
        PublicId citationId = requireColumn(id(row.get(Q_ID)), "id", "AiCitation", null);
        byte[] excerpt = row.get(Q_EXCERPT);
        return new AiCitation(citationId,
                requireColumn(row.get(Q_TENANT), "tenant_id", "AiCitation", citationId),
                requireColumn(id(row.get(Q_MESSAGE)), "message_id", "AiCitation", citationId),
                requireColumn(id(row.get(Q_CONTENT)), "content_id", "AiCitation", citationId),
                requireColumn(row.get(Q_POLICY_VERSION), "policy_version", "AiCitation", citationId),
                excerpt == null ? ""
                        : new String(cipher.decrypt(excerpt, excerptAad(citationId)), StandardCharsets.UTF_8),
                requireInstant(row.get(Q_CREATED), "created_at", "AiCitation", citationId));
    }

    private AiUsageRecord mapUsage(Record row) {
        PublicId usageId = requireColumn(id(row.get(U_ID)), "id", "AiUsageRecord", null);
        return new AiUsageRecord(usageId,
                requireColumn(row.get(U_TENANT), "tenant_id", "AiUsageRecord", usageId),
                requireColumn(id(row.get(U_ACCOUNT)), "account_id", "AiUsageRecord", usageId),
                requireColumn(row.get(U_PROVIDER), "provider", "AiUsageRecord", usageId),
                requireColumn(row.get(U_MODEL), "model", "AiUsageRecord", usageId),
                requireColumn(row.get(U_PROMPT), "prompt_tokens", "AiUsageRecord", usageId),
                requireColumn(row.get(U_COMPLETION), "completion_tokens", "AiUsageRecord", usageId),
                requireColumn(row.get(U_CHARGED), "charged_minor", "AiUsageRecord", usageId),
                requireColumn(row.get(U_CURRENCY), "currency", "AiUsageRecord", usageId),
                requireColumn(row.get(U_STATE), "state", "AiUsageRecord", usageId),
                requireColumn(row.get(U_BUSINESS_EVENT), "business_event_id", "AiUsageRecord", usageId),
                row.get(U_FAILURE),
                requireInstant(row.get(U_CREATED), "created_at", "AiUsageRecord", usageId),
                requireInstant(row.get(U_ACTIVITY), "last_activity_at", "AiUsageRecord", usageId),
                requireColumn(row.get(U_VERSION), "version", "AiUsageRecord", usageId),
                id(row.get(U_CONVERSATION)),
                id(row.get(U_MESSAGE)),
                id(row.get(U_WALLET)),
                row.get(U_REQUEST_FINGERPRINT));
    }

    /** V24: 按账号列用量（keyset 分页 + 可选会话过滤）。 */
    @Override
    public List<AiUsageRecord> usagesOfAccount(PublicId accountId, PublicId conversationId,
                                               java.time.Instant createdBefore, PublicId beforeId, int limit) {
        var condition = U_ACCOUNT.eq(bytes(accountId));
        if (conversationId != null) {
            condition = condition.and(U_CONVERSATION.eq(bytes(conversationId)));
        }
        if (createdBefore != null && beforeId != null) {
            var beforeCreated = utc(createdBefore);
            condition = condition.and(
                    row(U_CREATED, U_ID).lt(row(beforeCreated, bytes(beforeId))));
        }
        return dsl.select(USAGE_COLUMNS)
                .from(USAGE)
                .where(condition)
                .orderBy(U_CREATED.desc(), U_ID.desc())
                .limit(limit)
                .fetch(this::mapUsage);
    }

    @Override
    public List<AiUsageRecord> staleUsages(java.time.Instant cutoff, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        return dsl.select(USAGE_COLUMNS)
                .from(USAGE)
                .where(U_STATE.in(AiUsageRecord.PENDING_CHARGE, AiUsageRecord.CHARGED,
                                AiUsageRecord.REFUND_PENDING))
                .and(U_MESSAGE.isNull())
                .and(U_ACTIVITY.lt(utc(cutoff)))
                .orderBy(U_ACTIVITY.asc(), U_ID.asc())
                .limit(Math.min(limit, 1_000))
                .fetch(this::mapUsage);
    }

    /** V24: 批量取会话。 */
    @Override
    public List<AiConversation> conversationsOf(Collection<PublicId> conversationIds) {
        if (conversationIds == null || conversationIds.isEmpty()) {
            return List.of();
        }
        return dsl.select(CONVERSATION_COLUMNS)
                .from(CONVERSATION)
                .where(C_ID.in(conversationIds.stream().map(PlatformValues::bytes).toList()))
                .fetch(this::mapConversation);
    }

    private static String contentAad(PublicId id) {
        return "ai_message:" + id.value() + ":content";
    }

    private static String excerptAad(PublicId id) {
        return "ai_rag_citation:" + id.value() + ":excerpt";
    }
}
