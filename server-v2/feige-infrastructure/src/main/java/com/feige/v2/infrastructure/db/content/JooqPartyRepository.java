package com.feige.v2.infrastructure.db.content;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;

import com.feige.v2.content.domain.PartyFacts;
import com.feige.v2.content.port.PartyRepository;
import com.feige.v2.infrastructure.db.DuplicateKeys;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@code content_party} / {@code content_party_member}（V83）的 jOOQ 仓储。
 *
 * <p>并发口径：<b>先占成员行、再条件 UPDATE 容量</b>。成员行由
 * {@code PRIMARY KEY (content_id, account_id)} 保证一人一行（重复报名撞主键 = 幂等空操作）；
 * 容量由 {@code signed_up_count < capacity} 的条件 UPDATE 裁决——竞争失败影响行数为 0 即满员，
 * 事务随异常整体回滚（含已占的成员行），绝不靠"先读后写"的检查留竞态窗口。
 * 退出对称：条件置 withdrawn_at，再条件递减 signed_up_count（>0 守卫）。
 */
public final class JooqPartyRepository implements PartyRepository {

    private static final Field<byte[]> CONTENT_ID = field(name("content_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<LocalDateTime> PARTY_AT = field(name("party_at"), LocalDateTime.class);
    private static final Field<String> LOCATION = field(name("location"), String.class);
    private static final Field<Integer> CAPACITY = field(name("capacity"), Integer.class);
    private static final Field<LocalDateTime> SIGNUP_DEADLINE_AT =
            field(name("signup_deadline_at"), LocalDateTime.class);
    private static final Field<Integer> SIGNED_UP_COUNT = field(name("signed_up_count"), Integer.class);
    private static final Field<LocalDateTime> CLOSED_AT = field(name("closed_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<LocalDateTime> JOINED_AT = field(name("joined_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> WITHDRAWN_AT = field(name("withdrawn_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqPartyRepository(DSLContext dsl) {
        this.dsl = java.util.Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public void saveFacts(long tenantId, PublicId contentId, PartyFacts facts) {
        // 子事实随内容一次性写入；同内容重复发布（幂等重放之外的异常路径）不应静默改写事实。
        dsl.insertInto(DSL.table(name("content_party")))
                .set(CONTENT_ID, UuidBytes.toBytes(contentId.uuid()))
                .set(TENANT_ID, tenantId)
                .set(PARTY_AT, toLocal(facts.partyAt()))
                .set(LOCATION, facts.location())
                .set(CAPACITY, facts.capacity())
                .set(SIGNUP_DEADLINE_AT, facts.signupDeadlineAt() == null ? null : toLocal(facts.signupDeadlineAt()))
                .set(SIGNED_UP_COUNT, 0)
                .set(VERSION, 1L)
                .execute();
    }

    @Override
    public Optional<PartyRow> find(long tenantId, PublicId contentId) {
        return dsl.select(PARTY_AT, SIGNUP_DEADLINE_AT, LOCATION, CAPACITY, SIGNED_UP_COUNT, CLOSED_AT)
                .from(DSL.table(name("content_party")))
                .where(TENANT_ID.eq(tenantId))
                .and(CONTENT_ID.eq(UuidBytes.toBytes(contentId.uuid())))
                .limit(1)
                .fetchOptional(row -> new PartyRow(contentId,
                        new PartyFacts(toInstant(row.get(PARTY_AT)),
                                row.get(SIGNUP_DEADLINE_AT) == null ? null : toInstant(row.get(SIGNUP_DEADLINE_AT)),
                                row.get(LOCATION, String.class),
                                row.get(CAPACITY, Integer.class)),
                        row.get(SIGNED_UP_COUNT, Integer.class),
                        row.get(CLOSED_AT) == null ? null : toInstant(row.get(CLOSED_AT))));
    }

    @Override
    public List<PartyRow> findByContentIds(long tenantId, List<PublicId> contentIds) {
        if (contentIds == null || contentIds.isEmpty()) {
            return List.of();
        }
        List<byte[]> ids = contentIds.stream().map(id -> UuidBytes.toBytes(id.uuid())).toList();
        return dsl.select(CONTENT_ID, PARTY_AT, SIGNUP_DEADLINE_AT, LOCATION, CAPACITY, SIGNED_UP_COUNT, CLOSED_AT)
                .from(DSL.table(name("content_party")))
                .where(TENANT_ID.eq(tenantId))
                .and(CONTENT_ID.in(ids))
                .fetch(row -> {
                    PublicId id = PublicId.parse(UuidBytes.toString(java.util.Objects.requireNonNull(
                            row.get(CONTENT_ID), "content_id")));
                    return new PartyRow(id,
                            new PartyFacts(toInstant(row.get(PARTY_AT)),
                                    row.get(SIGNUP_DEADLINE_AT) == null ? null : toInstant(row.get(SIGNUP_DEADLINE_AT)),
                                    row.get(LOCATION, String.class),
                                    row.get(CAPACITY, Integer.class)),
                            row.get(SIGNED_UP_COUNT, Integer.class),
                            row.get(CLOSED_AT) == null ? null : toInstant(row.get(CLOSED_AT)));
                });
    }

    @Override
    public JoinOutcome join(long tenantId, PublicId contentId, PublicId accountId, Instant now) {
        byte[] content = UuidBytes.toBytes(contentId.uuid());
        byte[] account = UuidBytes.toBytes(accountId.uuid());
        PartyRow row = find(tenantId, contentId).orElseThrow(() ->
                ErrorCode.RESOURCE_NOT_FOUND.of("组局事实不存在: " + contentId));
        // 组织者关闭后 join 恒拒绝（P0-4/8）：关闭是报名通道的终态事实，优先级高于截止。
        if (row.closedAt() != null) {
            return JoinOutcome.CLOSED;
        }
        // 已入局的人重发报名 = 幂等空操作（P1：契约承诺"重复报名幂等返回当前报名数"），
        // 不该被弱网重试卡成"报名已截止"的假失败——幂等检查先于截止检查。
        Optional<Member> preExisting = findMember(tenantId, contentId, accountId);
        if (preExisting.isPresent() && preExisting.get().active()) {
            return JoinOutcome.ALREADY_JOINED;
        }
        if (!now.isBefore(row.facts().effectiveDeadline())) {
            return JoinOutcome.DEADLINE_PASSED;
        }
        Optional<Member> existing = findMember(tenantId, contentId, accountId);
        boolean rejoin = existing.isPresent() && !existing.get().active();
        // 先占成员行：新报名 INSERT（撞主键 = 同账号并发，回到幂等出口，容量计数尚未触碰）；
        // 退出后再报名 = 条件重新激活（仅当行确实处于 withdrawn 态）。
        if (existing.isEmpty()) {
            try {
                dsl.insertInto(DSL.table(name("content_party_member")))
                        .set(CONTENT_ID, content)
                        .set(TENANT_ID, tenantId)
                        .set(ACCOUNT_ID, account)
                        .set(JOINED_AT, toLocal(now))
                        .set(WITHDRAWN_AT, (LocalDateTime) null)
                        .execute();
            } catch (RuntimeException ex) {
                if (!DuplicateKeys.isDuplicateKey(ex)) {
                    throw ex;
                }
                return JoinOutcome.ALREADY_JOINED;
            }
        } else {
            int reactivated = dsl.update(DSL.table(name("content_party_member")))
                    .set(WITHDRAWN_AT, (LocalDateTime) null)
                    .set(JOINED_AT, toLocal(now))
                    .where(CONTENT_ID.eq(content))
                    .and(TENANT_ID.eq(tenantId))
                    .and(ACCOUNT_ID.eq(account))
                    .and(WITHDRAWN_AT.isNotNull())
                    .execute();
            if (reactivated == 0) {
                // 并发下已被另一请求激活：幂等空操作（本事务尚未触碰容量计数）。
                return JoinOutcome.ALREADY_JOINED;
            }
        }
        // 再抢容量：条件 UPDATE 输掉即满员——抛异常让整个工作单元回滚（成员行一并撤销），
        // 调用方把"组局已满员"如实递给客户端。
        int reserved = dsl.update(DSL.table(name("content_party")))
                .set(SIGNED_UP_COUNT, SIGNED_UP_COUNT.add(1))
                .set(VERSION, VERSION.add(1))
                .where(CONTENT_ID.eq(content))
                .and(TENANT_ID.eq(tenantId))
                .and(SIGNED_UP_COUNT.lt(row.facts().capacity()))
                .execute();
        if (reserved == 0) {
            throw ErrorCode.CONFLICT.of("组局已满员");
        }
        return rejoin ? JoinOutcome.REJOINED : JoinOutcome.JOINED;
    }

    @Override
    public QuitOutcome quit(long tenantId, PublicId contentId, PublicId accountId, Instant now) {
        byte[] content = UuidBytes.toBytes(contentId.uuid());
        byte[] account = UuidBytes.toBytes(accountId.uuid());
        int withdrawn = dsl.update(DSL.table(name("content_party_member")))
                .set(WITHDRAWN_AT, toLocal(now))
                .where(CONTENT_ID.eq(content))
                .and(TENANT_ID.eq(tenantId))
                .and(ACCOUNT_ID.eq(account))
                .and(WITHDRAWN_AT.isNull())
                .execute();
        if (withdrawn == 0) {
            // 没有可退的有效报名：区分"退过"（幂等）与"从未报名"（如实 400）。
            return findMember(tenantId, contentId, accountId).isPresent()
                    ? QuitOutcome.ALREADY_QUIT
                    : QuitOutcome.NOT_A_MEMBER;
        }
        dsl.update(DSL.table(name("content_party")))
                .set(SIGNED_UP_COUNT, DSL.greatest(SIGNED_UP_COUNT.sub(1), DSL.inline(0)))
                .set(VERSION, VERSION.add(1))
                .where(CONTENT_ID.eq(content))
                .and(TENANT_ID.eq(tenantId))
                .execute();
        return QuitOutcome.QUIT;
    }

    @Override
    public boolean close(long tenantId, PublicId contentId, Instant now) {
        // CAS closed_at IS NULL：关闭是终态事实，并发/重放只有一方生效（幂等空操作）。
        int closed = dsl.update(DSL.table(name("content_party")))
                .set(CLOSED_AT, toLocal(now))
                .set(VERSION, VERSION.add(1))
                .where(CONTENT_ID.eq(UuidBytes.toBytes(contentId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(CLOSED_AT.isNull())
                .execute();
        return closed == 1;
    }

    @Override
    public long countActive(long tenantId, PublicId contentId) {
        Long total = dsl.select(DSL.count())
                .from(DSL.table(name("content_party_member")))
                .where(TENANT_ID.eq(tenantId))
                .and(CONTENT_ID.eq(UuidBytes.toBytes(contentId.uuid())))
                .and(WITHDRAWN_AT.isNull())
                .fetchOne(record -> record.get(0, Long.class));
        return total == null ? 0L : total;
    }

    @Override
    public Optional<Member> findMember(long tenantId, PublicId contentId, PublicId accountId) {
        return dsl.select(JOINED_AT, WITHDRAWN_AT)
                .from(DSL.table(name("content_party_member")))
                .where(TENANT_ID.eq(tenantId))
                .and(CONTENT_ID.eq(UuidBytes.toBytes(contentId.uuid())))
                .and(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .limit(1)
                .fetchOptional(row -> new Member(accountId,
                        toInstant(java.util.Objects.requireNonNull(row.get(JOINED_AT), "joined_at")),
                        row.get(WITHDRAWN_AT) == null ? null : toInstant(row.get(WITHDRAWN_AT))));
    }

    @Override
    public List<Member> findMembers(long tenantId, PublicId contentId) {
        List<Member> members = new ArrayList<>();
        dsl.select(ACCOUNT_ID, JOINED_AT, WITHDRAWN_AT)
                .from(DSL.table(name("content_party_member")))
                .where(TENANT_ID.eq(tenantId))
                .and(CONTENT_ID.eq(UuidBytes.toBytes(contentId.uuid())))
                .and(WITHDRAWN_AT.isNull())
                .orderBy(JOINED_AT.asc())
                .fetch(row -> {
                    PublicId id = PublicId.parse(UuidBytes.toString(java.util.Objects.requireNonNull(
                            row.get(ACCOUNT_ID), "account_id")));
                    members.add(new Member(id,
                            toInstant(java.util.Objects.requireNonNull(row.get(JOINED_AT), "joined_at")),
                            row.get(WITHDRAWN_AT) == null ? null : toInstant(row.get(WITHDRAWN_AT))));
                    return members;
                });
        return members;
    }

    private static LocalDateTime toLocal(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant toInstant(LocalDateTime local) {
        return local.toInstant(ZoneOffset.UTC);
    }
}
