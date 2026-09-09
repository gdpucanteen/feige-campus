package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.ai.entity.AIToken;
import com.feige.service.domain.ai.service.AITokenService;
import com.feige.service.domain.ai.service.CozeService;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.*;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.concurrent.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("AI模块控制器测试")
class AIControllerTest {

    @InjectMocks
    private AIController aiController;

    @Mock
    private AITokenService aiTokenService;

    @Mock
    private ContentService contentService;

    @Mock
    private CozeService cozeService;

    @Mock
    private EsSearchService esSearchService;

    @Mock
    private com.feige.service.domain.ai.service.AIChatSessionService aiChatSessionService;

    @Mock
    private HttpServletRequest request;

    private void setAdminContext() {
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "admin", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private void setUserContext() {
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "user", null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("正常场景 - 获取用户AI积分")
    void testGetAIToken_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        AIToken token = new AIToken();
        token.setTokenNum(100);
        when(aiTokenService.getAITokenByUserId("user001")).thenReturn(token);

        CommonResult<?> result = aiController.getAIToken(request);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("权限校验 - userId为null时抛出UNAUTHORIZED")
    void testGetAIToken_userIdNull_throwsException() {
        when(request.getAttribute("userId")).thenReturn(null);

        assertThrows(BusinessException.class, () -> aiController.getAIToken(request));
    }

    @Test
    @DisplayName("权限校验 - 非管理员充值积分抛出FORBIDDEN")
    void testRechargeToken_notAdmin_throwsException() {
        setUserContext();
        when(request.getAttribute("userId")).thenReturn("user001");

        assertThrows(BusinessException.class, () -> aiController.rechargeToken("user002", 100, "order001", request));
    }

    @Test
    @DisplayName("权限校验 - 管理员充值积分成功")
    void testRechargeToken_admin_success() {
        setAdminContext();
        when(request.getAttribute("userId")).thenReturn("admin001");
        AIToken rechargedToken = new AIToken();
        rechargedToken.setTokenNum(200);
        when(aiTokenService.rechargeToken("user002", 100, "order001")).thenReturn(rechargedToken);

        CommonResult<?> result = aiController.rechargeToken("user002", 100, "order001", request);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        // BUG-3修复: 应为目标用户充值，而非管理员自己
        verify(aiTokenService).rechargeToken("user002", 100, "order001");
    }

    @Test
    @DisplayName("参数校验 - 充值金额为负数抛出VALIDATION_ERROR")
    void testRechargeToken_negativeAmount_throwsException() {
        setAdminContext();
        when(request.getAttribute("userId")).thenReturn("admin001");

        assertThrows(BusinessException.class, () -> aiController.rechargeToken("user002", -5, "order001", request));
        verify(aiTokenService, never()).rechargeToken(anyString(), anyInt(), anyString());
    }

    @Test
    @DisplayName("参数校验 - 充值金额为0抛出VALIDATION_ERROR")
    void testRechargeToken_zeroAmount_throwsException() {
        setAdminContext();
        when(request.getAttribute("userId")).thenReturn("admin001");

        assertThrows(BusinessException.class, () -> aiController.rechargeToken("user002", 0, "order001", request));
    }

    @Test
    @DisplayName("参数校验 - 目标用户为空抛出VALIDATION_ERROR")
    void testRechargeToken_blankTarget_throwsException() {
        setAdminContext();
        when(request.getAttribute("userId")).thenReturn("admin001");

        assertThrows(BusinessException.class, () -> aiController.rechargeToken("  ", 100, "order001", request));
        verify(aiTokenService, never()).rechargeToken(anyString(), anyInt(), anyString());
    }

    @Test
    @DisplayName("正常场景 - AI搜索(普通模式ES可用)")
    void testAiSearch_normalMode_esAvailable() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(esSearchService.isAvailable()).thenReturn(true);
        when(esSearchService.search("test", 1, 0, 20, -1))
                .thenReturn(List.of(new Content()));

        CommonResult<?> result = aiController.aiSearch("test", 0, request);

        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals("ES搜索", data.get("searchMode"));
        assertEquals(true, data.get("aiGenerated"));
    }

    @Test
    @DisplayName("正常场景 - AI搜索(普通模式ES不可用降级MySQL)")
    void testAiSearch_normalMode_esUnavailable() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(esSearchService.isAvailable()).thenReturn(false);
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Content>(1, 20);
        page.setRecords(List.of(new Content()));
        when(contentService.searchContents(1, 20, 1, "test", -1, "user001")).thenReturn(page);

        CommonResult<?> result = aiController.aiSearch("test", 0, request);

        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals("MySQL LIKE搜索(ES不可用)", data.get("searchMode"));
    }

