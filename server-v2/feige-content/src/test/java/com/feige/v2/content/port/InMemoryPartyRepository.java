package com.feige.v2.content.port;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.feige.v2.content.domain.PartyFacts;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 组局事实的进程内桩：同语义实现 join 的容量/截止/关闭裁决，供应用服务边界测试。
 *
 * <p>审查整改（2026-11-06）：与生产 {@code JooqPartyRepository} 语义对齐——
 * (1) 缺组局行如实 {@code RESOURCE_NOT_FOUND}（此前假桩返回 FULL/409，测不到 404 分支）；
 * (2) 截止边界与生产同谓词 {@code !now.isBefore(deadline)}（恰在截止点拒绝）；
 * (3) 移除 {@code System.out.println} 调试残留；
 * (4) 已入局者重发报名先于截止检查返回幂等（与生产一致）；
 * (5) 关闭事实（{@code closedAt}）与 {@link #close} 支持。
 */
public final class InMemoryPartyRepository implements PartyRepository {

    /** 可变行：facts 不可变，成员列表与计数随 join/quit 演进。 */
    public static final class Row {
        public final PublicId contentId;
        public final PartyFacts facts;
        public final List<Member> members = new ArrayList<>();
        public int signedUpCount;
        public Instant closedAt;

        Row(PublicId contentId, PartyFacts facts) {
            this.contentId = contentId;
            this.facts = facts;
        }
    }

    private final Map<PublicId, Row> rows = new ConcurrentHashMap<>();

    public Optional<Row> row(PublicId contentId) {
        return Optional.ofNullable(rows.get(contentId));
    }

    @Override
    public void saveFacts(long tenantId, PublicId contentId, PartyFacts facts) {
        rows.computeIfAbsent(contentId, id -> new Row(id, facts));
    }

    /** 测试辅助：无条件覆盖组局事实（真实仓储里不存在此语义——真实路径只在发布时落一次）。 */
    public void forceFacts(long tenantId, PublicId contentId, PartyFacts facts) {
        rows.put(contentId, new Row(contentId, facts));
    }

    @Override
    public Optional<PartyRow> find(long tenantId, PublicId contentId) {
        Row row = rows.get(contentId);
        return row == null ? Optional.empty()
                : Optional.of(new PartyRow(contentId, row.facts, row.signedUpCount, row.closedAt));
    }

    @Override
    public List<PartyRow> findByContentIds(long tenantId, List<PublicId> contentIds) {
        return contentIds.stream().map(rows::get).filter(Objects::nonNull)
                .map(row -> new PartyRow(row.contentId, row.facts, row.signedUpCount, row.closedAt))
                .toList();
    }

    @Override
    public JoinOutcome join(long tenantId, PublicId contentId, PublicId accountId, Instant now) {
        Row row = rows.get(contentId);
        if (row == null) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("组局事实不存在: " + contentId);
        }
        if (row.closedAt != null) {
            return JoinOutcome.CLOSED;
        }
        // 幂等先于截止：已入局的人重发报名不因弱网被卡成"已截止"（与生产同序）。
        Optional<Member> preExisting = row.members.stream()
                .filter(member -> member.accountId().equals(accountId)).findFirst();
        if (preExisting.isPresent() && preExisting.get().active()) {
            return JoinOutcome.ALREADY_JOINED;
        }
        Instant deadline = row.facts.effectiveDeadline();
        if (!now.isBefore(deadline)) {
            return JoinOutcome.DEADLINE_PASSED;
        }
        if (preExisting.isPresent()) {
            // 退出后再报名：条件重新激活。
            row.members.remove(preExisting.get());
            row.members.add(new Member(accountId, now, null));
            row.signedUpCount += 1;
            return JoinOutcome.REJOINED;
        }
        long active = row.members.stream().filter(Member::active).count();
        if (active >= row.facts.capacity()) {
            return JoinOutcome.FULL;
        }
        row.members.add(new Member(accountId, now, null));
        row.signedUpCount += 1;
        return JoinOutcome.JOINED;
    }

    @Override
    public QuitOutcome quit(long tenantId, PublicId contentId, PublicId accountId, Instant now) {
        Row row = rows.get(contentId);
        if (row == null) {
            return QuitOutcome.NOT_A_MEMBER;
        }
        Optional<Member> mine = row.members.stream()
                .filter(member -> member.accountId().equals(accountId)).findFirst();
        if (mine.isEmpty()) {
            return QuitOutcome.NOT_A_MEMBER;
        }
        if (!mine.get().active()) {
            return QuitOutcome.ALREADY_QUIT;
        }
        row.members.remove(mine.get());
        row.members.add(new Member(accountId, mine.get().joinedAt(), now));
        row.signedUpCount = Math.max(0, row.signedUpCount - 1);
        return QuitOutcome.QUIT;
    }

    @Override
    public boolean close(long tenantId, PublicId contentId, Instant now) {
        Row row = rows.get(contentId);
        if (row == null) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("组局事实不存在: " + contentId);
        }
        if (row.closedAt != null) {
            return false;
        }
        row.closedAt = now;
        return true;
    }

    @Override
    public long countActive(long tenantId, PublicId contentId) {
        Row row = rows.get(contentId);
        return row == null ? 0 : row.members.stream().filter(Member::active).count();
    }

    @Override
    public Optional<Member> findMember(long tenantId, PublicId contentId, PublicId accountId) {
        Row row = rows.get(contentId);
        if (row == null) {
            return Optional.empty();
        }
        return row.members.stream().filter(member -> member.accountId().equals(accountId)).findFirst();
    }

    @Override
    public List<Member> findMembers(long tenantId, PublicId contentId) {
        Row row = rows.get(contentId);
        return row == null ? List.of() : List.copyOf(row.members);
    }
}
