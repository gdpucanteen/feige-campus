package com.feige.v2.identity.fakes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.AccountStatus;
import com.feige.v2.identity.domain.Credential;
import com.feige.v2.identity.domain.DeviceSession;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.identity.domain.School;
import com.feige.v2.identity.domain.SchoolAccessPolicy;
import com.feige.v2.identity.domain.StudentVerification;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.CredentialRepository;
import com.feige.v2.identity.port.DeviceSessionRepository;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.identity.port.SchoolAccessPolicyRepository;
import com.feige.v2.identity.port.SchoolRepository;
import com.feige.v2.identity.port.StudentVerificationRepository;
import com.feige.v2.identity.port.TenantMembershipRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 身份上下文的内存版仓储：让三条不变量在不起 Docker/DB 的前提下可验证——
 * 版本号 CAS、会话族原子撤销、按游标翻页。
 *
 * <p>这些 fake 刻意把 CAS 冲突与唯一键冲突照实抛出：如果 fake 无条件接受写入，
 * "并发封禁被后写覆盖"这类缺陷就会在测试里被静默掉。
 */
public final class InMemoryRepositories {

    private InMemoryRepositories() {
    }

    public static final class Accounts implements AccountRepository, Snapshotable {

        private final Map<PublicId, Account> rows = new LinkedHashMap<>();
        private int casConflicts;

        @Override
        public Optional<Account> findById(PublicId accountId) {
            return Optional.ofNullable(rows.get(accountId));
        }

        @Override
        public Optional<Account> findByCredentialId(PublicId credentialId) {
            return rows.values().stream().filter(a -> a.credentialId().equals(credentialId)).findFirst();
        }

        @Override
        public Account insert(Account account) {
            if (account.version() != 1L) {
                throw new IllegalStateException("新增账号的 version 必须为 1");
            }
            if (rows.putIfAbsent(account.accountId(), account) != null) {
                throw ErrorCode.CONFLICT.of("账号已存在");
            }
            return account;
        }

        @Override
        public Account update(Account next, long expectedVersion) {
            Account stored = rows.get(next.accountId());
            if (stored == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("账号不存在");
            }
            if (stored.version() != expectedVersion || next.version() != expectedVersion + 1) {
                casConflicts++;
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("账号并发写入");
            }
            rows.put(next.accountId(), next);
            return next;
        }

        @Override
        public CursorPage<Account> listByTenant(long tenantId, PublicId afterAccountId, int limit) {
            List<Account> page = rows.values().stream()
                    .filter(a -> a.tenantId() == tenantId)
                    .filter(a -> afterAccountId == null || PublicId.compare(a.accountId(), afterAccountId) > 0)
                    .sorted(Comparator.comparing(Account::accountId, PublicId::compare))
                    .limit(limit + 1L)
                    .toList();
            return pageOf(page, limit, a -> a.accountId().value());
        }

        @Override
        public List<Account> findExpiredBans(Instant now, int limit) {
            return rows.values().stream()
                    .filter(a -> a.status() == AccountStatus.DISABLED)
                    .filter(a -> a.bannedUntil() != null && !a.bannedUntil().isAfter(now))
                    .limit(Math.max(1, limit))
                    .toList();
        }

        public int casConflicts() {
            return casConflicts;
        }

        public int size() {
            return rows.size();
        }

        @Override
        public Object snapshotState() {
            return new LinkedHashMap<>(rows);
        }

        @Override
        @SuppressWarnings("unchecked")
        public void restoreState(Object state) {
            rows.clear();
            rows.putAll((Map<PublicId, Account>) state);
        }
    }

    public static final class Credentials implements CredentialRepository, Snapshotable {

        private final Map<PublicId, Credential> rows = new LinkedHashMap<>();
        private final Map<String, PublicId> byIdentifier = new LinkedHashMap<>();

        @Override
        public Optional<Credential> findByIdentifier(String identifier) {
            PublicId id = byIdentifier.get(Credential.normalize(identifier));
            return Optional.ofNullable(id == null ? null : rows.get(id));
        }

