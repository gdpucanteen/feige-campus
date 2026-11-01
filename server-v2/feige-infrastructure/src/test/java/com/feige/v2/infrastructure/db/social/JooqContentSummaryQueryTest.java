package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.ContentAccessPolicy;
import com.feige.v2.content.domain.AccessPolicyEngine;
import com.feige.v2.content.domain.SchoolAccessPolicy;
import com.feige.v2.content.port.AccessPolicyRepository;
import com.feige.v2.content.port.AuthorQueryPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.domain.ContentSummary;

/**
 * {@link JooqContentSummaryQuery}：放行 = 解密全文 + 作者标识；拒绝 = 占位且无作者
 * （ContentSummary 的不变量）；行缺失与被拒同答。
 */
class JooqContentSummaryQueryTest {

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> AUTHOR_ID = field(name("author_id"), byte[].class);
    private static final Field<Boolean> ANONYMOUS = field(name("anonymous"), Boolean.class);
    private static final Field<byte[]> PSEUDONYM = field(name("author_pseudonym_id"), byte[].class);
    private static final Field<Long> POLICY_VERSION = field(name("policy_version"), Long.class);
    private static final Field<byte[]> BODY = field(name("body_ciphertext"), byte[].class);
    /** 与主实现 select 的首图子查询同别名：RecordingDatabase 按列名回填。 */
    private static final Field<byte[]> FIRST_MEDIA = field(name("first_media_id"), byte[].class);

