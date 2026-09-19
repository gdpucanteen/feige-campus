package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.time.Instant;
import java.util.Optional;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.content.application.ContentAccessPolicy;
import com.feige.v2.content.domain.AccessPolicyEngine;
import com.feige.v2.content.domain.SchoolAccessPolicy;
import com.feige.v2.content.port.AccessPolicyRepository;
import com.feige.v2.content.port.AuthorQueryPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.domain.ContentInteractionVerb;

/**
 * {@link JooqSocialContentAccessQuery}：状态闸门 + 委托内容侧 {@link ContentAccessPolicy}
 * 的判定（规则全系统一份），不存在的行按"策略拒绝"收口。
 */
class JooqSocialContentAccessQueryTest {

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> AUTHOR_ID = field(name("author_id"), byte[].class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<String> VISIBILITY = field(name("visibility"), String.class);
    private static final Field<Boolean> ANONYMOUS = field(name("anonymous"), Boolean.class);
    private static final Field<byte[]> PSEUDONYM = field(name("author_pseudonym_id"), byte[].class);
    private static final Field<String> VERIFICATION = field(name("author_verification"), String.class);
    private static final Field<Long> VERIFICATION_SCHOOL = field(name("author_verification_school_id"), Long.class);
    private static final Field<Long> POLICY_VERSION = field(name("policy_version"), Long.class);
    private static final Field<Object> DELETED_AT = field(name("deleted_at"));

    private static final Instant NOW = Instant.parse("2026-09-19T02:00:00Z");
    private static final long TENANT = 100L;

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final AccessPolicyRepository policyRepository = tenant -> Optional.of(new SchoolAccessPolicy(TENANT,
            SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL, 7L, NOW));
    private final AuthorQueryPort authorPort = new AuthorQueryPort() {
        @Override
        public Optional<com.feige.v2.contracts.identity.AuthorSnapshot> findAuthor(PublicId authorId) {
            return Optional.empty();
        }

        @Override
        public PublicId pseudonymFor(PublicId authorId, long schoolId) {
            return PublicId.random();
        }

        @Override
        public boolean connected(PublicId left, PublicId right) {
            return true;
        }
    };
    private final ContentAccessPolicy policy = new ContentAccessPolicy(policyRepository, authorPort,
            new AccessPolicyEngine(), TimeProvider.fixed(NOW));
    private final JooqSocialContentAccessQuery query = new JooqSocialContentAccessQuery(db.dsl(), policy);

    private void enqueueContent(String state, boolean authorVerified) {
        db.enqueueRows(new Field<?>[] {ID, TENANT_ID, AUTHOR_ID, STATE, VISIBILITY, ANONYMOUS, PSEUDONYM,
                        VERIFICATION, VERIFICATION_SCHOOL, POLICY_VERSION},
                new Object[] {UuidBytes.toBytes(PublicId.random().uuid()), TENANT,
                        UuidBytes.toBytes(PublicId.random().uuid()), state, "SCHOOL_ONLY", false,
                        UuidBytes.toBytes(PublicId.random().uuid()),
                        authorVerified ? "VERIFIED" : "UNVERIFIED", TENANT, 7L});
    }

    private ViewerAccess viewer(boolean verified) {
        return new ViewerAccess(PublicId.random(), com.feige.v2.contracts.tenant.ActorRole.STUDENT, TENANT,
                verified ? VerificationStatus.VERIFIED : VerificationStatus.UNVERIFIED,
                verified ? TENANT : null, 7L);
    }

    @Test
    @DisplayName("已发布 + 认证读者：闸门放行（引擎判定），含租户/作者/策略版本辅助查询")
    void publishedContentAllowsVerifiedViewer() {
        enqueueContent("PUBLISHED", true);

        AccessDecision decision = query.decideRead(viewer(true), PublicId.random());

        assertThat(decision.allowed()).isTrue();
        String sql = db.last().normalised();
        assertThat(sql).contains("from `content`").contains("`content`.`state`");
    }

    @Test
    @DisplayName("已删除内容：先于策略引擎按 CONTENT_DELETED 拒绝")
    void deletedContentDeniesWithDeletedCode() {
        enqueueContent("DELETED", true);

        AccessDecision decision = query.decideRead(viewer(true), PublicId.random());
        assertThat(decision.allowed()).isFalse();
        assertThat(decision.denial()).isEqualTo(ErrorCode.CONTENT_DELETED);
    }

    @Test
    @DisplayName("HIDDEN 内容：非作者按 CONTENT_VISIBILITY_DENIED 拒绝（审核例外不在本端口）")
    void hiddenContentDeniesNonAuthor() {
        enqueueContent("HIDDEN", true);

        AccessDecision decision = query.decideRead(viewer(true), PublicId.random());
        assertThat(decision.allowed()).isFalse();
        assertThat(decision.denial()).isEqualTo(ErrorCode.CONTENT_VISIBILITY_DENIED);
    }

    @Test
    @DisplayName("未认证读者 + 作者已认证 + VERIFIED_SAME_SCHOOL：引擎给出占位拒绝")
    void unverifiedViewerIsDeniedByEngineGate() {
        enqueueContent("PUBLISHED", true);

        AccessDecision decision = query.decideRead(viewer(false), PublicId.random());
        assertThat(decision.allowed()).isFalse();
        assertThat(decision.errorCodeOrDefault()).isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
        assertThat(decision.excerpt()).isEqualTo(AccessDecision.MASKED_EXCERPT);
    }

    @Test
    @DisplayName("decideInteract：动词映射到内容侧动作，拒绝与读取同口径")
    void interactMapsVerbAndReusesReadGate() {
        enqueueContent("PUBLISHED", true);
        AccessDecision denied = query.decideInteract(viewer(false), PublicId.random(), ContentInteractionVerb.COMMENT);
        assertThat(denied.allowed()).isFalse();

        enqueueContent("PUBLISHED", true);
        AccessDecision allowed = query.decideInteract(viewer(true), PublicId.random(), ContentInteractionVerb.COMMENT);
        assertThat(allowed.allowed()).isTrue();
    }

    @Test
    @DisplayName("行不存在：按策略拒绝收口（不向无权读者披露存在性），而非 404")
    void missingRowIsAccessDeniedNotNotFound() {
        assertThatExceptionOfType(com.feige.v2.kernel.error.V2Exception.class)
                .isThrownBy(() -> query.decideRead(viewer(true), PublicId.random()))
                .satisfies(error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONTENT_VISIBILITY_DENIED));
    }

