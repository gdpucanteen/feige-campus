package com.feige.v2.identity;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.identity.application.ConsentInput;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.domain.ConsentRecord;
import com.feige.v2.identity.fakes.ConsentFakes;
import com.feige.v2.identity.port.WechatBindingRepository;
import com.feige.v2.identity.port.WechatGateway;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V-20 同意闭环（PIPL 13/14）：注册即同意，同事务落 {@code user_consent}；
 * 校验失败 400 明细到条目。注册用例经 {@link IdentityHarness} 组装根走生产同一条链路。
 */
@DisplayName("注册同意闭环（V-20）")
class RegistrationConsentTest {

    private static final long SCHOOL = 501L;

    /** 最小微信网关替身：code→"openid-"+code，phoneCode→定点/派生手机号（与 WechatSessionLoginTest 同形）。 */
    private static final class FakeGateway implements WechatGateway {
        private final Map<String, String> phonesByCode;

        FakeGateway(Map<String, String> phonesByCode) {
            this.phonesByCode = phonesByCode;
        }

        @Override
        public WechatOpenId codeToSession(String jsCode) {
            return new WechatOpenId("openid-" + jsCode);
        }

        @Override
        public String phoneNumber(String phoneCode) {
            String fixed = phonesByCode.get(phoneCode);
            return fixed != null ? fixed
                    : "+861380" + String.format("%08d", Math.abs(phoneCode.hashCode()) % 100_000_000);
        }

        @Override
        public byte[] miniProgramQrCode(String page, String scene) {
            return new byte[0];
        }
    }

    /** 最小绑定仓替身。 */
    private static final class FakeBindings implements WechatBindingRepository {
        private final Map<String, WechatBindingRepository.WechatBindingView> rows = new java.util.HashMap<>();

        @Override
        public Optional<WechatBindingRepository.WechatBindingView> findByOpenid(String openid) {
            return rows.values().stream().filter(view -> view.openid().equals(openid)).findFirst();
        }

        @Override
        public Optional<WechatBindingRepository.WechatBindingView> findByAccount(long tenantId,
                                                                                 PublicId accountId) {
            return Optional.ofNullable(rows.get(tenantId + ":" + accountId.value()));
        }

        @Override
        public boolean insert(long tenantId, PublicId accountId, String openid) {
            rows.put(tenantId + ":" + accountId.value(),
                    new WechatBindingRepository.WechatBindingView(accountId, tenantId, openid));
            return true;
        }
    }

    @Test
    @DisplayName("注册携带有效同意清单：user_consent 落两行（docKey+版本=当前 PUBLISHED 版本）")
    void registerPersistsConsentRowsInSameFlow() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(SCHOOL);

        var result = harness.register("13800005001", SCHOOL);

        List<ConsentRecord> rows = harness.consentStore.listByAccount(result.accountId());
        assertThat(rows).extracting(ConsentRecord::docKey, ConsentRecord::docVersion)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("USER_AGREEMENT", "v1.0"),
                        org.assertj.core.groups.Tuple.tuple("PRIVACY_POLICY", "v1.0"));
        assertThat(rows).allMatch(row -> row.tenantId() == SCHOOL);
        assertThat(rows).allMatch(row -> row.accountId().equals(result.accountId()));
    }

    @Test
    @DisplayName("注册缺 consents：400 VALIDATION_FAILED，账号不落行")
    void registerWithoutConsentsIsRejected() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(SCHOOL);

        assertThatThrownBy(() -> harness.registerWithConsents("13800005002", SCHOOL, List.of()))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(harness.accountStore.size()).as("同意缺失不得建号").isZero();
    }

    @Test
    @DisplayName("注册缺必同意协议（只带隐私政策）：400 且消息点名缺失键")
    void registerMissingRequiredDocIsRejected() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(SCHOOL);

        assertThatThrownBy(() -> harness.registerWithConsents("13800005003", SCHOOL,
                List.of(new ConsentInput("PRIVACY_POLICY", "v1.0"))))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("USER_AGREEMENT");
        assertThat(harness.accountStore.size()).isZero();
    }

    @Test
    @DisplayName("版本不符（旧客户端缓存版本）：400 且消息明细到条目（下标 + 两个版本号）")
    void staleVersionIsRejectedWithItemDetail() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(SCHOOL);
        // 服务端协议已升级到 v2.0，客户端还拿着 v1.0 的缓存提交
        harness.publishedAgreements.publish(ConsentFakes.userAgreementKey(), "v2.0");
        harness.publishedAgreements.publish(ConsentFakes.privacyPolicyKey(), "v2.0");

        assertThatThrownBy(() -> harness.registerWithConsents("13800005004", SCHOOL,
                        ConsentFakes.registrationConsents()))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("consents[0]")
                .hasMessageContaining("v1.0")
                .hasMessageContaining("v2.0");
        assertThat(harness.accountStore.size()).as("版本不符不得建号").isZero();
    }

    @Test
    @DisplayName("未发布的协议（DRAFT/OFFLINE）：400「协议不存在或未发布」")
    void unpublishedDocIsRejected() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(SCHOOL);
        harness.publishedAgreements.unpublish(ConsentFakes.privacyPolicyKey());

        assertThatThrownBy(() -> harness.registerWithConsents("13800005005", SCHOOL,
                        ConsentFakes.registrationConsents()))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("协议不存在或未发布");
        assertThat(harness.accountStore.size()).isZero();
    }

    @Test
    @DisplayName("未知 docKey 与重复条目：400 明细到条目")
    void unknownOrDuplicateDocKeyIsRejected() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(SCHOOL);

        assertThatThrownBy(() -> harness.registerWithConsents("13800005006", SCHOOL,
                List.of(new ConsentInput("MEMBERSHIP_AGREEMENT", "v1.0"),
                        new ConsentInput(ConsentFakes.privacyPolicyKey(), "v1.0"))))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("MEMBERSHIP_AGREEMENT");

        assertThatThrownBy(() -> harness.registerWithConsents("13800005007", SCHOOL,
                List.of(new ConsentInput(ConsentFakes.userAgreementKey(), "v1.0"),
                        new ConsentInput(ConsentFakes.userAgreementKey(), "v1.0"))))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("重复条目");
        assertThat(harness.accountStore.size()).isZero();
    }

    @Test
    @DisplayName("微信新客链路同门槛：同意清单随 REGISTER 分支落 user_consent（复用注册同一校验）")
    void wechatRegisterPersistsConsentsThroughSameRules() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(1L);
        harness.services.identity().setWechatLoginChannel(
                new FakeGateway(Map.of("phone-code-c", "13800005010")), new FakeBindings(), 1L);

        var session = harness.services.identity().wechatSession(
                new IdentityApplicationService.WechatSessionCommand(
                        "code-consent", "phone-code-c", "device-consent-01", "fp-consent-01",
                        ConsentFakes.registrationConsents()),
                harness.trace("wechat-consent"));

        assertThat(session.state()).isEqualTo("REGISTER");
        List<ConsentRecord> rows = harness.consentStore.listByAccount(session.login().accountId());
        assertThat(rows).hasSize(2);
    }
}
