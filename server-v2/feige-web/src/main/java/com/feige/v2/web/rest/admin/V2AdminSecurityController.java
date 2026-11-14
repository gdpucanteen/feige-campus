package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.AdminMfaService;
import com.feige.v2.identity.domain.HighRiskAction;
import com.feige.v2.identity.domain.SecurityPolicyDefaults;
import com.feige.v2.identity.port.AdminIpWhitelistPort;
import com.feige.v2.identity.port.LoginAuditPort;
import com.feige.v2.identity.port.SecurityPolicyPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.AdminAuditService.SensitiveAction;
import com.feige.v2.web.config.AdminIpWhitelistProperties;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理后台安全视图：登录日志、可配置安全策略与 IP 白名单。
 *
 * <p>租户口径与 {@code /admin/audit-logs} 一致：校级管理员只看本校（{@code tenant_id = 当前校}），
 * 平台管理员跨校看全部（不按租户收窄）。撞库尝试（登录名不存在，tenant_id=0）只有平台管理员可见。
 *
 * <p>V88：{@code /policy} 与 {@code /ip-whitelist} 把原先硬编码在代码里的安全参数落库可配；
 * 改库后访问方带 5s 短缓存，最多 5 秒生效，无需重启。
 */
@RestController
@RequestMapping("/api/v2/admin/security")
public class V2AdminSecurityController {

    /** 允许经本接口写入的策略键（白名单）：防止写入任意 key 污染配置表。 */
    private static final Set<String> KNOWN_POLICY_KEYS = Set.of(
            "login_max_failed_attempts", "login_lock_duration_minutes", "password_min_length",
            "password_require_uppercase", "password_require_lowercase", "password_require_digit",
            "password_require_special_char", "alert_on_new_device", "alert_on_new_ip",
            // V91：告警业务阈值（异常订单数 / 纠纷率）
            "alert_abnormal_order_threshold", "alert_dispute_rate_threshold");

    /** 高风险安全配置的 MFA 码走请求头：不改变既有 JSON 契约，也不把码写进审计/日志。 */
    private static final String MFA_HEADER = "X-MFA-Code";

    private final LoginAuditPort loginAudit;
    private final SecurityPolicyPort securityPolicy;
    private final AdminIpWhitelistPort ipWhitelist;
    private final AdminAuditService adminAudit;
    private final boolean requireConfigured;
    private final AdminMfaService adminMfa;

    public V2AdminSecurityController(LoginAuditPort loginAudit,
                                     SecurityPolicyPort securityPolicy,
                                     AdminIpWhitelistPort ipWhitelist,
                                     AdminAuditService adminAudit,
                                     @org.springframework.beans.factory.annotation.Value(
                                             "${feige.v2.admin.require-configured:false}") boolean requireConfigured,
                                     AdminMfaService adminMfa) {
        this.loginAudit = loginAudit;
        this.securityPolicy = securityPolicy;
        this.ipWhitelist = ipWhitelist;
        this.adminAudit = adminAudit;
        this.requireConfigured = requireConfigured;
        this.adminMfa = adminMfa;
    }

