package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.ai.entity.AIChatSession;
import com.feige.service.domain.ai.service.AIChatSessionService;
import com.feige.service.domain.ai.service.AITokenService;
import com.feige.service.domain.ai.service.CozeService;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.web.dto.AIChatSessionCreateDTO;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AI 会话持久化接口契约测试（P0-1/P0-2）
 * 覆盖: 会话列表/新建/消息/删除 + 流式聊天携带 sessionId 时的归属校验与扣费顺序
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("AI会话控制器测试")
class AIChatSessionControllerTest {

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
    private AIChatSessionService aiChatSessionService;

    @Mock
    private HttpServletRequest request;

    private void loginAs(String userId) {
        when(request.getAttribute("userId")).thenReturn(userId);
        when(request.getAttribute("schoolId")).thenReturn(1);
    }

    @Test
    @DisplayName("会话列表-登录用户返回分页结果")
    void listSessions_success() {
        loginAs("u1");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<AIChatSession>(1, 20);
        when(aiChatSessionService.pageSessions("u1", 1, 20)).thenReturn(page);

        CommonResult<?> result = aiController.listChatSessions(1, 20, request);

        assertEquals(200, result.getCode());
        assertTrue(result.getData() instanceof PageResult<?>);
        PageResult<?> data = (PageResult<?>) result.getData();
        assertEquals(1, data.getPage());
        assertEquals(20, data.getPageSize());
        assertEquals(0, data.getTotal());
    }

    @Test
    @DisplayName("会话列表-未登录401")
    void listSessions_unauthorized() {
        when(request.getAttribute("userId")).thenReturn(null);
        assertThrows(BusinessException.class, () -> aiController.listChatSessions(1, 20, request));
    }

    @Test
    @DisplayName("新建会话-schoolId取自JWT而非客户端, title透传服务端")
    void createSession_success() {
        loginAs("u1");
        when(request.getAttribute("schoolId")).thenReturn(7);
        AIChatSession created = new AIChatSession().setId("s1").setUserId("u1").setTitle("新对话");
        when(aiChatSessionService.createSession("u1", 7, "我的标题")).thenReturn(created);

        AIChatSessionCreateDTO body = new AIChatSessionCreateDTO();
        body.setTitle("我的标题");
        CommonResult<?> result = aiController.createChatSession(body, request);

        assertEquals(200, result.getCode());
        assertSame(created, result.getData());
        verify(aiChatSessionService).createSession("u1", 7, "我的标题");
    }

    @Test
    @DisplayName("新建会话-无请求体也可创建(title由服务端默认)")
    void createSession_nullBody() {
        loginAs("u1");
        when(aiChatSessionService.createSession(eq("u1"), anyInt(), isNull()))
                .thenReturn(new AIChatSession().setId("s1"));

        CommonResult<?> result = aiController.createChatSession(null, request);

        assertEquals(200, result.getCode());
        verify(aiChatSessionService).createSession(eq("u1"), anyInt(), isNull());
    }

    @Test
    @DisplayName("消息列表-越权访问他人会话403且不返回数据")
    void listMessages_forbidden() {
        loginAs("attacker");
        when(aiChatSessionService.listMessages("s1", "attacker"))
                .thenThrow(new BusinessException(ErrorCode.FORBIDDEN, "无权限访问该会话"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> aiController.listChatMessages("s1", request));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("消息列表-本人按时间正序返回")
    void listMessages_success() {
        loginAs("u1");
        var messages = List.of(new com.feige.service.domain.ai.entity.AIChatMessage()
                .setId("m1").setRole("user").setContent("问"));
        when(aiChatSessionService.listMessages("s1", "u1")).thenReturn(messages);

        CommonResult<?> result = aiController.listChatMessages("s1", request);

        assertEquals(200, result.getCode());
        assertSame(messages, result.getData());
    }

    @Test
    @DisplayName("删除会话-仅本人可删, 成功返回deleted=true")
    void deleteSession_success() {
        loginAs("u1");
        when(aiChatSessionService.deleteSession("s1", "u1")).thenReturn(true);

        CommonResult<?> result = aiController.deleteChatSession("s1", request);

        assertEquals(200, result.getCode());
        assertEquals(true, ((java.util.Map<?, ?>) result.getData()).get("deleted"));
    }

    @Test
    @DisplayName("删除会话-越权403")
    void deleteSession_forbidden() {
        loginAs("attacker");
        when(aiChatSessionService.deleteSession("s1", "attacker"))
                .thenThrow(new BusinessException(ErrorCode.FORBIDDEN, "无权限访问该会话"));

        assertThrows(BusinessException.class, () -> aiController.deleteChatSession("s1", request));
    }

    @Test
    @DisplayName("流式聊天-携带sessionId时先归属校验, 越权不扣积分")
    void chatStream_invalidSession_notCharged() {
        loginAs("attacker");
        when(aiChatSessionService.getOwnedSession("s1", "attacker"))
                .thenThrow(new BusinessException(ErrorCode.FORBIDDEN, "无权限访问该会话"));

        assertThrows(BusinessException.class,
                () -> aiController.aiChatStream("hello", "s1", request));

        verify(aiTokenService, never()).consumeToken(anyString(), anyInt());
        verify(cozeService, never()).chatStream(anyString(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("流式聊天-合法sessionId扣费后透传给Coze（多轮上下文+落库入口）")
    void chatStream_validSession_passesSessionId() {
        loginAs("u1");
        when(aiChatSessionService.getOwnedSession("s1", "u1"))
                .thenReturn(new AIChatSession().setId("s1").setUserId("u1"));
        doReturn(true).when(aiTokenService).consumeToken("u1", 2);

        SseEmitter emitter = aiController.aiChatStream("hello", "s1", request);

        assertNotNull(emitter);
        verify(aiChatSessionService).getOwnedSession("s1", "u1");
        verify(aiTokenService).consumeToken("u1", 2);
        // chatStream 在异步线程池执行，等待其被调用
        verify(cozeService, timeout(2000)).chatStream(eq("hello"), eq("u1"), eq("s1"), any());
    }

    @Test
    @DisplayName("流式聊天-无sessionId保持旧行为(不校验会话, sessionId传null)")
    void chatStream_noSession_backwardCompatible() {
        loginAs("u1");
        doReturn(true).when(aiTokenService).consumeToken("u1", 2);

        SseEmitter emitter = aiController.aiChatStream("hello", "  ", request);

        assertNotNull(emitter);
        verify(aiChatSessionService, never()).getOwnedSession(anyString(), anyString());
        verify(cozeService, timeout(2000)).chatStream(eq("hello"), eq("u1"), isNull(), any());
    }
}
