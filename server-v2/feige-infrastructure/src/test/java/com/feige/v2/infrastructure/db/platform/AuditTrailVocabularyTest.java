package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Instant;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.infrastructure.db.JooqAuditTrail;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.OperationAuditGateway.OperationAuditEntry;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code operation_audit.action} 里<b>同时存在两套词汇</b>这件事，必须有一条用例钉住（台账 §47）。
 *
 * <p>起因：§38 我把自己那个目录写成"就是这张表的值域"，实测不成立——身份/领域侧经
 * {@link AuditTrailPort} → {@link JooqAuditTrail} 直插同一张表，用的是<b>点号小写</b>动作码
 * （主代码实测 22 种 / 30 处写入点，其中 28 处落 {@code operation_audit}），而 {@code JooqOperationAuditGateway#requireActionCode} 那道
 * 大写下划线形状闸<b>只挂在平台侧这一个写入者上</b>。
 *
 * <p>为什么值得单独立一条：将来有人读着"目录即值域"去把形状闸提成表级校验，或者把身份侧那些点号码
 * "顺手统一成大写"，都会在**运行期**打断那 28 处身份审计写入点（审计行写不进去 = 动作已经生效而留痕缺席，
 * 正是 §27/§36/§38 一直在灭的那一格）。三条用例把边界钉死：一条证明点号码原样落库、
 * 一条证明平台侧写入者仍然拒、一条钉住 §47.3 那格缺口补上之后的 outcome 绑定
 * （身份侧写 DENIED/ALLOWED 的真值，平台侧写常量 ALLOWED，NULL 只留给 V28 之前的历史行）。
 */
@DisplayName("operation_audit 的两套动作词汇（身份侧点号 / 平台侧大写目录）")
class AuditTrailVocabularyTest {

    private static final Instant T0 = Instant.parse("2026-09-21T02:00:00Z");

    private RecordingDatabase db;
    private JooqAuditTrail auditTrail;
    private JooqOperationAuditGateway gateway;
    private PublicId actorId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        AesGcmCipher cipher = new AesGcmCipher(key);
        auditTrail = new JooqAuditTrail(db.dsl(), cipher);
        gateway = new JooqOperationAuditGateway(db.dsl(), cipher);
        actorId = PublicId.random();
    }

    @Test
    @DisplayName("身份侧：点号小写动作原样落库，且 outcome 真的进绑定（拒绝不再只剩文案）")
    void identityWritesDottedActionVerbatim() {
        String targetId = PublicId.random().value();
        auditTrail.record(new AuditTrailPort.AuditFact(actorId, ActorRole.SCHOOL_ADMIN, 7L,
                "identity.session.revoke_all", "account", targetId,
                "跨校吊销需平台管理员", T0, "trace-1", AuditTrailPort.Outcome.DENIED));

        assertThat(db.lastSql()).startsWith("insert into `operation_audit`");
        assertThat(db.lastBindings())
                .as("点号码是身份侧既有词汇，改它等于改那 28 处写入点的可检索性")
                .contains("identity.session.revoke_all", "account", "SCHOOL_ADMIN");
        assertThat(db.lastBindings())
                .as("V28 之前端口承诺的 outcome 被整个丢掉：deny 与 allow 写进去是同一个形状。"
                        + "这一格是 §47.3 登记的缺口，本轮补列后才有可能钉住")
                .containsSequence("account", targetId, "DENIED", "跨校吊销需平台管理员");
    }

    @Test
    @DisplayName("平台侧：写入者不区分放行/拒绝，但它必须显式写 ALLOWED（NULL 只留给历史行）")
    void platformWriterStampsAllowedExplicitly() {
        PublicId entryId = PublicId.random();
        gateway.append(OperationAuditEntry.of(entryId, 7L, actorId,
                ActorRole.SCHOOL_ADMIN, "ORDER_FORCE_REFUND", "errand_order", entryId,
                "强制退款已受理", "trace-3", "10.1.2", T0));

        assertThat(db.lastBindings())
                .as("若这里变成 NULL，`outcome IS NULL` 就要同时表达\"历史行\"与\"这个写入者不记录\"，"
                        + "任何按它做的统计都是错的")
                .containsSequence("errand_order", entryId.value(), "ALLOWED");
    }

    @Test
    @DisplayName("平台侧：同一个点号码经目录写入者仍然被拒（闸的作用域是写入者，不是表）")
    void platformWriterStillRejectsDottedAction() {
        OperationAuditEntry dotted = OperationAuditEntry.of(PublicId.random(), 7L, actorId,
                ActorRole.SCHOOL_ADMIN, "identity.session.revoke_all", "account", PublicId.random(),
                "管理员吊销会话", "trace-2", "10.1.2", T0);

        assertThatThrownBy(() -> gateway.append(dotted))
                .isInstanceOf(V2Exception.class)
                .extracting(failure -> ((V2Exception) failure).errorCode())
                .isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(db.executed()).as("拒绝发生在打库之前").isEmpty();
    }
}
