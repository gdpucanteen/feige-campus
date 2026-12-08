package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import com.feige.v2.bootstrap.FeigeV2Application;
import com.feige.v2.identity.port.WechatGateway;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 微信无感登陆与「老手机号认领」的真库实据（HTTP 面 + Flyway 落好的真表）。
 *
 * <p>为什么必须有这一条：认领链路在身份域单测里跑的是内存替身，而真库上承担判定的是
 * {@code credential.identifier_hmac}（手机号 HMAC 索引）与 {@code wechat_binding} 的
 * 两条唯一键（{@code uk_wechat_openid} / {@code uk_wechat_account}）。替身与真表的语义
 * 不一致时，单测会全绿而线上必死——本仓已经为此付过学费（账本双槽位那次）。
 *
 * <p>替身只替"微信侧两个远程调用"（code→openid、phoneCode→手机号），令牌签发、乐观锁、
 * 审计、HMAC 索引、绑定表落行、唯一键拒绝一律走真身。
 *
 * <p>三个台架约束，都是这一条用例落盘时实测到的，不是抄来的：
 * <ol>
 *   <li>容器端口要由<b>具体测试类自己</b>的 {@code @DynamicPropertySource} 注册（抽象父类只
 *       备下 {@code registerMiddleware}，子类不写就没有动态端口）——缺它时 Flyway 会在容器
 *       起来之前按 {@code 127.0.0.1} 去连，报 Communications link failure；</li>
 *   <li>父类用 {@code @SpringBootTest(classes = …)} 显式声明配置类后，本类的嵌套
 *       {@code @TestConfiguration} <b>不会</b>被自动捡走（实测：渠道未注入 ⇒ 503），
 *       所以替身必须列进本类重述的 {@code classes} 里，代价是本类另起一份上下文；</li>
 *   <li>不改正被另一条并行流修改的 {@code V2EndToEndFixture}。</li>
 * </ol>
 * 判据刻意设计成只会红不会假绿：替身一旦没被注册，{@code /auth/wechat/session} 就如实 503。
 */
@SpringBootTest(classes = {FeigeV2Application.class, V2E2EObjectStorageDouble.class,
        V2WechatClaimE2EIT.WechatGatewayDouble.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.rabbitmq.listener.simple.auto-startup=false",
                "spring.rabbitmq.listener.direct.auto-startup=false"})
