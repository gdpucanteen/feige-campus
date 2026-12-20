package com.feige.v2.bootstrap.event;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.MembershipStatus;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.identity.port.SecurityAlertPort;
import com.feige.v2.identity.port.TenantMembershipRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.port.NotificationChannelConfigPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 登录安全告警的生产适配器（V91）：把 {@link SecurityAlertPort} 发出的新设备/新 IP 登录告警，
 * 转成该租户管理员的站内通知（kind = {@code SECURITY_ALERT}）。
 *
 * <p><b>为何直接同步发通知而不是再走 outbox 事件</b>：告警本就是登录成功后的旁路动作，
 * 登录主流程已经把 login_audit 落库（每次尝试都有结构化事实，管理端 login-logs 可查）；
 * 这里只是额外"触达管理员"。再包一层事件就要新增队列消费与收件人扇出语义，而收件人（本校管理员）
 * 可以直接由 {@link TenantMembershipRepository} 现取，没有跨进程重放需求。
 *
 * <p>纪律（与 {@link NotificationApplicationService} 一致）：任何收件人解析/通知投递失败都被吞掉，
 * 绝不向登录主流程抛错；站内事实写不进去由登录审计行兜底，管理员仍能在安全中心看到异常登录。
 */
public final class AdminSecurityAlertNotifier implements SecurityAlertPort {

    private static final Logger log = LoggerFactory.getLogger(AdminSecurityAlertNotifier.class);

    /** 通知类型（notification.kind 列）：与交易类 TRADE 区分，便于管理端筛选。 */
    public static final String KIND = "SECURITY_ALERT";

    /** 单次扇出的管理员上限：避免超大租户里逐人落通知把登录尾延迟拉长。 */
    private static final int MAX_RECIPIENTS = 50;

    private final NotificationApplicationService notifications;
    private final TenantMembershipRepository memberships;
    private final NotificationChannelConfigPort channelConfig;

    public AdminSecurityAlertNotifier(NotificationApplicationService notifications,
                                      TenantMembershipRepository memberships) {
        this(notifications, memberships, null);
    }

    public AdminSecurityAlertNotifier(NotificationApplicationService notifications,
                                      TenantMembershipRepository memberships,
                                      NotificationChannelConfigPort channelConfig) {
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.memberships = Objects.requireNonNull(memberships, "memberships");
        this.channelConfig = channelConfig;
    }

    @Override
    public void emit(SecurityAlert alert) {
        Objects.requireNonNull(alert, "alert");
        try {
            List<PublicId> admins = resolveTenantAdmins(alert.tenantId());
            if (admins.isEmpty()) {
                return;
            }
            String action = switch (alert.kind()) {
                case NEW_DEVICE -> "SECURITY_ALERT_NEW_DEVICE";
                case NEW_IP -> "SECURITY_ALERT_NEW_IP";
            };
            String title = alert.kind() == Kind.NEW_DEVICE
                    ? "检测到新设备登录"
                    : "检测到新 IP 登录";
            // PII 最小化：通知正文只带脱敏后的登录名（手机 138****1234 / 邮箱 a***@x.com），
            // 不再带设备 ID 与昵称——管理端安全中心才有查看明细的权限与审计留痕。
            String body = "检测到" + (alert.kind() == Kind.NEW_DEVICE ? "新设备" : "新 IP")
                    + "登录：用户 " + safe(
                            com.feige.v2.identity.domain.LoginIdentifierMasker.mask(alert.identifier()))
                    + "，IP " + safe(alert.ipPrefix())
                    + "。请到安全中心查看异常登录明细。";
            for (PublicId adminId : admins) {
                notifications.notifyRecipient(new NotificationApplicationService.NotificationCommand(
                        alert.tenantId(), adminId, null, action, KIND, "login_audit", alert.accountId(),
                        null, PublicId.random().value(), title, body,
                        // V2 真实注册页（NT-06）：V1 的 /pages/security/login-logs 已下线，
                        // 安全中心在 pages-trade 分包（app.config.ts 的 v2/pages-trade/security）。
                        "/v2/pages-trade/security/index",
                        null, null,
                        NotificationRequestedChannels.forKind(channelConfig, KIND, true),
                        alert.traceId(), null));
            }
        } catch (RuntimeException ex) {
            // 告警是旁路：不能让一次成功登录变成 500；但失败不再静默吞——留一条不含 PII 的
            // WARN（kind/tenant/traceId），否则"告警没发出去"在事故复盘里没有任何痕迹。
            log.warn("登录安全告警投递失败（旁路已隔离）kind={} tenantId={} traceId={}",
                    alert.kind(), alert.tenantId(), alert.traceId(), ex);
        }
    }

    /** 取本校生效中的校管/平台管理员（去重，按会员表顺序）。 */
    private List<PublicId> resolveTenantAdmins(long tenantId) {
        if (tenantId <= 0) {
            return List.of();
        }
        Map<PublicId, Boolean> distinct = new LinkedHashMap<>();
        for (TenantMembership m : memberships.listBySchool(tenantId, MAX_RECIPIENTS)) {
            if (m.status() != MembershipStatus.ACTIVE) {
                continue;
            }
            boolean schoolAdmin = m.role() == ActorRole.SCHOOL_ADMIN && m.schoolId() == tenantId;
            boolean platformAdmin = m.role() == ActorRole.PLATFORM_ADMIN && m.platformWide();
            if (schoolAdmin || platformAdmin) {
                distinct.putIfAbsent(m.accountId(), Boolean.TRUE);
            }
            if (distinct.size() >= MAX_RECIPIENTS) {
                break;
            }
        }
        return List.copyOf(distinct.keySet());
    }

    private static String safe(String value) {
        return value == null ? "未知" : value;
    }
}