    private static final Instant NOW = Instant.parse("2026-09-19T02:00:00Z");
    private static final long TENANT = 100L;
    private static final AesGcmCipher CIPHER = new AesGcmCipher(new byte[32]);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);

    private JooqContentSummaryQuery queryWith(AccessDecision verdict) {
        ContentAccessQueryPortStub access = new ContentAccessQueryPortStub(verdict);
        return new JooqContentSummaryQuery(db.dsl(), access, CIPHER);
    }

    /** 访问判定替身：摘要测试只关心"判定结果如何决定摘要形态"。 */
    private static final class ContentAccessQueryPortStub
            implements com.feige.v2.social.port.ContentAccessQueryPort {

        private final AccessDecision verdict;

        private ContentAccessQueryPortStub(AccessDecision verdict) {
            this.verdict = verdict;
        }

        @Override
        public AccessDecision decideRead(ViewerAccess viewer, PublicId contentId) {
            return verdict;
        }

        @Override
        public AccessDecision decideInteract(ViewerAccess viewer, PublicId contentId,
                                             com.feige.v2.social.domain.ContentInteractionVerb verb) {
            return verdict;
        }

        @Override
        public Optional<Long> tenantOf(PublicId contentId) {
            return Optional.of(TENANT);
        }

        @Override
        public boolean deleted(PublicId contentId) {
            return verdict.denial() == ErrorCode.CONTENT_DELETED;
        }

        @Override
        public long policyVersionOf(long tenantId) {
            return 7L;
        }

        @Override
        public Optional<PublicId> ownerForNotification(PublicId contentId) {
            return Optional.empty();
        }

        @Override
        public Optional<com.feige.v2.social.port.ContentAccessQueryPort.ContentPersonaFact> personaFactOf(
                PublicId contentId) {
            return Optional.empty();
        }
    }

    private void enqueueContent(boolean anonymous, byte[] body) {
        db.enqueueRows(new Field<?>[] {ID, TENANT_ID, AUTHOR_ID, ANONYMOUS, PSEUDONYM, POLICY_VERSION, BODY, FIRST_MEDIA},
                new Object[] {UuidBytes.toBytes(PublicId.random().uuid()), TENANT,
                        UuidBytes.toBytes(PublicId.random().uuid()), anonymous,
                        anonymous ? UuidBytes.toBytes(PublicId.random().uuid()) : null, 7L, body, null});
    }

    private ViewerAccess viewer() {
        return new ViewerAccess(PublicId.random(), ActorRole.STUDENT, TENANT, VerificationStatus.VERIFIED, TENANT,
                7L);
    }

    @Test
    @DisplayName("放行：返回解密全文（社交侧不得自行截断）与真实作者标识")
    void allowedSummaryReturnsFullBody() {
        PublicId contentId = PublicId.random();
        byte[] body = CIPHER.encrypt("全文正文，不得截断", JooqContentSummaryQuery.contentBodyAad(contentId));
        db.enqueueRows(new Field<?>[] {ID, TENANT_ID, AUTHOR_ID, ANONYMOUS, PSEUDONYM, POLICY_VERSION, BODY, FIRST_MEDIA},
                new Object[] {UuidBytes.toBytes(contentId.uuid()), TENANT,
                        UuidBytes.toBytes(PublicId.random().uuid()), false, null, 7L, body, null});

        ContentSummary summary = queryWith(AccessDecision.allow()).summaryFor(viewer(), contentId);

        assertThat(summary.gated()).isFalse();
        assertThat(summary.text()).isEqualTo("全文正文，不得截断");
        assertThat(summary.exposedAuthorId()).isNotNull();
        assertThat(summary.anonymousAuthor()).isFalse();
        assertThat(summary.policyVersion()).isEqualTo(7L);
    }

    @Test
    @DisplayName("放行 + 匿名内容：作者标识只能是稳定别名")
    void anonymousSummaryExposesPseudonym() {
        PublicId contentId = PublicId.random();
        byte[] body = CIPHER.encrypt("匿名正文", JooqContentSummaryQuery.contentBodyAad(contentId));
        db.enqueueRows(new Field<?>[] {ID, TENANT_ID, AUTHOR_ID, ANONYMOUS, PSEUDONYM, POLICY_VERSION, BODY, FIRST_MEDIA},
                new Object[] {UuidBytes.toBytes(contentId.uuid()), TENANT,
                        UuidBytes.toBytes(PublicId.random().uuid()), true,
                        UuidBytes.toBytes(PublicId.random().uuid()), 7L, body, null});

        ContentSummary summary = queryWith(AccessDecision.allowWithMask()).summaryFor(viewer(), contentId);
        assertThat(summary.anonymousAuthor()).isTrue();
        assertThat(summary.exposedAuthorId()).isNotNull();
        assertThat(summary.text()).isEqualTo("匿名正文");
    }

    @Test
    @DisplayName("拒绝：占位文案 + gated=true + 无作者标识（聚合不变量）")
    void deniedSummaryIsMaskedWithoutAuthor() {
        enqueueContent(false, null);

        ContentSummary summary = queryWith(AccessDecision.deny(ErrorCode.STUDENT_VERIFICATION_REQUIRED))
                .summaryFor(viewer(), PublicId.random());

        assertThat(summary.gated()).isTrue();
        assertThat(summary.deleted()).isFalse();
        assertThat(summary.exposedAuthorId()).isNull();
        assertThat(summary.text()).isEqualTo(AccessDecision.MASKED_EXCERPT);
    }

    @Test
    @DisplayName("拒绝且判定为已删除：deleted=true，调用方据此终结评论线程")
    void deniedDeletedSummaryFlagsDeleted() {
        enqueueContent(false, null);
        ContentSummary summary = queryWith(AccessDecision.deny(ErrorCode.CONTENT_DELETED)).summaryFor(viewer(),
                PublicId.random());
        assertThat(summary.deleted()).isTrue();
    }

    @Test
    @DisplayName("行不存在：与被拒同答（gated 占位），不披露存在性")
    void missingRowBehavesLikeDenied() {
        ContentSummary summary = queryWith(AccessDecision.allow()).summaryFor(viewer(), PublicId.random());
        assertThat(summary.gated()).isTrue();
        assertThat(summary.text()).isEqualTo(AccessDecision.MASKED_EXCERPT);
    }

    @Test
    @DisplayName("AAD 约定：content:<id>:body 的单点定义")
    void contentBodyAadConvention() {
        PublicId contentId = PublicId.random();
        assertThat(JooqContentSummaryQuery.contentBodyAad(contentId))
                .isEqualTo("content:" + contentId.value() + ":body");
    }

    @Test
    @DisplayName("批量版本：默认实现逐条走同一 summaryFor，无权条目占位而不是省略")
    void batchDelegatesPerItem() {
        db.enqueueEmptySelect();
        PublicId contentId = PublicId.random();
        var summaries = queryWith(AccessDecision.allow()).summariesFor(viewer(), List.of(contentId));
        assertThat(summaries).containsKey(contentId);
        assertThat(summaries.get(contentId).gated()).as("行缺失按占位处理").isTrue();
    }
}
