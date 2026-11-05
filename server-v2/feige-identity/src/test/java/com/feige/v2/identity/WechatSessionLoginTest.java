package com.feige.v2.identity;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.fakes.ConsentFakes;
import com.feige.v2.identity.port.WechatBindingRepository;
import com.feige.v2.identity.port.WechatGateway;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 微信无感登陆（V56）：老客直登、新客 NEED_PHONE→建号+绑定+手机号落库、
 * 渠道未配置 fail-closed 503、code 无效 401 穿透。
 */
@DisplayName("微信无感登陆（wechatSession）")
class WechatSessionLoginTest {

    /** 假网关：code→"openid-"+code；"bad-code" 抛 401（code 单次有效的最小模拟）。 */
    private static final class FakeGateway implements WechatGateway {

        /** phoneCode→手机号 的定点覆盖，其余按 code 派生。 */
        private final Map<String, String> phonesByCode;

        FakeGateway() {
            this(Map.of());
        }

        FakeGateway(Map<String, String> phonesByCode) {
            this.phonesByCode = phonesByCode;
        }

        @Override
        public WechatOpenId codeToSession(String jsCode) {
            if ("bad-code".equals(jsCode)) {
                throw com.feige.v2.kernel.error.ErrorCode.AUTH_INVALID_CREDENTIALS.of("微信 code 无效或已使用");
            }
            return new WechatOpenId("openid-" + jsCode);
        }

        @Override
        public String phoneNumber(String phoneCode) {
            String fixed = phonesByCode.get(phoneCode);
            if (fixed != null) {
                return fixed;
            }
            return "+861380" + String.format("%08d", Math.abs(phoneCode.hashCode()) % 100_000_000);
        }

        @Override
        public byte[] miniProgramQrCode(String page, String scene) {
            return ("png:" + page + '|' + scene).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    /** 假绑定仓：openid ↔ 账号（双向唯一由表约束承担，fake 只存取）。 */
    private static final class FakeBindings implements WechatBindingRepository {

        private final Map<String, WechatBindingView> rows = new HashMap<>();

        private static String key(long tenantId, PublicId accountId) {
            return tenantId + ":" + accountId.value();
        }

        @Override
        public Optional<WechatBindingView> findByOpenid(String openid) {
            return rows.values().stream()
                    .filter(view -> view.openid().equals(openid))
                    .findFirst();
        }

        @Override
        public Optional<WechatBindingView> findByAccount(long tenantId, PublicId accountId) {
            return Optional.ofNullable(rows.get(key(tenantId, accountId)));
        }

        @Override
        public boolean insert(long tenantId, PublicId accountId, String openid) {
            rows.put(key(tenantId, accountId),
                    new WechatBindingView(accountId, tenantId, openid));
            return true;
        }
    }

    @Test
    @DisplayName("渠道未注入：fail-closed 503，绝不把'没有微信'当'登陆成功'")
    void failsClosedWithoutChannel() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(1L);
        FakeBindings bindings = new FakeBindings();
        assertThatThrownBy(() -> harness.services.identity().wechatSession(
                new IdentityApplicationService.WechatSessionCommand(
                        "code-1", null, "device-wechat-01", "fp-wechat-01"),
                harness.trace("wechat")))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("微信登陆渠道未配置");
        assertThat(bindings.findByOpenid("openid-code-1")).isEmpty();
    }

    @Test
    @DisplayName("新客未带手机号授权码：409 AUTH_WECHAT_NEED_PHONE，不建账号")
    void newUserWithoutPhoneCodeNeedsPhone() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(1L);
        FakeBindings bindings = new FakeBindings();
        harness.services.identity().setWechatLoginChannel(new FakeGateway(), bindings, 1L);
        assertThatThrownBy(() -> harness.services.identity().wechatSession(
                new IdentityApplicationService.WechatSessionCommand(
                        "code-new", null, "device-wechat-02", "fp-wechat-02"),
                harness.trace("wechat")))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("微信新客需授权手机号");
        assertThat(bindings.findByOpenid("openid-code-new")).isEmpty();
    }