        @Override
        public Optional<Credential> findByAccountId(PublicId accountId) {
            return rows.values().stream().filter(c -> c.accountId().equals(accountId)).findFirst();
        }

        @Override
        public Optional<Credential> findById(PublicId credentialId) {
            return Optional.ofNullable(rows.get(credentialId));
        }

        @Override
        public boolean identifierTaken(String identifier) {
            return byIdentifier.containsKey(Credential.normalize(identifier));
        }

        @Override
        public Credential insert(Credential credential) {
            if (byIdentifier.putIfAbsent(credential.identifier(), credential.credentialId()) != null) {
                throw ErrorCode.CONFLICT.of("登录名唯一索引冲突");
            }
            rows.put(credential.credentialId(), credential);
            return credential;
        }

        @Override
        public Credential update(Credential next, long expectedVersion) {
            Credential stored = rows.get(next.credentialId());
            if (stored == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("凭据不存在");
            }
            if (stored.version() != expectedVersion || next.version() != expectedVersion + 1) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("凭据并发写入");
            }
            rows.put(next.credentialId(), next);
            byIdentifier.put(next.identifier(), next.credentialId());
            return next;
        }

        /** 与真库同语义：只刷 last_used_at，不递增 version（成功登录不属于凭据变更）。 */
        @Override
        public void markUsed(PublicId credentialId, Instant usedAt) {
            Credential stored = rows.get(credentialId);
            if (stored == null) {
                return;
            }
            rows.put(credentialId, stored.withLastUsedAt(usedAt));
        }

        @Override
        public Object snapshotState() {
            return new CredentialsState(new LinkedHashMap<>(rows), new LinkedHashMap<>(byIdentifier));
        }

        @Override
        public void restoreState(Object state) {
            CredentialsState snapshot = (CredentialsState) state;
            rows.clear();
            rows.putAll(snapshot.rows());
            byIdentifier.clear();
            byIdentifier.putAll(snapshot.byIdentifier());
        }

