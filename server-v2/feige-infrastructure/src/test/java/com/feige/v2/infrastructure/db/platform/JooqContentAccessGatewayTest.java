package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.PolicyFilter;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqContentAccessGateway} 的断言：三档学校策略（OFF/VERIFIED_ONLY/VERIFIED_SAME_SCHOOL）
 * 与附录A §5.2 一致、PRIVATE/FRIENDS_ONLY 恒拒、SCHOOL_ONLY 校验活动租户、
 * 匿名内容对外暴露别名、策略下推条件只收窄不放宽。
 */
class JooqContentAccessGatewayTest {

    private static final Field<byte[]> C_ID = field(name("content", "id"), byte[].class);
    private static final Field<Long> C_TENANT = field(name("content", "tenant_id"), Long.class);
    private static final Field<byte[]> C_AUTHOR = field(name("content", "author_id"), byte[].class);
    private static final Field<String> C_VISIBILITY = field(name("content", "visibility"), String.class);
    private static final Field<Boolean> C_ANONYMOUS = field(name("content", "anonymous"), Boolean.class);
    private static final Field<byte[]> C_PSEUDONYM =
            field(name("content", "author_pseudonym_id"), byte[].class);
    private static final Field<String> C_VERIFICATION =
            field(name("content", "author_verification"), String.class);
    private static final Field<Long> C_VERIFICATION_SCHOOL =
            field(name("content", "author_verification_school_id"), Long.class);
    private static final Field<Long> C_POLICY = field(name("content", "policy_version"), Long.class);

    private static final Field<Long> S_SCHOOL_ID = field(name("school", "id"), Long.class);
    private static final Field<String> S_MODE = field(name("school", "access_policy_mode"), String.class);
    private static final Field<Long> S_POLICY = field(name("school", "policy_version"), Long.class);