    @Test
    @DisplayName("新客携手机号授权码：建号+绑定+手机号落库（REGISTER）；同 openid 二次登陆=LOGIN 免密直登")
    void newUserRegistersThenSilentRelogin() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(1L);
        FakeBindings bindings = new FakeBindings();
        harness.services.identity().setWechatLoginChannel(new FakeGateway(), bindings, 1L);

        var first = harness.services.identity().wechatSession(
                new IdentityApplicationService.WechatSessionCommand(
                        "code-reg", "phone-code-1", "device-wechat-03", "fp-wechat-03",
                        ConsentFakes.registrationConsents()),
                harness.trace("wechat"));
        assertThat(first.state()).isEqualTo("REGISTER");
        PublicId accountId = first.login().accountId();
        // 绑定表只表达归属（Account.phone 聚合改造后不存手机号）；手机号事实在账号聚合——
        // 同一手机号 identifierTaken 即为证（下方冲突用例覆盖），此处断言绑定与直登闭环
        assertThat(bindings.findByAccount(1L, accountId)).isPresent();

        // 老客：同一用户新 code（openid 不变）= LOGIN 免密直登，同一账号
        var second = harness.services.identity().wechatSession(
                new IdentityApplicationService.WechatSessionCommand(
                        "code-reg", null, "device-wechat-04", "fp-wechat-04"),
                harness.trace("wechat"));
        assertThat(second.state()).isEqualTo("LOGIN");
        assertThat(second.login().accountId()).isEqualTo(accountId);
    }

    @Test
    @DisplayName("code 无效：401 穿透，不建号不绑定")
    void invalidCodePropagates() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(1L);
        FakeBindings bindings = new FakeBindings();
        harness.services.identity().setWechatLoginChannel(new FakeGateway(), bindings, 1L);
        assertThatThrownBy(() -> harness.services.identity().wechatSession(
                new IdentityApplicationService.WechatSessionCommand(
                        "bad-code", "phone-code-x", "device-wechat-05", "fp-wechat-05"),
                harness.trace("wechat")))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("code 无效");
        assertThat(bindings.findByOpenid("openid-bad-code")).isEmpty();
    }

    @Test
    @DisplayName("老手机号已有账密账号：认领既有账号并绑 openid 免密直登（LOGIN），不踢回口令")
    void existingPhoneAccountIsClaimedAndBound() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(1L);
        FakeBindings bindings = new FakeBindings();
        // 微信 purePhoneNumber 形态：11 位无国家码，与口令注册的登录名同形
        harness.services.identity().setWechatLoginChannel(
                new FakeGateway(Map.of("phone-code-claim", "13800007007")), bindings, 1L);

        var passwordAccount = harness.register("13800007007", 1L);

        var session = harness.services.identity().wechatSession(
                new IdentityApplicationService.WechatSessionCommand(
                        "code-claim", "phone-code-claim", "device-wechat-06", "fp-wechat-06"),
                harness.trace("wechat"));

        assertThat(session.state()).isEqualTo("LOGIN");
        assertThat(session.login().accountId()).isEqualTo(passwordAccount.accountId());
        assertThat(bindings.findByAccount(1L, passwordAccount.accountId())).isPresent();

        // 绑定闭环：同一 openid（假网关按 jsCode 派生 openid）再登一次、不带 phoneCode，仍免密落到同一账号
        var later = harness.services.identity().wechatSession(
                new IdentityApplicationService.WechatSessionCommand(
                        "code-claim", null, "device-wechat-07", "fp-wechat-07"),
                harness.trace("wechat"));
        assertThat(later.state()).isEqualTo("LOGIN");
        assertThat(later.login().accountId()).isEqualTo(passwordAccount.accountId());
    }

    @Test
    @DisplayName("微信回落 phoneNumber 形态（带 +86）：认领仍要命中 11 位登录名，不得重复建号")
    void countryCodeFormStillClaimsTheElevenDigitAccount() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(1L);
        FakeBindings bindings = new FakeBindings();
        // getuserphonenumber 的 purePhoneNumber 缺失时，网关回落到带国家码的 phoneNumber
        harness.services.identity().setWechatLoginChannel(
                new FakeGateway(Map.of("phone-code-plus86", "+8613800009009")), bindings, 1L);
        var passwordAccount = harness.register("13800009009", 1L);

        var session = harness.services.identity().wechatSession(
                new IdentityApplicationService.WechatSessionCommand(
                        "code-plus86", "phone-code-plus86", "device-wechat-09", "fp-wechat-09"),
                harness.trace("wechat"));

        assertThat(session.state()).as("归一化失配会掉进建号链路，同一个人两个账号")
                .isEqualTo("LOGIN");
        assertThat(session.login().accountId()).isEqualTo(passwordAccount.accountId());
    }

    @Test
    @DisplayName("口令锁定不拦微信免密：本人仍可直登，成功证明按统一口径清零失败预算")
    void passwordLockDoesNotBlockWechatLoginAndIsCleared() {
        IdentityHarness harness = IdentityHarness.withLock(3, java.time.Duration.ofMinutes(15));
        harness.seedSchool(1L);
        var account = harness.register("13800008808", 1L);
        for (int attempt = 0; attempt < 3; attempt++) {
            harness.loginWithWrongPassword("13800008808");
        }
        assertThat(harness.loginStateStore.findByAccount(account.accountId()).orElseThrow()
                .isLockedAt(harness.clock.now())).as("三次错口令后必须已锁定（前置事实）").isTrue();
        // 口令链此刻确实被锁：正确口令也只拿到锁定回执
        assertThatThrownBy(() -> harness.login("13800008808"))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("锁定");

        FakeBindings bindings = new FakeBindings();
        harness.services.identity().setWechatLoginChannel(
                new FakeGateway(Map.of("phone-code-locked", "13800008808")), bindings, 1L);
        var session = harness.services.identity().wechatSession(
                new IdentityApplicationService.WechatSessionCommand(
                        "code-locked", "phone-code-locked", "device-wechat-11", "fp-wechat-11"),
                harness.trace("wechat"));

        assertThat(session.state()).as("免密证明独立于口令，不得被口令锁连坐").isEqualTo("LOGIN");
        assertThat(session.login().accountId()).isEqualTo(account.accountId());
        assertThat(harness.loginStateStore.findByAccount(account.accountId()).orElseThrow()
                .isLockedAt(harness.clock.now()))
                .as("成功证明与口令/改密/MFA 同口径清零，否则'已解锁'只是时钟到期").isFalse();
        assertThat(harness.login("13800008808").accountId())
                .as("清零后口令链必须真正恢复（预算已重置，而不是锁窗到期）").isEqualTo(account.accountId());
    }

    @Test
    @DisplayName("新客携 +86 形态建号：登录名落 11 位裸号，与 H5 手输口径一致")
    void newWechatUserIdentifierIsNormalizedToElevenDigits() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(1L);
        harness.services.identity().setWechatLoginChannel(
                new FakeGateway(Map.of("phone-code-new-plus86", "+8613800002222")), new FakeBindings(), 1L);

        var session = harness.services.identity().wechatSession(
                new IdentityApplicationService.WechatSessionCommand(
                        "code-new-plus86", "phone-code-new-plus86", "device-wechat-10", "fp-wechat-10",
                        ConsentFakes.registrationConsents()),
                harness.trace("wechat"));

        assertThat(session.state()).isEqualTo("REGISTER");
        // 行为侧证归一化：登录名若真落成了裸 11 位，再拿它注册必然撞占用；
        // 落在 +86 形态上则这条 register 会成功——那就是同一个人两个账号。
        assertThatThrownBy(() -> harness.register("13800002222", 1L))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("登录名已被占用");
    }

    @Test
    @DisplayName("新客缺同意清单（V-20）：如实 400，不建号不绑定（微信链路与账密注册同一同意门槛）")
    void newUserWithoutConsentsIsRejected() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(1L);
        FakeBindings bindings = new FakeBindings();
        harness.services.identity().setWechatLoginChannel(new FakeGateway(), bindings, 1L);

        assertThatThrownBy(() -> harness.services.identity().wechatSession(
                new IdentityApplicationService.WechatSessionCommand(
                        "code-no-consent", "phone-code-no-consent", "device-wechat-12", "fp-wechat-12"),
                harness.trace("wechat")))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("缺少协议同意信息");
        assertThat(bindings.findByOpenid("openid-code-no-consent")).isEmpty();
    }
}
