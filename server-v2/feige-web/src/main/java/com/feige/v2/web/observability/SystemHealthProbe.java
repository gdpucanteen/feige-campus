package com.feige.v2.web.observability;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import javax.sql.DataSource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 运营驾驶舱的"系统健康"事实源（服务器 / 数据库 / 对象存储）。
 *
 * <p>三格各带 {@code available} 位：读不到就是读不到，下发 {@code false} + 空字段，
 * 不用 0 冒充"健康"。这是与 {@code V2-OPERATIONS.md} 同一条纪律——本面板是运维事实的
 * 便捷视图，不是监控系统的替代品，也不承担告警送达证明。
 *
 * <p>口径：
 * <ul>
 *   <li>服务器：JVM 进程内事实（运行时长、CPU 核数、系统 1 分钟平均负载、进程 CPU 占比、
 *       堆已用/上限、线程数）。平均负载在平台取不到时下发 null（Windows 常见），不下发 0。</li>
 *   <li>数据库：连接池读数取 Micrometer 的 {@code hikaricp.connections.*} 指标（不直接依赖
 *       Hikari 类型，池实现换成别的也不会编译不过）；库体积取 {@code information_schema}，
 *       方言不支持或没权限时下发 null。</li>
 *   <li>存储：{@code media_object} 未软删行的字节合计与张数（图片按 {@code mime_type LIKE 'image/%'}）；
 *       容量分母按「{@code feige.v2.storage.capacity-bytes} 显式配置 &gt; MinIO 卷自动探测」取值，
 *       并在 {@code capacitySource} 里标明来源（CONFIG / MINIO / null=未接入）。云 OSS 套餐容量是买来的
 *       配额，MinIO 卷容量是宿主机磁盘上限，两者混为一谈会误判成本，所以必须可区分。
 *       {@code projectedDaysToFull} = 剩余（优先存储侧真实剩余，回退总容量−已用）÷ 近 7 天日均新增，
 *       两者缺一即为 null。</li>
 * </ul>
 */
@Component
public class SystemHealthProbe {

    /** media_object 近 7 天增量查询的回看窗口。 */
    private static final long GROWTH_WINDOW_DAYS = 7L;

    /** 集群格单次 Prometheus 查询的超时；超时即"不可用"，不让整页跟着等（首查失败即短路）。 */
    private static final Duration PROMETHEUS_TIMEOUT = Duration.ofMillis(600);

    /** 集群读数缓存时长：Prometheus 本身是分钟级采集，每 30 秒重算是够用的。 */
    private static final long CLUSTER_CACHE_MILLIS = 30_000L;

    /** 节点 CPU 平均使用率（node_exporter 口径）；任何 Prometheus + node_exporter 都能算。 */
    private static final String CLUSTER_CPU_QUERY =
            "100 * avg(1 - rate(node_cpu_seconds_total{mode=\"idle\"}[5m]))";

    /** 节点内存使用率（MemAvailable/MemTotal）。 */
    private static final String CLUSTER_MEM_QUERY =
            "100 * (1 - sum(node_memory_MemAvailable_bytes) / sum(node_memory_MemTotal_bytes))";

    /** MinIO 卷可用容量（bytes）。由 Prometheus 抓 {@code /minio/v2/metrics/cluster} 得来。 */
    private static final String STORAGE_CAPACITY_QUERY = "minio_cluster_capacity_usable_total_bytes";

    /** MinIO 卷剩余可用（bytes）；比"总容量 - 媒体表字节"更接近真实剩余。 */
    private static final String STORAGE_FREE_QUERY = "minio_cluster_capacity_usable_free_bytes";

    /** 容量探测缓存时长：卷大小不会秒级变化，30 秒一次足够，也避免每次刷新页面都打 Prometheus。 */
    private static final long STORAGE_CAPACITY_CACHE_MILLIS = 60_000L;

    private final ObjectProvider<DataSource> dataSources;
    private final MeterRegistry meters;
    private final long capacityBytes;
    private final String prometheusUrl;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(PROMETHEUS_TIMEOUT).build();
    private final ObjectMapper json = new ObjectMapper();

