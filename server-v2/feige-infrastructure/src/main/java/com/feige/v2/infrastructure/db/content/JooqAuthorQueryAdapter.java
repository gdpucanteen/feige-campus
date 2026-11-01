package com.feige.v2.infrastructure.db.content;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.table;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.content.port.AuthorQueryPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.HmacIndexer;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * 身份表（V1 {@code account} / {@code student_verification} / {@code follow_fact}）的只读直连，
 * 供内容写入时取作者事实。只读：身份事实的写入方是身份上下文，本类绝不回写。
 *
 * <p><b>三个判定的事实来源（都是服务端事实，客户端提交的任何状态不参与）</b>：
 * <ul>
 *   <li>{@link #findAuthor}：{@code account} 一行 + 该账号在其 {@code home_school_id} 的
 *       最新一条认证记录（{@code applied_at DESC}，无记录即 {@code UNVERIFIED}）；
 *       {@code disabled} = {@code status <> 'ACTIVE'}；</li>
 *   <li>{@link #pseudonymFor}：V1~V11 没有别名表，稳定别名叫<b>密钥派生</b>——
 *       HMAC-SHA256("pseudonym:&lt;authorId&gt;:&lt;schoolId&gt;") 取 16 字节并强制 UUIDv7
 *       版本/变体位。同一密钥下 (用户, 学校) 恒定映射、无法由作者自选、不暴露 userId；
 *       代价是 HMAC 密钥轮换会整体换别名（必须与历史内容缓存/索引重建同步，见交接报告）；</li>
 *   <li>{@link #connected}：{@code follow_fact} 双向互关（都未撤销）——V2 没有独立"好友"表，
 *       FRIENDS_ONLY 的服务端判定口径取互相关注，与身份侧无冲突事实。</li>
 * </ul>
 */
public final class JooqAuthorQueryAdapter implements AuthorQueryPort {

    private static final Table<?> ACCOUNT = table(name("account"));
    private static final Table<?> VERIFICATION = table(name("student_verification"));
    private static final Table<?> FOLLOW = table(name("follow_fact"));

    private static final Field<byte[]> ACCOUNT_ID = field(name("account", "id"), byte[].class);
    private static final Field<String> DISPLAY_NAME =
            field(name("account", "display_name"), String.class);
    private static final Field<Long> HOME_SCHOOL_ID =
            field(name("account", "home_school_id"), Long.class);
    private static final Field<String> ACCOUNT_STATUS =
            field(name("account", "status"), String.class);
    private static final Field<java.time.LocalDateTime> MUTED_UNTIL =
            field(name("account", "muted_until"), java.time.LocalDateTime.class);
    private static final Field<String> MUTE_REASON =
            field(name("account", "mute_reason"), String.class);

    private static final Field<String> VERIFICATION_STATUS =
            field(name("student_verification", "status"), String.class);
    private static final Field<java.time.LocalDateTime> APPLIED_AT =
            field(name("student_verification", "applied_at"), java.time.LocalDateTime.class);
    private static final Field<byte[]> VERIFICATION_ACCOUNT =
            field(name("student_verification", "account_id"), byte[].class);
    private static final Field<Long> VERIFICATION_TENANT =
            field(name("student_verification", "tenant_id"), Long.class);

    private static final Field<byte[]> FOLLOWER_ID =
            field(name("follow_fact", "follower_id"), byte[].class);
    private static final Field<byte[]> FOLLOWEE_ID =
            field(name("follow_fact", "followee_id"), byte[].class);
    private static final Field<java.time.LocalDateTime> REVOKED_AT =
            field(name("follow_fact", "revoked_at"), java.time.LocalDateTime.class);

    private final DSLContext dsl;
    private final HmacIndexer pseudonymIndex;

    public JooqAuthorQueryAdapter(DSLContext dsl, HmacIndexer pseudonymIndex) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.pseudonymIndex = Objects.requireNonNull(pseudonymIndex, "pseudonymIndex");
    }

    @Override
    public Optional<AuthorSnapshot> findAuthor(PublicId authorId) {
        Objects.requireNonNull(authorId, "authorId");
        Record row = dsl.select(ACCOUNT_ID, DISPLAY_NAME, HOME_SCHOOL_ID, ACCOUNT_STATUS, MUTED_UNTIL, MUTE_REASON)
                .from(ACCOUNT)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(authorId.uuid())))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        Long homeSchoolId = row.get(HOME_SCHOOL_ID);
        return Optional.of(new AuthorSnapshot(authorId,
                row.get(DISPLAY_NAME),
                homeSchoolId,
                latestVerification(authorId, homeSchoolId),
                !"ACTIVE".equals(row.get(ACCOUNT_STATUS)),
                toInstant(row.get(MUTED_UNTIL)),
                row.get(MUTE_REASON)));
    }

    private static java.time.Instant toInstant(java.time.LocalDateTime value) {
        return value == null ? null : value.toInstant(java.time.ZoneOffset.UTC);
    }

    /**
     * R-56 批量取作者：N 个作者只发 2 条语句（1 条 account IN + 1 条认证批量），
     * 语义与 {@link #findAuthor} 逐条等价——缺失作者缺席返回集（出口侧按 null 句柄处理）；
     * 认证仍只认账号归属学校的最新一条，跨校记录不认。
     */
    @Override
    public List<AuthorSnapshot> findAuthors(List<PublicId> authorIds) {
        if (authorIds == null || authorIds.isEmpty()) {
            return List.of();
        }
        Map<UUID, PublicId> byUuid = new LinkedHashMap<>();
        for (PublicId id : authorIds) {
            Objects.requireNonNull(id, "authorId");
            byUuid.putIfAbsent(id.uuid(), id);
        }
        List<byte[]> idBytes = byUuid.keySet().stream().map(UuidBytes::toBytes).toList();
        var rows = dsl.select(ACCOUNT_ID, DISPLAY_NAME, HOME_SCHOOL_ID, ACCOUNT_STATUS, MUTED_UNTIL, MUTE_REASON)
                .from(ACCOUNT)
                .where(ACCOUNT_ID.in(idBytes))
                .fetch();
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, Long> homeSchoolByAccount = new HashMap<>();
        for (Record row : rows) {
            homeSchoolByAccount.put(UuidBytes.fromBytes(row.get(ACCOUNT_ID)), row.get(HOME_SCHOOL_ID));
        }
        Map<UUID, VerificationStatus> verificationByAccount = latestVerifications(idBytes, homeSchoolByAccount);
        List<AuthorSnapshot> snapshots = new ArrayList<>(rows.size());
        for (Record row : rows) {
            UUID accountUuid = UuidBytes.fromBytes(row.get(ACCOUNT_ID));
            Long homeSchoolId = row.get(HOME_SCHOOL_ID);
            VerificationStatus verification = homeSchoolId == null ? VerificationStatus.UNVERIFIED
                    : verificationByAccount.getOrDefault(accountUuid, VerificationStatus.UNVERIFIED);
            snapshots.add(new AuthorSnapshot(byUuid.get(accountUuid),
                    row.get(DISPLAY_NAME),
                    homeSchoolId,
                    verification,
                    !"ACTIVE".equals(row.get(ACCOUNT_STATUS)),
                    toInstant(row.get(MUTED_UNTIL)),
                    row.get(MUTE_REASON)));
        }
        return snapshots;
    }

    /**
     * 认证批量取数：一条语句取这些账号在各自归属学校的认证记录，客户端按
     * applied_at desc 后的首个命中账号取最新一条——与 {@link #latestVerification} 同口径。
     */
    private Map<UUID, VerificationStatus> latestVerifications(List<byte[]> accountIds,
                                                             Map<UUID, Long> homeSchoolByAccount) {
        Set<Long> homeSchools = new HashSet<>(homeSchoolByAccount.values());
        homeSchools.remove(null);
        if (homeSchools.isEmpty()) {
            return Map.of();
        }
        var rows = dsl.select(VERIFICATION_ACCOUNT, VERIFICATION_TENANT, VERIFICATION_STATUS, APPLIED_AT)
                .from(VERIFICATION)
                .where(VERIFICATION_ACCOUNT.in(accountIds))
                .and(VERIFICATION_TENANT.in(homeSchools))
                .orderBy(APPLIED_AT.desc())
                .fetch();
        Map<UUID, VerificationStatus> statusByAccount = new HashMap<>();
        for (Record row : rows) {
            UUID account = UuidBytes.fromBytes(row.get(VERIFICATION_ACCOUNT));
            Long homeSchool = homeSchoolByAccount.get(account);
            if (homeSchool == null || !homeSchool.equals(row.get(VERIFICATION_TENANT))) {
                continue;
            }
            // 已按 applied_at desc 排序：首个命中账号即最新一条。
            statusByAccount.putIfAbsent(account,
                    VerificationStatus.fromStorage(row.get(VERIFICATION_STATUS)));
        }
        return statusByAccount;
    }

    /** 只认账号归属学校的认证事实：跨校认证记录不能让作者在别的学校"看起来已认证"。 */
    private VerificationStatus latestVerification(PublicId authorId, Long homeSchoolId) {
        if (homeSchoolId == null) {
            return VerificationStatus.UNVERIFIED;
        }
        String status = dsl.select(VERIFICATION_STATUS)
                .from(VERIFICATION)
                .where(VERIFICATION_ACCOUNT.eq(UuidBytes.toBytes(authorId.uuid())))
                .and(VERIFICATION_TENANT.eq(homeSchoolId))
                .orderBy(APPLIED_AT.desc())
                .limit(1)
                .fetchOne(VERIFICATION_STATUS);
        return status == null ? VerificationStatus.UNVERIFIED : VerificationStatus.fromStorage(status);
    }

    /**
     * 稳定别名 = HMAC 派生。重复调用结果一致（同一密钥），客户端无法自选或枚举，
     * 别名与真实 userId 之间没有可逆路径。
     */
    @Override
    public PublicId pseudonymFor(PublicId authorId, long schoolId) {
        Objects.requireNonNull(authorId, "authorId");
        return derivedPseudonym("pseudonym:" + authorId.value() + ":" + schoolId);
    }

    /**
     * 帖内作用域稳定别名（执行文档 G6/D1）：与 {@link #pseudonymFor} 完全同一 HMAC 口径，
     * 只是在输入串追加 scopeId（=contentId）——同一用户跨帖别名不同，匿名身份无法跨帖关联。
     * 存量行已固化 pseudonym 不受影响；此后新帖写入线程作用域别名。
     */
    @Override
    public PublicId pseudonymForScope(PublicId authorId, long schoolId, PublicId scopeId) {
        Objects.requireNonNull(authorId, "authorId");
        Objects.requireNonNull(scopeId, "scopeId");
        return derivedPseudonym("pseudonym:" + authorId.value() + ":" + schoolId + ":" + scopeId.value());
    }

    /**
     * HMAC hex → 16 字节 → 强制成合法 UUIDv7 形状：版本位 0111、RFC4122 变体位 10——
     * 派生值的熵与时间戳无关，但 PublicId 的不变式（版本 7 + variant）必须满足才能进入契约与缓存 key。
     * 2 参与线程作用域两个口径共用本段强制，形状逻辑只此一份。
     */
    private PublicId derivedPseudonym(String hmacInput) {
        String hex = pseudonymIndex.index(hmacInput);
        ByteBuffer buffer = ByteBuffer.wrap(HexFormat.of().parseHex(hex));
        long msb = buffer.getLong();
        long lsb = buffer.getLong();
        msb = (msb & 0xFFFF_FFFF_FFFF_0FFFL) | 0x0000_0000_0000_7000L;
        lsb = (lsb & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L;
        return new PublicId(new UUID(msb, lsb));
    }

    @Override
    public boolean connected(PublicId left, PublicId right) {
        Objects.requireNonNull(left, "left");
        Objects.requireNonNull(right, "right");
        return follows(left, right) && follows(right, left);
    }

    private boolean follows(PublicId follower, PublicId followee) {
        return dsl.fetchExists(selectOne()
                .from(FOLLOW)
                .where(FOLLOWER_ID.eq(UuidBytes.toBytes(follower.uuid())))
                .and(FOLLOWEE_ID.eq(UuidBytes.toBytes(followee.uuid())))
                .and(REVOKED_AT.isNull()));
    }
}
