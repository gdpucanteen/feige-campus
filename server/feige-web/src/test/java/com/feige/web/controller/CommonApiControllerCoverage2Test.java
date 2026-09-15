package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.operation.service.RemindService;
import com.feige.service.domain.content.service.SearchService;
import com.feige.service.domain.content.entity.BbsConfig;
import com.feige.web.controller.CommonApiController.ConfigSaveRequest;
import com.feige.service.domain.social.service.WeChatWorkService;
import com.feige.service.domain.social.service.ChatService;
import com.feige.service.domain.trade.service.SecondHandChatService;
import com.feige.web.ws.WebSocketSessionRegistry;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * CommonApiController：搜索/热门/配置/隐私/弹窗/楼栋 全分支
 */
class CommonApiControllerCoverage2Test {

    @Mock private SearchService searchService;
    @Mock private RemindService remindService;
    @Mock private BbsConfigService bbsConfigService;
    @Mock private WeChatWorkService weChatWorkService;
    @Mock private ChatService chatService;
    @Mock private SecondHandChatService secondHandChatService;
    @Mock private WebSocketSessionRegistry webSocketSessionRegistry;
    @Mock private HttpServletRequest request;

    private CommonApiController controller;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        controller = new CommonApiController(searchService, remindService, chatService, secondHandChatService,
                webSocketSessionRegistry, bbsConfigService, weChatWorkService);
        when(request.getAttribute("userId")).thenReturn("u1");
        when(request.getAttribute("schoolId")).thenReturn(2);
    }

    @Test
    void globalSearch_branches() {
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), controller.globalSearch(" ", null, 10, request).getCode());
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), controller.globalSearch("k".repeat(101), null, 10, request).getCode());
        when(searchService.globalSearch("k", 2, 10)).thenReturn(Map.of("hits", 1));
        assertEquals(1, controller.globalSearch("k", null, 10, request).getData().get("hits"));
        // 跨校 → FORBIDDEN
        assertEquals(ErrorCode.FORBIDDEN.getCode(), controller.globalSearch("k", 9, 10, request).getCode());
        // limit 超范围 → 10
        controller.globalSearch("k", 2, 99, request);
        // schoolId 参数与 JWT 一致
        controller.globalSearch("k", 2, 10, request);
    }

    @Test
    void hotAndUnread() {
        when(searchService.getHotContents(2, 10)).thenReturn(List.of(new Content()));
        assertEquals(1, controller.getHotContents(null, 10, request).getData().size());
        controller.getHotContents(2, 0, request);
        assertEquals(ErrorCode.FORBIDDEN.getCode(), controller.getHotContents(9, 10, request).getCode());
        when(remindService.getUnreadCount("u1")).thenReturn(3);
        CommonResult<Map<String, Long>> r = controller.getUnreadCount(request);
        assertEquals(3L, r.getData().get("total"));
    }

    @Test
    void configs() {
        // BUG-1(P0)修复: 仅白名单键下发，非白名单键被过滤
        when(bbsConfigService.getAllConfigsForClient(2L))
                .thenReturn(Map.of("maintenance", "false", "mini_app_config", "{\"appSecret\":\"x\"}"));
        Map<String, Object> data = controller.getConfigs(null, request).getData();
        assertEquals("false", data.get("maintenance"));
        assertFalse(data.containsKey("mini_app_config"));
        // 白名单键: maintenance
        when(bbsConfigService.getConfigValue("maintenance", 2L)).thenReturn("false");
        assertEquals("false", controller.getConfig("maintenance", null, request).getData());
        // BUG-1(P0)修复: 非白名单键(敏感键) → 403
        assertThrows(BusinessException.class, () -> controller.getConfig("offline_verification_code", null, request));
        assertThrows(BusinessException.class, () -> controller.getConfig("mini_app_config", null, request));
        // 跨校 → FORBIDDEN
        assertThrows(BusinessException.class, () -> controller.getConfigs(9L, request));
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(bbsConfigService.getAllConfigsForClient(9L)).thenReturn(Map.of());
        controller.getConfigs(9L, request);
    }

    @Test
    void maintenance_privacy_consent() {
        when(bbsConfigService.getConfigValue("maintenance", 2L)).thenReturn("true");
        assertTrue((Boolean) controller.getMaintenanceStatus(null, request).getData().get("maintenance"));
        when(bbsConfigService.getConfigValue("maintenance", 2L)).thenReturn("off");
        assertFalse((Boolean) controller.getMaintenanceStatus(null, request).getData().get("maintenance"));

        when(bbsConfigService.getConfigValue("privacy_policy_version", 2L)).thenReturn("2.0");
        when(bbsConfigService.getConfigValue("privacy_policy_text", 2L)).thenReturn("text");
        when(bbsConfigService.getConfigValue("privacy_require_consent", 2L)).thenReturn("false");
        Map<String, Object> privacy = controller.getPrivacyPolicy(null, request).getData();
        assertEquals("2.0", privacy.get("version"));
        assertEquals("text", privacy.get("policyText"));
        assertEquals(false, privacy.get("requireConsent"));

        when(request.getAttribute("userId")).thenReturn(null);
        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), controller.recordConsent("1", "all", request).getCode());
        when(request.getAttribute("userId")).thenReturn("u1");
        controller.recordConsent("1", "all", request);
        verify(bbsConfigService).saveOrUpdateConfig(eq("privacy_consent:u1"), startsWith("1|all|"), isNull(), anyString());
    }

    @Test
    void adminConfigs_andPopup() {
        when(bbsConfigService.getConfigsBySchool(2L)).thenReturn(List.of(new BbsConfig()));
        assertEquals(1, controller.adminConfigs(null, request).getData().size());
        BbsConfig cfg = new BbsConfig();
        when(bbsConfigService.getConfig("key", 2L)).thenReturn(cfg);
        assertSame(cfg, controller.adminGetConfig("key", null, request).getData());
        ConfigSaveRequest req = new ConfigSaveRequest();
        req.setConfigValue("v1");
        req.setSchoolId(null);
        req.setDescription("d");
        when(bbsConfigService.saveOrUpdateConfig("key", "v1", 2L, "d")).thenReturn(cfg);
        assertSame(cfg, controller.adminSaveConfig("key", req, request).getData());
        controller.adminDeleteConfig("key", null, request);
        verify(bbsConfigService).removeById((java.io.Serializable) null);
        when(bbsConfigService.getConfig("missing", 2L)).thenReturn(null);
        controller.adminDeleteConfig("missing", null, request);

        when(weChatWorkService.checkPopup("u1", "2")).thenReturn(Map.of("show", true));
        assertEquals(true, controller.checkPopup(request).getData().get("show"));
        controller.setNoRemind("group_join", request);
        verify(weChatWorkService).setNoRemind("u1", "group_join", 2L);
        when(request.getAttribute("schoolId")).thenReturn(null);
        controller.setNoRemind("group_join", request);
    }

    @Test
    void buildings_andMultiAdv() {
        controller.getBuildings();
        when(bbsConfigService.getConfigAsMap("multi_adv_config", 2L)).thenReturn(Map.of("a", 1));
        assertEquals(1, ((Map<?, ?>) controller.getMultiAdvConfig(null, request).getData()).get("a"));
    }
}