    private volatile ClusterFacts clusterCache;
    private volatile long clusterCachedAt;

    private volatile StorageCapacity capacityCache;
    private volatile long capacityCachedAt;

    public SystemHealthProbe(ObjectProvider<DataSource> dataSources, MeterRegistry meters,
                             @Value("${feige.v2.storage.capacity-bytes:0}") long capacityBytes,
                             @Value("${feige.v2.observability.prometheus-url:}") String prometheusUrl) {
        this.dataSources = dataSources;
        this.meters = meters;
        this.capacityBytes = capacityBytes;
        this.prometheusUrl = prometheusUrl;
    }

    public Facts facts() {
        Instant now = Instant.now();
        return new Facts(now, serverFacts(), databaseFacts(), storageFacts(), clusterFacts());
    }

    private ServerFacts serverFacts() {
        Runtime runtime = Runtime.getRuntime();
        long heapUsed = runtime.totalMemory() - runtime.freeMemory();
        long heapMax = runtime.maxMemory();
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        long uptimeSeconds = ManagementFactory.getRuntimeMXBean().getUptime() / 1000L;
        Double loadAverage = null;
        Double processCpuPercent = null;
        try {
            java.lang.management.OperatingSystemMXBean os = ManagementFactory.getOperatingSystemMXBean();
            double load = os.getSystemLoadAverage();
            // 负数 = 平台不支持该读数（例如部分 Windows 构建），不是"零负载"
            loadAverage = load >= 0 ? Math.round(load * 100) / 100.0 : null;
            if (os instanceof com.sun.management.OperatingSystemMXBean sun) {
                double cpu = sun.getProcessCpuLoad();
                processCpuPercent = cpu >= 0 ? Math.round(cpu * 1000) / 10.0 : null;
            }
        } catch (RuntimeException ignored) {
            // 读不到就留 null：面板显示"不可用"，不猜数字
        }
        return new ServerFacts(true, uptimeSeconds, runtime.availableProcessors(), loadAverage,
                processCpuPercent, heapUsed, heapMax, threads.getThreadCount());
    }

    private DatabaseFacts databaseFacts() {
        boolean poolReadable = false;
        Long active = null;
        Long idle = null;
        Long total = null;
        Long pending = null;
        Double[] values = new Double[4];
        String[] names = {"hikaricp.connections.active", "hikaricp.connections.idle",
                "hikaricp.connections", "hikaricp.connections.pending"};
        for (int i = 0; i < names.length; i += 1) {
            Gauge gauge = meters.find(names[i]).gauge();
            if (gauge != null) {
                values[i] = gauge.value();
                poolReadable = true;
            }
        }
        if (poolReadable) {
            active = asLong(values[0]);
            idle = asLong(values[1]);
            total = asLong(values[2]);
            pending = asLong(values[3]);
        }
        Long sizeBytes = databaseSizeBytes();
        return new DatabaseFacts(poolReadable || sizeBytes != null, active, idle, total, pending, sizeBytes);
    }

    private static Long asLong(Double value) {
        return value == null || Double.isNaN(value) ? null : Math.round(value);
    }

