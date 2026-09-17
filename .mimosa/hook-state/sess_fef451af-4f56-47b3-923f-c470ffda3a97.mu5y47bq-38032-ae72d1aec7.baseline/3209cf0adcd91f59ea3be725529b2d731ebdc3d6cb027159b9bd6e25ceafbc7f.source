package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.content.entity.BbsConfig;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.operation.service.RemindService;
import com.feige.service.domain.social.service.WeChatWorkService;
import com.feige.service.domain.social.service.ChatService;
import com.feige.service.domain.trade.service.SecondHandChatService;
import com.feige.web.ws.WebSocketSessionRegistry;
import com.feige.service.domain.content.service.SearchService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("公共API控制器测试")
@org.mockito.junit.jupiter.MockitoSettings(strictness = org.mockito.quality.Strictness.LENIENT)
class CommonApiControllerTest {

    @InjectMocks
    private CommonApiController commonApiController;

    @Mock
    private SearchService searchService;

    @Mock
    private RemindService remindService;

    @Mock
    private BbsConfigService bbsConfigService;

    @Mock
    private WeChatWorkService weChatWorkService;

    @Mock
    private ChatService chatService;

    @Mock
    private SecondHandChatService secondHandChatService;

    @Mock
    private WebSocketSessionRegistry webSocketSessionRegistry;

    @Mock
    private HttpServletRequest request;