    private RecordingDatabase db;
    private JooqContentAccessGateway gateway;
    private PublicId contentId;
    private PublicId authorId;
    private PublicId pseudonymId;
    private PublicId viewerId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        gateway = new JooqContentAccessGateway(db.dsl());
        contentId = PublicId.random();
        authorId = PublicId.random();
        pseudonymId = PublicId.random();
        viewerId = PublicId.random();
    }

    private void enqueueSchoolMode(String mode, long policyVersion) {
        // 实现的学校策略读取只投影 (mode, policy_version) 两列，行值按此序入队。
        db.enqueueRows(new Field<?>[] {S_MODE, S_POLICY},
                new Object[] {mode, policyVersion});
    }

    private ContentVisibilitySnapshot snapshot(String visibility, boolean anonymous,
                                               boolean authorVerified) {
        return new ContentVisibilitySnapshot(contentId, 7L, authorId,
                authorVerified ? VerificationStatus.VERIFIED : VerificationStatus.UNVERIFIED, 7L,
                anonymous, pseudonymId,
                ContentVisibilitySnapshot.Visibility.valueOf(visibility), 3L);
    }

    private ViewerAccess viewer(VerificationStatus verification, Long verificationSchool) {
        return new ViewerAccess(viewerId, ActorRole.STUDENT, 7L, verification, verificationSchool, 3L);
    }

    @Test
    @DisplayName("策略 OFF：作者已认证内容对全校可见；匿名内容带掩码放行")
    void policyOffAllows() {
        enqueueSchoolMode("OFF", 2L);
        assertThat(gateway.decide(viewer(VerificationStatus.UNVERIFIED, null),
                snapshot("SCHOOL_ONLY", false, true)).allowed()).isTrue();

        enqueueSchoolMode("OFF", 2L);
        AccessDecision masked = gateway.decide(viewer(VerificationStatus.UNVERIFIED, null),
                snapshot("PUBLIC", true, true));
        assertThat(masked.allowed()).isTrue();
        assertThat(masked.maskAuthor()).isTrue();
    }

    @Test
    @DisplayName("VERIFIED_SAME_SCHOOL：同校已认证放行，未认证拒；作者未认证不受策略限制")
    void verifiedSameSchoolMode() {
        enqueueSchoolMode("VERIFIED_SAME_SCHOOL", 4L);
        assertThat(gateway.decide(viewer(VerificationStatus.VERIFIED, 7L),
                snapshot("PUBLIC", false, true)).allowed()).isTrue();

        enqueueSchoolMode("VERIFIED_SAME_SCHOOL", 4L);
        AccessDecision denied = gateway.decide(viewer(VerificationStatus.UNVERIFIED, null),
                snapshot("PUBLIC", false, true));
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.errorCodeOrDefault()).isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED);

        enqueueSchoolMode("VERIFIED_SAME_SCHOOL", 4L);
        assertThat(gateway.decide(viewer(VerificationStatus.UNVERIFIED, null),
                snapshot("PUBLIC", false, false)).allowed())
                .as("作者发布时未认证：内容本就不在策略保护范围")
                .isTrue();
    }

    @Test
    @DisplayName("PRIVATE/FRIENDS_ONLY 恒拒（FRIENDS 关系图不在本端口展开）；owner 直通")
    void privateDeniedOwnerAllowed() {
        enqueueSchoolMode("OFF", 1L);
        assertThat(gateway.decide(viewer(VerificationStatus.VERIFIED, 7L),
                snapshot("PRIVATE", false, false)).allowed()).isFalse();
        assertThat(gateway.decide(viewer(VerificationStatus.VERIFIED, 7L),
                snapshot("FRIENDS_ONLY", false, false)).allowed()).isFalse();

        // owner 视角：匿名内容也放行但带掩码
        enqueueSchoolMode("OFF", 1L);
        ViewerAccess owner = new ViewerAccess(authorId, ActorRole.STUDENT, 7L,
                VerificationStatus.VERIFIED, 7L, 1L);
        AccessDecision decision = gateway.decide(owner, snapshot("PRIVATE", true, true));
        assertThat(decision.allowed()).isTrue();
        assertThat(decision.maskAuthor()).isTrue();
    }

    @Test
    @DisplayName("visibilitySnapshot：content 固化快照列还原（policy_version/匿名别名/认证校）")
    void snapshotRoundTrip() {
        db.enqueueRows(new Field<?>[] {C_ID, C_TENANT, C_AUTHOR, C_VISIBILITY, C_ANONYMOUS,
                C_PSEUDONYM, C_VERIFICATION, C_VERIFICATION_SCHOOL, C_POLICY}, new Object[] {
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(contentId.uuid()), 7L,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(authorId.uuid()), "SCHOOL_ONLY",
                Boolean.TRUE, com.feige.v2.infrastructure.db.UuidBytes.toBytes(pseudonymId.uuid()),
                "VERIFIED", 7L, 3L});

        ContentVisibilitySnapshot snapshot = gateway.visibilitySnapshot(contentId).orElseThrow();

        assertThat(snapshot.anonymous()).isTrue();
        assertThat(snapshot.authorPseudonymId()).isEqualTo(pseudonymId);
        assertThat(snapshot.policyVersion()).isEqualTo(3L);
        assertThat(snapshot.authorVerification()).isEqualTo(VerificationStatus.VERIFIED);
    }

    @Test
    @DisplayName("exposedAuthorIds：匿名返回别名，绝不返回真实作者")
    void exposedAuthorUsesPseudonym() {
        var snapshot = snapshot("PUBLIC", true, true);
        assertThat(gateway.exposedAuthorIds(List.of(snapshot))).containsExactly(pseudonymId);
    }

    @Test
    @DisplayName("policyFilterFor：未认证读者学校范围为空集（只命中无学校范围公开文档）")
    void policyFilterNarrows() {
        enqueueSchoolMode("VERIFIED_ONLY", 5L);
        PolicyFilter unverified = gateway.policyFilterFor(viewer(VerificationStatus.UNVERIFIED, null));
        assertThat(unverified.verifiedOnly()).isTrue();
        assertThat(unverified.schoolScopeEmpty()).isTrue();
        assertThat(unverified.policyVersion()).isEqualTo(5L);

        enqueueSchoolMode("VERIFIED_ONLY", 5L);
        PolicyFilter verified = gateway.policyFilterFor(viewer(VerificationStatus.VERIFIED, 7L));
        assertThat(verified.readableSchoolIds()).isEqualTo(Set.of(7L));

        enqueueSchoolMode("OFF", 5L);
        PolicyFilter off = gateway.policyFilterFor(viewer(VerificationStatus.UNVERIFIED, null));
        assertThat(off.verifiedOnly()).isFalse();
        assertThat(off.readableSchoolIds()).isEqualTo(Set.of(7L));
        assertThat(off.denies("DELETED")).isTrue();
    }

    @Test
    @DisplayName("decideBatch：与单条同规则；缺失内容不进结果；同校共享一次策略读取")
    void decideBatchConsistent() {
        db.enqueueRows(new Field<?>[] {C_ID, C_TENANT, C_AUTHOR, C_VISIBILITY, C_ANONYMOUS,
                C_PSEUDONYM, C_VERIFICATION, C_VERIFICATION_SCHOOL, C_POLICY}, new Object[] {
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(contentId.uuid()), 7L,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(authorId.uuid()), "PUBLIC",
                Boolean.FALSE, null, "VERIFIED", 7L, 3L});
        // 批量路径的学校读取投影是 (school_id, mode)，与单条 decide 的 (mode, policy_version) 不同形。
        db.enqueueRows(new Field<?>[] {S_SCHOOL_ID, S_MODE}, new Object[] {7L, "VERIFIED_ONLY"});

        Map<PublicId, AccessDecision> decisions = gateway.decideBatch(
                viewer(VerificationStatus.VERIFIED, 7L), List.of(contentId, PublicId.random()));

        assertThat(decisions).containsOnlyKeys(contentId);
        assertThat(decisions.get(contentId).allowed()).isTrue();
    }

    @Test
    @DisplayName("policyMode/currentPolicyVersion：学校 GLOBAL 表主键即 tenantId；缺行回退 OFF/1")
    void policyModeAndVersion() {
        // 两个方法各自独立查库，投影分别是单列 (mode) 与单列 (policy_version)。
        db.enqueueRows(new Field<?>[] {S_MODE}, new Object[] {"VERIFIED_SAME_SCHOOL"});
        db.enqueueRows(new Field<?>[] {S_POLICY}, new Object[] {6L});
        assertThat(gateway.policyMode(7L)).isEqualTo(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        assertThat(gateway.currentPolicyVersion(7L)).isEqualTo(6L);

        assertThat(gateway.policyMode(404L)).isEqualTo(SchoolAccessPolicyMode.OFF);
        assertThat(gateway.currentPolicyVersion(404L)).isEqualTo(1L);
    }
}
