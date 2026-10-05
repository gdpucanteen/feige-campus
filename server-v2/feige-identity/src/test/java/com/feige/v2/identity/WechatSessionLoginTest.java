package com.feige.v2.identity;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.identity.application.IdentityApplicationService;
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

        @Override
        public WechatOpenId codeToSession(String jsCode) {
            if ("bad-code".equals(jsCode)) {
                throw com.feige.v2.kernel.error.ErrorCode.AUTH_INVALID_CREDENTIALS.of("微信 code 无效或已使用");
            }
            return new WechatOpenId("openid-" + jsCode);
        }

        @Override
        public String phoneNumber(String phoneCode) {
            return "+861380" + String.format("%08d", Math.abs(phoneCode.hashCode()) % 100_000_000);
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
        public boolean insert(long tenantId, PublicId accountId, String openid, String phone) {
            rows.put(key(tenantId, accountId),
                    new WechatBindingView(accountId, tenantId, openid, phone));
            return true;
        }

        @Override
        public void updatePhone(long tenantId, PublicId accountId, String phone) {
            findByAccount(tenantId, accountId).ifPresent(view ->
                    rows.put(key(tenantId, accountId), new WechatBindingView(view.accountId(), view.tenantId(),
                            view.openid(), phone)));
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
                        "code-reg", "phone-code-1", "device-wechat-03", "fp-wechat-03"),
                harness.trace("wechat"));
        assertThat(first.state()).isEqualTo("REGISTER");
        PublicId accountId = first.login().accountId();
        assertThat(bindings.findByAccount(1L, accountId)).isPresent();
        assertThat(bindings.findByAccount(1L, accountId).orElseThrow().phone()).startsWith("+861380");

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
}