    /** 当前库的数据+索引体积；方言不支持 / 无权限 / 没装配 DataSource 时为 null。 */
    private Long databaseSizeBytes() {
        DataSource dataSource = dataSources.getIfAvailable();
        if (dataSource == null) {
            return null;
        }
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT COALESCE(SUM(data_length + index_length), 0) FROM information_schema.tables"
                             + " WHERE table_schema = DATABASE()");
             ResultSet rs = statement.executeQuery()) {
            return rs.next() ? rs.getLong(1) : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private StorageFacts storageFacts() {
        StorageCapacity capacity = storageCapacity();
        long capacityValue = capacity.totalBytes() == null ? 0L : capacity.totalBytes();
        DataSource dataSource = dataSources.getIfAvailable();
        if (dataSource == null) {
            return new StorageFacts(false, 0, 0, 0, capacityValue, capacity.source(), capacity.freeBytes(),
                    null, null, null);
        }
        long objectCount = 0;
        long imageCount = 0;
        long usedBytes = 0;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT COUNT(*), COALESCE(SUM(byte_size), 0),"
                             + " COALESCE(SUM(CASE WHEN mime_type LIKE 'image/%' THEN 1 ELSE 0 END), 0)"
                             + " FROM media_object WHERE deleted_at IS NULL");
             ResultSet rs = statement.executeQuery()) {
            if (rs.next()) {
                objectCount = rs.getLong(1);
                usedBytes = rs.getLong(2);
                imageCount = rs.getLong(3);
            }
        } catch (Exception ignored) {
            return new StorageFacts(false, 0, 0, 0, capacityValue, capacity.source(), capacity.freeBytes(),
                    null, null, null);
        }
        Long growthBytes = recentGrowthBytes();
        Double avgDailyGrowth = growthBytes == null ? null
                : Math.round((growthBytes / (double) GROWTH_WINDOW_DAYS) * 100) / 100.0;
        long total = capacityValue;
        Double usedPercent = total > 0
                ? Math.min(100.0, Math.round((usedBytes / (double) total) * 1000) / 10.0) : null;
        Double projectedDaysToFull = null;
        if (total > 0 && avgDailyGrowth != null && avgDailyGrowth > 0) {
            // 优先用存储侧真剩余（MinIO 卷已被别的数据占掉的部分也算进去了），拿不到才回退总容量-媒体表字节
            double remaining = capacity.freeBytes() != null
                    ? Math.max(0, capacity.freeBytes()) : Math.max(0, total - usedBytes);
            projectedDaysToFull = Math.round((remaining / avgDailyGrowth) * 10) / 10.0;
        }
        return new StorageFacts(true, objectCount, imageCount, usedBytes, total, capacity.source(),
                capacity.freeBytes(), usedPercent, avgDailyGrowth, projectedDaysToFull);
    }

    /**
     * 容量分母：显式配置优先，其次自动探测 MinIO 卷。
     *
     * <p>两种来源在页面上必须可区分——云 OSS 套餐容量是买来的配额，MinIO 卷容量是宿主机磁盘的上限，
     * 把后者当套餐配额会让人误判成本。都拿不到时返回 {@code (null, null, null)}，页面显示"容量未接入"。
     */
    private StorageCapacity storageCapacity() {
        if (capacityBytes > 0) {
            return new StorageCapacity(capacityBytes, null, "CONFIG");
        }
        StorageCapacity cached = capacityCache;
        if (cached != null && System.currentTimeMillis() - capacityCachedAt < STORAGE_CAPACITY_CACHE_MILLIS) {
            return cached;
        }
        StorageCapacity probed = probeCapacity();
        capacityCache = probed;
        capacityCachedAt = System.currentTimeMillis();
        return probed;
    }

    private StorageCapacity probeCapacity() {
        String url = prometheusUrl == null ? "" : prometheusUrl.trim();
        if (url.isBlank()) {
            return new StorageCapacity(null, null, null);
        }
        String base = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        try {
            Double total = queryScalar(base, STORAGE_CAPACITY_QUERY);
            if (total == null || total <= 0) {
                return new StorageCapacity(null, null, null);
            }
            Long free = asLong(queryScalar(base, STORAGE_FREE_QUERY));
            return new StorageCapacity(asLong(total), free, "MINIO");
        } catch (Exception ignored) {
            // 探测失败就是没探测到：不抛、不拿 0 冒充，页面回落到"容量未接入"
            return new StorageCapacity(null, null, null);
        }
    }

    /** 近 7 天新增对象字节合计；查询失败时 null（不是 0——0 会让"还剩几天"除以零）。 */
    private Long recentGrowthBytes() {
        DataSource dataSource = dataSources.getIfAvailable();
        if (dataSource == null) {
            return null;
        }
        LocalDateTime since = LocalDateTime.ofInstant(
                Instant.now().minusSeconds(GROWTH_WINDOW_DAYS * 24 * 3600), ZoneOffset.UTC);
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT COALESCE(SUM(byte_size), 0) FROM media_object"
                             + " WHERE created_at >= ? AND deleted_at IS NULL")) {
            statement.setObject(1, since);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? rs.getLong(1) : null;
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * 集群视角（Prometheus 查询）：探针存活数、节点 CPU / 内存使用率。
     *
     * <p>这一格回答的是"整条链路里还有多少探针活着"，与进程内的 {@link #serverFacts()} 不是同一件事：
     * 进程说"我这台还行"，集群说"别的副本/节点是不是也还行"。没配 {@code PROMETHEUS_URL} 就下发
     * {@code available=false} 并带原因，不拿 0 冒充"集群健康"。
     */
    private ClusterFacts clusterFacts() {
        if (prometheusUrl == null || prometheusUrl.isBlank()) {
            return new ClusterFacts(false, null, null, null, null, "PROMETHEUS_URL 未配置");
        }
        long cachedAt = clusterCachedAt;
        ClusterFacts cached = clusterCache;
        if (cached != null && System.currentTimeMillis() - cachedAt < CLUSTER_CACHE_MILLIS) {
            return cached;
        }
        ClusterFacts fresh = queryCluster(prometheusUrl.trim());
        clusterCache = fresh;
        clusterCachedAt = System.currentTimeMillis();
        return fresh;
    }

    private ClusterFacts queryCluster(String baseUrl) {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        try {
            Double cpu = queryScalar(base, CLUSTER_CPU_QUERY);
            Double memory = queryScalar(base, CLUSTER_MEM_QUERY);
            Double up = queryScalar(base, "sum(up)");
            Double total = queryScalar(base, "count(up)");
            if (cpu == null && memory == null && up == null) {
                return new ClusterFacts(false, null, null, null, null, "Prometheus 未返回读数（可能未采集 node_exporter/up 指标）");
            }
            return new ClusterFacts(true, asLong(up), asLong(total), round1(cpu), round1(memory), null);
        } catch (Exception e) {
            return new ClusterFacts(false, null, null, null, null,
                    "Prometheus 查询失败：" + e.getClass().getSimpleName());
        }
    }

    /** 取 Prometheus {@code /api/v1/query} 的首个即时值；空结果/非有限数返回 null。 */
    private Double queryScalar(String base, String expression) throws Exception {
        String url = base + "/api/v1/query?query=" + URLEncoder.encode(expression, StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(PROMETHEUS_TIMEOUT).GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("HTTP " + response.statusCode());
        }
        JsonNode root = json.readTree(response.body());
        if (!"success".equals(root.path("status").asText())) {
            throw new IllegalStateException("status=" + root.path("status").asText());
        }
        JsonNode result = root.path("data").path("result");
        if (!result.isArray() || result.size() == 0) {
            return null;
        }
        JsonNode value = result.get(0).path("value");
        if (!value.isArray() || value.size() < 2) {
            return null;
        }
        double parsed = Double.parseDouble(value.get(1).asText());
        return Double.isFinite(parsed) ? parsed : null;
    }

    private static Double round1(Double value) {
        return value == null ? null : Math.round(value * 10) / 10.0;
    }

    /** 探针原始事实；控制器负责把它们映射成契约视图（保持"控制器只摆形状、不读库"的分界）。 */
    public record Facts(Instant generatedAt, ServerFacts server, DatabaseFacts database, StorageFacts storage,
                        ClusterFacts cluster) {
    }

    public record ServerFacts(boolean available, long uptimeSeconds, int cpuCores, Double loadAverage1m,
                              Double processCpuPercent, long heapUsedBytes, long heapMaxBytes,
                              long threadCount) {
    }

    public record DatabaseFacts(boolean available, Long activeConnections, Long idleConnections,
                                Long totalConnections, Long pendingRequests, Long sizeBytes) {
    }

    public record StorageFacts(boolean available, long objectCount, long imageCount, long usedBytes,
                               long capacityBytes, String capacitySource, Long freeBytes, Double usedPercent,
                               Double avgDailyGrowthBytes, Double projectedDaysToFull) {
    }

    /** 容量探测结果；{@code source} 为 {@code CONFIG}/{@code MINIO}/null（未接入）。 */
    private record StorageCapacity(Long totalBytes, Long freeBytes, String source) {
    }

    public record ClusterFacts(boolean available, Long targetsUp, Long targetsTotal, Double cpuPercent,
                               Double memoryPercent, String detail) {
    }
}