        private record CredentialsState(Map<PublicId, Credential> rows, Map<String, PublicId> byIdentifier) {
        }
    }

    /**
     * 设备会话内存版。
     *
     * <p>哈希索引只增不减：撤销/轮换后的父会话仍要能被 refresh 明文查到，
     * 否则重放检测在测试里就永远命中不了。
     */
    public static final class DeviceSessions implements DeviceSessionRepository, Snapshotable {

        private final Map<PublicId, DeviceSession> rows = new LinkedHashMap<>();
        private final Map<String, PublicId> byRefreshHash = new LinkedHashMap<>();

        @Override
        public Optional<DeviceSession> findBySessionId(PublicId sessionId) {
            return Optional.ofNullable(rows.get(sessionId));
        }

        @Override
        public Optional<DeviceSession> findByRefreshTokenHash(String refreshTokenHash) {
            return Optional.ofNullable(byRefreshHash.get(refreshTokenHash)).map(rows::get);
        }

        @Override
        public List<DeviceSession> findByFamily(PublicId familyId) {
            return rows.values().stream().filter(s -> s.sameFamilyAs(familyId)).toList();
        }

        @Override
        public List<DeviceSession> findByAccount(PublicId accountId) {
            return rows.values().stream().filter(s -> s.belongsTo(accountId)).toList();
        }

        @Override
        public DeviceSession insert(DeviceSession session) {
            if (rows.putIfAbsent(session.sessionId(), session) != null) {
                throw ErrorCode.CONFLICT.of("会话已存在");
            }
            if (byRefreshHash.putIfAbsent(session.refreshTokenHash(), session.sessionId()) != null) {
                throw ErrorCode.CONFLICT.of("refresh 哈希唯一索引冲突");
            }
            return session;
        }

        @Override
        public DeviceSession update(DeviceSession next, long expectedVersion) {
            DeviceSession stored = rows.get(next.sessionId());
            if (stored == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("设备会话不存在");
            }
            if (stored.version() != expectedVersion || next.version() != expectedVersion + 1) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("会话并发写入");
            }
            rows.put(next.sessionId(), next);
            return next;
        }

        @Override
        public int revokeFamily(PublicId familyId, PublicId actorId, RevocationReason reason, Instant now) {
            int revoked = 0;
            for (DeviceSession session : findByFamily(familyId)) {
                Optional<DeviceSession> next = session.tryRevoke(actorId, reason, now);
                if (next.isPresent()) {
                    rows.put(session.sessionId(), next.get());
                    revoked++;
                }
            }
            return revoked;
        }

        @Override
        public int revokeAllForAccount(PublicId accountId, PublicId actorId, RevocationReason reason, Instant now) {
            int revoked = 0;
            for (DeviceSession session : findByAccount(accountId)) {
                if (session.status().usable()) {
                    revoked += revokeFamily(session.familyId(), actorId, reason, now);
                }
            }
            return revoked;
        }

        public int size() {
            return rows.size();
        }

        @Override
        public Object snapshotState() {
            return new DeviceSessionsState(new LinkedHashMap<>(rows), new LinkedHashMap<>(byRefreshHash));
        }

        @Override
        public void restoreState(Object state) {
            DeviceSessionsState snapshot = (DeviceSessionsState) state;
            rows.clear();
            rows.putAll(snapshot.rows());
            byRefreshHash.clear();
            byRefreshHash.putAll(snapshot.byRefreshHash());
        }

        private record DeviceSessionsState(Map<PublicId, DeviceSession> rows, Map<String, PublicId> byRefreshHash) {
        }
    }

    public static final class StudentVerifications implements StudentVerificationRepository {

        private final Map<PublicId, Slot> slots = new LinkedHashMap<>();

        @Override public List<StudentVerification> expiredOccupants(long school, PublicId account, String hmac, Instant now) {
            return rows.values().stream().filter(v -> v.schoolId() == school && v.dueForExpiry(now)
                    && (v.accountId().equals(account) || v.studentNumber().hmacIndex().equals(hmac))).toList();
        }
        @Override public void insertSlot(Slot slot) { slots.put(slot.id(), slot); }
        @Override public Optional<Slot> slot(long school, PublicId id, long version) {
            return slots.values().stream().filter(s -> s.schoolId() == school && s.verificationId().equals(id)
                    && s.version() == version).findFirst();
        }
        private void setSlot(Slot s, String status, Instant expires, Instant purge) {
            slots.put(s.id(), new Slot(s.id(), s.schoolId(), s.verificationId(), s.version(),
                    s.stagingKey(), s.sealedKey(), status, expires, purge));
        }
        @Override public void renewSlot(Slot s, Instant expires, Instant purge) { setSlot(s, "STAGED", expires, purge); }
        @Override public void confirmSlot(Slot s, com.feige.v2.identity.port.VerificationEvidencePort.FrozenEvidence frozen) {
            setSlot(s, "CONFIRMED", s.uploadExpiresAt(), null);
        }
        @Override public void schedulePurge(long school, PublicId id, Instant purge) {
            slots.values().stream().filter(s -> s.schoolId() == school && s.verificationId().equals(id)
                            && ("CONFIRMED".equals(s.status()) || "LEGACY".equals(s.status()))
                            && (s.purgeAfter() == null || s.purgeAfter().isAfter(purge))).toList()
                    .forEach(s -> setSlot(s, s.status(), s.uploadExpiresAt(), purge));
        }
        @Override public List<Slot> dueSlots(Instant now, int limit) {
            return slots.values().stream().filter(s -> s.purgeAfter() != null && !s.purgeAfter().isAfter(now)
                    && !s.uploadExpiresAt().isAfter(now)).limit(limit).toList();
        }
        @Override public boolean claimPurge(Slot s, Instant now) {
            setSlot(s, "PURGING", s.uploadExpiresAt(), now.plusSeconds(300));
            return true;
        }
        @Override public void completePurge(Slot s) { setSlot(s, "PURGED", s.uploadExpiresAt(), null); }
        @Override public void retryPurge(Slot s, Instant retry) { setSlot(s, "PURGING", s.uploadExpiresAt(), retry); }

        private final Map<PublicId, StudentVerification> rows = new LinkedHashMap<>();

        @Override
        public Optional<StudentVerification> findById(PublicId verificationId) {
            return Optional.ofNullable(rows.get(verificationId));
        }

        @Override
        public Optional<StudentVerification> findOccupyingSlot(PublicId accountId, long schoolId, Instant now) {
            return matching(v -> v.accountId().equals(accountId) && v.schoolId() == schoolId && v.occupiesSlot(now));
        }

        @Override
        public Optional<StudentVerification> findOccupyingHmacIndex(String hmacIndex, long schoolId,
                                                                    PublicId excludeAccountId, Instant now) {
            return matching(v -> v.studentNumber().hmacIndex().equals(hmacIndex)
                    && v.schoolId() == schoolId
                    && !v.accountId().equals(excludeAccountId)
                    && v.occupiesSlot(now));
        }

        @Override
        public List<StudentVerification> findByAccountAndSchool(PublicId accountId, long schoolId) {
            return rows.values().stream()
                    .filter(v -> v.accountId().equals(accountId) && v.schoolId() == schoolId)
                    .sorted(Comparator.comparing(StudentVerification::submittedAt))
                    .toList();
        }

        @Override
        public Optional<StudentVerification> findLatestForAccount(PublicId accountId, long schoolId, Instant now) {
            // 优先返回仍占坑的记录：审核中的历史记录不得掩盖"当前有效结论"。
            return findOccupyingSlot(accountId, schoolId, now)
                    .or(() -> matching(v -> v.accountId().equals(accountId) && v.schoolId() == schoolId));
        }

        @Override
        public CursorPage<StudentVerification> listForReview(long schoolId, VerificationStatus status,
                                                             PublicId afterVerificationId, int limit, StudentVerification.Progress progress) {
            List<StudentVerification> page = rows.values().stream()
                    .filter(v -> v.schoolId() == schoolId && v.status() == status)
                    .filter(v -> progress == null || progress == v.material().progress())
                    .filter(v -> afterVerificationId == null
                            || PublicId.compare(v.verificationId(), afterVerificationId) > 0)
                    .sorted(Comparator.comparing(StudentVerification::verificationId, PublicId::compare))
                    .limit(limit + 1L)
                    .toList();
            return pageOf(page, limit, v -> v.verificationId().value());
        }

        @Override
        public List<StudentVerification> findDueForExpiry(Instant now, PublicId afterVerificationId, int limit) {
            return rows.values().stream()
                    .filter(v -> v.dueForExpiry(now))
                    .filter(v -> v.status() != VerificationStatus.EXPIRED)
                    .filter(v -> afterVerificationId == null
                            || PublicId.compare(v.verificationId(), afterVerificationId) > 0)
                    .sorted(Comparator.comparing(StudentVerification::verificationId, PublicId::compare))
                    .limit(limit)
                    .toList();
        }

        @Override
        public StudentVerification insert(StudentVerification verification) {
            if (verification.version() != 1L) {
                throw new IllegalStateException("新增认证记录的 version 必须为 1");
            }
            if (rows.putIfAbsent(verification.verificationId(), verification) != null) {
                throw ErrorCode.CONFLICT.of("认证记录已存在");
            }
            return verification;
        }

        @Override
        public StudentVerification update(StudentVerification next, long expectedVersion) {
            StudentVerification stored = rows.get(next.verificationId());
            if (stored == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("认证记录不存在");
            }
            if (stored.version() != expectedVersion || next.version() != expectedVersion + 1) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("认证记录并发写入");
            }
            rows.put(next.verificationId(), next);
            return next;
        }

        public int size() {
            return rows.size();
        }

        private Optional<StudentVerification> matching(java.util.function.Predicate<StudentVerification> predicate) {
            return rows.values().stream().filter(predicate)
                    .max(Comparator.comparing(StudentVerification::submittedAt));
        }
    }

    public static final class Schools implements SchoolRepository {

        private final Map<Long, School> rows = new LinkedHashMap<>();

        @Override
        public Optional<School> findBySchoolId(long schoolId) {
            return Optional.ofNullable(rows.get(schoolId));
        }

        @Override
        public List<School> findBySchoolIds(Collection<Long> schoolIds) {
            return schoolIds.stream().map(rows::get).filter(Objects::nonNull).toList();
        }

        @Override
        public List<School> findAll() {
            return rows.values().stream()
                    .sorted(java.util.Comparator.comparingLong(School::schoolId))
                    .toList();
        }

        @Override
        public long nextSchoolId() {
            return rows.keySet().stream().max(Long::compare).orElse(0L) + 1;
        }

        @Override
        public School insert(School school) {
            if (rows.putIfAbsent(school.schoolId(), school) != null) {
                throw ErrorCode.CONFLICT.of("学校已存在");
            }
            return school;
        }

        @Override
        public School update(School next, long expectedVersion) {
            School stored = rows.get(next.schoolId());
            requireCas(stored, stored.version(), next.version(), expectedVersion, "学校");
            rows.put(next.schoolId(), next);
            return next;
        }

        @Override
        public boolean exists(PublicId aggregateId) {
            return rows.values().stream().anyMatch(s -> s.aggregateId().equals(aggregateId));
        }
    }

    public static final class AccessPolicies implements SchoolAccessPolicyRepository {

        private final Map<Long, SchoolAccessPolicy> rows = new LinkedHashMap<>();

        @Override
        public SchoolAccessPolicy lockForIntake(long schoolId) { return findBySchoolId(schoolId).orElseThrow(); }

        @Override
        public Optional<SchoolAccessPolicy> findBySchoolId(long schoolId) {
            return Optional.ofNullable(rows.get(schoolId));
        }

        @Override
        public List<SchoolAccessPolicy> findBySchoolIds(Collection<Long> schoolIds) {
            return schoolIds.stream().map(rows::get).filter(Objects::nonNull).toList();
        }

        @Override
        public SchoolAccessPolicy insert(SchoolAccessPolicy policy) {
            if (rows.putIfAbsent(policy.schoolId(), policy) != null) {
                throw ErrorCode.CONFLICT.of("学校策略已存在");
            }
            return policy;
        }

        @Override
        public SchoolAccessPolicy update(SchoolAccessPolicy next, long expectedPolicyVersion) {
            SchoolAccessPolicy stored = rows.get(next.schoolId());
            requireCas(stored, stored.policyVersion(), next.policyVersion(), expectedPolicyVersion, "学校策略");
            rows.put(next.schoolId(), next);
            return next;
        }
    }

    /**
     * 关系仓储内存版：键是 membershipId，唯一性对齐真库的
     * {@code uk_membership (tenant_id, account_id, role)}——同校多角色是合法事实，
     * 生效选择由 {@code MembershipSelection} 的确定性次序负责。
     */
    public static final class Memberships implements TenantMembershipRepository {

        private final Map<PublicId, TenantMembership> rows = new LinkedHashMap<>();

        @Override
        public List<TenantMembership> findAllByAccountAndTenant(PublicId accountId, long schoolId) {
            return rows.values().stream()
                    .filter(m -> m.accountId().equals(accountId) && m.schoolId() == schoolId)
                    .sorted(Comparator.comparing(TenantMembership::membershipId, PublicId::compare))
                    .toList();
        }

        @Override
        public List<TenantMembership> listByAccount(PublicId accountId) {
            return rows.values().stream()
                    .filter(m -> m.accountId().equals(accountId))
                    .sorted(Comparator.comparing(TenantMembership::membershipId, PublicId::compare))
                    .toList();
        }

        @Override
        public List<TenantMembership> listBySchool(long schoolId, int limit) {
            return rows.values().stream()
                    .filter(m -> m.schoolId() == schoolId)
                    .sorted(Comparator.comparing(TenantMembership::membershipId, PublicId::compare))
                    .limit(limit)
                    .toList();
        }

        @Override
        public long countActiveBySchool(long schoolId) {
            return rows.values().stream().filter(m -> m.schoolId() == schoolId)
                    .filter(m -> m.status().grantsAccess())
                    .count();
        }

        @Override
        public TenantMembership insert(TenantMembership membership) {
            boolean tripleTaken = rows.values().stream().anyMatch(m ->
                    m.accountId().equals(membership.accountId())
                            && m.schoolId() == membership.schoolId()
                            && m.role() == membership.role());
            if (tripleTaken) {
                throw ErrorCode.CONFLICT.of("账号-学校关系唯一索引冲突");
            }
            if (rows.putIfAbsent(membership.membershipId(), membership) != null) {
                throw ErrorCode.CONFLICT.of("账号-学校关系已存在");
            }
            return membership;
        }

        @Override
        public TenantMembership update(TenantMembership next, long expectedVersion) {
            TenantMembership stored = rows.get(next.membershipId());
            requireCas(stored, stored == null ? 0L : stored.version(), next.version(), expectedVersion,
                    "账号-学校关系");
            rows.put(next.membershipId(), next);
            return next;
        }

        public int size() {
            return rows.size();
        }
    }

    public static final class IdempotencyLog implements IdempotentRequestLog {

        private final Map<String, RecordedResult> rows = new LinkedHashMap<>();

        @Override
        public Optional<RecordedResult> find(String scopedKey) {
            return Optional.ofNullable(rows.get(scopedKey));
        }

        @Override
        public synchronized boolean tryReserve(String scopedKey, String requestFingerprint, Instant occurredAt) {
            if (rows.containsKey(scopedKey)) {
                return false;
            }
            rows.put(scopedKey, new RecordedResult(requestFingerprint, null, occurredAt));
            return true;
        }

        @Override
        public synchronized void complete(String scopedKey, String requestFingerprint, String resultRef, Instant occurredAt) {
            RecordedResult existing = rows.get(scopedKey);
            if (existing == null || existing.resultRef() == null) {
                rows.put(scopedKey, new RecordedResult(requestFingerprint, resultRef, occurredAt));
            }
        }

        @Override
        public synchronized void abandon(String scopedKey) {
            RecordedResult existing = rows.get(scopedKey);
            if (existing != null && existing.resultRef() == null) {
                rows.remove(scopedKey);
            }
        }

        @Override
        public synchronized void record(String scopedKey, String requestFingerprint, String resultRef, Instant occurredAt) {
            rows.putIfAbsent(scopedKey, new RecordedResult(requestFingerprint, resultRef, occurredAt));
        }

        public int size() {
            return rows.size();
        }
    }

    /** 与真实分页一致：多取一条判断 hasMore，游标是本页最后一条的对外标识。 */
    static <T> CursorPage<T> pageOf(List<T> fetched, int limit, java.util.function.Function<T, String> cursorOf) {
        boolean hasMore = fetched.size() > limit;
        List<T> items = new ArrayList<>(hasMore ? fetched.subList(0, limit) : fetched);
        String cursor = hasMore ? cursorOf.apply(items.get(items.size() - 1)) : null;
        return new CursorPage<>(items, cursor, hasMore);
    }

    static void requireCas(Object stored, long storedVersion, long nextVersion, long expectedVersion, String what) {
        if (stored == null) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of(what + "不存在");
        }
        if (storedVersion != expectedVersion || nextVersion != expectedVersion + 1) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(what + "并发写入：期望版本 " + expectedVersion);
        }
    }
}