    @Test
    @DisplayName("正常场景 - AI搜索(AI语义模式ES可用)")
    void testAiSearch_aiMode_esAvailable() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(cozeService.expandSearchKeywords("test")).thenReturn(List.of("test", "测试", "实验"));
        when(esSearchService.isAvailable()).thenReturn(true);
        when(esSearchService.search("test 测试 实验", 1, 0, 20, -1))
                .thenReturn(List.of(new Content()));

        CommonResult<?> result = aiController.aiSearch("test", 2, request);

        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals("AI语义搜索(Coze+ES)", data.get("searchMode"));
    }

    @Test
    @DisplayName("正常场景 - AI搜索(AI语义模式ES不可用降级MySQL)")
    void testAiSearch_aiMode_esUnavailable() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(cozeService.expandSearchKeywords("test")).thenReturn(List.of("test"));
        when(esSearchService.isAvailable()).thenReturn(false);
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Content>(1, 20);
        page.setRecords(List.of(new Content()));
        when(contentService.searchContents(1, 20, 1, "test", -1, "user001")).thenReturn(page);

        CommonResult<?> result = aiController.aiSearch("test", 2, request);

        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals("AI语义搜索降级(MySQL LIKE, ES不可用)", data.get("searchMode"));
    }

    @Test
    @DisplayName("正常场景 - AI聊天(SSE流式)")
    void testAiChatStream_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doReturn(true).when(aiTokenService).consumeToken("user001", 2);
        doNothing().when(cozeService).chatStream(any(), any(), any(), any());

        SseEmitter emitter = aiController.aiChatStream("你好", null, request);

        assertNotNull(emitter);
        verify(aiTokenService).consumeToken("user001", 2);
    }

    @Test
    @DisplayName("参数校验 - AI聊天消息为空抛出异常")
    void testAiChatStream_emptyMessage_throwsException() {
        when(request.getAttribute("userId")).thenReturn("user001");

        assertThrows(BusinessException.class, () -> aiController.aiChatStream("  ", null, request));
    }

    @Test
    @DisplayName("参数校验 - AI聊天消息超长抛出异常")
    void testAiChatStream_messageTooLong_throwsException() {
        when(request.getAttribute("userId")).thenReturn("user001");
        String longMessage = "a".repeat(2001);

        assertThrows(BusinessException.class, () -> aiController.aiChatStream(longMessage, null, request));
    }

    @Test
    @DisplayName("正常场景 - 获取AI Agent信息")
    void testAiAgentInfo_success() {
        CommonResult<?> result = aiController.aiAgentInfo();

        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals("/ws/ai-agent", data.get("endpoint"));
        assertEquals(true, data.get("aiGenerated"));
    }

    @Test
    @DisplayName("权限校验 - AI搜索userId为null时抛出UNAUTHORIZED")
    void testAiSearch_userIdNull_throwsException() {
        when(request.getAttribute("userId")).thenReturn(null);

        assertThrows(BusinessException.class, () -> aiController.aiSearch("test", 1, request));
    }

    @Test
    @DisplayName("权限校验 - AI聊天userId为null时抛出UNAUTHORIZED")
    void testAiChatStream_userIdNull_throwsException() {
        when(request.getAttribute("userId")).thenReturn(null);

        assertThrows(BusinessException.class, () -> aiController.aiChatStream("hello", null, request));
    }

    @Test
    @DisplayName("权限校验 - 充值积分userId为null时抛出UNAUTHORIZED")
    void testRechargeToken_userIdNull_throwsException() {
        when(request.getAttribute("userId")).thenReturn(null);

        assertThrows(BusinessException.class, () -> aiController.rechargeToken("user002", 100, "order001", request));
    }

    @Test
    @DisplayName("销毁-应正常关闭线程池")
    void testShutdown() {
        assertDoesNotThrow(() -> aiController.shutdown());
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("权限校验 - rechargeToken无认证信息应抛出FORBIDDEN")
    void testRechargeToken_noAuth_throwsException() {
        SecurityContextHolder.clearContext();
        when(request.getAttribute("userId")).thenReturn("user001");
        assertThrows(BusinessException.class, () -> aiController.rechargeToken("user002", 100, "order001", request));
    }

    @Test
    @DisplayName("权限校验 - rechargeToken auth.getAuthorities为null应抛出FORBIDDEN")
    void testRechargeToken_nullAuthorities_throwsException() {
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        Authentication auth = mock(Authentication.class);
        when(auth.getAuthorities()).thenReturn(null);
        ctx.setAuthentication(auth);
        SecurityContextHolder.setContext(ctx);
        when(request.getAttribute("userId")).thenReturn("user001");
        assertThrows(BusinessException.class, () -> aiController.rechargeToken("user002", 100, "order001", request));
    }

    @Test
    @DisplayName("参数校验 - AI聊天message为null抛出异常")
    void testAiChatStream_nullMessage_throwsException() {
        when(request.getAttribute("userId")).thenReturn("user001");
        assertThrows(BusinessException.class, () -> aiController.aiChatStream(null, null, request));
    }

    @Test
    @DisplayName("异常处理 - 发送AI标识事件IOException应完成emitter")
    void testAiChatStream_ioException_completesEmitter() throws Exception {
        when(request.getAttribute("userId")).thenReturn("user001");
        doReturn(true).when(aiTokenService).consumeToken("user001", 2);

        // 使用 MockedConstruction 拦截 new SseEmitter() 构造，模拟 send 抛出 IOException
        try (MockedConstruction<SseEmitter> mockedConstruction =
                     Mockito.mockConstruction(SseEmitter.class, (mock, ctx) -> {
                         // 模拟 send 方法抛出 IOException
                         Mockito.doThrow(new java.io.IOException("模拟发送失败"))
                                 .when(mock).send(Mockito.any(SseEventBuilder.class));
                     })) {
            // 由于 cozeService.chatStream 不会被调用（emitter.send 失败后直接 return），
            // 但 executor.execute 不会执行，所以不需要 mock cozeService
            SseEmitter emitter = aiController.aiChatStream("你好", null, request);
            assertNotNull(emitter);
            // 验证 send 被调用过（触发了 IOException）
            // 验证 emitter.complete 被调用
            verify(emitter).complete();
        }
    }

    @Test
    @DisplayName("销毁 - 线程池awaitTermination超时应强制关闭")
    void testShutdown_awaitTerminationTimeout() throws Exception {
        // 使用 Mock ExecutorService，让 awaitTermination 直接返回 false（模拟超时）
        ExecutorService mockExecutor = mock(ExecutorService.class);
        when(mockExecutor.awaitTermination(10, TimeUnit.SECONDS)).thenReturn(false);
        when(mockExecutor.shutdownNow()).thenReturn(new java.util.ArrayList<>());

        Field f = AIController.class.getDeclaredField("executor");
        f.setAccessible(true);
        f.set(aiController, mockExecutor);

        assertDoesNotThrow(() -> aiController.shutdown());
        verify(mockExecutor).shutdownNow();
    }

    @Test
    @DisplayName("销毁 - 线程池awaitTermination被中断")
    void testShutdown_interrupted() throws Exception {
        // 使用 Mock ExecutorService，让 awaitTermination 抛出 InterruptedException
        ExecutorService mockExecutor = mock(ExecutorService.class);
        when(mockExecutor.awaitTermination(10, TimeUnit.SECONDS))
                .thenThrow(new InterruptedException("模拟中断"));
        when(mockExecutor.shutdownNow()).thenReturn(new java.util.ArrayList<>());

        Field f = AIController.class.getDeclaredField("executor");
        f.setAccessible(true);
        f.set(aiController, mockExecutor);

        assertDoesNotThrow(() -> aiController.shutdown());
        verify(mockExecutor).shutdownNow();
        // 验证当前线程的中断标志被重新设置
        assertTrue(Thread.currentThread().isInterrupted());
        Thread.interrupted(); // 清除中断标志
    }

    @Test
    @DisplayName("Agent信息 - cozeService为null时status应为未配置")
    void testAiAgentInfo_cozeServiceNull() throws Exception {
        // 通过反射将cozeService设为null
        Field f = AIController.class.getDeclaredField("cozeService");
        f.setAccessible(true);
        f.set(aiController, null);

        CommonResult<?> result = aiController.aiAgentInfo();
        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals("未配置", data.get("status"));
    }
}