// 重述 classes 会另起一份上下文，父类的 properties 不会继承下来；缺了上面这条，
// 本类的上下文会真起 Rabbit 监听容器，容器随本类结束被停掉后监听器在缓存上下文里
// 无限重连（Connection refused），把后续 testcontainers 类拖到超时（2026-11-28 实测）。
// 上下文也因此必须在本类结束时主动关闭，避免残留 Hikari 连接与监听线程。
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("E2E 微信认领：真库 HMAC 索引命中既有账号 → wechat_binding 落行 → 第二个微信号被拒")
class V2WechatClaimE2EIT extends V2EndToEndFixture {

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of());
    }

    /** 台架里由用例写入、替身读出：等价于"这个微信号在微信侧授权到了哪个手机号"。 */
    private static final AtomicReference<String> AUTHORIZED_PHONE = new AtomicReference<>();

    @TestConfiguration
    static class WechatGatewayDouble {

        @Bean
        @Primary
        WechatGateway e2eWechatGateway() {
            return new WechatGateway() {
                @Override
                public WechatOpenId codeToSession(String jsCode) {
                    return new WechatOpenId("openid-" + jsCode);
                }

                @Override
                public String phoneNumber(String phoneCode) {
                    String phone = AUTHORIZED_PHONE.get();
                    if (phone == null) {
                        throw ErrorCode.VALIDATION_FAILED.of("台架未预设授权手机号");
                    }
                    return phone;
                }

                @Override
                public byte[] miniProgramQrCode(String page, String scene) {
                    // 本 e2e 只覆盖登录认领链路，不触达小程序码生成；返回空占位满足接口契约。
                    return new byte[0];
                }
            };
        }
    }

    @Test
    @DisplayName("口令账号被微信手机号授权认领：免密直登、不新建账号、绑定落真表；换微信号仍被拒")
    void passwordAccountIsClaimedByWechatPhoneOnRealDatabase() {
        String phone = newPhone();
        JsonNode registered = register(phone, SCHOOL_A);
        String accountId = registered.path("accountId").asText();
        long accountsBefore = accounts();

        AUTHORIZED_PHONE.set(phone);
        Response claimed = wechatSession("js-claim", "phone-code-1", "device-wx-01");
        assertThat(claimed.status())
                .as("替身没被注册就会 503；200 才证明认领链路真的走通：%s", claimed.body())
                .isEqualTo(200);
        assertThat(claimed.body().path("state").asText())
                .as("命中既有登录名必须是 LOGIN，不是 REGISTER").isEqualTo("LOGIN");
        assertThat(accounts()).as("认领不得新建账号").isEqualTo(accountsBefore);

        String accessToken = claimed.body().path("accessToken").asText();
        assertThat(accessToken).isNotBlank();
        assertThat(get("/api/v2/auth/me", accessToken).body().path("userId").asText())
                .as("免密签发的令牌必须落到被认领的那个账号").isEqualTo(accountId);

        byte[] accountKey = UuidBytes.toBytes(UUID.fromString(accountId));
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM wechat_binding WHERE account_id = ? AND openid = ?",
                Integer.class, accountKey, "openid-js-claim"))
                .as("绑定行要真的落到 V56 那张表上，不是只在内存里").isEqualTo(1);

        // 同一微信号下次静默登陆（不带 phoneCode）：真库 findByOpenid 命中，免密回到同一账号
        Response relogin = wechatSession("js-claim", null, "device-wx-02");
        assertThat(relogin.status()).isEqualTo(200);
        assertThat(relogin.body().path("state").asText()).isEqualTo("LOGIN");
        assertThat(get("/api/v2/auth/me", relogin.body().path("accessToken").asText()).body()
                .path("userId").asText()).isEqualTo(accountId);

        // 另一个微信号（新 openid）拿同一个手机号：uk_wechat_account 的口径——拒绝，且不落第二行
        Response rival = wechatSession("js-rival", "phone-code-2", "device-wx-03");
        assertThat(rival.status()).as("该手机号已绑其他微信号必须如实 409：%s", rival.body()).isEqualTo(409);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM wechat_binding WHERE openid = ?", Integer.class, "openid-js-rival"))
                .isZero();
        assertThat(accounts()).isEqualTo(accountsBefore);
    }

    @Test
    @DisplayName("新手机号无既有账号：走建号链路（REGISTER）并落绑定，账号确实多了一个")
    void brandNewPhoneStillRegistersThroughWechat() {
        // 无感建号落的是 feige.v2.identity.wechat.default-school-id（未配时=1），
        // 而台架的常规学校是 7301/7302：这一行同时钉住"默认校必须真实存在，否则新客 404"。
        seedSchool(1L, "微信无感建号默认校");
        seedPublishedAgreements();
        AUTHORIZED_PHONE.set(newPhone());
        long accountsBefore = accounts();

        Response session = wechatSession("js-fresh", "phone-code-3", "device-wx-04");
        assertThat(session.status()).as("新客建号+绑定链路：%s", session.body()).isEqualTo(200);
        assertThat(session.body().path("state").asText()).isEqualTo("REGISTER");
        assertThat(accounts()).as("新客必须真的建出账号").isEqualTo(accountsBefore + 1);
    }

    @Test
    @DisplayName("新客建号缺 consents（V-20）：如实 400，账号不落行（微信链路与账密注册同一同意门槛）")
    void brandNewPhoneWithoutConsentsIsRejected() {
        seedSchool(1L, "微信无感建号默认校");
        seedPublishedAgreements();
        AUTHORIZED_PHONE.set(newPhone());
        long accountsBefore = accounts();

        Response session = post("/api/v2/auth/wechat/session", null, newKey("wx"), body()
                .put("jsCode", "js-no-consent")
                .put("phoneCode", "phone-code-4")
                .put("deviceId", "device-wx-05")
                .put("deviceFingerprint", "fp-device-wx-05"));
        assertThat(session.status()).as("缺同意清单必须 400：%s", session.body()).isEqualTo(400);
        assertThat(session.body().path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(accounts()).as("同意缺失不得建号").isEqualTo(accountsBefore);
    }

    private Response wechatSession(String jsCode, String phoneCode, String deviceId) {
        ObjectNode payload = body()
                .put("jsCode", jsCode)
                .put("deviceId", deviceId)
                .put("deviceFingerprint", "fp-" + deviceId);
        if (phoneCode != null) {
            // phoneCode 只出现在新客建号链路（REGISTER）：V-20 起同请求必须携带同意清单。
            payload.put("phoneCode", phoneCode);
            payload.set("consents", tools.jackson.databind.node.JsonNodeFactory.instance.arrayNode()
                    .add(body().put("docKey", "USER_AGREEMENT").put("version", E2E_AGREEMENT_VERSION))
                    .add(body().put("docKey", "PRIVACY_POLICY").put("version", E2E_AGREEMENT_VERSION)));
        }
        return post("/api/v2/auth/wechat/session", null, newKey("wx"), payload);
    }

    private long accounts() {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM account", Long.class);
        return count == null ? 0L : count;
    }
}