    @Test
    @DisplayName("正常场景 - 全局搜索成功")
    void testGlobalSearch_success() {
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(searchService.globalSearch("test", null, 10))
                .thenReturn(Map.of("contents", List.of(), "total", 0));

        CommonResult<Map<String, Object>> result = commonApiController.globalSearch("test", null, 10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 搜索关键词为空")
    void testGlobalSearch_emptyKeyword() {
        CommonResult<Map<String, Object>> result = commonApiController.globalSearch("  ", null, 10, request);

        assertEquals(80001, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 搜索关键词过长")
    void testGlobalSearch_keywordTooLong() {
        String longKeyword = "a".repeat(101);

        CommonResult<Map<String, Object>> result = commonApiController.globalSearch(longKeyword, null, 10, request);

        assertEquals(80001, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 跨校访问被拒绝")
    void testGlobalSearch_crossSchool_forbidden() {
        when(request.getAttribute("schoolId")).thenReturn(1);

        CommonResult<Map<String, Object>> result = commonApiController.globalSearch("test", 2, 10, request);

        assertEquals(403, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 获取首页热门帖子")
    void testGetHotContents_success() {
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(searchService.getHotContents(null, 10))
                .thenReturn(List.of(new Content()));

        CommonResult<List<Content>> result = commonApiController.getHotContents(null, 10, request);

        assertEquals(200, result.getCode());
        assertFalse(result.getData().isEmpty());
    }

    @Test
    @DisplayName("正常场景 - 获取未读消息统计")
    void testGetUnreadCount_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(remindService.getUnreadCount("user001")).thenReturn(3);
        when(chatService.getUnreadCount("user001")).thenReturn(2L);
        when(secondHandChatService.getUnreadCount("user001")).thenReturn(1L);
        when(webSocketSessionRegistry.getUnreadCount("user001")).thenReturn(4L);

        CommonResult<Map<String, Long>> result = commonApiController.getUnreadCount(request);

        assertEquals(200, result.getCode());
        assertEquals(3L, result.getData().get("remind"));
        assertEquals(2L, result.getData().get("chat"));
        assertEquals(1L, result.getData().get("secondhand"));
        assertEquals(4L, result.getData().get("offlinePending"));
        assertEquals(6L, result.getData().get("total"));
    }

    @Test
    @DisplayName("正常场景 - 获取前端配置(全部, 仅白名单键)")
    void testGetConfigs_success() {
        // BUG-1(P0)修复: 非白名单键(mini_app_config/offline_verification_code)被过滤
        when(bbsConfigService.getAllConfigsForClient(null))
                .thenReturn(Map.of("maintenance", "false", "mini_app_config", "{\"appSecret\":\"x\"}"));

        CommonResult<Map<String, Object>> result = commonApiController.getConfigs(null, request);

        assertEquals(200, result.getCode());
        assertEquals("false", result.getData().get("maintenance"));
        assertFalse(result.getData().containsKey("mini_app_config"));
    }

    @Test
    @DisplayName("正常场景 - 获取单个配置项(白名单键)")
    void testGetConfig_success() {
        when(bbsConfigService.getConfigValue("maintenance", null)).thenReturn("false");

        CommonResult<Object> result = commonApiController.getConfig("maintenance", null, request);

        assertEquals(200, result.getCode());
        assertEquals("false", result.getData());
    }

    @Test
    @DisplayName("权限校验 - 获取非白名单配置项应抛出FORBIDDEN(BUG-1修复)")
    void testGetConfig_notWhitelisted_throwsForbidden() {
        assertThrows(BusinessException.class,
                () -> commonApiController.getConfig("offline_verification_code", null, request));
        assertThrows(BusinessException.class,
                () -> commonApiController.getConfig("test_key", null, request));
    }

    @Test
    @DisplayName("正常场景 - 维护模式状态(未维护)")
    void testGetMaintenanceStatus_notMaintenance() {
        when(bbsConfigService.getConfigValue("maintenance", null)).thenReturn("false");

        CommonResult<Map<String, Object>> result = commonApiController.getMaintenanceStatus(null, request);

        assertEquals(200, result.getCode());
        assertEquals(false, result.getData().get("maintenance"));
    }

    @Test
    @DisplayName("正常场景 - 维护模式状态(维护中)")
    void testGetMaintenanceStatus_inMaintenance() {
        when(bbsConfigService.getConfigValue("maintenance", null)).thenReturn("true");

        CommonResult<Map<String, Object>> result = commonApiController.getMaintenanceStatus(null, request);

        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("maintenance"));
    }

    @Test
    @DisplayName("正常场景 - 获取隐私政策")
    void testGetPrivacyPolicy_success() {
        when(bbsConfigService.getConfigValue("privacy_policy_version", null)).thenReturn("2.0");
        when(bbsConfigService.getConfigValue("privacy_policy_text", null)).thenReturn("隐私政策内容");
        when(bbsConfigService.getConfigValue("privacy_require_consent", null)).thenReturn("true");

        CommonResult<Map<String, Object>> result = commonApiController.getPrivacyPolicy(null, request);

        assertEquals(200, result.getCode());
        assertEquals("2.0", result.getData().get("version"));
    }

    @Test
    @DisplayName("正常场景 - 记录用户隐私协议同意")
    void testRecordConsent_success() {
        when(request.getAttribute("userId")).thenReturn("user001");

        CommonResult<Void> result = commonApiController.recordConsent("1.0", "all", request);

        assertEquals(200, result.getCode());
        verify(bbsConfigService).saveOrUpdateConfig(eq("privacy_consent:user001"), any(), eq(null), any());
    }

    @Test
    @DisplayName("权限校验 - userId为null时记录同意失败")
    void testRecordConsent_userIdNull() {
        when(request.getAttribute("userId")).thenReturn(null);

        CommonResult<Void> result = commonApiController.recordConsent("1.0", "all", request);

        assertEquals(401, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 检查进群弹窗")
    void testCheckPopup_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(weChatWorkService.checkPopup("user001", "1"))
                .thenReturn(Map.of("show", true));

        CommonResult<Map<String, Object>> result = commonApiController.checkPopup(request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 记录弹窗不再提醒")
    void testSetNoRemind_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        doNothing().when(weChatWorkService).setNoRemind("user001", "group_join", 1L);

        CommonResult<Void> result = commonApiController.setNoRemind("group_join", request);

        assertEquals(200, result.getCode());
    }

    // ==================== 管理接口测试 ====================

    @Test
    @DisplayName("[Admin] 配置列表")
    void testAdminConfigs_success() {
        BbsConfig config = new BbsConfig();
        config.setConfigKey("key1");
        config.setConfigValue("val1");
        when(bbsConfigService.getConfigsBySchool(null)).thenReturn(List.of(config));

        CommonResult<List<BbsConfig>> result = commonApiController.adminConfigs(null, request);

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().size());
    }

    @Test
    @DisplayName("[Admin] 创建/更新配置")
    void testAdminSaveConfig_success() {
        BbsConfig config = new BbsConfig();
        config.setConfigKey("key1");
        config.setConfigValue("val1");
        when(bbsConfigService.saveOrUpdateConfig("key1", "val1", null, "desc")).thenReturn(config);

        CommonApiController.ConfigSaveRequest req = new CommonApiController.ConfigSaveRequest();
        req.setConfigValue("val1");
        req.setDescription("desc");
        CommonResult<BbsConfig> result = commonApiController.adminSaveConfig("key1", req, request);

        assertEquals(200, result.getCode());
        assertEquals("配置保存成功", result.getMessage());
    }

    @Test
    @DisplayName("[Admin] 删除配置-存在")
    void testAdminDeleteConfig_exists() {
        BbsConfig config = new BbsConfig();
        config.setId("1");
        config.setConfigKey("key1");
        when(bbsConfigService.getConfig("key1", null)).thenReturn(config);

        CommonResult<Void> result = commonApiController.adminDeleteConfig("key1", null, request);

        assertEquals(200, result.getCode());
        assertEquals("配置已删除", result.getMessage());
        verify(bbsConfigService).removeById("1");
    }

    @Test
    @DisplayName("[Admin] 删除配置-不存在")
    void testAdminDeleteConfig_notExists() {
        when(bbsConfigService.getConfig("nonexistent", null)).thenReturn(null);

        CommonResult<Void> result = commonApiController.adminDeleteConfig("nonexistent", null, request);

        assertEquals(200, result.getCode());
        verify(bbsConfigService, never()).removeById(any());
    }

    // ==================== limit 范围修正测试 ====================

    @Test
    @DisplayName("参数校验 - limit为0时修正为10")
    void testGlobalSearch_limitZero() {
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(searchService.globalSearch("test", null, 10))
                .thenReturn(Map.of("results", List.of()));

        CommonResult<Map<String, Object>> result = commonApiController.globalSearch("test", null, 0, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - limit超过50时修正为10")
    void testGlobalSearch_limitTooLarge() {
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(searchService.globalSearch("test", null, 10))
                .thenReturn(Map.of("results", List.of()));

        CommonResult<Map<String, Object>> result = commonApiController.globalSearch("test", null, 100, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 热门帖子跨校访问被拒绝")
    void testGetHotContents_crossSchool_forbidden() {
        when(request.getAttribute("schoolId")).thenReturn(1);

        CommonResult<List<Content>> result = commonApiController.getHotContents(2, 10, request);

        assertEquals(403, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 热门帖子limit为0修正为10")
    void testGetHotContents_limitZero() {
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(searchService.getHotContents(null, 10)).thenReturn(List.of());

        CommonResult<List<Content>> result = commonApiController.getHotContents(null, 0, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 热门帖子limit超过50修正为10")
    void testGetHotContents_limitTooLarge() {
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(searchService.getHotContents(null, 10)).thenReturn(List.of());

        CommonResult<List<Content>> result = commonApiController.getHotContents(null, 100, request);

        assertEquals(200, result.getCode());
    }

    // ==================== 其他方法测试 ====================

    @Test
    @DisplayName("正常场景 - 维护模式状态(值为1)")
    void testGetMaintenanceStatus_valueOne() {
        when(bbsConfigService.getConfigValue("maintenance", null)).thenReturn("1");

        CommonResult<Map<String, Object>> result = commonApiController.getMaintenanceStatus(null, request);

        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("maintenance"));
    }

    @Test
    @DisplayName("正常场景 - 获取隐私政策-默认值")
    void testGetPrivacyPolicy_defaults() {
        when(bbsConfigService.getConfigValue("privacy_policy_version", null)).thenReturn(null);
        when(bbsConfigService.getConfigValue("privacy_policy_text", null)).thenReturn(null);
        when(bbsConfigService.getConfigValue("privacy_require_consent", null)).thenReturn(null);

        CommonResult<Map<String, Object>> result = commonApiController.getPrivacyPolicy(null, request);

        assertEquals(200, result.getCode());
        assertEquals("1.0", result.getData().get("version"));
        assertEquals("", result.getData().get("policyText"));
        assertEquals(true, result.getData().get("requireConsent"));
    }

    @Test
    @DisplayName("正常场景 - 获取隐私政策-不需要同意")
    void testGetPrivacyPolicy_noConsent() {
        when(bbsConfigService.getConfigValue("privacy_policy_version", null)).thenReturn("2.0");
        when(bbsConfigService.getConfigValue("privacy_policy_text", null)).thenReturn("text");
        when(bbsConfigService.getConfigValue("privacy_require_consent", null)).thenReturn("false");

        CommonResult<Map<String, Object>> result = commonApiController.getPrivacyPolicy(null, request);

        assertEquals(200, result.getCode());
        assertEquals(false, result.getData().get("requireConsent"));
    }

    @Test
    @DisplayName("正常场景 - 检查进群弹窗-schoolId为null")
    void testCheckPopup_schoolIdNull() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(weChatWorkService.checkPopup("user001", "0")).thenReturn(Map.of("show", false));

        CommonResult<Map<String, Object>> result = commonApiController.checkPopup(request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 记录弹窗不再提醒-schoolId为null")
    void testSetNoRemind_schoolIdNull() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        doNothing().when(weChatWorkService).setNoRemind("user001", "group_join", 0L);

        CommonResult<Void> result = commonApiController.setNoRemind("group_join", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 获取多业务广告配置")
    void testGetMultiAdvConfig_success() {
        when(bbsConfigService.getConfigAsMap("multi_adv_config", null)).thenReturn(Map.of("banners", List.of()));

        CommonResult<Object> result = commonApiController.getMultiAdvConfig(null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 获取楼栋列表(外部服务不可用时返回空列表)")
    void testGetBuildings_fallback() {
        // 由于外部服务不可用，会捕获异常并返回空列表
        CommonResult<Object> result = commonApiController.getBuildings();

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 全局搜索schoolId匹配应通过")
    void testGlobalSearch_sameSchoolId() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(searchService.globalSearch("test", 1, 10))
                .thenReturn(Map.of("results", List.of()));

        CommonResult<Map<String, Object>> result = commonApiController.globalSearch("test", 1, 10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 热门帖子schoolId匹配应通过")
    void testGetHotContents_sameSchoolId() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(searchService.getHotContents(1, 10)).thenReturn(List.of());

        CommonResult<List<Content>> result = commonApiController.getHotContents(1, 10, request);

        assertEquals(200, result.getCode());
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("安全校验 - 全局搜索jwtSchoolId非null但schoolId参数为null应放行")
    void testGlobalSearch_jwtSchoolIdNotNull_schoolIdNull() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(searchService.globalSearch("test", 1, 10))
                .thenReturn(Map.of("results", List.of()));

        CommonResult<Map<String, Object>> result = commonApiController.globalSearch("test", null, 10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 热门帖子jwtSchoolId非null但schoolId参数为null应放行")
    void testGetHotContents_jwtSchoolIdNotNull_schoolIdNull() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(searchService.getHotContents(1, 10)).thenReturn(List.of());

        CommonResult<List<Content>> result = commonApiController.getHotContents(null, 10, request);

        assertEquals(200, result.getCode());
    }
}