    @GetMapping("/login-logs")
    public LoginLogListView loginLogs(@RequestParam(required = false) String cursor,
                                      @RequestParam(defaultValue = "20") int limit,
                                      // 不传 = 全部；显式传 true/false 才筛选。
                                      // 此前的 defaultValue="false" 让"打开页面"等于"只看失败登录"，成功登录永不出现。
                                      @RequestParam(required = false) Boolean success,
                                      @RequestParam(required = false, defaultValue = "false") boolean anomalyOnly,
                                      @RequestParam(required = false) String accountId,
                                      HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        // 校级管理员强制收窄到本校；平台管理员传 null 看全部。
        Long tenantFilter = actor.isPlatformAdmin() ? null : actor.tenantId();
        PublicId cursorId = parseCursor(cursor);
        // 按账号精确检索：UUID 形验，非法即 400（不静默忽略）；列有 (account_id, occurred_at) 专用索引。
        PublicId accountFilter = null;
        if (accountId != null && !accountId.isBlank()) {
            String trimmed = accountId.trim();
            if (!PublicId.isValid(trimmed)) {
                throw ErrorCode.VALIDATION_FAILED.of("accountId 必须是合法 UUID");
            }
            accountFilter = PublicId.parse(trimmed);
        }
        CursorPage<LoginAuditPort.LoginAuditEntry> page =
                loginAudit.list(cursorId, limit, tenantFilter, success, anomalyOnly, accountFilter);
        // 登录审计含明文登录名/设备指纹（PII）：每次查看都是一次敏感读，一次请求 = 一行审计。
        adminAudit.record(actor, SensitiveAction.SECURITY_LOGIN_LOGS_VIEW, "login_audit", null,
                "查看登录安全审计", null, null,
                "tenantFilter=" + tenantFilter + " success=" + success + " anomalyOnly=" + anomalyOnly
                        + " accountId=" + accountFilter + " limit=" + limit,
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        List<LoginLogView> items = page.items().stream().map(LoginLogView::of).toList();
        return new LoginLogListView(items, page.nextCursor(), page.hasMore());
    }

    // ------------------------------------------------------------------ 安全策略（V88）

    /** 全部安全策略（key/value/description/updatedAt）。 */
    @GetMapping("/policy")
    public PolicyListView listPolicy(HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        return new PolicyListView(policyViews());
    }

    /**
     * 策略回显统一走这里：{@code password_min_length} 回显"实际生效值"而不是库里原始值。
     *
     * <p>校验取"代码底线（10）与配置中较严者"，历史种子写的是 8；若直接回显 8，
     * 页面会显示"最低 8 位"而实际仍拦 10 位——又是一个看着能设、实际无效的字段。
     */
    private List<PolicyView> policyViews() {
        return securityPolicy.findAll().stream()
                .map(entry -> new PolicyView(entry.key(), effectiveValueOf(entry), entry.description(),
                        entry.updatedAt()))
                .toList();
    }

    private static String effectiveValueOf(SecurityPolicyPort.PolicyEntry entry) {
        if (!SecurityPolicyDefaults.PASSWORD_MIN_LENGTH.equals(entry.key())) {
            return entry.value();
        }
        return String.valueOf(SecurityPolicyDefaults.passwordMinLength(Map.of(entry.key(), entry.value())));
    }

    /** 批量更新策略值；只允许已知键，未知键 400。改库即生效（5s 内扩散）。 */
    @PutMapping("/policy")
    public PolicyListView updatePolicy(@RequestBody @Valid PolicyUpdateRequest body,
                                       HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        adminMfa.requireSecondFactor(actor, V2Requests.context(request),
                HighRiskAction.SECURITY_POLICY_CHANGE, request.getHeader(MFA_HEADER));
        for (String key : body.values().keySet()) {
            if (!KNOWN_POLICY_KEYS.contains(key)) {
                throw ErrorCode.VALIDATION_FAILED.of("未知安全策略键: " + key);
            }
        }
        // 密码最小长度低于代码底线时显式 400：静默收窄成 10 会让"已保存 8"看起来生效。
        String minLength = body.values().get(SecurityPolicyDefaults.PASSWORD_MIN_LENGTH);
        if (minLength != null) {
            int parsed;
            try {
                parsed = Integer.parseInt(minLength.trim());
            } catch (NumberFormatException malformed) {
                throw ErrorCode.VALIDATION_FAILED.of("password_min_length 必须是整数: " + minLength);
            }
            int floor = SecurityPolicyDefaults.passwordMinLength(Map.of());
            if (parsed < floor || parsed > 64) {
                throw ErrorCode.VALIDATION_FAILED.of(
                        "密码最小长度只能在 " + floor + "~64 之间（代码底线 " + floor + " 位）");
            }
        }
        Map<String, String> before = new LinkedHashMap<>();
        for (SecurityPolicyPort.PolicyEntry entry : securityPolicy.findAll()) {
            if (body.values().containsKey(entry.key())) {
                before.put(entry.key(), entry.value());
            }
        }
        securityPolicy.saveAll(body.values());
        // 平台级 GLOBAL 配置：一次请求 = 一行审计（before/after 都入表，改了什么可回查）。
        adminAudit.record(actor, SensitiveAction.SECURITY_POLICY_UPDATE, "security_policy", null,
                "更新平台安全策略", null, summarize(before), summarize(body.values()),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        List<PolicyView> items = policyViews();
        return new PolicyListView(items);
    }

    // ------------------------------------------------------------------ IP 白名单（V88）

    /** 全部 IP 白名单条目。 */
    @GetMapping("/ip-whitelist")
    public IpWhitelistListView listIpWhitelist(HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        List<IpWhitelistView> items = ipWhitelist.list().stream()
                .map(e -> new IpWhitelistView(e.id(), e.cidr(), e.note(), e.createdAt()))
                .toList();
        return new IpWhitelistListView(items);
    }

    /** 新增单 IP/CIDR；格式非法 400，重复 409。 */
    @PostMapping("/ip-whitelist")
    public IpWhitelistView addIpWhitelist(@RequestBody @Valid IpWhitelistAddRequest body,
                                           HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        adminMfa.requireSecondFactor(actor, V2Requests.context(request),
                HighRiskAction.ADMIN_IP_WHITELIST_CHANGE, request.getHeader(MFA_HEADER));
        try {
            AdminIpWhitelistProperties.Matcher.requireValidCidr(body.cidr());
        } catch (RuntimeException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("白名单条目不是合法 IPv4 单 IP 或 CIDR: " + body.cidr());
        }
        AdminIpWhitelistPort.Entry entry;
        try {
            entry = ipWhitelist.add(body.cidr(), body.note());
        } catch (RuntimeException duplicate) {
            throw ErrorCode.CONFLICT.of("该 CIDR 已在白名单中: " + body.cidr());
        }
        // GLOBAL 访问控制：新增一条就改变全平台管理端入口，必须留痕。
        adminAudit.record(actor, SensitiveAction.SECURITY_IP_WHITELIST_ADD, "admin_ip_whitelist", null,
                "新增管理后台 IP 白名单", null, null, "cidr=" + entry.cidr(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new IpWhitelistView(entry.id(), entry.cidr(), entry.note(), entry.createdAt());
    }

    /** 删除一条白名单；不存在 404。删除后最多 5s 内生效。 */
    @DeleteMapping("/ip-whitelist/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeIpWhitelist(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        // 先取全表再删：审计要能回答"删掉的是哪条"（只留 id 无法回查），
        // 同时用于 SEC-P2-2 的"最后一条"保护。
        List<AdminIpWhitelistPort.Entry> entries = ipWhitelist.list();
        String cidr = entries.stream()
                .filter(entry -> entry.id().equals(id))
                .map(AdminIpWhitelistPort.Entry::cidr)
                .findFirst()
                .orElse(null);
        // SEC-P2-2：require-configured=true 时白名单是管理面的强制边界，
        // 删光最后一条会让下一次重载后的管理端无任何来源可访问（只能改库恢复）。
        // 只拦"确实存在的最后一条"；不存在的 id 仍走 404。
        if (cidr != null && requireConfigured && entries.size() <= 1) {
            throw ErrorCode.CONFLICT.of(
                    "不能删除管理后台 IP 白名单的最后一条（require-configured=true）："
                            + "删光后管理面将无合法来源可访问；请先新增替代 CIDR 再删除，"
                            + "确需关闭白名单请显式关闭 feige.v2.admin.require-configured");
        }
        if (!ipWhitelist.delete(id)) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("白名单条目不存在: " + id);
        }
        // GLOBAL 访问控制：删错一条可能把运维自己挡在门外，必须留痕。
        adminAudit.record(actor, SensitiveAction.SECURITY_IP_WHITELIST_REMOVE, "admin_ip_whitelist", null,
                "删除管理后台 IP 白名单", null, "cidr=" + cidr, null,
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
    }

    // ------------------------------------------------------------------ 契约形状

    public record LoginLogListView(List<LoginLogView> items, String nextCursor, boolean hasMore) {
    }

    public record LoginLogView(String id, String accountId, String tenantId, String identifier,
                               boolean success, String failureReason, String ipPrefix, String deviceId,
                               String deviceFingerprint, String userAgent, boolean anomaly,
                               String anomalyReason, String traceId, Instant occurredAt) {

        static LoginLogView of(LoginAuditPort.LoginAuditEntry e) {
            return new LoginLogView(e.id().value(),
                    e.accountId() == null ? null : e.accountId().value(),
                    e.tenantId() == 0L ? null : V2Wire.tenant(e.tenantId()),
                    e.identifier(), e.success(), e.failureReason(), e.ipPrefix(), e.deviceId(),
                    e.deviceFingerprint(), e.userAgent(), e.anomaly(), e.anomalyReason(), e.traceId(),
                    e.occurredAt());
        }
    }

    public record PolicyView(String key, String value, String description, Instant updatedAt) {
    }

    public record PolicyListView(List<PolicyView> items) {
    }

    public record PolicyUpdateRequest(@NotEmpty Map<@NotBlank String, @NotBlank String> values) {
    }

    public record IpWhitelistView(String id, String cidr, String note, Instant createdAt) {
    }

    public record IpWhitelistListView(List<IpWhitelistView> items) {
    }

    public record IpWhitelistAddRequest(@NotBlank @Size(max = 64) String cidr,
                                        @Size(max = 256) String note) {
    }

    /** 审计摘要：key=value 拼接；LONGBLOB 加密列，安全策略值不是 PII，可原样入表。 */
    private static String summarize(Map<String, String> values) {
        StringBuilder summary = new StringBuilder();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (!summary.isEmpty()) {
                summary.append("; ");
            }
            summary.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return summary.toString();
    }

    private static PublicId parseCursor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return PublicId.parse(raw);
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
    }
}
