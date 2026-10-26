package com.feige.v2.web.rest.admin;

import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.money.config.PaymentChannelConfigManager;
import com.feige.v2.money.config.RuntimeChannelRegistry;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 支付渠道凭据保险柜的交付面（V119）：状态查看 / 保存凭据 / 启停收款。
 *
 * <p>安全口径（与 {@link PaymentChannelConfigManager} 的契约一一对应）：
 * <ul>
 *   <li><b>明文只进不出</b>——保存请求体携带机密材料，任何响应/审计/日志都不回显；
 *       状态视图只有来源/启停/尾缀掩码。</li>
 *   <li><b>平台级键</b>——写路径由拦截器钉在 {@code settings.payment.manage}
 *       （仅平台管理员）；状态查看仍是 {@code settings.payment}。</li>
 *   <li><b>审计双录</b>——保存/启停落 operation_audit（只记渠道与版本，绝不记材料本体）。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2/admin/settings/payment-channels")
public class V2AdminPaymentChannelConfigController {

    private static final int REASON_MAX = 200;

    private final PaymentChannelConfigManager vault;
    private final AdminAuditService adminAudit;

    public V2AdminPaymentChannelConfigController(PaymentChannelConfigManager vault,
                                                 AdminAuditService adminAudit) {
        this.vault = Objects.requireNonNull(vault, "vault");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
    }

    /** 运行时状态（脱敏）：每渠道来源（ENV/DB 保险柜）、启停、字段尾缀、解密障碍。 */
    @GetMapping("/runtime")
    public RuntimeStatusView runtime(HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        PaymentChannelConfigManager.RuntimeChannelStatus status = vault.status();
        List<StatusRowView> rows = status.rows().stream()
                .map(row -> new StatusRowView(
                        AdminStateVocabulary.requireEmitted("PaymentChannelRuntimeRow.channel",
                                row.channel().name()),
                        row.enabled(),
                        AdminStateVocabulary.requireEmitted("PaymentChannelRuntimeRow.source",
                                row.source().name()),
                        row.dbConfigured(),
                        row.decryptFailure(),
                        row.maskedFields()))
                .toList();
        return new RuntimeStatusView(rows);
    }

    /** 保存微信渠道凭据（验证材料 → 加密落库 → 热生效并启用收款）。 */
    @PutMapping("/{channel}/config")
    @ResponseStatus(HttpStatus.OK)
    public ReceiptView save(@PathVariable String channel,
                            @RequestBody @Valid ConfigSaveRequest body,
                            HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PaymentChannel parsed = parseChannel(channel);
        PaymentChannelConfigManager.ChannelConfigReceipt receipt = switch (parsed) {
            case WECHAT -> vault.saveWechat(new PaymentChannelConfigManager.WechatCredentialBundle(
                    body.appId(), body.merchantId(), body.certificateSerial(), body.apiV3Key(),
                    body.merchantPrivateKeyPem(), body.platformCertificatePem()), admin.actorId().value());
            case TIANQUE -> vault.saveTianque(new PaymentChannelConfigManager.TianqueCredentialBundle(
                    body.orgId(), body.gatewayUrl(), body.appid(),
                    body.merchantPrivateKeyPem(), body.platformPublicKeyPem()), admin.actorId().value());
            default -> throw ErrorCode.VALIDATION_FAILED.of("渠道 " + channel + " 不支持保险柜保存");
        };
        audit(admin, AdminAuditService.SensitiveAction.PAYMENT_CONFIG_SAVE, parsed, body.reason(),
                "v" + receipt.version() + " enabled=" + receipt.enabled(), request);
        return receiptView(receipt);
    }

    /** 启用收款（即时生效）。 */
    @PostMapping("/{channel}/enable")
    public ReceiptView enable(@PathVariable String channel,
                              @RequestBody @Valid ToggleRequest body,
                              HttpServletRequest request) {
        return toggle(parseChannel(channel), true, body.reason(), request);
    }

