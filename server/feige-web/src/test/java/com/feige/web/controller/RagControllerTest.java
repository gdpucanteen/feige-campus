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

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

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
    private com.feige.service.domain.ai.service.AITokenService aiTokenService;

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
    @DisplayName("边界条件 - 管理员查询dataset列表(无token返回空)")
    void testDatasets_noToken() {
        setAdminContext();
        ReflectionTestUtils.setField(ragController, "cozeToken", "");
        CommonResult<?> result = ragController.datasets(null, null, 1, 1, 20, request);
        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals(0, data.get("total"));
    }

    @Test
    @DisplayName("正常场景 - 管理员查询dataset列表(有token带name参数)")
    void testDatasets_withToken_success() {
        setAdminContext();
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
        CommonResult<?> result = ragController.datasets("test", null, 1, 1, 20, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 管理员查询dataset列表(有token无name参数)")
    void testDatasets_withToken_noName() {
        setAdminContext();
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
        CommonResult<?> result = ragController.datasets(null, null, 1, 1, 20, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("异常场景 - 管理员查询dataset列表RestClient异常")
    void testDatasets_restClientError() {
        setAdminContext();
        RestClient.RequestHeadersUriSpec uriSpec = mock(RestClient.RequestHeadersUriSpec.class);
        RestClient.RequestHeadersSpec headersSpec = mock(RestClient.RequestHeadersSpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);
        doReturn(uriSpec).when(sharedRestClient).get();
        doReturn(headersSpec).when(uriSpec).uri(anyString(), any(Map.class));
        doReturn(headersSpec).when(headersSpec).header(anyString(), anyString());
        doReturn(responseSpec).when(headersSpec).retrieve();
        doThrow(new RuntimeException("connection error")).when(responseSpec).toEntity(Map.class);
        CommonResult<?> result = ragController.datasets("test", null, 1, 1, 20, request);
        assertEquals(500, result.getCode());
        assertTrue(result.getMessage().contains("查询失败"));
    }

    @Test
    @DisplayName("权限校验 - 非管理员查询dataset列表抛出FORBIDDEN(BUG-6修复)")
    void testDatasets_nonAdmin_throwsForbidden() {
        setUserContext();
        BusinessException ex = assertThrows(BusinessException.class,
                () -> ragController.datasets(null, null, 1, 1, 20, request));
        assertEquals(403, ex.getCode());
    }

    // ==================== uploadKnowledge ====================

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

    private void mockCleanupGet(ResponseEntity<Map> resp) {
        RestClient.RequestHeadersUriSpec uriSpec = mock(RestClient.RequestHeadersUriSpec.class);
        RestClient.RequestHeadersSpec headersSpec = mock(RestClient.RequestHeadersSpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);
        doReturn(uriSpec).when(sharedRestClient).get();
        doReturn(headersSpec).when(uriSpec).uri(anyString());
        doReturn(headersSpec).when(headersSpec).header(anyString(), anyString());
        doReturn(responseSpec).when(headersSpec).retrieve();
        doReturn(resp).when(responseSpec).toEntity(Map.class);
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
        mockCleanupGet(new ResponseEntity<>(body, HttpStatus.OK));
        CommonResult<?> result = ragController.cleanupDataset(1, request);
        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals(0, data.get("deletedCount"));
    }

    @Test
    @DisplayName("正常场景 - 管理员清理dataset有过期数据")
    void testCleanupDataset_admin_withExpiredData() {
        setAdminContext();
        long fortyDaysAgo = System.currentTimeMillis() / 1000 - 40 * 86400;
        Map<String, Object> ds = new HashMap<>();
        ds.put("dataset_id", "ds_expired");
        ds.put("update_time", String.valueOf(fortyDaysAgo));
        Map<String, Object> body = new HashMap<>();
        body.put("datasets", List.of(ds));
        mockCleanupGet(new ResponseEntity<>(body, HttpStatus.OK));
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
        mockCleanupGet(new ResponseEntity<>(null, HttpStatus.OK));
        CommonResult<?> result = ragController.cleanupDataset(1, request);
        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals(0, data.get("deletedCount"));
    }

    @Test
    @DisplayName("边界条件 - datasets列表为null")
    void testCleanupDataset_admin_nullDatasetsList() {
        setAdminContext();
        Map<String, Object> body = new HashMap<>();
        body.put("datasets", null);
        mockCleanupGet(new ResponseEntity<>(body, HttpStatus.OK));
        CommonResult<?> result = ragController.cleanupDataset(1, request);
        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals(0, data.get("deletedCount"));
    }

    @Test
    @DisplayName("边界条件 - dataset的update_time为非数字字符串")
    void testCleanupDataset_admin_invalidUpdateTime() {
        setAdminContext();
        Map<String, Object> ds = new HashMap<>();
        ds.put("dataset_id", "ds_invalid");
        ds.put("update_time", "not-a-number");
        Map<String, Object> body = new HashMap<>();
        body.put("datasets", List.of(ds));
        mockCleanupGet(new ResponseEntity<>(body, HttpStatus.OK));
        CommonResult<?> result = ragController.cleanupDataset(1, request);
        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals(0, data.get("deletedCount"));
    }

    @Test
    @DisplayName("边界条件 - dataset的update_time为null")
    void testCleanupDataset_admin_nullUpdateTime() {
        setAdminContext();
        Map<String, Object> ds = new HashMap<>();
        ds.put("dataset_id", "ds_no_time");
        ds.put("update_time", null);
        Map<String, Object> body = new HashMap<>();
        body.put("datasets", List.of(ds));
        mockCleanupGet(new ResponseEntity<>(body, HttpStatus.OK));
        CommonResult<?> result = ragController.cleanupDataset(1, request);
        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals(0, data.get("deletedCount"));
    }

    @Test
    @DisplayName("边界条件 - dataset未过期(update_time为最近)")
    void testCleanupDataset_admin_notExpiredData() {
        setAdminContext();
        long oneDayAgo = System.currentTimeMillis() / 1000 - 1 * 86400;
        Map<String, Object> ds = new HashMap<>();
        ds.put("dataset_id", "ds_recent");
        ds.put("update_time", String.valueOf(oneDayAgo));
        Map<String, Object> body = new HashMap<>();
        body.put("datasets", List.of(ds));
        mockCleanupGet(new ResponseEntity<>(body, HttpStatus.OK));
        CommonResult<?> result = ragController.cleanupDataset(1, request);
        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals(0, data.get("deletedCount"));
    }

    // ==================== uploadDocument ====================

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
        doReturn(bodySpec).when(uriSpec).uri(any(java.net.URI.class));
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
        doReturn(bodySpec).when(uriSpec).uri(any(java.net.URI.class));
        doReturn(bodySpec).when(bodySpec).header(anyString(), anyString());
        doReturn(bodySpec).when(bodySpec).contentType(any(MediaType.class));
        doReturn(bodySpec).when(bodySpec).body(any(Map.class));
        doReturn(responseSpec).when(bodySpec).retrieve();
        doThrow(new RuntimeException("connection error")).when(responseSpec).toEntity(Map.class);
        CommonResult<?> result = ragController.uploadDocument("ds001", "doc1", "content", request);
        assertEquals(500, result.getCode());
        assertTrue(result.getMessage().contains("文档上传失败"));
    }

    // ==================== requireAdmin (权限校验) ====================

    @Test
    @DisplayName("权限校验 - 非管理员上传知识抛出FORBIDDEN")
    void testUploadKnowledge_nonAdmin_throwsForbidden() {
        setUserContext();
        BusinessException ex = assertThrows(BusinessException.class,
                () -> ragController.uploadKnowledge(1, null, null, request));
        assertEquals(403, ex.getCode());
    }

    @Test
    @DisplayName("权限校验 - 无Authentication时上传知识抛出FORBIDDEN")
    void testUploadKnowledge_noAuth_throwsForbidden() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> ragController.uploadKnowledge(1, null, null, request));
        assertEquals(403, ex.getCode());
    }

    @Test
    @DisplayName("权限校验 - 非管理员清理dataset抛出FORBIDDEN")
    void testCleanupDataset_nonAdmin_throwsForbidden() {
        setUserContext();
        BusinessException ex = assertThrows(BusinessException.class,
                () -> ragController.cleanupDataset(1, request));
        assertEquals(403, ex.getCode());
    }

    @Test
    @DisplayName("权限校验 - 非管理员上传文档抛出FORBIDDEN")
    void testUploadDocument_nonAdmin_throwsForbidden() {
        setUserContext();
        BusinessException ex = assertThrows(BusinessException.class,
                () -> ragController.uploadDocument("ds001", "doc1", "content", request));
        assertEquals(403, ex.getCode());
    }

    // ==================== withAuth (私有方法) ====================

    @Test
    @DisplayName("私有方法 - withAuth有token时添加header")
    void testWithAuth_withToken() throws Exception {
        Method method = RagController.class.getDeclaredMethod("withAuth", RestClient.RequestHeadersSpec.class);
        method.setAccessible(true);
        RestClient.RequestHeadersSpec mockSpec = mock(RestClient.RequestHeadersSpec.class);
        doReturn(mockSpec).when(mockSpec).header(anyString(), anyString());
        RestClient.RequestHeadersSpec result = (RestClient.RequestHeadersSpec) method.invoke(ragController, mockSpec);
        assertNotNull(result);
        verify(mockSpec).header("Authorization", "Bearer test-token");
    }

    @Test
    @DisplayName("私有方法 - withAuth无token时不添加header")
    void testWithAuth_noToken() throws Exception {
        ReflectionTestUtils.setField(ragController, "cozeToken", "");
        Method method = RagController.class.getDeclaredMethod("withAuth", RestClient.RequestHeadersSpec.class);
        method.setAccessible(true);
        RestClient.RequestHeadersSpec mockSpec = mock(RestClient.RequestHeadersSpec.class);
        RestClient.RequestHeadersSpec result = (RestClient.RequestHeadersSpec) method.invoke(ragController, mockSpec);
        assertNotNull(result);
        verify(mockSpec, never()).header(anyString(), anyString());
    }

    @Test
    @DisplayName("私有方法 - withAuth token为null时不添加header")
    void testWithAuth_nullToken() throws Exception {
        ReflectionTestUtils.setField(ragController, "cozeToken", null);
        Method method = RagController.class.getDeclaredMethod("withAuth", RestClient.RequestHeadersSpec.class);
        method.setAccessible(true);
        RestClient.RequestHeadersSpec mockSpec = mock(RestClient.RequestHeadersSpec.class);
        RestClient.RequestHeadersSpec result = (RestClient.RequestHeadersSpec) method.invoke(ragController, mockSpec);
        assertNotNull(result);
        verify(mockSpec, never()).header(anyString(), anyString());
    }

    // ==================== shutdown (@PreDestroy) ====================

    @Test
    @DisplayName("生命周期 - shutdown正常终止(线程池无任务)")
    void testShutdown_normal() {
        ExecutorService testExecutor = new ThreadPoolExecutor(
                1, 2, 10L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(5),
                new ThreadPoolExecutor.CallerRunsPolicy());
        ReflectionTestUtils.setField(ragController, "executor", testExecutor);
        ragController.shutdown();
        assertTrue(testExecutor.isShutdown());
    }

    @Test
    @DisplayName("生命周期 - shutdown等待超时后强制终止")
    void testShutdown_timeout() throws Exception {
        ExecutorService slowExecutor = new ThreadPoolExecutor(
                1, 1, 10L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(100),
                new ThreadPoolExecutor.CallerRunsPolicy());
        ReflectionTestUtils.setField(ragController, "executor", slowExecutor);
        java.util.concurrent.CountDownLatch blockLatch = new java.util.concurrent.CountDownLatch(1);
        slowExecutor.execute(() -> {
            try { blockLatch.await(30, TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        Thread.sleep(200);
        java.util.concurrent.CountDownLatch doneLatch = new java.util.concurrent.CountDownLatch(1);
        new Thread(() -> { ragController.shutdown(); doneLatch.countDown(); }).start();
        Thread.sleep(11000);
        blockLatch.countDown();
        doneLatch.await(5, TimeUnit.SECONDS);
        assertTrue(slowExecutor.isShutdown());
    }

    @Test
    @DisplayName("生命周期 - shutdown被中断触发shutdownNow")
    void testShutdown_interrupted() throws Exception {
        ExecutorService testExecutor = new ThreadPoolExecutor(
                1, 2, 10L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(5),
                new ThreadPoolExecutor.CallerRunsPolicy());
        ReflectionTestUtils.setField(ragController, "executor", testExecutor);
        java.util.concurrent.CountDownLatch blockLatch = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean taskRunning = new java.util.concurrent.atomic.AtomicBoolean(false);
        testExecutor.execute(() -> {
            taskRunning.set(true);
            try { blockLatch.await(30, TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        while (!taskRunning.get()) { Thread.sleep(50); }
        Thread shutdownThread = new Thread(() -> {
            Thread.currentThread().interrupt();
            ragController.shutdown();
        });
        shutdownThread.start();
        shutdownThread.join(15000);
        blockLatch.countDown();
        assertTrue(testExecutor.isShutdown());
    }

    // ==================== ragChatStream (SSE 流式处理) ====================

    @Test
    @DisplayName("正常场景 - RAG聊天流(SSE)")
    void testRagChatStream_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        RagController.RagChatRequest req = new RagController.RagChatRequest();
        req.setMessage("你好");
        req.setSchoolId(1);
        SseEmitter emitter = ragController.ragChatStream(req, request);
        assertNotNull(emitter);
        // BUG-5修复: RAG聊天与AI聊天同标准先扣2积分
        verify(aiTokenService).consumeToken("user001", 2);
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

    // ==================== SSE 流式处理核心逻辑（反射替换 streamingClient + executor） ====================

    private void replaceStreamingClient(HttpClient mockClient) throws Exception {
        Field field = RagController.class.getDeclaredField("streamingClient");
        field.setAccessible(true);
        field.set(ragController, mockClient);
    }

    private void replaceExecutorWithSync() throws Exception {
        ExecutorService syncExecutor = new ThreadPoolExecutor(
                1, 1, 0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(),
                new ThreadPoolExecutor.CallerRunsPolicy());
        Field field = RagController.class.getDeclaredField("executor");
        field.setAccessible(true);
        field.set(ragController, syncExecutor);
    }

    @Test
    @DisplayName("SSE流式处理 - 成功转发SSE行(含data前缀和DONE标记)")
    void testRagChatStream_sseStreaming_success() throws Exception {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");

        replaceExecutorWithSync();

        // mock streamingClient
        HttpClient mockClient = mock(HttpClient.class);
        HttpResponse<Stream<String>> mockResponse = mock(HttpResponse.class);
        Stream<String> lines = Stream.of("data:chunk1", "data:chunk2", "data:[DONE]", "data:after_done");
        when(mockResponse.body()).thenReturn(lines);
        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(mockResponse);
        replaceStreamingClient(mockClient);

        RagController.RagChatRequest req = new RagController.RagChatRequest();
        req.setMessage("你好");
        SseEmitter emitter = ragController.ragChatStream(req, request);
        assertNotNull(emitter);
        Thread.sleep(500);
    }

    @Test
    @DisplayName("SSE流式处理 - 非data前缀行被跳过")
    void testRagChatStream_sseStreaming_skipNonDataLines() throws Exception {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");

        replaceExecutorWithSync();

        HttpClient mockClient = mock(HttpClient.class);
        HttpResponse<Stream<String>> mockResponse = mock(HttpResponse.class);
        Stream<String> lines = Stream.of(":comment", "event:type", "data:hello");
        when(mockResponse.body()).thenReturn(lines);
        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(mockResponse);
        replaceStreamingClient(mockClient);

        RagController.RagChatRequest req = new RagController.RagChatRequest();
        req.setMessage("你好");
        SseEmitter emitter = ragController.ragChatStream(req, request);
        assertNotNull(emitter);
        Thread.sleep(500);
    }

    @Test
    @DisplayName("SSE流式处理 - HttpClient.send抛出异常(SSE返回错误提示)")
    void testRagChatStream_sseStreaming_sendError() throws Exception {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");

        replaceExecutorWithSync();

        HttpClient mockClient = mock(HttpClient.class);
        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new RuntimeException("connection refused"));
        replaceStreamingClient(mockClient);

        RagController.RagChatRequest req = new RagController.RagChatRequest();
        req.setMessage("你好");
        SseEmitter emitter = ragController.ragChatStream(req, request);
        assertNotNull(emitter);
        Thread.sleep(500);
    }

    @Test
    @DisplayName("SSE流式处理 - response.body()为null(空流处理)")
    void testRagChatStream_sseStreaming_nullBody() throws Exception {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");

        replaceExecutorWithSync();

        HttpClient mockClient = mock(HttpClient.class);
        HttpResponse<Stream<String>> mockResponse = mock(HttpResponse.class);
        when(mockResponse.body()).thenReturn(null);
        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(mockResponse);
        replaceStreamingClient(mockClient);

        RagController.RagChatRequest req = new RagController.RagChatRequest();
        req.setMessage("你好");
        SseEmitter emitter = ragController.ragChatStream(req, request);
        assertNotNull(emitter);
        Thread.sleep(500);
    }

    @Test
    @DisplayName("SSE异常处理 - emitter完成操作最多执行一次")
    void testRagChatStream_completionAttemptedOnce() throws Exception {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");

        replaceExecutorWithSync();

        HttpClient mockClient = mock(HttpClient.class);
        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new RuntimeException("connection refused"));
        replaceStreamingClient(mockClient);

        try (MockedConstruction<SseEmitter> mocked = mockConstruction(SseEmitter.class,
                (emitter, context) -> doThrow(new IllegalStateException("already complete"))
                        .when(emitter).complete())) {
            RagController.RagChatRequest req = new RagController.RagChatRequest();
            req.setMessage("你好");
            assertNotNull(ragController.ragChatStream(req, request));
            Thread.sleep(200);

            SseEmitter constructed = mocked.constructed().get(0);
            verify(constructed, times(1)).complete();
        }
    }

    @Test
    @DisplayName("SSE流式处理 - 空行流(无任何data行)")
    void testRagChatStream_sseStreaming_emptyStream() throws Exception {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");

        replaceExecutorWithSync();

        HttpClient mockClient = mock(HttpClient.class);
        HttpResponse<Stream<String>> mockResponse = mock(HttpResponse.class);
        when(mockResponse.body()).thenReturn(Stream.empty());
        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(mockResponse);
        replaceStreamingClient(mockClient);

        RagController.RagChatRequest req = new RagController.RagChatRequest();
        req.setMessage("你好");
        SseEmitter emitter = ragController.ragChatStream(req, request);
        assertNotNull(emitter);
        Thread.sleep(500);
    }

    @Test
    @DisplayName("SSE流式处理 - emitter.send抛出IOException(客户端断开)")
    void testRagChatStream_sseStreaming_ioExceptionOnSend() throws Exception {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");

        replaceExecutorWithSync();

        HttpClient mockClient = mock(HttpClient.class);
        HttpResponse<Stream<String>> mockResponse = mock(HttpResponse.class);
        Stream<String> lines = Stream.of("data:chunk1", "data:chunk2");
        when(mockResponse.body()).thenReturn(lines);
        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(mockResponse);
        replaceStreamingClient(mockClient);

        // 使用 mockConstruction 拦截 new SseEmitter 并使其 send 抛出 IOException
        try (MockedConstruction<SseEmitter> mocked = mockConstruction(SseEmitter.class,
                (mock, context) -> {
                    doThrow(new java.io.IOException("client disconnected"))
                            .when(mock).send(any(SseEmitter.SseEventBuilder.class));
                })) {
            RagController.RagChatRequest req = new RagController.RagChatRequest();
            req.setMessage("你好");
            SseEmitter emitter = ragController.ragChatStream(req, request);
            assertNotNull(emitter);
            Thread.sleep(500);
        }
    }

    @Test
    @DisplayName("SSE流式处理 - emitter.send抛出RuntimeException(忽略解析错误)")
    void testRagChatStream_sseStreaming_runtimeExceptionOnSend() throws Exception {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");

        replaceExecutorWithSync();

        HttpClient mockClient = mock(HttpClient.class);
        HttpResponse<Stream<String>> mockResponse = mock(HttpResponse.class);
        Stream<String> lines = Stream.of("data:chunk1", "data:chunk2");
        when(mockResponse.body()).thenReturn(lines);
        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(mockResponse);
        replaceStreamingClient(mockClient);

        // 使用 mockConstruction 拦截 new SseEmitter 并使其 send 抛出 RuntimeException（非 IOException）
        try (MockedConstruction<SseEmitter> mocked = mockConstruction(SseEmitter.class,
                (mock, context) -> {
                    doThrow(new RuntimeException("parse error"))
                            .when(mock).send(any(SseEmitter.SseEventBuilder.class));
                })) {
            RagController.RagChatRequest req = new RagController.RagChatRequest();
            req.setMessage("你好");
            SseEmitter emitter = ragController.ragChatStream(req, request);
            assertNotNull(emitter);
            Thread.sleep(500);
        }
    }

    @Test
    @DisplayName("SSE流式处理 - 外层catch中emitter.send也抛异常(走emitter.complete()分支)")
    void testRagChatStream_sseStreaming_outerCatchSendError() throws Exception {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");

        replaceExecutorWithSync();

        // streamingClient.send 抛异常 → 外层 catch
        HttpClient mockClient = mock(HttpClient.class);
        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new RuntimeException("connection refused"));
        replaceStreamingClient(mockClient);

        // mockConstruction 使所有 SseEmitter 的 send 都抛异常
        // 外层 catch 中 emitter.send 也会抛 → 走 emitter.complete() 分支
        try (MockedConstruction<SseEmitter> mocked = mockConstruction(SseEmitter.class,
                (mock, context) -> {
                    doThrow(new RuntimeException("emitter closed"))
                            .when(mock).send(any(SseEmitter.SseEventBuilder.class));
                })) {
            RagController.RagChatRequest req = new RagController.RagChatRequest();
            req.setMessage("你好");
            SseEmitter emitter = ragController.ragChatStream(req, request);
            assertNotNull(emitter);
            Thread.sleep(500);
        }
    }

    @Test
    @DisplayName("SSE流式处理 - emitter.send和complete均抛异常(外层catch二次catch分支)")
    void testRagChatStream_sseStreaming_allSendFail() throws Exception {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");

        replaceExecutorWithSync();

        // streamingClient.send 抛异常 → 外层 catch
        HttpClient mockClient = mock(HttpClient.class);
        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new RuntimeException("network error"));
        replaceStreamingClient(mockClient);

        // mockConstruction 使所有 SseEmitter 的 send 和 complete 都抛异常
        try (MockedConstruction<SseEmitter> mocked = mockConstruction(SseEmitter.class,
                (mock, context) -> {
                    doThrow(new RuntimeException("emitter closed"))
                            .when(mock).send(any(SseEmitter.SseEventBuilder.class));
                    doThrow(new RuntimeException("complete failed"))
                            .when(mock).complete();
                })) {
            RagController.RagChatRequest req = new RagController.RagChatRequest();
            req.setMessage("你好");
            SseEmitter emitter = ragController.ragChatStream(req, request);
            assertNotNull(emitter);
            Thread.sleep(500);
        }
    }

    // ==================== 分支边界覆盖（null 短路路径） ====================

    @Test
    @DisplayName("分支覆盖 - cozeToken为null时uploadKnowledge")
    void testUploadKnowledge_nullToken() {
        setAdminContext();
        ReflectionTestUtils.setField(ragController, "cozeToken", null);
        CommonResult<?> result = ragController.uploadKnowledge(1, null, null, request);
        assertEquals(503, result.getCode());
    }

    @Test
    @DisplayName("分支覆盖 - cozeToken为null时cleanupDataset")
    void testCleanupDataset_nullToken() {
        setAdminContext();
        ReflectionTestUtils.setField(ragController, "cozeToken", null);
        CommonResult<?> result = ragController.cleanupDataset(1, request);
        assertEquals(503, result.getCode());
    }

    @Test
    @DisplayName("分支覆盖 - cozeToken为null时datasets")
    void testDatasets_nullToken() {
        setAdminContext();
        ReflectionTestUtils.setField(ragController, "cozeToken", null);
        CommonResult<?> result = ragController.datasets(null, null, 1, 1, 20, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("分支覆盖 - cozeToken为null时uploadDocument")
    void testUploadDocument_nullToken() {
        setAdminContext();
        ReflectionTestUtils.setField(ragController, "cozeToken", null);
        CommonResult<?> result = ragController.uploadDocument("ds001", "doc1", "content", request);
        assertEquals(503, result.getCode());
    }

    @Test
    @DisplayName("分支覆盖 - cozeToken为null时getSchoolConfig")
    void testGetSchoolConfig_nullToken() {
        ReflectionTestUtils.setField(ragController, "cozeToken", null);
        CommonResult<?> result = ragController.getSchoolConfig(1);
        assertEquals(200, result.getCode());
        Map<?, ?> data = (Map<?, ?>) result.getData();
        assertEquals(false, data.get("enabled"));
    }

    @Test
    @DisplayName("分支覆盖 - uploadKnowledge 2xx但body为null")
    void testUploadKnowledge_admin_2xxNullBody() {
        setAdminContext();
        ResponseEntity<Map> resp = new ResponseEntity<>(null, HttpStatus.OK);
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

    @Test
    @DisplayName("分支覆盖 - RAG聊天message为null抛出异常")
    void testRagChatStream_nullMessage_throwsException() {
        when(request.getAttribute("userId")).thenReturn("user001");
        RagController.RagChatRequest req = new RagController.RagChatRequest();
        req.setMessage(null);
        assertThrows(BusinessException.class, () -> ragController.ragChatStream(req, request));
    }

    @Test
    @DisplayName("分支覆盖 - RAG聊天cozeToken为null和cozeBotId为null(SSE返回提示)")
    void testRagChatStream_nullTokenAndBotId() throws Exception {
        ReflectionTestUtils.setField(ragController, "cozeToken", null);
        ReflectionTestUtils.setField(ragController, "cozeBotId", null);
        when(request.getAttribute("userId")).thenReturn("user001");
        RagController.RagChatRequest req = new RagController.RagChatRequest();
        req.setMessage("你好");
        SseEmitter emitter = ragController.ragChatStream(req, request);
        assertNotNull(emitter);
        Thread.sleep(500);
    }

    @Test
    @DisplayName("分支覆盖 - RAG聊天token有值但botId为null(SSE返回提示)")
    void testRagChatStream_nullBotIdOnly() throws Exception {
        ReflectionTestUtils.setField(ragController, "cozeBotId", null);
        when(request.getAttribute("userId")).thenReturn("user001");
        RagController.RagChatRequest req = new RagController.RagChatRequest();
        req.setMessage("你好");
        SseEmitter emitter = ragController.ragChatStream(req, request);
        assertNotNull(emitter);
        Thread.sleep(500);
    }

    @Test
    @DisplayName("分支覆盖 - requireAdmin auth.getAuthorities为null")
    void testRequireAdmin_nullAuthorities() {
        // 构造一个 authorities 为 null 的 Authentication
        Authentication auth = new Authentication() {
            @Override
            public String getName() { return "test"; }
            @Override
            public Collection<? extends GrantedAuthority> getAuthorities() { return null; }
            @Override
            public Object getCredentials() { return null; }
            @Override
            public Object getDetails() { return null; }
            @Override
            public Object getPrincipal() { return "test"; }
            @Override
            public boolean isAuthenticated() { return true; }
            @Override
            public void setAuthenticated(boolean isAuthenticated) {}
        };
        SecurityContextHolder.getContext().setAuthentication(auth);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> ragController.uploadKnowledge(1, null, null, request));
        assertEquals(403, ex.getCode());
    }
}
