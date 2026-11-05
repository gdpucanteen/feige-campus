package com.feige.v2.identity;

import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.ConsentApplicationService;
import com.feige.v2.identity.application.ConsentInput;
import com.feige.v2.identity.domain.ConsentRecord;
import com.feige.v2.identity.fakes.ConsentFakes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 再同意用例（POST /consents，V-20）：版本必须 = 当前 PUBLISHED 版本（否则 400 明细到条目）；
 * 幂等靠 uk_user_consent——撞键回读既有行，首次同意时刻不刷新；mine 按 account 取（账号级事实）。
 */
@DisplayName("再同意与我的同意记录（V-20）")
class ConsentApplicationServiceTest {

    private static final long TENANT = 601L;
    private static final PublicId ACCOUNT = PublicId.random();

    private final ConsentFakes.InMemoryConsents consents = new ConsentFakes.InMemoryConsents();
    private final ConsentFakes.StubPublishedAgreements published =
            new ConsentFakes.StubPublishedAgreements();
    private final ConsentApplicationService service = new ConsentApplicationService(
            consents, published, UnitOfWork.passthrough(), TimeProvider.system());

    private ActiveTenant actor() {
        return new ActiveTenant(ACCOUNT, TENANT, TENANT, ActorRole.STUDENT, 1L, java.util.Set.of());
    }

    @Test
    @DisplayName("再同意当前 PUBLISHED 版本：落一行 consent（tenant=当前租户）")
    void recordPersistsConsentAtCurrentPublishedVersion() {
        ConsentRecord record = service.record(actor(),
                new ConsentInput(ConsentFakes.userAgreementKey(), "v1.0"));

        assertThat(record.docKey()).isEqualTo("USER_AGREEMENT");
        assertThat(record.docVersion()).isEqualTo("v1.0");
        assertThat(record.tenantId()).isEqualTo(TENANT);
        assertThat(consents.listByAccount(ACCOUNT)).hasSize(1);
    }

    @Test
    @DisplayName("重复提交同一版本：200 幂等，回读既有行且 consentedAt 不刷新")
    void duplicateSubmissionReturnsExistingRowWithoutRefreshingTimestamp() {
        ConsentRecord first = service.record(actor(),
                new ConsentInput(ConsentFakes.privacyPolicyKey(), "v1.0"));

        ConsentRecord replayed = service.record(actor(),
                new ConsentInput(ConsentFakes.privacyPolicyKey(), "v1.0"));

        assertThat(replayed.id()).as("回读的是已落的那一行").isEqualTo(first.id());
        assertThat(replayed.consentedAt()).isEqualTo(first.consentedAt());
        assertThat(consents.listByAccount(ACCOUNT)).as("不产生第二行").hasSize(1);
    }

    @Test
    @DisplayName("版本不符当前发布版：400 明细到条目（提交版本 + 当前版本）")
    void staleVersionIsRejected() {
        published.publish(ConsentFakes.userAgreementKey(), "v3.0");

        assertThatThrownBy(() -> service.record(actor(),
                new ConsentInput(ConsentFakes.userAgreementKey(), "v1.0")))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> service.record(actor(),
                new ConsentInput(ConsentFakes.userAgreementKey(), "v1.0")))
                .hasMessageContaining("v1.0").hasMessageContaining("v3.0");
        assertThat(consents.listByAccount(ACCOUNT)).isEmpty();
    }

    @Test
    @DisplayName("不可同意键（MEMBERSHIP_AGREEMENT 未开放）：400")
    void nonConsentableKeyIsRejected() {
        assertThatThrownBy(() -> service.record(actor(),
                new ConsentInput("MEMBERSHIP_AGREEMENT", "v1.0")))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("MEMBERSHIP_AGREEMENT");
    }

    @Test
    @DisplayName("我的同意记录：按 account 取（不按租户收窄），倒序返回")
    void mineReadsAccountScopedRows() {
        // 同意事实落在"注册时的校区"，与当前租户无关（账号切校后仍可见——举证以账号为单位）
        consents.insert(new ConsentRecord(PublicId.random(), 999L, ACCOUNT,
                ConsentFakes.userAgreementKey(), "v1.0", TimeProvider.system().now()));

        List<ConsentRecord> rows = service.mine(ACCOUNT);

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).tenantId()).as("读侧不按当前租户收窄").isEqualTo(999L);
    }
}
