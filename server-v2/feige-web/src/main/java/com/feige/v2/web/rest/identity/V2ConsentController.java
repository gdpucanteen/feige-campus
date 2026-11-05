package com.feige.v2.web.rest.identity;

import java.util.Objects;

import com.feige.v2.identity.application.ConsentApplicationService;
import com.feige.v2.identity.application.ConsentInput;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 记录一条协议同意（契约 {@code POST /api/v2/consents}，V-20 同意闭环：版本升级后的再同意）。
 *
 * <p>协议版本升级后客户端弹"协议已更新"时调用；校验（docKey 词表 + 版本=当前 PUBLISHED
 * 版本）与落库都在 {@link ConsentApplicationService}。幂等靠唯一键 uk_user_consent：
 * 重复提交同一版本不报错，200 回读已落的那一行（首次同意时刻原样保留）。账号与租户
 * 只来自签名态。
 */
@RestController
public class V2ConsentController {

    private final ConsentApplicationService consents;

    public V2ConsentController(ConsentApplicationService consents) {
        this.consents = Objects.requireNonNull(consents, "consents");
    }

    @PostMapping("/api/v2/consents")
    public V2AccountConsentController.ConsentRecordView record(@RequestBody @Valid RecordConsentRequest body,
                                                               HttpServletRequest request) {
        return V2AccountConsentController.ConsentRecordView.of(consents.record(V2Requests.tenant(request),
                new ConsentInput(body.docKey(), body.version())));
    }

    /** 契约 {@code ConsentInput}：版本取值来自 GET /agreements/consents-required，客户端不得自造。 */
    public record RecordConsentRequest(@NotBlank @Size(max = 64) String docKey,
                                       @NotBlank @Size(max = 32) String version) {
    }
}
