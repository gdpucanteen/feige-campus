package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqQuestionAccessGateway} 的断言：管理视角放行、租户不符拒、同校认证放行、
 * 其余拒（答案授权的结论永远来自本端口，不在调用方写 if）。
 */
class JooqQuestionAccessGatewayTest {

    private static final Field<byte[]> Q_ID = field(name("id"), byte[].class);
    private static final Field<Long> Q_TENANT = field(name("tenant_id"), Long.class);

    private RecordingDatabase db;
    private JooqQuestionAccessGateway gateway;
    private PublicId questionId;
    private PublicId viewerId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        gateway = new JooqQuestionAccessGateway(db.dsl());
        questionId = PublicId.random();
        viewerId = PublicId.random();
    }

    private void enqueueQuestion(long tenantId) {
        db.enqueueRows(new Field<?>[] {Q_ID, Q_TENANT}, new Object[] {
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(questionId.uuid()), tenantId});
    }

    private ViewerAccess viewer(ActorRole role, long activeTenant, VerificationStatus verification,
                                Long verificationSchool) {
        return new ViewerAccess(viewerId, role, activeTenant, verification, verificationSchool, 1L);
    }

    @Test
    @DisplayName("管理视角（校级/平台）→ 可读；审计由调用方动作链落")
    void administrativeAllowed() {
        enqueueQuestion(7L);
        AccessDecision decision = gateway.decideAnswer(viewer(ActorRole.SCHOOL_ADMIN, 7L,
                VerificationStatus.UNVERIFIED, null), questionId);
        assertThat(decision.allowed()).isTrue();
    }

    @Test
    @DisplayName("题目租户 ≠ 活动租户 → TENANT_MISMATCH 拒绝")
    void crossTenantDenied() {
        enqueueQuestion(9L);
        AccessDecision decision = gateway.decideAnswer(viewer(ActorRole.STUDENT, 7L,
                VerificationStatus.VERIFIED, 7L), questionId);
        assertThat(decision.allowed()).isFalse();
        assertThat(decision.errorCodeOrDefault()).isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("同校已认证学生 → 可读；未认证 → STUDENT_VERIFICATION_REQUIRED")
    void verifiedSameSchoolGranted() {
        enqueueQuestion(7L);
        assertThat(gateway.decideAnswer(viewer(ActorRole.STUDENT, 7L, VerificationStatus.VERIFIED, 7L),
                questionId).allowed()).isTrue();

        enqueueQuestion(7L);
        AccessDecision unverified = gateway.decideAnswer(viewer(ActorRole.STUDENT, 7L,
                VerificationStatus.UNVERIFIED, null), questionId);
        assertThat(unverified.allowed()).isFalse();
        assertThat(unverified.errorCodeOrDefault()).isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
    }

    @Test
    @DisplayName("缺失题目 → RESOURCE_NOT_FOUND 拒绝（不默认放行）")
    void missingQuestionDenied() {
        AccessDecision decision = gateway.decideAnswer(viewer(ActorRole.STUDENT, 7L,
                VerificationStatus.VERIFIED, 7L), questionId);
        assertThat(decision.allowed()).isFalse();
        assertThat(decision.errorCodeOrDefault()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("answerReadableBy：批量与单条同规则；缺失题目与跨校题目都不出现在结果")
    void batchSameRuleAsSingle() {
        PublicId missing = PublicId.random();
        enqueueQuestion(9L); // 题目在 9 校，读者活动租户 7 → 不可读

        List<PublicId> readable = gateway.answerReadableBy(
                viewer(ActorRole.STUDENT, 7L, VerificationStatus.VERIFIED, 7L),
                List.of(questionId, missing));

        assertThat(readable).isEmpty();
    }

    @Test
    @DisplayName("answerReadableBy：可读集合正确返回（本题 + 空集合不落 SQL）")
    void batchReadable() {
        enqueueQuestion(7L);
        assertThat(gateway.answerReadableBy(
                viewer(ActorRole.STUDENT, 7L, VerificationStatus.VERIFIED, 7L),
                List.of(questionId))).containsExactly(questionId);

        assertThat(gateway.answerReadableBy(
                viewer(ActorRole.STUDENT, 7L, VerificationStatus.VERIFIED, 7L), List.of()))
                .isEmpty();
        assertThat(gateway.answerReadableBy(
                viewer(ActorRole.STUDENT, 7L, VerificationStatus.VERIFIED, 7L), null)).isEmpty();
    }
}
