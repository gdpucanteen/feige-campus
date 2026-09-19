package com.feige.v2.web.rest.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.ProfilePrivacyApplicationService;
import com.feige.v2.social.domain.ProfilePrivacySettings;
import com.feige.v2.social.domain.ProfilePrivacySettings.DirectMessagePolicy;
import com.feige.v2.social.port.FollowRepository;
import com.feige.v2.social.port.ProfilePrivacySettingsPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.hamcrest.Matchers;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 个人隐私设置的交付面行为：读默认值、写子集后回读合并结果、形状错误先于能力判定。
 *
 * <p>用真用例 + 内存端口而不是 Mockito 桩：本交付面唯一值得测的就是"合并规则只有一份真源"——
 * 把用例 mock 掉，测的就只是"控制器调没调它"，而 PUT 只提交一项时另五项必须沿用现值这件事
 * 恰恰发生在用例里。端口的真库行为（CAS、首建撞行）由 {@code ProfilePrivacyReadPathsIT} 覆盖。
 *
 * <p>租户与登录人一律来自令牌：请求里没有账号或学校参数可传，因此测试同时钉住
 * "写进的是令牌那一所学校的设置行"。
 */
@DisplayName("个人主页隐私设置的 REST 交付面")
class V2ProfilePrivacyControllerTest {

    private static final long TENANT = V2MessagingEndpointHarness.TENANT;

    private MockMvc mvc;
    private SettingsPort port;

    @BeforeEach
    void setUp() {
        port = new SettingsPort();
        // FollowRepository 只服务于私信准入判定，与设置读写无关，给一个恒空替身。
        ProfilePrivacyApplicationService service = new ProfilePrivacyApplicationService(port,
                mock(FollowRepository.class));
        mvc = V2MessagingEndpointHarness.mvc(new V2ProfilePrivacyController(service));
    }

    @Test
    @DisplayName("GET /profile-privacy：无设置行也回默认值，且收藏清单默认不公开、updatedAt 整个键缺席")
    void readGivesDomainDefaults() throws Exception {
        mvc.perform(get("/api/v2/profile-privacy").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.directMessagePolicy").value("EVERYONE"))
                .andExpect(jsonPath("$.showFollowingList").value(true))
                .andExpect(jsonPath("$.showFavoritesList").value(false))
                .andExpect(jsonPath("$.showWalletEntry").value(true))
                .andExpect(jsonPath("$.allowSearchIndexing").value(true))
                .andExpect(jsonPath("$.showCampusBadge").value(true))
                .andExpect(jsonPath("$.updatedAt").doesNotExist())
                .andExpect(jsonPath("$.version").doesNotExist())
                .andExpect(jsonPath("$.accountId").doesNotExist());
        assertThat(port.saves).as("读取路径不得顺手写一行").isZero();
        assertThat(port.findTenant).as("读设置按令牌学校收窄").isEqualTo(TENANT);
    }

    @Test
    @DisplayName("PUT 只提交一项：响应与落库都是「提交项改、其余沿用现值」的合并结果")
    void updateMergesInsteadOfResetting() throws Exception {
        port.row = new ProfilePrivacySettings(DirectMessagePolicy.FOLLOWERS_ONLY, false, false, false, false, false,
                Instant.parse("2026-03-01T08:30:00Z"), 7L);

        mvc.perform(put("/api/v2/profile-privacy").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "privacy-20260301-0001").contentType("application/json")
                        .content("{\"showFavoritesList\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.directMessagePolicy").value("FOLLOWERS_ONLY"))
                .andExpect(jsonPath("$.showFollowingList").value(false))
                .andExpect(jsonPath("$.showFavoritesList").value(true))
                .andExpect(jsonPath("$.showWalletEntry").value(false))
                .andExpect(jsonPath("$.updatedAt").value("2026-03-01T08:30:00Z"));

        assertThat(port.saved.directMessagePolicy())
                .as("未提交的策略不得被压回默认值——那会把「仅关注者私信」静默开放给所有人")
                .isEqualTo(DirectMessagePolicy.FOLLOWERS_ONLY);
        assertThat(port.savedVersion()).as("交给端口的期望版本必须是刚读到的那一版").isEqualTo(7L);
        assertThat(port.savedTenant).as("写入落在令牌学校那一行").isEqualTo(TENANT);
    }

