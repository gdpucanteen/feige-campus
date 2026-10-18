package com.feige.v2.content.port;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.feige.v2.content.domain.PartyFacts;
import com.feige.v2.content.port.PartyRepository;
import com.feige.v2.kernel.id.PublicId;

/** 组局事实的进程内桩：同语义实现 join 的容量/截止裁决，供应用服务边界测试。 */
public final class InMemoryPartyRepository implements PartyRepository {

    /** 可变行：facts 不可变，成员列表与计数随 join/quit 演进。 */
    public static final class Row {
        public final PublicId contentId;
        public final PartyFacts facts;
        public final List<Member> members = new ArrayList<>();
        public int signedUpCount;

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
                : Optional.of(new PartyRow(contentId, row.facts, row.signedUpCount));
    }

    @Override
    public List<PartyRow> findByContentIds(long tenantId, List<PublicId> contentIds) {
        return contentIds.stream().map(rows::get).filter(Objects::nonNull)
                .map(row -> new PartyRow(row.contentId, row.facts, row.signedUpCount))
                .toList();
    }

    @Override
    public JoinOutcome join(long tenantId, PublicId contentId, PublicId accountId, Instant now) {
        Row row = rows.get(contentId);
        if (row == null) {
            return JoinOutcome.FULL;
        }
        Instant deadline = row.facts.signupDeadlineAt() != null
                ? row.facts.signupDeadlineAt()
                : row.facts.partyAt();
        System.out.println("DEBUG-JOIN deadline=" + deadline + " now=" + now);
        if (deadline != null && now.isAfter(deadline)) {
            return JoinOutcome.DEADLINE_PASSED;
        }
        Optional<Member> mine = row.members.stream()
                .filter(member -> member.accountId().equals(accountId)).findFirst();
        if (mine.isPresent()) {
            if (mine.get().active()) {
                return JoinOutcome.ALREADY_JOINED;
            }
            row.members.remove(mine.get());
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
