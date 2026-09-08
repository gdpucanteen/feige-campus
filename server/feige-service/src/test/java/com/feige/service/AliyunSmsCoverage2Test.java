package com.feige.service;

import com.aliyun.dysmsapi20170525.Client;
import com.aliyun.dysmsapi20170525.models.SendSmsResponse;
import com.aliyun.dysmsapi20170525.models.SendSmsResponseBody;
import com.feige.service.domain.user.service.impl.AliyunSmsServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.MockedConstruction;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * AliyunSmsServiceImpl 剩余缺口：init() 全分支（含 SDK 构造） + sendVerifyCode 真 client 分支
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AliyunSmsCoverage2Test {

    private AliyunSmsServiceImpl buildService() {
        AliyunSmsServiceImpl svc = new AliyunSmsServiceImpl();
        ReflectionTestUtils.setField(svc, "accessKeyId", "ak");
        ReflectionTestUtils.setField(svc, "accessKeySecret", "sk");
        ReflectionTestUtils.setField(svc, "signName", "肥哥校园");
        ReflectionTestUtils.setField(svc, "templateCode", "T1");
        ReflectionTestUtils.setField(svc, "endpoint", "dysmsapi.aliyuncs.com");
        ReflectionTestUtils.setField(svc, "activeProfile", "prod");
        return svc;
    }

    @Test
    void init_emptyKeysDegrades() {
        AliyunSmsServiceImpl svc = new AliyunSmsServiceImpl();
        svc.init();
        assertTrue(svc.sendVerifyCode("13800138000", "1234"));
    }

    @Test
    void init_clientConstructed() {
        try (MockedConstruction<Client> mocked = mockConstruction(Client.class)) {
            AliyunSmsServiceImpl svc = buildService();
            svc.init();
            assertEquals(1, mocked.constructed().size());
            assertNotNull(ReflectionTestUtils.getField(svc, "client"));
        }
    }

    @Test
    void init_clientConstructionFails() {
        try (MockedConstruction<Client> mocked = mockConstruction(Client.class,
                (mock, context) -> {
                    throw new RuntimeException("sdk init fail");
                })) {
            // BUG-12修复: prod 下客户端初始化失败改为 fail-fast 抛出 IllegalStateException
            AliyunSmsServiceImpl svc = buildService();
            IllegalStateException ex = assertThrows(IllegalStateException.class, svc::init);
            assertTrue(ex.getMessage().contains("阿里云短信客户端初始化失败"));
            assertNull(ReflectionTestUtils.getField(svc, "client"));

            // 非 prod 环境保持旧的降级语义：捕获异常仅记日志，不抛出、client 为空
            AliyunSmsServiceImpl devSvc = buildService();
            ReflectionTestUtils.setField(devSvc, "activeProfile", "dev");
            assertDoesNotThrow(devSvc::init);
            assertNull(ReflectionTestUtils.getField(devSvc, "client"));
        }
    }

    @Test
    void sendVerifyCode_withRealClientBranches() throws Exception {
        AliyunSmsServiceImpl svc = buildService();
        try (MockedConstruction<Client> mocked = mockConstruction(Client.class)) {
            svc.init();
            Client client = mocked.constructed().get(0);

            // 成功
            SendSmsResponse ok = new SendSmsResponse();
            ok.setBody(new SendSmsResponseBody().setCode("OK").setMessage("ok"));
            when(client.sendSms(any())).thenReturn(ok);
            assertTrue(svc.sendVerifyCode("13800138000", "1234"));

            // 业务码非 OK
            SendSmsResponse fail = new SendSmsResponse();
            fail.setBody(new SendSmsResponseBody().setCode("FAIL").setMessage("bad"));
            when(client.sendSms(any())).thenReturn(fail);
            assertFalse(svc.sendVerifyCode("13800138000", "1234"));

            // body 为 null
            SendSmsResponse nullBody = new SendSmsResponse();
            when(client.sendSms(any())).thenReturn(nullBody);
            assertFalse(svc.sendVerifyCode("13800138000", "1234"));

            // 客户端抛异常
            when(client.sendSms(any())).thenThrow(new RuntimeException("net down"));
            assertFalse(svc.sendVerifyCode("13800138000", "1234"));
        }
    }

    @Test
    void maskPhoneShortInputs() {
        AliyunSmsServiceImpl svc = new AliyunSmsServiceImpl();
        assertTrue(svc.sendVerifyCode(null, "1234")); // client null → 降级日志返回 true
        assertTrue(svc.sendVerifyCode("123", "1234"));
    }
}
