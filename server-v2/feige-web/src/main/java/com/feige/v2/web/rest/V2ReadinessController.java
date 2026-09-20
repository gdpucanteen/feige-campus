package com.feige.v2.web.rest;

import com.feige.v2.web.security.WriteGate;
import org.springframework.boot.actuate.health.HealthComponent;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 切换窗口的只读健康判据（附录B Task 13 / Task 16 的"开写前确认"）。
 *
 * <p>{@code blue-green-deploy.ps1} 的第 5 步轮询这个路径，nginx 也专门给它开了
 * {@code location = /api/v2/health/ready}（而 {@code /actuator/} 在边缘是 allow 内网、deny 全部的，
 * 从发布机根本打不通）。也就是说：这条路由一直是切换判据，只是 Java 侧从来没有人实现过它，
 * 于是它在闸门放行时返回 404、在停写时返回 503 —— 两者都是"非 200"，脚本无从区分
 * "V2 还没起来"和"这个判据压根不存在"。
 *
 * <p>因此这里刻意<b>不自己判</b> DB/Redis/MQ 连通：那些事实已经由 Spring Boot 的 readiness
 * 分组算过一遍（k8s 的 readinessProbe 用的就是它），再起第二套判据只会出现两个互相矛盾的结论。
 * 本类只做三件事：转译成 {@code /api/v2} 命名空间、把 UP/DOWN 映射成 200/503、如实下发当前停写状态。
 *
 * <p>响应面固定两个字段：这是一个免鉴权路径（见 {@code V2GatewayProperties} 的公开集），
 * 组件明细、依赖地址、闸门文件路径都不该出现在这里。
 */
@RestController
@RequestMapping("/api/v2/health")
public final class V2ReadinessController {

    private final HealthEndpoint health;
    private final WriteGate writeGate;

    public V2ReadinessController(HealthEndpoint health, WriteGate writeGate) {
        this.health = health;
        this.writeGate = writeGate;
    }

    /**
     * 分组名写死为 {@code readiness}，不做参数化：Spring 会把任意健康分组渲染成组件明细，
     * 而 {@code show-details: never} 管不到这条自己实现的路由，开参数等于自己挖一个免鉴权的明细泄露口。
     */
    @GetMapping("/ready")
    public ResponseEntity<ReadinessView> ready() {
        HealthComponent probe = health.healthForPath("readiness");
        if (probe == null) {
            // 分组缺失说明 management.endpoint.health.probes.enabled 被改掉：判据本身不可信，按 DOWN 处理。
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(new ReadinessView("GROUP_MISSING", writeGate.frozen()));
        }
        boolean up = "UP".equals(probe.getStatus().getCode());
        return ResponseEntity.status(up ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE)
                .body(new ReadinessView(probe.getStatus().getCode(), writeGate.frozen()));
    }

    public record ReadinessView(String status, boolean writeFrozen) {
    }
}
