package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.ContentAccessGateway;
import com.feige.v2.platform.port.PolicyFilter;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * 内容可见性判定端口（{@code ContentAccessGateway}）的 jOOQ 只读实现。
 *
 * <p>策略事实的来源：
 * <ul>
 *   <li><b>内容快照</b>：{@code content} 表发布时固化的列（{@code visibility / anonymous /
 *       author_pseudonym_id / author_verification / author_verification_school_id /
 *       policy_version}）——V1 建表时就在，"immutable visibility snapshot" 的物理载体；</li>
 *   <li><b>学校策略开关</b>：{@code school.access_policy_mode / policy_version}（V1），
 *       学校是 GLOBAL 表，主键即端口入参 tenantId；</li>
 *   <li><b>判定规则</b>与 {@code V2PlatformTestFakes.FakeAccessGateway}（附录A §5.2 三档模式）
 *       一致：owner 直通；PRIVATE/FRIENDS_ONLY 恒拒；SCHOOL_ONLY 校验活动租户；
 *       作者未认证不受策略限制；开启后 VERIFIED_ONLY 看认证、VERIFIED_SAME_SCHOOL
 *       再看认证校一致。批量方法用同一规则，缺失内容不出现在结果里。</li>
 * </ul>
 * 本类不做掩码执行（正文解密、占位替换），只返回结论与下推条件——执行在各出口。
 */
public final class JooqContentAccessGateway implements ContentAccessGateway {

    private static final Table<?> CONTENT = table(name("content"));
    private static final Table<?> SCHOOL = table(name("school"));

    private static final Field<byte[]> C_ID = field(name("content", "id"), byte[].class);
    private static final Field<Long> C_TENANT = field(name("content", "tenant_id"), Long.class);
    private static final Field<byte[]> C_AUTHOR = field(name("content", "author_id"), byte[].class);
    private static final Field<String> C_VISIBILITY = field(name("content", "visibility"), String.class);
    private static final Field<Boolean> C_ANONYMOUS = field(name("content", "anonymous"), Boolean.class);
    private static final Field<byte[]> C_PSEUDONYM =
            field(name("content", "author_pseudonym_id"), byte[].class);
    private static final Field<String> C_AUTHOR_VERIFICATION =
            field(name("content", "author_verification"), String.class);
    private static final Field<Long> C_AUTHOR_VERIFICATION_SCHOOL =
            field(name("content", "author_verification_school_id"), Long.class);
    private static final Field<Long> C_POLICY_VERSION =
            field(name("content", "policy_version"), Long.class);

    private static final Field<Long> S_SCHOOL_ID = field(name("school", "id"), Long.class);
    private static final Field<String> S_MODE = field(name("school", "access_policy_mode"), String.class);
    private static final Field<Long> S_POLICY_VERSION = field(name("school", "policy_version"), Long.class);

    private static final Set<String> DENIED_STATES = Set.of("DRAFT", "UNDER_REVIEW", "HIDDEN", "DELETED",
            "ARCHIVED");

    private final DSLContext dsl;