    @Test
    @DisplayName("PUT 后 GET 读到同一行：设置真的落了库，不是响应里演一遍")
    void updateIsReadableBack() throws Exception {
        mvc.perform(put("/api/v2/profile-privacy").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "privacy-20260301-0002").contentType("application/json")
                        .content("{\"directMessagePolicy\":\"NONE\",\"showCampusBadge\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.directMessagePolicy").value("NONE"))
                .andExpect(jsonPath("$.showCampusBadge").value(false));

        mvc.perform(get("/api/v2/profile-privacy").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.directMessagePolicy").value("NONE"))
                .andExpect(jsonPath("$.showCampusBadge").value(false))
                .andExpect(jsonPath("$.showFavoritesList").value(false))
                .andExpect(jsonPath("$.updatedAt").value(Matchers.notNullValue()));
    }

    @Test
    @DisplayName("PUT /profile-privacy：空对象是客户端缺陷 → 400")
    void emptyUpdateIsValidationError() throws Exception {
        mvc.perform(put("/api/v2/profile-privacy").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "privacy-20260301-0003").contentType("application/json")
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        assertThat(port.saves).as("形状错误不得产生写入").isZero();
    }

    @Test
    @DisplayName("PUT /profile-privacy：契约外的策略取值 → 400（枚举取值域按契约收紧）")
    void unknownPolicyIsRejected() throws Exception {
        mvc.perform(put("/api/v2/profile-privacy").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "privacy-20260301-0004").contentType("application/json")
                        .content("{\"directMessagePolicy\":\"NOBODY_LIKES_ME\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("PUT /profile-privacy：契约 additionalProperties:false + 全局 fail-on-unknown-properties")
    void unknownPropertyIsRejected() throws Exception {
        mvc.perform(put("/api/v2/profile-privacy").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "privacy-20260301-0005").contentType("application/json")
                        .content("{\"showWalletEntry\":true,\"userId\":\"" + V2MessagingEndpointHarness.STUDENT.value()
                                + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        assertThat(port.saves).as("被拒的请求体不得部分落库").isZero();
    }

    @Test
    @DisplayName("两条路由都要求登录：匿名 401，不给未认证者读写他人设置的机会")
    void bothRoutesRequireAuthentication() throws Exception {
        mvc.perform(get("/api/v2/profile-privacy")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(put("/api/v2/profile-privacy").contentType("application/json")
                        .content("{\"showWalletEntry\":false}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
    }

    /** 内存设置行：观察点只有"最后一次交给端口的完整设置 + 版本 + 租户 + 读写次数"。 */
    private static final class SettingsPort implements ProfilePrivacySettingsPort {

        private ProfilePrivacySettings row;
        private ProfilePrivacySettings saved;
        private int saves;
        private long findTenant;
        private long savedTenant;

        @Override
        public Optional<ProfilePrivacySettings> find(long tenantId, PublicId accountId) {
            findTenant = tenantId;
            return Optional.ofNullable(row);
        }

        @Override
        public ProfilePrivacySettings save(long tenantId, PublicId accountId, ProfilePrivacySettings settings) {
            saves++;
            savedTenant = tenantId;
            saved = settings;
            row = new ProfilePrivacySettings(settings.directMessagePolicy(), settings.showFollowingList(),
                    settings.showFavoritesList(), settings.showWalletEntry(), settings.allowSearchIndexing(),
                    settings.showCampusBadge(), Instant.parse("2026-03-01T08:30:00Z"),
                    settings.version() == null ? 1L : settings.version() + 1);
            return row;
        }

        Long savedVersion() {
            return saved == null ? null : saved.version();
        }
    }
}
