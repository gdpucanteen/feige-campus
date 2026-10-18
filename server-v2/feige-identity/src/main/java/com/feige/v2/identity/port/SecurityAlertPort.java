package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

import com.feige.v2.kernel.id.PublicId;

/**
 * 登录安全告警端口（V91）：新设备 / 新 IP 登录被开关放行后，向管理员侧发出一条
 * 类型为 {@code SECURITY_ALERT} 的告警。
 *
 * <p>与 {@link LoginAuditPort} 的分工：后者把"一次登录尝试"落成 append-only 审计行（含 anomaly 标记，
 * 供管理端 login-logs 查询）；本端口只承担"当开关打开时，把这次异常登录升级为一条需要管理员主动
 * 处置的通知"。审计是旁路事实，告警是触达动作——两者都不能阻断登录主流程。
 *
 * <p>实现纪律：
 * <ul>
 *   <li>未注入（单测 / 内存台）时调用方短路为 no-op，行为与改造前一致；</li>
 *   <li>生产实现失败绝不抛回登录主流程（库抖动 / 通知通道故障由指标与告警兜底）；</li>
 *   <li>IP 以 /24 前缀承载（与 login_audit 同一 PII 口径），完整地址不进告警负载。</li>
 * </ul>
 */
public interface SecurityAlertPort {

    /** 发出一条登录安全告警；实现必须吞掉自身异常，不得阻断登录。 */
    void emit(SecurityAlert alert);

    /** 内存实现：只用于单测与装配台，进程重启即丢失——生产必须接真适配器。 */
    static SecurityAlertPort inMemory() {
        return new InMemory();
    }

    /** 告警类别：区分新设备 / 新 IP 两条开关。 */
    enum Kind {
        /** 新设备指纹登录（alert_on_new_device 开关）。 */
        NEW_DEVICE,
        /** 新 /24 IP 登录（alert_on_new_ip 开关）。 */
        NEW_IP
    }

    /**
     * 一次登录安全告警。
     *
     * @param accountId   登录成功的账号 ID
     * @param tenantId     账号归属学校（撞库尝试为 0，不产生告警）
     * @param identifier   登录名（归一化后）
     * @param displayName  展示名（告警正文可读）
     * @param kind         新设备 / 新 IP
     * @param deviceId     客户端设备 ID
     * @param ipPrefix     客户端 /24 IP 前缀（PII 脱敏）
     * @param occurredAt   登录成功时刻（UTC）
     * @param traceId      请求追踪 ID
     */
    record SecurityAlert(
            PublicId accountId,
            long tenantId,
            String identifier,
            String displayName,
            Kind kind,
            String deviceId,
            String ipPrefix,
            Instant occurredAt,
            String traceId) {

        public SecurityAlert {
            Objects.requireNonNull(accountId, "accountId");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(occurredAt, "occurredAt");
            tenantId = Math.max(0L, tenantId);
        }
    }

    /** 与真库同语义的内存版：记录到线程安全列表，供单测断言。 */
    final class InMemory implements SecurityAlertPort {

        private final List<SecurityAlert> emitted = new CopyOnWriteArrayList<>();

        @Override
        public void emit(SecurityAlert alert) {
            emitted.add(Objects.requireNonNull(alert, "alert"));
        }

        public List<SecurityAlert> emitted() {
            return new ArrayList<>(emitted);
        }

        public int size() {
            return emitted.size();
        }
    }
}