    @Test
    @DisplayName("tenantOf / deleted / ownerForNotification：独立小查询，逐列返回")
    void auxiliaryQueries() {
        PublicId contentId = PublicId.random();
        db.enqueueRows(new Field<?>[] {TENANT_ID}, new Object[] {TENANT});
        assertThat(query.tenantOf(contentId)).contains(TENANT);

        db.enqueueRows(new Field<?>[] {STATE, DELETED_AT}, new Object[] {"PUBLISHED", null});
        assertThat(query.deleted(contentId)).isFalse();

        db.enqueueRows(new Field<?>[] {STATE, DELETED_AT}, new Object[] {"DELETED", null});
        assertThat(query.deleted(contentId)).isTrue();

        db.enqueueRows(new Field<?>[] {AUTHOR_ID}, new Object[] {UuidBytes.toBytes(PublicId.random().uuid())});
        assertThat(query.ownerForNotification(contentId)).isPresent();

        db.enqueueEmptySelect();
        assertThat(query.ownerForNotification(PublicId.random())).isEmpty();
    }

    @Test
    @DisplayName("policyVersionOf：读当前学校策略版本（内容侧唯一真源）")
    void policyVersionComesFromContentPolicy() {
        assertThat(query.policyVersionOf(TENANT)).isEqualTo(7L);
    }
}
