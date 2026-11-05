package com.feige.v2.web.rest.identity;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.identity.application.ConsentApplicationService;
import com.feige.v2.identity.domain.ConsentRecord;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 我的协议同意记录（契约 {@code GET /api/v2/account/consents}，V-20 同意闭环）。
 *
 * <p>只读举证面：当前账号的全部同意事实，按同意时间倒序。同意是账号级事实
 * （uk_user_consent 不含 tenant_id），不随当前租户收窄——注销与合规举证都以账号为单位。
 * 账号身份只来自签名态，没有 accountId 入参（不接受"查别人的同意记录"）。
 */
@RestController
public class V2AccountConsentController {

    private final ConsentApplicationService consents;

    public V2AccountConsentController(ConsentApplicationService consents) {
        this.consents = Objects.requireNonNull(consents, "consents");
    }

    @GetMapping("/api/v2/account/consents")
    public List<ConsentRecordView> mine(HttpServletRequest request) {
        return consents.mine(V2Requests.tenant(request).actorId()).stream()
                .map(ConsentRecordView::of)
                .toList();
    }

    /** 契约 {@code ConsentRecord}：首次同意时刻不随重复提交刷新（举证链不被改写）。 */
    public record ConsentRecordView(String docKey, String version, Instant consentedAt) {

        static ConsentRecordView of(ConsentRecord record) {
            return new ConsentRecordView(record.docKey(), record.docVersion(), record.consentedAt());
        }
    }
}