    public JooqContentAccessGateway(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public AccessDecision decide(ViewerAccess viewer, ContentVisibilitySnapshot snapshot) {
        Objects.requireNonNull(viewer, "viewer");
        if (snapshot == null) {
            return AccessDecision.deny(ErrorCode.CONTENT_VISIBILITY_DENIED);
        }
        return decide(viewer, snapshot, policyMode(snapshot.contentSchoolId()));
    }

    @Override
    public Map<PublicId, AccessDecision> decideBatch(ViewerAccess viewer, Collection<PublicId> contentIds) {
        Objects.requireNonNull(viewer, "viewer");
        Map<PublicId, AccessDecision> result = new LinkedHashMap<>();
        if (contentIds == null || contentIds.isEmpty()) {
            return result;
        }
        List<ContentVisibilitySnapshot> snapshots = new ArrayList<>();
        dsl.select(snapshotColumns())
                .from(CONTENT)
                .where(C_ID.in(contentIds.stream().map(PlatformValues::bytes).toList()))
                .fetch()
                .forEach(row -> snapshots.add(mapSnapshot(row)));
        // 学校开关批量取：同校内容共享一次策略读取，判定规则与单条完全一致
        Set<Long> schools = new HashSet<>();
        snapshots.forEach(snapshot -> schools.add(snapshot.contentSchoolId()));
        Map<Long, SchoolAccessPolicyMode> modes = new LinkedHashMap<>();
        if (!schools.isEmpty()) {
            dsl.select(S_SCHOOL_ID, S_MODE)
                    .from(SCHOOL)
                    .where(S_SCHOOL_ID.in(schools))
                    .fetch()
                    .forEach(row -> modes.put(row.get(S_SCHOOL_ID), parseMode(row.get(S_MODE))));
        }
        for (ContentVisibilitySnapshot snapshot : snapshots) {
            result.put(snapshot.contentId(),
                    decide(viewer, snapshot, modes.getOrDefault(snapshot.contentSchoolId(),
                            SchoolAccessPolicyMode.OFF)));
        }
        return result;
    }

    @Override
    public Optional<ContentVisibilitySnapshot> visibilitySnapshot(PublicId contentId) {
        return dsl.select(snapshotColumns())
                .from(CONTENT)
                .where(C_ID.eq(bytes(contentId)))
                .limit(1)
                .fetch(this::mapSnapshot)
                .stream()
                .findFirst();
    }

    @Override
    public PolicyFilter policyFilterFor(ViewerAccess viewer) {
        Objects.requireNonNull(viewer, "viewer");
        long tenantId = viewer.activeTenantId();
        Record policy = dsl.select(S_MODE, S_POLICY_VERSION)
                .from(SCHOOL)
                .where(S_SCHOOL_ID.eq(tenantId))
                .limit(1)
                .fetchOne();
        SchoolAccessPolicyMode mode = policy == null ? SchoolAccessPolicyMode.OFF
                : parseMode(policy.get(S_MODE));
        long policyVersion = policy == null ? 1L : requireColumn(policy.get(S_POLICY_VERSION),
                "policy_version", "School", tenantId);
        // 下推条件只收窄不放宽：未认证/不同校时学校范围直接为空集（只命中无学校范围的公开文档）
        Set<Long> readableSchools;
        boolean verifiedOnly;
        boolean sameSchoolOnly = false;
        switch (mode) {
            case VERIFIED_SAME_SCHOOL -> {
                verifiedOnly = true;
                sameSchoolOnly = true;
                readableSchools = viewer.verified() ? Set.of(tenantId) : Set.of();
            }
            case VERIFIED_ONLY -> {
                verifiedOnly = true;
                readableSchools = viewer.verified() ? Set.of(tenantId) : Set.of();
            }
            case OFF -> {
                verifiedOnly = false;
                readableSchools = Set.of(tenantId);
            }
            default -> {
                verifiedOnly = true;
                readableSchools = Set.of();
            }
        }
        return new PolicyFilter(tenantId, policyVersion, readableSchools, verifiedOnly, viewer.verified(),
                sameSchoolOnly, viewer.verificationSchoolId(), viewer.actorId(), DENIED_STATES);
    }

    @Override
    public SchoolAccessPolicyMode policyMode(long tenantId) {
        Record row = dsl.select(S_MODE)
                .from(SCHOOL)
                .where(S_SCHOOL_ID.eq(tenantId))
                .limit(1)
                .fetchOne();
        return row == null ? SchoolAccessPolicyMode.OFF : parseMode(row.get(S_MODE));
    }

    @Override
    public long currentPolicyVersion(long tenantId) {
        Record row = dsl.select(S_POLICY_VERSION)
                .from(SCHOOL)
                .where(S_SCHOOL_ID.eq(tenantId))
                .limit(1)
                .fetchOne();
        return row == null ? 1L : requireColumn(row.get(S_POLICY_VERSION), "policy_version",
                "School", tenantId);
    }

    @Override
    public List<PublicId> exposedAuthorIds(Collection<ContentVisibilitySnapshot> snapshots) {
        if (snapshots == null || snapshots.isEmpty()) {
            return List.of();
        }
        // 匿名内容返回稳定别名，绝不返回真实作者 ID（快照的 exposedAuthorId 语义）
        return snapshots.stream().map(ContentVisibilitySnapshot::exposedAuthorId).toList();
    }

    // ------------------------------------------------------------ decision core

    private AccessDecision decide(ViewerAccess viewer, ContentVisibilitySnapshot snapshot,
                                  SchoolAccessPolicyMode mode) {
        boolean owner = viewer.actorId() != null && viewer.actorId().equals(snapshot.authorId());
        if (owner) {
            return snapshot.anonymous() ? AccessDecision.allowWithMask() : AccessDecision.allow();
        }
        switch (snapshot.visibility()) {
            case PRIVATE, FRIENDS_ONLY -> {
                return AccessDecision.deny(ErrorCode.CONTENT_VISIBILITY_DENIED);
            }
            case SCHOOL_ONLY -> {
                if (viewer.activeTenantId() != snapshot.contentSchoolId()) {
                    return AccessDecision.deny(ErrorCode.TENANT_MISMATCH);
                }
            }
            case PUBLIC -> {
                // 继续走认证策略
            }
            default -> {
                return AccessDecision.deny(ErrorCode.CONTENT_VISIBILITY_DENIED);
            }
        }
        boolean authorVerified = snapshot.authorVerification() != null
                && snapshot.authorVerification().verified();
        if (!authorVerified || !mode.enabled()) {
            return snapshot.anonymous() ? AccessDecision.allowWithMask() : AccessDecision.allow();
        }
        boolean granted = switch (mode) {
            case VERIFIED_ONLY -> viewer.verified();
            case VERIFIED_SAME_SCHOOL -> viewer.verified()
                    && viewer.verificationSchoolId() != null
                    && Objects.equals(viewer.verificationSchoolId(), snapshot.authorVerificationSchoolId());
            default -> false;
        };
        if (!granted) {
            return AccessDecision.deny(snapshot.denialCode());
        }
        return snapshot.anonymous() ? AccessDecision.allowWithMask() : AccessDecision.allow();
    }

    // ------------------------------------------------------------ row mapping

    private Field<?>[] snapshotColumns() {
        return new Field<?>[] {C_ID, C_TENANT, C_AUTHOR, C_VISIBILITY, C_ANONYMOUS, C_PSEUDONYM,
                C_AUTHOR_VERIFICATION, C_AUTHOR_VERIFICATION_SCHOOL, C_POLICY_VERSION};
    }

    private ContentVisibilitySnapshot mapSnapshot(Record row) {
        PublicId contentId = requireColumn(id(row.get(C_ID)), "id", "Content", null);
        String visibility = requireColumn(row.get(C_VISIBILITY), "visibility", "Content", contentId);
        try {
            return new ContentVisibilitySnapshot(contentId,
                    requireColumn(row.get(C_TENANT), "tenant_id", "Content", contentId),
                    requireColumn(id(row.get(C_AUTHOR)), "author_id", "Content", contentId),
                    row.get(C_AUTHOR_VERIFICATION) == null ? null
                            : VerificationStatus.fromStorage(row.get(C_AUTHOR_VERIFICATION)),
                    row.get(C_AUTHOR_VERIFICATION_SCHOOL),
                    Boolean.TRUE.equals(row.get(C_ANONYMOUS)),
                    id(row.get(C_PSEUDONYM)),
                    ContentVisibilitySnapshot.Visibility.valueOf(visibility),
                    requireColumn(row.get(C_POLICY_VERSION), "policy_version", "Content", contentId));
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("内容 " + contentId.value() + " 的可见性快照非法: " + visibility);
        }
    }

    private static SchoolAccessPolicyMode parseMode(String raw) {
        return SchoolAccessPolicyMode.fromStorage(raw);
    }
}
