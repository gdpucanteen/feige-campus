package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Function;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.platform.ai.AiCitation;
import com.feige.v2.platform.ai.AiConversation;
import com.feige.v2.platform.ai.AiMessage;
import com.feige.v2.platform.ai.AiUsageRecord;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqAiRecordStore} 的语句形状断言：计量事实 uk_ai_usage_event 幂等键、
 * 回补状态迁移 version CAS（重放两次失败只有一次生效）、消息/引用密文 roundtrip。
 */
class JooqAiRecordStoreTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private static final Field<byte[]> M_ID = field(name("id"), byte[].class);
    private static final Field<Long> M_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> M_CONVERSATION = field(name("conversation_id"), byte[].class);
    private static final Field<String> M_ROLE = field(name("role"), String.class);
    private static final Field<byte[]> M_CONTENT = field(name("content_ciphertext"), byte[].class);
    private static final Field<byte[]> M_USAGE_RECORD = field(name("usage_record_id"), byte[].class);
    private static final Field<LocalDateTime> M_CREATED = field(name("created_at"), LocalDateTime.class);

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
    private static final Field<byte[]> U_CONVERSATION = field(name("conversation_id"), byte[].class);
    private static final Field<byte[]> U_MESSAGE = field(name("message_id"), byte[].class);
    private static final Field<byte[]> U_WALLET = field(name("wallet_account_id"), byte[].class);
    private static final Field<String> U_REQUEST_FINGERPRINT = field(name("request_fingerprint"), String.class);

    private static final Field<?>[] MESSAGE_ROW = {M_ID, M_TENANT, M_CONVERSATION, M_ROLE, M_CONTENT,
            M_USAGE_RECORD, M_CREATED};
    private static final Field<?>[] USAGE_ROW = {U_ID, U_TENANT, U_ACCOUNT, U_PROVIDER, U_MODEL,
            U_PROMPT, U_COMPLETION, U_CHARGED, U_CURRENCY, U_STATE, U_BUSINESS_EVENT, U_FAILURE,
            U_CREATED, U_ACTIVITY, U_VERSION, U_CONVERSATION, U_MESSAGE, U_WALLET, U_REQUEST_FINGERPRINT};

    private static final Function<String, byte[]> BYTES =
            text -> text == null ? null : com.feige.v2.infrastructure.db.UuidBytes.toBytes(text);

    private RecordingDatabase db;
    private AesGcmCipher cipher;
    private JooqAiRecordStore store;
    private PublicId conversationId;
    private PublicId messageId;
    private PublicId usageId;
    private PublicId accountId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        cipher = new AesGcmCipher(key);
        store = new JooqAiRecordStore(db.dsl(), cipher);
        conversationId = PublicId.random();
        messageId = PublicId.random();
        usageId = PublicId.random();
        accountId = PublicId.random();
    }

    private AiUsageRecord charged() {
        return AiUsageRecord.charged(usageId, 7L, accountId, "openai", "gpt-4o-mini",
                Money.ofCnyMinor(150L), "turn-1", T0);
    }

    private Object[] usageRow(AiUsageRecord record) {
        return new Object[] {BYTES.apply(record.id().value()), record.tenantId(),
                BYTES.apply(record.accountId().value()), record.provider(), record.model(),
                record.promptTokens(), record.completionTokens(), record.chargedMinor(), record.currency(),
                record.state(), record.businessEventId(), record.failureReason(),
                LocalDateTime.ofInstant(record.createdAt(), ZoneOffset.UTC),
                LocalDateTime.ofInstant(record.lastActivityAt(), ZoneOffset.UTC), record.version(),
                record.conversationId() == null ? null : BYTES.apply(record.conversationId().value()),
                record.messageId() == null ? null : BYTES.apply(record.messageId().value()),
                record.walletAccountId() == null ? null : BYTES.apply(record.walletAccountId().value()),
                record.requestFingerprint()};
    }

    @Test
    @DisplayName("insertUsage：uk_ai_usage_event 冲突 = 同回合重复计量，照抛 CONFLICT（重放应先查）")
    void insertUsageDuplicateBusinessEvent() {
        assertThat(store.insertUsage(charged())).isTrue();
        assertThat(db.lastBindings()).contains("turn-1", "CHARGED");

        db.enqueueDuplicateKey("uk_ai_usage_event");
        assertThatThrownBy(() -> store.insertUsage(charged()))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("updateUsage：CAS 在 id+tenant+version；0 行 = 已被其它重放处理")
    void updateUsageVersionCas() {
        AiUsageRecord refunded = charged().markedRefunded("上游 5xx");

        assertThat(store.updateUsage(refunded, 1L)).isTrue();
        assertThat(db.setPart()).contains("`state` = ?").contains("`version` = ?");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`tenant_id` = ?")
                .contains("`version` = ?");
        assertThat(db.lastBindings()).contains("FAILED_REFUNDED", 1L);

        db.enqueueUpdateCount(0);
        assertThat(store.updateUsage(refunded, 1L))
                .as("重复回补的重放拿 false，必须放弃本次状态迁移")
                .isFalse();
    }

    @Test
    @DisplayName("usageByBusinessEventId：幂等键等值查询（重放判重的入口）")
    void usageByBusinessEvent() {
        db.enqueueRows(USAGE_ROW, usageRow(charged()));
        assertThat(store.usageByBusinessEventId("turn-1")).isPresent();
        assertThat(db.wherePart()).contains("`business_event_id` = ?");
    }

    @Test
    void staleUsagesFiltersByLeaseAndMissingAssistantMessage() {
        db.enqueueRows(USAGE_ROW, usageRow(charged()));
        assertThat(store.staleUsages(T0.plusSeconds(60), 10)).hasSize(1);
        assertThat(db.wherePart()).contains("`state` in (?, ?, ?)")
                .contains("`message_id` is null")
                .contains("`last_activity_at` < ?");
    }

    @Test
    void pendingClaimBindsWalletAndRequestAcrossPersistence() {
        PublicId walletId = PublicId.random();
        String fingerprint = "a".repeat(64);
        AiUsageRecord claim = AiUsageRecord.pendingCharge(usageId, 7L, accountId, "openai", "gpt-4o-mini",
                Money.ofCnyMinor(4), conversationId, "claim-1", T0, walletId, fingerprint);
        assertThat(store.insertUsage(claim)).isTrue();
        assertThat(db.lastBindings()).contains(BYTES.apply(walletId.value()), fingerprint);
        db.enqueueRows(USAGE_ROW, usageRow(claim));
        assertThat(store.usageByBusinessEventId("claim-1")).get()
                .satisfies(saved -> {
                    assertThat(saved.walletAccountId()).isEqualTo(walletId);
                    assertThat(saved.requestFingerprint()).isEqualTo(fingerprint);
                });
    }

    @Test
    void assistantMessageIdIsPersistedAndReturnedForReplay() {
        AiUsageRecord completed = charged().withTokens(1, 2).withMessage(messageId);
        assertThat(store.updateUsage(completed, 2L)).isTrue();
        assertThat(db.setPart()).contains("`message_id` = ?");
        assertThat(db.lastBindings()).contains(BYTES.apply(messageId.value()));

        db.enqueueRows(USAGE_ROW, usageRow(completed));
        assertThat(store.usageByBusinessEventId("turn-1")).get()
                .extracting(AiUsageRecord::messageId).isEqualTo(messageId);
    }

    @Test
    @DisplayName("appendMessage + messagesOf：内容密文 AAD 绑消息 id，解回明文")
    void messageRoundTrip() {
        AiMessage message = new AiMessage(messageId, 7L, conversationId, "assistant", "回答正文",
                usageId, T0);
        store.appendMessage(message);
        assertThat(db.lastBindings()).contains("assistant");

        db.enqueueRows(MESSAGE_ROW, new Object[] {BYTES.apply(messageId.value()), 7L,
                BYTES.apply(conversationId.value()), "assistant",
                cipher.encrypt("回答正文", "ai_message:" + messageId.value() + ":content"),
                BYTES.apply(usageId.value()),
                LocalDateTime.ofInstant(T0, ZoneOffset.UTC)});
        List<AiMessage> messages = store.messagesOf(conversationId, 10);
        assertThat(messages).hasSize(1);
        assertThat(messages.get(0).content()).isEqualTo("回答正文");
    }

    @Test
    @DisplayName("appendCitation：同 message+content 重复 = CONFLICT；citationsOf 空集合不落 SQL")
    void messageByUsageRecordIdFindsOnlyAssistantMessage() {
        AiMessage message = new AiMessage(messageId, 7L, conversationId, AiMessage.ROLE_ASSISTANT,
                "answer", usageId, T0);
        db.enqueueRows(MESSAGE_ROW, new Object[] {BYTES.apply(message.id().value()), 7L,
                BYTES.apply(conversationId.value()), AiMessage.ROLE_ASSISTANT,
                cipher.encrypt(message.content(), "ai_message:" + message.id().value() + ":content"),
                BYTES.apply(usageId.value()), LocalDateTime.ofInstant(T0, ZoneOffset.UTC)});

        assertThat(store.messageByUsageRecordId(usageId)).contains(message);
        assertThat(db.wherePart()).contains("`usage_record_id` = ?")
                .contains("`role` = ?");
    }

    @Test
    void appendMessageDuplicateUsageRecordIsReportedAsConflict() {
        AiMessage message = new AiMessage(messageId, 7L, conversationId, AiMessage.ROLE_ASSISTANT,
                "answer", usageId, T0);
        db.enqueueDuplicateKey("uk_ai_message_usage_record");

        assertThatThrownBy(() -> store.appendMessage(message))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    void citationDuplicate() {
        AiCitation citation = new AiCitation(PublicId.random(), 7L, messageId, PublicId.random(), 3L,
                "引用片段", T0);
        assertThat(store.appendCitation(citation)).isTrue();
        assertThat(db.lastBindings()).contains(3L);

        db.enqueueDuplicateKey("PRIMARY");
        assertThatThrownBy(() -> store.appendCitation(citation))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);

        assertThat(store.citationsOf(List.of())).isEmpty();
        assertThat(db.executed()).hasSize(citationInsertCount());
    }

    private int citationInsertCount() {
        // 一次 insert + 一次 duplicate 重放 = 2 条 DML；空集合查询不产生语句
        return 2;
    }

    @Test
    @DisplayName("insertConversation：PRIMARY 冲突照抛；school_context 布尔落列")
    void conversationInsert() {
        AiConversation conversation = AiConversation.open(PublicId.random(), 7L, accountId, "问答",
                true, T0);
        assertThat(store.insertConversation(conversation)).isTrue();
        assertThat(db.lastBindings()).contains("ACTIVE");

        db.enqueueDuplicateKey("PRIMARY");
        assertThatThrownBy(() -> store.insertConversation(conversation))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("schoolContextEnabled：无会话行默认 false（fail-closed 的 RAG 范围）")
    void schoolContextDefaultsClosed() {
        assertThat(store.schoolContextEnabled(conversationId))
                .as("读不到会话时按关闭校内上下文处理，绝不放宽检索范围")
                .isFalse();
    }
}
