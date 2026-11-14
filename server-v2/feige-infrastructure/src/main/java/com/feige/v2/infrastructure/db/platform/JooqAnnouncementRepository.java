package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.duplicateKeyDetail;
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
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.Announcement;
import com.feige.v2.platform.port.AnnouncementRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code announcement} 的 jOOQ 仓储（V7）。
 *
 * <p>发布的落库语义（端口 {@code update(announcement, expectedVersion)} 承担全部状态迁移）：
 * <ul>
 *   <li><b>写事实行走版本 CAS</b>：{@code WHERE id=? AND tenant_id=? AND version=?} 查影响行数；
 *       {@code policy_version} 随行固化，绝不就地改历史公告的策略版本。</li>
 *   <li><b>发布事件不在本类发</b>：{@code announcement.published} 由组合层
 *       （{@code OperationApplicationService.publishAnnouncement}）经端口
 *       {@code DomainEventPublisher} 与事实行同事务发出 —— 适配器若再发一遍就是重复扇出，
 *       本类不依赖 OutboxRepositoryJooq，也不持有 DomainEventPublisher。</li>
 *   <li><b>正文密文</b>（{@code body_ciphertext}，AAD 绑 {@code announcement:&lt;id&gt;:body}）。</li>
 * </ul>
 */
public final class JooqAnnouncementRepository implements AnnouncementRepository {

    private static final Table<?> ANNOUNCEMENT = table(name("announcement"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> TITLE = field(name("title"), String.class);
    private static final Field<byte[]> BODY = field(name("body_ciphertext"), byte[].class);
    private static final Field<String> AUDIENCE = field(name("audience"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> PUBLISH_AT = field(name("publish_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRE_AT = field(name("expire_at"), LocalDateTime.class);
    private static final Field<Long> POLICY_VERSION = field(name("policy_version"), Long.class);
    private static final Field<byte[]> CREATED_BY = field(name("created_by"), byte[].class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, TITLE, BODY, AUDIENCE, STATE, PUBLISH_AT, EXPIRE_AT,
            POLICY_VERSION, CREATED_BY, VERSION, CREATED_AT};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqAnnouncementRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public boolean insert(Announcement announcement) {
        Objects.requireNonNull(announcement, "announcement");
        try {
            dsl.insertInto(ANNOUNCEMENT)
                    .set(ID, bytes(announcement.id()))
                    .set(TENANT_ID, announcement.tenantId())
                    .set(TITLE, announcement.title())
                    .set(BODY, announcement.body() == null ? null
                            : cipher.encrypt(announcement.body(), aad(announcement.id())))
                    .set(STATE, announcement.state())
                    .set(PUBLISH_AT, utc(announcement.publishAt()))
                    .set(EXPIRE_AT, utc(announcement.expireAt()))
                    .set(POLICY_VERSION, announcement.policyVersion())
                    .set(CREATED_BY, bytes(announcement.createdBy()))
                    .set(VERSION, announcement.version())
                    .set(CREATED_AT, utc(announcement.createdAt()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            throw ErrorCode.CONFLICT.of("公告 id 冲突: " + duplicateKeyDetail(ex));
        }
        return true;
    }

    @Override
    public Optional<Announcement> findById(PublicId id) {
        return dsl.select(COLUMNS)
                .from(ANNOUNCEMENT)
                .where(ID.eq(bytes(id)))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public boolean update(Announcement announcement, long expectedVersion) {
        Objects.requireNonNull(announcement, "announcement");
        requireNextVersion(announcement.version(), expectedVersion + 1, "Announcement", announcement.id());
        return dsl.update(ANNOUNCEMENT)
                .set(STATE, announcement.state())
                .set(BODY, announcement.body() == null ? null
                        : cipher.encrypt(announcement.body(), aad(announcement.id())))
                .set(TITLE, announcement.title())
                .set(PUBLISH_AT, utc(announcement.publishAt()))
                .set(EXPIRE_AT, utc(announcement.expireAt()))
                .set(POLICY_VERSION, announcement.policyVersion())
                .set(VERSION, announcement.version())
                .where(ID.eq(bytes(announcement.id())))
                .and(TENANT_ID.eq(announcement.tenantId()))
                .and(VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    @Override
    public CursorPage<Announcement> listLive(long tenantId, Instant now, boolean verifiedViewer, PublicId cursor,
                                            int limit) {
        Objects.requireNonNull(now, "now");
        Condition condition = keyset(cursor)
                .and(TENANT_ID.eq(tenantId))
                .and(STATE.eq(Announcement.PUBLISHED))
                .and(verifiedViewer
                        ? AUDIENCE.in(Announcement.AUDIENCE_ALL, Announcement.AUDIENCE_VERIFIED_ONLY)
                        : AUDIENCE.eq(Announcement.AUDIENCE_ALL))
                .and(PUBLISH_AT.isNull().or(PUBLISH_AT.le(utc(now))))
                .and(EXPIRE_AT.isNull().or(EXPIRE_AT.gt(utc(now))));
        return page(condition, limit);
    }

    @Override
    public CursorPage<Announcement> listByState(long tenantId, String state, PublicId cursor, int limit) {
        return page(keyset(cursor).and(TENANT_ID.eq(tenantId)).and(STATE.eq(state)), limit);
    }

    @Override
    public List<Announcement> findExpired(Instant now, int limit) {
        Objects.requireNonNull(now, "now");
        // 到期任务是平台侧对账：按端口签名显式的平台级扫描（无租户谓词），只读不写
        return dsl.select(COLUMNS)
                .from(ANNOUNCEMENT)
                .where(STATE.eq(Announcement.PUBLISHED))
                .and(EXPIRE_AT.isNotNull())
                .and(EXPIRE_AT.le(utc(now)))
                .orderBy(EXPIRE_AT)
                .limit(limit)
                .fetch(this::map);
    }

    private Condition keyset(PublicId cursor) {
        return cursor == null ? org.jooq.impl.DSL.trueCondition() : ID.greaterThan(bytes(cursor));
    }

    private CursorPage<Announcement> page(Condition condition, int limit) {
        List<Announcement> fetched = dsl.select(COLUMNS)
                .from(ANNOUNCEMENT)
                .where(condition)
                .orderBy(ID)
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, announcement -> announcement.id().value());
    }

    private Announcement map(Record row) {
        PublicId announcementId = requireColumn(id(row.get(ID)), "id", "Announcement", null);
        byte[] body = requireColumn(row.get(BODY), "body_ciphertext", "Announcement", announcementId);
        return new Announcement(announcementId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "Announcement", announcementId),
                requireColumn(row.get(TITLE), "title", "Announcement", announcementId),
                new String(cipher.decrypt(body, aad(announcementId)), StandardCharsets.UTF_8),
                requireColumn(row.get(AUDIENCE), "audience", "Announcement", announcementId),
                requireColumn(row.get(STATE), "state", "Announcement", announcementId),
                instant(row.get(PUBLISH_AT)),
                instant(row.get(EXPIRE_AT)),
                requireColumn(row.get(POLICY_VERSION), "policy_version", "Announcement", announcementId),
                requireColumn(id(row.get(CREATED_BY)), "created_by", "Announcement", announcementId),
                requireColumn(row.get(VERSION), "version", "Announcement", announcementId),
                requireInstant(row.get(CREATED_AT), "created_at", "Announcement", announcementId));
    }

    private static String aad(PublicId id) {
        return "announcement:" + id.value() + ":body";
    }
}
