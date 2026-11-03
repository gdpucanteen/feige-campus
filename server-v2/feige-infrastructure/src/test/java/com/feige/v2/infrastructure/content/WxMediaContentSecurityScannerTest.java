package com.feige.v2.infrastructure.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.infrastructure.http.HttpTransport;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.MediaMachineScanPort.ScanResult;
import com.feige.v2.platform.port.MediaMachineScanPort.Verdict;

/**
 * 微信图片机审适配器单测（台账 CP-04）：mock 微信通道的两跳 HTTP（access_token → img_sec_check），
 * 断言结论映射（errcode 0→PASS / 87014→RISKY / 其余 errcode→ERROR / 网络故障→ERROR）、
 * 请求形状（图片原始字节直接作请求体、token 拼 query、octet-stream）与
 * 未配置/空图边界不发请求。真渠道连通性不在单测射程内——登记为未验证项。
 */
class WxMediaContentSecurityScannerTest {

    private static final PublicId MEDIA_ID = PublicId.random();
    private static final byte[] IMAGE = new byte[] {(byte) 0xFF, (byte) 0xD8, 0x00, 0x01};

    /** 按调用次序应答并记录请求的假传输：第 1 跳 token、第 2 跳 img_sec_check。状态 599 = 模拟 IOException。 */
    private static final class ScriptedWxTransport implements HttpTransport {

        final List<Request> requests = new ArrayList<>();
        final List<Response> responses = new ArrayList<>();

        void enqueue(Response response) {
            responses.add(response);
        }

        @Override
        public Response send(Request request) throws IOException {
            requests.add(request);
            if (!responses.isEmpty()) {
                Response next = responses.remove(0);
                if (next.status() == 599) {
                    throw new IOException("connection reset");
                }
                return next;
            }
            throw new AssertionError("意外的第 " + requests.size() + " 跳请求: " + request.method() + " " + request.url());
        }
    }

    private static HttpTransport.Response json(String body) {
        return new HttpTransport.Response(200, Map.of(), body.getBytes(StandardCharsets.UTF_8));
    }

    private static void enqueueToken(ScriptedWxTransport transport) {
        transport.enqueue(json("{\"access_token\":\"TOKEN-1\",\"expires_in\":7200}"));
    }

    @Test
    @DisplayName("未配置 appid/secret：available()=false，scanImage 返回 ERROR 且不发任何网络请求")
    void notConfiguredDegradesWithoutNetworkCall() {
        ScriptedWxTransport transport = new ScriptedWxTransport();
        WxMediaContentSecurityScanner scanner = new WxMediaContentSecurityScanner(transport, "  ", null);

        assertThat(scanner.available()).isFalse();
        ScanResult result = scanner.scanImage(MEDIA_ID, IMAGE);

        assertThat(result.verdict()).isEqualTo(Verdict.ERROR);
        assertThat(result.detail()).isEqualTo("wechat-not-configured");
        assertThat(transport.requests).as("未配置绝不发起外呼").isEmpty();
    }

    @Test
    @DisplayName("errcode 0 → PASS：先取 token，再把图片原始字节作请求体 POST 到 img_sec_check")
    void passMapsErrcodeZeroAndPostsRawImageBytes() {
        ScriptedWxTransport transport = new ScriptedWxTransport();
        enqueueToken(transport);
        transport.enqueue(json("{\"errcode\":0,\"errmsg\":\"ok\"}"));
        WxMediaContentSecurityScanner scanner = new WxMediaContentSecurityScanner(transport, "wx-app-id", "wx-secret");

        ScanResult result = scanner.scanImage(MEDIA_ID, IMAGE);

        assertThat(result.verdict()).isEqualTo(Verdict.PASS);
        assertThat(result.detail()).isEqualTo("img-ok");
        assertThat(transport.requests).hasSize(2);
        HttpTransport.Request token = transport.requests.get(0);
        assertThat(token.method()).isEqualTo("GET");
        assertThat(token.url()).contains("/cgi-bin/token?grant_type=client_credential&appid=wx-app-id&secret=wx-secret");
        HttpTransport.Request scan = transport.requests.get(1);
        assertThat(scan.method()).isEqualTo("POST");
        assertThat(scan.url()).isEqualTo("https://api.weixin.qq.com/wxa/img_sec_check?access_token=TOKEN-1");
        assertThat(scan.headers().get("Content-Type")).isEqualTo("application/octet-stream");
        assertThat(scan.body()).isEqualTo(IMAGE);
    }

