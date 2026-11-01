package com.feige.v2.web.rest;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import com.feige.v2.platform.operation.PlatformContactConfigService;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.config.V2ValueJsonModule;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2AuthenticationFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

/**
 * 平台客服联系方式下发（V137）：{@code GET /api/v2/contact-support}。
 *
 * <p>覆盖：已配置回 mediaId+公告；未配置两字段缺席（端上 fail-closed 隐藏入口）；
 * 匿名可达（该路由在 {@code V2GatewayProperties} 公开集，无令牌 200——引导面不以
 * 登录态为前提，也不回任何账号/业务数据）。媒体以 UUID 引用，端上换签。
 */
@DisplayName("平台客服联系方式 · client 下发")
class V2ContactSupportClientControllerTest {

    private static final Instant T0 = Instant.parse("2026-11-01T08:00:00Z");
    private static final String MEDIA_ID = "019061d4-8a2f-7abc-9de0-112233445566";

    private PlatformContactConfigService contactConfig;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        contactConfig = mock(PlatformContactConfigService.class);
        JsonMapper mapper = JsonMapper.builder().addModule(new V2ValueJsonModule()).build();
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(
                mock(com.feige.v2.identity.application.TenantApplicationService.class), new JsonMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        mvc = MockMvcBuilders.standaloneSetup(new V2ContactSupportClientController(contactConfig))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    @Test
    @DisplayName("GET /contact-support：返回 serviceQrMediaId + announcement，媒体只以 UUID 引用")
    void shipsConfiguredContact() throws Exception {
        when(contactConfig.current()).thenReturn(new PlatformContactConfigService.Resolved(
                new PlatformContactConfigService.ContactConfig(MEDIA_ID, "服务时间 9:00-18:00"),
                3L, "019061d4-8a2f-7abc-9de0-1122334455aa", T0));

        mvc.perform(get("/api/v2/contact-support"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.serviceQrMediaId").value(MEDIA_ID))
                .andExpect(jsonPath("$.announcement").value("服务时间 9:00-18:00"));
    }

    @Test
    @DisplayName("未配置：两字段缺席（端上隐藏入口），响应不含管理面元数据")
    void omitsUnconfiguredFields() throws Exception {
        when(contactConfig.current()).thenReturn(new PlatformContactConfigService.Resolved(
                PlatformContactConfigService.EMPTY_CONFIG, 0L, null, T0));

        mvc.perform(get("/api/v2/contact-support"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.serviceQrMediaId").doesNotExist())
                .andExpect(jsonPath("$.announcement").doesNotExist())
                .andExpect(jsonPath("$.version").doesNotExist());
    }

    @Test
    @DisplayName("匿名可达：公开集路径不带令牌也 200（与 campuses/agreements 同口径）")
    void anonymousIsAllowed() throws Exception {
        // 上一条用例已经不带 Authorization 头访问成功；这里显式钉住"公开路径"事实，
        // 防止将来有人把路径从 V2GatewayProperties 摘掉而端上静默变成 401。
        when(contactConfig.current()).thenReturn(new PlatformContactConfigService.Resolved(
                PlatformContactConfigService.EMPTY_CONFIG, 0L, null, T0));
        mvc.perform(get("/api/v2/contact-support"))
                .andExpect(status().isOk());
    }
}
