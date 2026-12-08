package com.feige.v2.web.rest.admin;

import java.time.Instant;

import com.feige.v2.web.observability.SystemHealthProbe;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端系统健康（契约 {@code GET /api/v2/admin/system/health}）：运营驾驶舱的系统面板。
 *
 * <p>为什么单开一个控制器而不是塞进 {@link V2AdminReadController}：后者是"租户内业务读模型"，
 * 本接口是"平台运维事实"（JVM / 连接池 / 库体积 / 对象存储），两者权限键虽同为
 * {@code overview.read}，但事实域与失效方式不同——运维格读不到时应显示"不可用"，
 * 不该让整页统计一起 500。控制器只做形状映射，读数在 {@link SystemHealthProbe} 里。
 */
@RestController
@RequestMapping("/api/v2/admin/system")
public class V2AdminSystemController {

    private final SystemHealthProbe probe;

    public V2AdminSystemController(SystemHealthProbe probe) {
        this.probe = probe;
    }

    @GetMapping("/health")
    public SystemHealthView health(HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        SystemHealthProbe.Facts facts = probe.facts();
        SystemHealthProbe.ServerFacts server = facts.server();
        SystemHealthProbe.DatabaseFacts database = facts.database();
        SystemHealthProbe.StorageFacts storage = facts.storage();
        SystemHealthProbe.ClusterFacts cluster = facts.cluster();
        return new SystemHealthView(facts.generatedAt(),
                new ServerHealthView(server.available(), server.uptimeSeconds(), server.cpuCores(),
                        server.loadAverage1m(), server.processCpuPercent(), server.heapUsedBytes(),
                        server.heapMaxBytes(), server.threadCount()),
                new DatabaseHealthView(database.available(), database.activeConnections(),
                        database.idleConnections(), database.totalConnections(), database.pendingRequests(),
                        database.sizeBytes()),
                new StorageHealthView(storage.available(), storage.objectCount(), storage.imageCount(),
                        storage.usedBytes(), storage.capacityBytes(), storage.capacitySource(),
                        storage.freeBytes(), storage.usedPercent(),
                        storage.avgDailyGrowthBytes(), storage.projectedDaysToFull()),
                new ClusterHealthView(cluster.available(), cluster.targetsUp(), cluster.targetsTotal(),
                        cluster.cpuPercent(), cluster.memoryPercent(), cluster.detail()));
    }

    /** 契约 {@code AdminSystemHealth}：四格各自带 available 位。 */
    public record SystemHealthView(Instant generatedAt, ServerHealthView server, DatabaseHealthView database,
                                   StorageHealthView storage, ClusterHealthView cluster) {
    }

    /** 契约 {@code AdminServerHealth}。 */
    public record ServerHealthView(boolean available, long uptimeSeconds, int cpuCores, Double loadAverage1m,
                                   Double processCpuPercent, long heapUsedBytes, long heapMaxBytes,
                                   long threadCount) {
    }

    /** 契约 {@code AdminDatabaseHealth}。 */
    public record DatabaseHealthView(boolean available, Long activeConnections, Long idleConnections,
                                     Long totalConnections, Long pendingRequests, Long sizeBytes) {
    }

    /** 契约 {@code AdminStorageHealth}。capacitySource 标明容量来源（CONFIG / MINIO / null）。 */
    public record StorageHealthView(boolean available, long objectCount, long imageCount, long usedBytes,
                                    long capacityBytes, String capacitySource, Long freeBytes, Double usedPercent,
                                    Double avgDailyGrowthBytes, Double projectedDaysToFull) {
    }

    /** 契约 {@code AdminClusterHealth}。 */
    public record ClusterHealthView(boolean available, Long targetsUp, Long targetsTotal, Double cpuPercent,
                                    Double memoryPercent, String detail) {
    }
}