    @Test
    @DisplayName("errcode 87014（微信判违规）→ RISKY：留人工队列，机器不替人做最终决定")
    void riskyMapsWechatViolationCode() {
        ScriptedWxTransport transport = new ScriptedWxTransport();
        enqueueToken(transport);
        transport.enqueue(json("{\"errcode\":87014,\"errmsg\":\"risky content\"}"));
        WxMediaContentSecurityScanner scanner = new WxMediaContentSecurityScanner(transport, "wx-app-id", "wx-secret");

        ScanResult result = scanner.scanImage(MEDIA_ID, IMAGE);

        assertThat(result.verdict()).isEqualTo(Verdict.RISKY);
        assertThat(result.detail()).isEqualTo("wx-img-87014");
    }

    @Test
    @DisplayName("其余 errcode（如 40006）→ ERROR：按通道故障显式降级，绝不冒充 PASS")
    void otherErrcodeIsChannelErrorNotRisky() {
        ScriptedWxTransport transport = new ScriptedWxTransport();
        enqueueToken(transport);
        transport.enqueue(json("{\"errcode\":40006,\"errmsg\":\"invalid media size\"}"));
        WxMediaContentSecurityScanner scanner = new WxMediaContentSecurityScanner(transport, "wx-app-id", "wx-secret");

        ScanResult result = scanner.scanImage(MEDIA_ID, IMAGE);

        assertThat(result.verdict()).isEqualTo(Verdict.ERROR);
        assertThat(result.detail()).isEqualTo("wx-errcode-40006");
    }

    @Test
    @DisplayName("img_sec_check 网络故障（IOException）→ ERROR，不向上抛")
    void transportFailureDegradesToError() {
        ScriptedWxTransport transport = new ScriptedWxTransport();
        enqueueToken(transport);
        transport.enqueue(new HttpTransport.Response(599, Map.of(), new byte[0]));
        WxMediaContentSecurityScanner scanner = new WxMediaContentSecurityScanner(transport, "wx-app-id", "wx-secret");

        ScanResult result = scanner.scanImage(MEDIA_ID, IMAGE);

        assertThat(result.verdict()).isEqualTo(Verdict.ERROR);
        assertThat(result.detail()).isEqualTo("scan-failed");
        assertThat(transport.requests).hasSize(2);
    }

    @Test
    @DisplayName("token 获取失败（errcode 非 0 / 空 access_token）→ ERROR，且不再发 img_sec_check")
    void tokenFailureDegradesToErrorWithoutScanCall() {
        ScriptedWxTransport badErrcode = new ScriptedWxTransport();
        badErrcode.enqueue(json("{\"errcode\":40013,\"errmsg\":\"invalid appid\"}"));
        WxMediaContentSecurityScanner scannerA = new WxMediaContentSecurityScanner(badErrcode, "wx-app-id", "wx-secret");
        assertThat(scannerA.scanImage(MEDIA_ID, IMAGE).verdict()).isEqualTo(Verdict.ERROR);
        assertThat(badErrcode.requests).as("token 失败即止，不发第二跳").hasSize(1);

        ScriptedWxTransport emptyToken = new ScriptedWxTransport();
        emptyToken.enqueue(json("{\"expires_in\":7200}"));
        WxMediaContentSecurityScanner scannerB = new WxMediaContentSecurityScanner(emptyToken, "wx-app-id", "wx-secret");
        ScanResult result = scannerB.scanImage(MEDIA_ID, IMAGE);
        assertThat(result.verdict()).isEqualTo(Verdict.ERROR);
        assertThat(result.detail()).isEqualTo("scan-failed");
        assertThat(emptyToken.requests).hasSize(1);
    }

    @Test
    @DisplayName("空图字节：ERROR 且不发请求（能力边界由调用方把关，本侧再兜一层）")
    void emptyImageDegradesWithoutNetworkCall() {
        ScriptedWxTransport transport = new ScriptedWxTransport();
        WxMediaContentSecurityScanner scanner = new WxMediaContentSecurityScanner(transport, "wx-app-id", "wx-secret");

        assertThat(scanner.available()).isTrue();
        ScanResult result = scanner.scanImage(MEDIA_ID, new byte[0]);

        assertThat(result.verdict()).isEqualTo(Verdict.ERROR);
        assertThat(result.detail()).isEqualTo("empty-image");
        assertThat(transport.requests).isEmpty();
    }
}
