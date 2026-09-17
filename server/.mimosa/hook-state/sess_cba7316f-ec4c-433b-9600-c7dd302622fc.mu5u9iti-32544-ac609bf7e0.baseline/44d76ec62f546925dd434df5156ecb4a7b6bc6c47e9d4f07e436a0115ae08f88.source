package com.feige.web.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AlertServiceImpl：Webhook 配置/去重冷却/签名/发送失败降级 全分支
 */
class AlertServiceImplCoverage2Test {

    @Mock private RestClient sharedRestClient;
    @Mock private RestClient.RequestBodyUriSpec requestBodyUriSpec;
    @Mock private RestClient.ResponseSpec responseSpec;

    private AlertServiceImpl service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new AlertServiceImpl(sharedRestClient, new ObjectMapper());
        lenient().when(sharedRestClient.post()).thenReturn(requestBodyUriSpec);
        lenient().when(requestBodyUriSpec.uri(anyString())).thenReturn(requestBodyUriSpec);
        lenient().when(requestBodyUriSpec.contentType(any())).thenReturn(requestBodyUriSpec);
        doReturn(requestBodyUriSpec).when(requestBodyUriSpec).body(any());
        doReturn(responseSpec).when(requestBodyUriSpec).retrieve();
        doReturn(ResponseEntity.ok().build()).when(responseSpec).toBodilessEntity();
    }

    private Map<String, Object> info() {
        Map<String, Object> m = new HashMap<>();
        m.put("host", "server-1");
        return m;
    }

    @Test
    void notConfigured_skip() {
        ReflectionTestUtils.setField(service, "enabled", false);
        ReflectionTestUtils.setField(service, "webhookUrl", "https://oapi.dingtalk.com/robot/send");
        assertFalse(service.isWebhookConfigured());
        service.sendAlert("cpu", "warning", 90.0, 80.0, info());
        verify(sharedRestClient, never()).post();
    }

    @Test
    void cooldown_skipAndSend() {
        ReflectionTestUtils.setField(service, "enabled", true);
        ReflectionTestUtils.setField(service, "webhookUrl", "https://oapi.dingtalk.com/robot/send");
        ReflectionTestUtils.setField(service, "secret", "sec1");
        assertTrue(service.isWebhookConfigured());
        // 预置冷却时间 → 跳过
        Map<String, Long> last = new ConcurrentHashMap<>();
        last.put("cpu:critical", System.currentTimeMillis());
        ReflectionTestUtils.setField(service, "lastAlertTime", last);
        service.sendAlert("cpu", "critical", 95.0, 90.0, info());
        verify(sharedRestClient, never()).post();
        // 发送成功（带签名）
        ReflectionTestUtils.setField(service, "lastAlertTime", new ConcurrentHashMap<>());
        service.sendAlert("cpu", "critical", 95.0, 90.0, info());
        verify(requestBodyUriSpec).uri(contains("&timestamp="));
    }

    @Test
    void send_withoutSecret_andFailure() {
        ReflectionTestUtils.setField(service, "enabled", true);
        ReflectionTestUtils.setField(service, "webhookUrl", "https://oapi.dingtalk.com/robot/send");
        ReflectionTestUtils.setField(service, "secret", "");
        service.sendAlert("mem", "warning", 90.0, 80.0, null);
        verify(requestBodyUriSpec).uri("https://oapi.dingtalk.com/robot/send");
        // 发送失败 → 吞
        doThrow(new RuntimeException("http down")).when(responseSpec).toBodilessEntity();
        service.sendAlert("mem", "warning", 91.0, 80.0, info());
        // 签名计算失败 → 回退原 URL
        ReflectionTestUtils.setField(service, "secret", "\u0000");
        service.sendAlert("mem", "warning", 92.0, 80.0, info());
    }
}