    /** 停用收款（kill switch：新支付意图 503，在途退款/查询不受影响）。 */
    @PostMapping("/{channel}/disable")
    public ReceiptView disable(@PathVariable String channel,
                               @RequestBody @Valid ToggleRequest body,
                               HttpServletRequest request) {
        return toggle(parseChannel(channel), false, body.reason(), request);
    }

    private ReceiptView toggle(PaymentChannel channel, boolean enabled, String reason,
                               HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PaymentChannelConfigManager.ChannelConfigReceipt receipt =
                vault.setEnabled(channel, enabled, admin.actorId().value());
        audit(admin, AdminAuditService.SensitiveAction.PAYMENT_CONFIG_TOGGLE, channel, reason,
                (enabled ? "启用" : "停用") + " v" + receipt.version(), request);
        return receiptView(receipt);
    }

    /** 回执的出参值域闸：渠道/来源是契约必发枚举格，域外值当场 500 不透传。 */
    private static ReceiptView receiptView(PaymentChannelConfigManager.ChannelConfigReceipt receipt) {
        return new ReceiptView(
                AdminStateVocabulary.requireEmitted("PaymentChannelConfigReceipt.channel",
                        receipt.channel().name()),
                receipt.enabled(),
                AdminStateVocabulary.requireEmitted("PaymentChannelConfigReceipt.source",
                        receipt.source().name()),
                receipt.version());
    }

    private void audit(ActiveTenant admin, AdminAuditService.SensitiveAction action,
                       PaymentChannel channel, String reason, String afterSummary,
                       HttpServletRequest request) {
        // 审计只记渠道与版本结论——reason 是管理员给的变更说明，材料本体任何形态都不进审计。
        adminAudit.record(admin, action, "payment_channel_config", null,
                reason == null || reason.isBlank() ? "渠道配置变更" : reason.trim(), null, null,
                "channel=" + channel + " " + afterSummary,
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
    }

    private static PaymentChannel parseChannel(String channel) {
        try {
            PaymentChannel parsed = PaymentChannel.valueOf(channel);
            if (parsed == PaymentChannel.WECHAT_FALLBACK) {
                return PaymentChannel.WECHAT;
            }
            return parsed;
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("未知支付渠道: " + channel);
        }
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code PaymentChannelRuntimeStatus}（行集键名与仓库列表信封一致，用 items）。 */
    public record RuntimeStatusView(List<StatusRowView> items) {
    }

    /** 契约 {@code PaymentChannelRuntimeRow}：来源/启停/尾缀掩码，无任何机密材料。 */
    public record StatusRowView(String channel, boolean enabled, String source, boolean dbConfigured,
                                String decryptFailure, java.util.Map<String, String> maskedFields) {
    }

    /** 契约 {@code PaymentChannelConfigSaveRequest}：按渠道取所需字段，其余约束在服务端。 */
    public record ConfigSaveRequest(
            // 微信
            @Size(max = 64) String appId,
            @Size(max = 32) String merchantId,
            @Size(max = 64) String certificateSerial,
            @Size(max = 256) String apiV3Key,
            @Size(max = 8192) String merchantPrivateKeyPem,
            @Size(max = 8192) String platformCertificatePem,
            // 天阙 PaaS
            @Size(max = 32) String orgId,
            @Size(max = 256) String gatewayUrl,
            @Size(max = 64) String appid,
            @Size(max = 8192) String platformPublicKeyPem,
            // 变更说明（审计）
            @NotBlank @Size(min = 2, max = REASON_MAX) String reason) {
    }

    /** 契约 {@code PaymentChannelToggleRequest}。 */
    public record ToggleRequest(@NotBlank @Size(min = 2, max = REASON_MAX) String reason) {
    }

    /** 契约 {@code PaymentChannelConfigReceipt}（脱敏回执）。 */
    public record ReceiptView(String channel, boolean enabled, String source, long version) {
    }
}
