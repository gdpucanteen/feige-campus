package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.*;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Coze RAG知识库控制器测试")
class RagControllerTest {

    @InjectMocks
    private RagController ragController;

    @Mock
    private RestClient sharedRestClient;

    @Mock
    private ObjectMapper objectMapper;

    @Mock
    private HttpServletRequest request;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(ragController, "cozeToken", "test-token");
        ReflectionTestUtils.setField(ragController, "cozeBotId", "test-bot-id");
        ReflectionTestUtils.setField(ragController, "cozeBaseUrl", "https://api.coze.cn");
    }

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

    // ==================== getSchoolConfig ====================

    @Test
    @DisplayName("正常场景 - 获取学校配置")
    void testGetSchoolConfig_success() {
        CommonResult<?> result = ragController.getSchoolConfig(1);

        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals(1, data.get("schoolId"));
        assertEquals(true, data.get("enabled"));
        assertEquals("test-bot-id", data.get("botId"));
    }

    @Test
    @DisplayName("边界条件 - 无token时获取学校配置")
    void testGetSchoolConfig_noToken() {
        ReflectionTestUtils.setField(ragController, "cozeToken", "");

        CommonResult<?> result = ragController.getSchoolConfig(2);

        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals(false, data.get("enabled"));
    }

    // ==================== datasets ====================

    @Test
    @DisplayName("边界条件 - 查询dataset列表(无token返回空)")
    void testDatasets_noToken() {
        ReflectionTestUtils.setField(ragController, "cozeToken", "");

        CommonResult<?> result = ragController.datasets(null, null, 1, 1, 20);

        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals(0, data.get("total"));
    }

    @Test
    @DisplayName("正常场景 - 查询dataset列表(有token)")
    void testDatasets_withToken_success() {
        Map<String, Object> body = new HashMap<>();
        body.put("datasets", List.of());
        body.put("total", 0);
        ResponseEntity<Map> resp = new ResponseEntity<>(body, HttpStatus.OK);

        RestClient.RequestHeadersUriSpec uriSpec = mock(RestClient.RequestHeadersUriSpec.class);
        RestClient.RequestHeadersSpec headersSpec = mock(RestClient.RequestHeadersSpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);

        doReturn(uriSpec).when(sharedRestClient).get();
        doReturn(headersSpec).when(uriSpec).uri(anyString(), any(Map.class));
        doReturn(headersSpec).when(headersSpec).header(anyString(), anyString());
        doReturn(responseSpec).when(headersSpec).retrieve();
        doReturn(resp).when(responseSpec).toEntity(Map.class);

        CommonResult<?> result = ragController.datasets("test", null, 1, 1, 20);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("异常场景 - 查询dataset列表RestClient异常")
    void testDatasets_restClientError() {
        RestClient.RequestHeadersUriSpec uriSpec = mock(RestClient.RequestHeadersUriSpec.class);
        RestClient.RequestHeadersSpec headersSpec = mock(RestClient.RequestHeadersSpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);

        doReturn(uriSpec).when(sharedRestClient).get();
        doReturn(headersSpec).when(uriSpec).uri(anyString(), any(Map.class));
        doReturn(headersSpec).when(headersSpec).header(anyString(), anyString());
        doReturn(responseSpec).when(headersSpec).retrieve();
        doThrow(new RuntimeException("connection error")).when(responseSpec).toEntity(Map.class);

        CommonResult<?> result = ragController.datasets("test", null, 1, 1, 20);

        assertEquals(500, result.getCode());
        assertTrue(result.getMessage().contains("查询失败"));
    }

    // ==================== uploadKnowledge ====================

    @Test
    @DisplayName("权限校验 - 非管理员上传知识抛出FORBIDDEN")
    void testUploadKnowledge_notAdmin_throwsException() {
        setUserContext();
        assertThrows(BusinessException.class, () ->
                ragController.uploadKnowledge(1, null, null, request));
    }

    @Test
    @DisplayName("边界条件 - 管理员上传知识但token未配置")
    void testUploadKnowledge_admin_noToken() {
        setAdminContext();
        ReflectionTestUtils.setField(ragController, "cozeToken", "");

        CommonResult<?> result = ragController.uploadKnowledge(1, null, null, request);

        assertEquals(503, result.getCode());
        assertTrue(result.getMessage().contains("Token未配置"));
    }

    @Test
    @DisplayName("正常场景 - 管理员上传知识成功")
    void testUploadKnowledge_admin_success() {
        setAdminContext();

        Map<String, Object> body = new HashMap<>();
        body.put("dataset_id", "ds001");
        ResponseEntity<Map> resp = new ResponseEntity<>(body, HttpStatus.OK);

        RestClient.RequestBodyUriSpec uriSpec = mock(RestClient.RequestBodyUriSpec.class);
        RestClient.RequestBodySpec bodySpec = mock(RestClient.RequestBodySpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);

        doReturn(uriSpec).when(sharedRestClient).post();
        doReturn(bodySpec).when(uriSpec).uri(anyString());
        doReturn(bodySpec).when(bodySpec).header(anyString(), anyString());
        doReturn(bodySpec).when(bodySpec).contentType(any(MediaType.class));
        doReturn(bodySpec).when(bodySpec).body(any(Map.class));
        doReturn(responseSpec).when(bodySpec).retrieve();
        doReturn(resp).when(responseSpec).toEntity(Map.class);

        CommonResult<?> result = ragController.uploadKnowledge(1, null, null, request);

        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals("success", data.get("status"));
    }

    @Test
    @DisplayName("异常场景 - 管理员上传知识RestClient异常")
    void testUploadKnowledge_admin_restClientError() {
        setAdminContext();

        RestClient.RequestBodyUriSpec uriSpec = mock(RestClient.RequestBodyUriSpec.class);
        RestClient.RequestBodySpec bodySpec = mock(RestClient.RequestBodySpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);

        doReturn(uriSpec).when(sharedRestClient).post();
        doReturn(bodySpec).when(uriSpec).uri(anyString());
        doReturn(bodySpec).when(bodySpec).header(anyString(), anyString());
        doReturn(bodySpec).when(bodySpec).contentType(any(MediaType.class));
        doReturn(bodySpec).when(bodySpec).body(any(Map.class));
        doReturn(responseSpec).when(bodySpec).retrieve();
        doThrow(new RuntimeException("connection error")).when(responseSpec).toEntity(Map.class);

        CommonResult<?> result = ragController.uploadKnowledge(1, null, null, request);

        assertEquals(500, result.getCode());
        assertTrue(result.getMessage().contains("知识上传失败"));
    }

    @Test
    @DisplayName("边界条件 - 管理员上传知识非2xx响应")
    void testUploadKnowledge_admin_non2xx() {
        setAdminContext();

        ResponseEntity<Map> resp = new ResponseEntity<>(null, HttpStatus.INTERNAL_SERVER_ERROR);

        RestClient.RequestBodyUriSpec uriSpec = mock(RestClient.RequestBodyUriSpec.class);
        RestClient.RequestBodySpec bodySpec = mock(RestClient.RequestBodySpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);

        doReturn(uriSpec).when(sharedRestClient).post();
        doReturn(bodySpec).when(uriSpec).uri(anyString());
        doReturn(bodySpec).when(bodySpec).header(anyString(), anyString());
        doReturn(bodySpec).when(bodySpec).contentType(any(MediaType.class));
        doReturn(bodySpec).when(bodySpec).body(any(Map.class));
        doReturn(responseSpec).when(bodySpec).retrieve();
        doReturn(resp).when(responseSpec).toEntity(Map.class);

        CommonResult<?> result = ragController.uploadKnowledge(1, null, null, request);

        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals("error", data.get("status"));
    }

    // ==================== cleanupDataset ====================

    @Test
    @DisplayName("权限校验 - 非管理员清理dataset抛出FORBIDDEN")
    void testCleanupDataset_notAdmin_throwsException() {
        setUserContext();
        assertThrows(BusinessException.class, () ->
                ragController.cleanupDataset(1, request));
    }

    @Test
    @DisplayName("边界条件 - 管理员清理dataset但token未配置")
    void testCleanupDataset_admin_noToken() {
        setAdminContext();
        ReflectionTestUtils.setField(ragController, "cozeToken", "");

        CommonResult<?> result = ragController.cleanupDataset(1, request);

        assertEquals(503, result.getCode());
        assertTrue(result.getMessage().contains("Token未配置"));
    }

    @Test
    @DisplayName("正常场景 - 管理员清理dataset成功(无过期数据)")
    void testCleanupDataset_admin_success() {
        setAdminContext();

        Map<String, Object> body = new HashMap<>();
        body.put("datasets", List.of());
        ResponseEntity<Map> resp = new ResponseEntity<>(body, HttpStatus.OK);

        RestClient.RequestHeadersUriSpec uriSpec = mock(RestClient.RequestHeadersUriSpec.class);
        RestClient.RequestHeadersSpec headersSpec = mock(RestClient.RequestHeadersSpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);

        doReturn(uriSpec).when(sharedRestClient).get();
        doReturn(headersSpec).when(uriSpec).uri(anyString());
        doReturn(headersSpec).when(headersSpec).header(anyString(), anyString());
        doReturn(responseSpec).when(headersSpec).retrieve();
        doReturn(resp).when(responseSpec).toEntity(Map.class);

        CommonResult<?> result = ragController.cleanupDataset(1, request);

        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals(0, data.get("deletedCount"));
    }

    @Test
    @DisplayName("正常场景 - 管理员清理dataset有过期数据")
    void testCleanupDataset_admin_withExpiredData() {
        setAdminContext();

        // 构造一个过期的 dataset (update_time 为 40天前)
        long fortyDaysAgo = System.currentTimeMillis() / 1000 - 40 * 86400;
        Map<String, Object> ds = new HashMap<>();
        ds.put("dataset_id", "ds_expired");
        ds.put("update_time", String.valueOf(fortyDaysAgo));

        Map<String, Object> body = new HashMap<>();
        body.put("datasets", List.of(ds));
        ResponseEntity<Map> resp = new ResponseEntity<>(body, HttpStatus.OK);

        RestClient.RequestHeadersUriSpec uriSpec = mock(RestClient.RequestHeadersUriSpec.class);
        RestClient.RequestHeadersSpec headersSpec = mock(RestClient.RequestHeadersSpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);

        doReturn(uriSpec).when(sharedRestClient).get();
        doReturn(headersSpec).when(uriSpec).uri(anyString());
        doReturn(headersSpec).when(headersSpec).header(anyString(), anyString());
        doReturn(responseSpec).when(headersSpec).retrieve();
        doReturn(resp).when(responseSpec).toEntity(Map.class);

        // delete 调用
        RestClient.RequestHeadersUriSpec deleteUriSpec = mock(RestClient.RequestHeadersUriSpec.class);
        RestClient.RequestHeadersSpec deleteSpec = mock(RestClient.RequestHeadersSpec.class);
        RestClient.ResponseSpec deleteResponseSpec = mock(RestClient.ResponseSpec.class);

        doReturn(deleteUriSpec).when(sharedRestClient).delete();
        doReturn(deleteSpec).when(deleteUriSpec).uri(anyString());
        doReturn(deleteSpec).when(deleteSpec).header(anyString(), anyString());
        doReturn(deleteResponseSpec).when(deleteSpec).retrieve();

        CommonResult<?> result = ragController.cleanupDataset(1, request);

        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals(1, data.get("deletedCount"));
    }

    @Test
    @DisplayName("异常场景 - 管理员清理dataset Rest异常")
    void testCleanupDataset_admin_restError() {
        setAdminContext();

        RestClient.RequestHeadersUriSpec uriSpec = mock(RestClient.RequestHeadersUriSpec.class);
        RestClient.RequestHeadersSpec headersSpec = mock(RestClient.RequestHeadersSpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);

        doReturn(uriSpec).when(sharedRestClient).get();
        doReturn(headersSpec).when(uriSpec).uri(anyString());
        doReturn(headersSpec).when(headersSpec).header(anyString(), anyString());
        doReturn(responseSpec).when(headersSpec).retrieve();
        doThrow(new RuntimeException("connection error")).when(responseSpec).toEntity(Map.class);

        CommonResult<?> result = ragController.cleanupDataset(1, request);

        assertEquals(500, result.getCode());
        assertTrue(result.getMessage().contains("清理失败"));
    }

    @Test
    @DisplayName("边界条件 - 管理员清理dataset body为null")
    void testCleanupDataset_admin_nullBody() {
        setAdminContext();

        ResponseEntity<Map> resp = new ResponseEntity<>(null, HttpStatus.OK);

        RestClient.RequestHeadersUriSpec uriSpec = mock(RestClient.RequestHeadersUriSpec.class);
        RestClient.RequestHeadersSpec headersSpec = mock(RestClient.RequestHeadersSpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);

        doReturn(uriSpec).when(sharedRestClient).get();
        doReturn(headersSpec).when(uriSpec).uri(anyString());
        doReturn(headersSpec).when(headersSpec).header(anyString(), anyString());
        doReturn(responseSpec).when(headersSpec).retrieve();
        doReturn(resp).when(responseSpec).toEntity(Map.class);

        CommonResult<?> result = ragController.cleanupDataset(1, request);

        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals(0, data.get("deletedCount"));
    }

    // ==================== uploadDocument ====================

    @Test
    @DisplayName("权限校验 - 非管理员上传文档抛出FORBIDDEN")
    void testUploadDocument_notAdmin_throwsException() {
        setUserContext();
        assertThrows(BusinessException.class, () ->
                ragController.uploadDocument("ds001", "doc1", "content", request));
    }

    @Test
    @DisplayName("边界条件 - 管理员上传文档但token未配置")
    void testUploadDocument_admin_noToken() {
        setAdminContext();
        ReflectionTestUtils.setField(ragController, "cozeToken", "");

        CommonResult<?> result = ragController.uploadDocument("ds001", "doc1", "content", request);

        assertEquals(503, result.getCode());
        assertTrue(result.getMessage().contains("Token未配置"));
    }

    @Test
    @DisplayName("正常场景 - 管理员上传文档成功")
    void testUploadDocument_admin_success() {
        setAdminContext();

        Map<String, Object> body = new HashMap<>();
        body.put("document_id", "doc001");
        ResponseEntity<Map> resp = new ResponseEntity<>(body, HttpStatus.OK);

        RestClient.RequestBodyUriSpec uriSpec = mock(RestClient.RequestBodyUriSpec.class);
        RestClient.RequestBodySpec bodySpec = mock(RestClient.RequestBodySpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);

        doReturn(uriSpec).when(sharedRestClient).post();
        doReturn(bodySpec).when(uriSpec).uri(anyString());
        doReturn(bodySpec).when(bodySpec).header(anyString(), anyString());
        doReturn(bodySpec).when(bodySpec).contentType(any(MediaType.class));
        doReturn(bodySpec).when(bodySpec).body(any(Map.class));
        doReturn(responseSpec).when(bodySpec).retrieve();
        doReturn(resp).when(responseSpec).toEntity(Map.class);

        CommonResult<?> result = ragController.uploadDocument("ds001", "doc1", "content", request);

        assertEquals(200, result.getCode());
        assertTrue(result.getMessage().contains("文档上传成功"));
    }

    @Test
    @DisplayName("异常场景 - 管理员上传文档RestClient异常")
    void testUploadDocument_admin_restError() {
        setAdminContext();

        RestClient.RequestBodyUriSpec uriSpec = mock(RestClient.RequestBodyUriSpec.class);
        RestClient.RequestBodySpec bodySpec = mock(RestClient.RequestBodySpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);

        doReturn(uriSpec).when(sharedRestClient).post();
        doReturn(bodySpec).when(uriSpec).uri(anyString());
        doReturn(bodySpec).when(bodySpec).header(anyString(), anyString());
        doReturn(bodySpec).when(bodySpec).contentType(any(MediaType.class));
        doReturn(bodySpec).when(bodySpec).body(any(Map.class));
        doReturn(responseSpec).when(bodySpec).retrieve();
        doThrow(new RuntimeException("connection error")).when(responseSpec).toEntity(Map.class);

        CommonResult<?> result = ragController.uploadDocument("ds001", "doc1", "content", request);

        assertEquals(500, result.getCode());
        assertTrue(result.getMessage().contains("文档上传失败"));
    }

    // ==================== ragChatStream ====================

    @Test
    @DisplayName("正常场景 - RAG聊天流(SSE)")
    void testRagChatStream_success() {
        when(request.getAttribute("userId")).thenReturn("user001");

        RagController.RagChatRequest req = new RagController.RagChatRequest();
        req.setMessage("你好");
        req.setSchoolId(1);

        SseEmitter emitter = ragController.ragChatStream(req, request);

        assertNotNull(emitter);
    }

    @Test
    @DisplayName("参数校验 - RAG聊天消息为空抛出异常")
    void testRagChatStream_emptyMessage_throwsException() {
        when(request.getAttribute("userId")).thenReturn("user001");

        RagController.RagChatRequest req = new RagController.RagChatRequest();
        req.setMessage("  ");

        assertThrows(BusinessException.class, () -> ragController.ragChatStream(req, request));
    }

    @Test
    @DisplayName("参数校验 - RAG聊天消息超长抛出异常")
    void testRagChatStream_messageTooLong_throwsException() {
        when(request.getAttribute("userId")).thenReturn("user001");

        RagController.RagChatRequest req = new RagController.RagChatRequest();
        req.setMessage("a".repeat(2001));

        assertThrows(BusinessException.class, () -> ragController.ragChatStream(req, request));
    }

    @Test
    @DisplayName("权限校验 - userId为null时RAG聊天抛出UNAUTHORIZED")
    void testRagChatStream_userIdNull_throwsException() {
        when(request.getAttribute("userId")).thenReturn(null);

        RagController.RagChatRequest req = new RagController.RagChatRequest();
        req.setMessage("你好");

        assertThrows(BusinessException.class, () -> ragController.ragChatStream(req, request));
    }

    @Test
    @DisplayName("边界条件 - RAG聊天无token配置(SSE返回提示)")
    void testRagChatStream_noToken() throws Exception {
        ReflectionTestUtils.setField(ragController, "cozeToken", "");
        when(request.getAttribute("userId")).thenReturn("user001");

        RagController.RagChatRequest req = new RagController.RagChatRequest();
        req.setMessage("你好");

        SseEmitter emitter = ragController.ragChatStream(req, request);
        assertNotNull(emitter);
        // 等待异步线程执行
        Thread.sleep(500);
    }

    @Test
    @DisplayName("边界条件 - RAG聊天无botId配置(SSE返回提示)")
    void testRagChatStream_noBotId() throws Exception {
        ReflectionTestUtils.setField(ragController, "cozeBotId", "");
        when(request.getAttribute("userId")).thenReturn("user001");

        RagController.RagChatRequest req = new RagController.RagChatRequest();
        req.setMessage("你好");

        SseEmitter emitter = ragController.ragChatStream(req, request);
        assertNotNull(emitter);
        Thread.sleep(500);
    }

    @Test
    @DisplayName("边界条件 - RAG聊天有token但ObjectMapper异常(SSE返回错误)")
    void testRagChatStream_objectMapperError() throws Exception {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(objectMapper.writeValueAsString(any())).thenThrow(new RuntimeException("JSON error"));

        RagController.RagChatRequest req = new RagController.RagChatRequest();
        req.setMessage("你好");

        SseEmitter emitter = ragController.ragChatStream(req, request);
        assertNotNull(emitter);
        Thread.sleep(500);
    }
}
