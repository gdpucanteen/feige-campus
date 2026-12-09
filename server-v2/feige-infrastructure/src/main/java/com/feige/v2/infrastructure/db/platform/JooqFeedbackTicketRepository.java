package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.conflictKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.conflictsOn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.pageOf;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.platform.port.FeedbackTicketRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code feedback_ticket} 的 jOOQ 仓储（V7；V36 补 reply/replied_at/idempotency_key 三列）。
 *
 * <p>三条契约的落点：
 * <ul>
 *   <li><b>联系方式是密文列</b>（{@code contact_ciphertext}，AAD 绑
 *       {@code feedback_ticket:&lt;id&gt;:contact}）：{@link #findById} 承载受理/结单这类显式
 *       处理动作，返回完整事实；{@link #listByState} / {@link #listMine} 是列表路径，按端口
 *       契约"列表接口不得回传联系方式"，读取时**不选** {@code contact_ciphertext} 列
 *       （与题库 listStems 不选答案列同一手法）——SQL 层拿不到才叫拿不到，取出后再抹不是。
 *       {@code reply_ciphertext} 同为密文列，但它是<b>要回显给用户的事实</b>，列表投影选它；</li>
 *   <li><b>状态机推进是 CAS</b>：{@code WHERE id=? AND tenant_id=? AND version=?} 查影响行数，
 *       两名管理员同时受理同一单时后提交者拿到 {@code false} 必须重读。</li>
 *   <li><b>提交幂等走唯一键</b>：{@code uk_feedback_idem (tenant_id, account_id, idempotency_key)}
 *       冲突 = 同键重放，按"已存在"返回既有工单；PRIMARY 冲突仍是调用方 bug，照抛 CONFLICT。</li>
 * </ul>
 */
public final class JooqFeedbackTicketRepository implements FeedbackTicketRepository {

    /** 提交幂等键（同租户同账号同键只一条）：撞它才是"重放返回首次结果"，撞别的键不是。 */
    private static final String UK_FEEDBACK_IDEM = "uk_feedback_idem";

    private static final Table<?> TICKET = table(name("feedback_ticket"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<String> IDEMPOTENCY_KEY = field(name("idempotency_key"), String.class);
    private static final Field<String> KIND = field(name("kind"), String.class);
    private static final Field<byte[]> DETAIL = field(name("detail_ciphertext"), byte[].class);
    private static final Field<byte[]> CONTACT = field(name("contact_ciphertext"), byte[].class);
    private static final Field<byte[]> REPLY = field(name("reply_ciphertext"), byte[].class);
    private static final Field<LocalDateTime> REPLIED_AT = field(name("replied_at"), LocalDateTime.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<String> OUTCOME = field(name("outcome"), String.class);
    private static final Field<byte[]> HANDLER_ID = field(name("handler_id"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CLOSED_AT = field(name("closed_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<LocalDateTime> RESPONSE_DEADLINE = field(name("response_deadline"), LocalDateTime.class);
    private static final Field<LocalDateTime> RESOLUTION_DEADLINE = field(name("resolution_deadline"), LocalDateTime.class);

    private static final Field<?>[] FULL_COLUMNS = {ID, TENANT_ID, ACCOUNT_ID, KIND, DETAIL, CONTACT, REPLY,
            REPLIED_AT, STATE, OUTCOME, HANDLER_ID, CREATED_AT, CLOSED_AT, VERSION, RESPONSE_DEADLINE, RESOLUTION_DEADLINE};
    /**
     * 列表投影：不含 contact_ciphertext（端口契约：列表不回传联系方式）；
     * reply 是回显事实，与 detail 同样进投影。
     */
    private static final Field<?>[] LIST_COLUMNS = {ID, TENANT_ID, ACCOUNT_ID, KIND, DETAIL, REPLY,
            REPLIED_AT, STATE, OUTCOME, HANDLER_ID, CREATED_AT, CLOSED_AT, VERSION, RESPONSE_DEADLINE, RESOLUTION_DEADLINE};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqFeedbackTicketRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public boolean insert(FeedbackTicket ticket) {
        Objects.requireNonNull(ticket, "ticket");
        try {
            dsl.insertInto(TICKET)
                    .set(ID, bytes(ticket.id()))
                    .set(TENANT_ID, ticket.tenantId())
                    .set(ACCOUNT_ID, bytes(ticket.accountId()))
                    .set(KIND, ticket.kind())
                    .set(DETAIL, cipher.encrypt(ticket.detail(), aad(ticket.id(), "detail")))
                    .set(CONTACT, ticket.contact() == null ? null
                            : cipher.encrypt(ticket.contact(), aad(ticket.id(), "contact")))
                    .set(REPLY, ticket.reply() == null ? null
                            : cipher.encrypt(ticket.reply(), aad(ticket.id(), "reply")))
                    .set(REPLIED_AT, utc(ticket.repliedAt()))
                    .set(STATE, ticket.state())
                    .set(OUTCOME, ticket.outcome())
                    .set(HANDLER_ID, bytes(ticket.handlerId()))
                    .set(CREATED_AT, utc(ticket.createdAt()))
                    .set(CLOSED_AT, utc(ticket.closedAt()))
                    .set(VERSION, ticket.version())
                    .set(RESPONSE_DEADLINE, utc(ticket.responseDeadline()))
                    .set(RESOLUTION_DEADLINE, utc(ticket.resolutionDeadline()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 表上只有 PRIMARY 唯一键：冲突只能是反馈 id 被复用（调用方 bug），不翻译成"已存在"
            throw ErrorCode.CONFLICT.of("反馈工单 id 冲突: " + conflictKey(ex));
        }
        return true;
    }

    @Override
    public java.util.Optional<FeedbackTicket> insertIdempotent(FeedbackTicket ticket, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            insert(ticket);
            return java.util.Optional.empty();
        }
        Objects.requireNonNull(ticket.accountId(), "幂等提交必须携带提交者账号");
        try {
            dsl.insertInto(TICKET)
                    .set(ID, bytes(ticket.id()))
                    .set(TENANT_ID, ticket.tenantId())
                    .set(ACCOUNT_ID, bytes(ticket.accountId()))
                    .set(IDEMPOTENCY_KEY, idempotencyKey)
                    .set(RESPONSE_DEADLINE, utc(ticket.responseDeadline()))
                    .set(RESOLUTION_DEADLINE, utc(ticket.resolutionDeadline()))
                    .set(KIND, ticket.kind())
                    .set(DETAIL, cipher.encrypt(ticket.detail(), aad(ticket.id(), "detail")))
                    .set(CONTACT, ticket.contact() == null ? null
                            : cipher.encrypt(ticket.contact(), aad(ticket.id(), "contact")))
                    .set(REPLY, ticket.reply() == null ? null
                            : cipher.encrypt(ticket.reply(), aad(ticket.id(), "reply")))
                    .set(REPLIED_AT, utc(ticket.repliedAt()))
                    .set(STATE, ticket.state())
                    .set(OUTCOME, ticket.outcome())
                    .set(HANDLER_ID, bytes(ticket.handlerId()))
                    .set(CREATED_AT, utc(ticket.createdAt()))
                    .set(CLOSED_AT, utc(ticket.closedAt()))
                    .set(VERSION, ticket.version())
                    .execute();
            return java.util.Optional.empty();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // uk_feedback_idem 冲突 = 同键重放：返回既有工单，让上层"重放返回首次结果"。
            // PRIMARY 冲突仍是 id 被复用的调用方 bug，不翻译成"已存在"。
            if (conflictsOn(ex, UK_FEEDBACK_IDEM)) {
                return findIdempotent(ticket.tenantId(), ticket.accountId(), idempotencyKey);
            }
            throw ErrorCode.CONFLICT.of("反馈工单 id 冲突: " + conflictKey(ex));
        }
    }

    private java.util.Optional<FeedbackTicket> findIdempotent(long tenantId, PublicId accountId,
                                                              String idempotencyKey) {
        return dsl.select(FULL_COLUMNS)
                .from(TICKET)
                .where(TENANT_ID.eq(tenantId))
                .and(ACCOUNT_ID.eq(bytes(accountId)))
                .and(IDEMPOTENCY_KEY.eq(idempotencyKey))
                .orderBy(ID)
                .limit(1)
                .fetch(row -> map(row, true))
                .stream()
                .findFirst();
    }

    @Override
    public Optional<FeedbackTicket> findById(PublicId id) {
        return dsl.select(FULL_COLUMNS)
                .from(TICKET)
                .where(ID.eq(bytes(id)))
                .orderBy(ID)
                .limit(1)
                .fetch(row -> map(row, true))
                .stream()
                .findFirst();
    }

    @Override
    public Optional<FeedbackTicket> findByIdInTenant(long tenantId, PublicId id) {
        return dsl.select(LIST_COLUMNS).from(TICKET).where(ID.eq(bytes(id)).and(TENANT_ID.eq(tenantId)))
                .fetchOptional(row -> map(row, false));
    }

    @Override
    public Optional<FeedbackTicket> findByIdInTenantForUpdate(long tenantId, PublicId id) {
        return dsl.select(LIST_COLUMNS).from(TICKET).where(ID.eq(bytes(id)).and(TENANT_ID.eq(tenantId)))
                .forUpdate().fetchOptional(row -> map(row, false));
    }

    @Override
    public Optional<FeedbackTicket> findByIdForUpdate(long tenantId, PublicId id) {
        return dsl.select(FULL_COLUMNS)
                .from(TICKET)
                .where(ID.eq(bytes(id)))
                .and(TENANT_ID.eq(tenantId))
                .orderBy(ID)
                .limit(1)
                .forUpdate()
                .fetch(row -> map(row, true))
                .stream()
                .findFirst();
    }

    @Override
    public boolean update(FeedbackTicket ticket, long expectedVersion) {
        Objects.requireNonNull(ticket, "ticket");
        requireNextVersion(ticket.version(), expectedVersion + 1, "FeedbackTicket", ticket.id());
        return dsl.update(TICKET)
                .set(STATE, ticket.state())
                .set(OUTCOME, ticket.outcome())
                .set(HANDLER_ID, bytes(ticket.handlerId()))
                .set(CLOSED_AT, utc(ticket.closedAt()))
                .set(REPLY, ticket.reply() == null ? null
                        : cipher.encrypt(ticket.reply(), aad(ticket.id(), "reply")))
                .set(REPLIED_AT, utc(ticket.repliedAt()))
                .set(VERSION, ticket.version())
                .where(ID.eq(bytes(ticket.id())))
                .and(TENANT_ID.eq(ticket.tenantId()))
                .and(VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    @Override
    public CursorPage<FeedbackTicket> listByState(long tenantId, String state, PublicId cursor, int limit) {
        return page(keyset(cursor).and(TENANT_ID.eq(tenantId)).and(STATE.eq(state)), limit);
    }

    @Override
    public CursorPage<FeedbackTicket> listMine(PublicId accountId, PublicId cursor, int limit) {
        // 端口签名只有 account_id（本人自查路径）：归属谓词即 account_id 本身，再无任何放宽
        return page(keyset(cursor).and(ACCOUNT_ID.eq(bytes(accountId))), limit);
    }

    private Condition keyset(PublicId cursor) {
        return cursor == null ? org.jooq.impl.DSL.trueCondition() : ID.greaterThan(bytes(cursor));
    }

    private CursorPage<FeedbackTicket> page(Condition condition, int limit) {
        // limit+1 探测式翻页：多取一条只为判定 hasMore；contact_ciphertext 不在投影里
        List<FeedbackTicket> fetched = dsl.select(LIST_COLUMNS)
                .from(TICKET)
                .where(condition)
                .orderBy(ID)
                .limit(limit + 1)
                .fetch(row -> map(row, false));
        return pageOf(fetched, limit, ticket -> ticket.id().value());
    }

    private FeedbackTicket map(Record row, boolean withContact) {
        PublicId ticketId = requireColumn(id(row.get(ID)), "id", "FeedbackTicket", null);
        byte[] detail = requireColumn(row.get(DETAIL), "detail_ciphertext", "FeedbackTicket", ticketId);
        return new FeedbackTicket(ticketId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "FeedbackTicket", ticketId),
                id(row.get(ACCOUNT_ID)),
                requireColumn(row.get(KIND), "kind", "FeedbackTicket", ticketId),
                new String(cipher.decrypt(detail, aad(ticketId, "detail")), StandardCharsets.UTF_8),
                withContact && row.get(CONTACT) != null
                        ? new String(cipher.decrypt(row.get(CONTACT), aad(ticketId, "contact")),
                                StandardCharsets.UTF_8)
                        : null,
                row.get(REPLY) == null ? null
                        : new String(cipher.decrypt(row.get(REPLY), aad(ticketId, "reply")),
                                StandardCharsets.UTF_8),
                instant(row.get(REPLIED_AT)),
                requireColumn(row.get(STATE), "state", "FeedbackTicket", ticketId),
                row.get(OUTCOME),
                id(row.get(HANDLER_ID)),
                requireInstant(row.get(CREATED_AT), "created_at", "FeedbackTicket", ticketId),
                instant(row.get(CLOSED_AT)),
                requireColumn(row.get(VERSION), "version", "FeedbackTicket", ticketId),
                instant(row.get(RESPONSE_DEADLINE)), instant(row.get(RESOLUTION_DEADLINE)));
    }

    private static String aad(PublicId id, String column) {
        return "feedback_ticket:" + id.value() + ":" + column;
    }
}
