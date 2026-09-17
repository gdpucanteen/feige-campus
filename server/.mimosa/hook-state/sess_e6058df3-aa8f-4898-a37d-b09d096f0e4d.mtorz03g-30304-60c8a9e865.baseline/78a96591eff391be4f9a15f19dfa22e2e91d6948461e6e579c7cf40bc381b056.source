package com.feige.service;

import com.aliyun.dysmsapi20170525.Client;
import com.aliyun.dysmsapi20170525.models.SendSmsRequest;
import com.aliyun.dysmsapi20170525.models.SendSmsResponse;
import com.aliyun.dysmsapi20170525.models.SendSmsResponseBody;
import com.feige.service.domain.user.service.impl.AliyunSmsServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AliyunSmsServiceImplTest {

    @Test
    void unconfiguredServiceUsesSafeDevelopmentFallback() {
        AliyunSmsServiceImpl service = new AliyunSmsServiceImpl();
        ReflectionTestUtils.setField(service, "accessKeyId", "");
        ReflectionTestUtils.setField(service, "accessKeySecret", "");
        service.init();
        assertTrue(service.sendVerifyCode("13800138000", "123456"));
        assertTrue(service.sendVerifyCode("123", "123456"));
    }

    @Test
    void configuredClientReportsSuccessFailureAndExceptions() throws Exception {
        AliyunSmsServiceImpl service = new AliyunSmsServiceImpl();
        Client client = mock(Client.class);
        ReflectionTestUtils.setField(service, "client", client);
        SendSmsResponse ok = new SendSmsResponse()
                .setBody(new SendSmsResponseBody().setCode("OK").setMessage("ok"));
        when(client.sendSms(any(SendSmsRequest.class))).thenReturn(ok);
        assertTrue(service.sendVerifyCode("13800138000", "123456"));

        SendSmsResponse failed = new SendSmsResponse()
                .setBody(new SendSmsResponseBody().setCode("isv.BUSINESS_LIMIT_CONTROL").setMessage("limited"));
        when(client.sendSms(any(SendSmsRequest.class))).thenReturn(failed);
        assertFalse(service.sendVerifyCode("13800138000", "123456"));

        when(client.sendSms(any(SendSmsRequest.class))).thenReturn(new SendSmsResponse());
        assertFalse(service.sendVerifyCode("13800138000", "123456"));

        when(client.sendSms(any(SendSmsRequest.class))).thenThrow(new RuntimeException("provider down"));
        assertFalse(service.sendVerifyCode("13800138000", "123456"));
    }
}
