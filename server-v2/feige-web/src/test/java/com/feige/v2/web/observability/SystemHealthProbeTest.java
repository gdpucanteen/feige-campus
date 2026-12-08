package com.feige.v2.web.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import javax.sql.DataSource;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 系统健康格的口径测试：集群读数走 Prometheus，读不到就是 {@code available=false} + 原因，
 * 不拿 0 冒充"集群健康"。存储容量未配置时不给百分比、不算写满天。
 */
class SystemHealthProbeTest {

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    private static SystemHealthProbe probe(String prometheusUrl, long capacityBytes) {
        @SuppressWarnings("unchecked")
        ObjectProvider<DataSource> dataSources = mock(ObjectProvider.class);
        // 没装配 DataSource：库/存储格如实报"不可用"，这里只关心存储容量口径与集群格
        return new SystemHealthProbe(dataSources, new SimpleMeterRegistry(), capacityBytes, prometheusUrl);
    }

    @Test
    @DisplayName("未配置 PROMETHEUS_URL：集群格 available=false 并带原因，不下发 0")
    void clusterReportsNotConfiguredWithoutUrl() {
        SystemHealthProbe.ClusterFacts cluster = probe("", 0).facts().cluster();

        assertFalse(cluster.available());
        assertNull(cluster.targetsUp());
        assertNull(cluster.targetsTotal());
        assertNull(cluster.cpuPercent());
        assertNull(cluster.memoryPercent());
        assertNotNull(cluster.detail());
        assertTrue(cluster.detail().contains("未配置"), cluster.detail());
    }

    @Test
    @DisplayName("Prometheus 有读数：探针存活数、节点 CPU/内存都按 PromQL 结果下发")
    void clusterReadsPrometheusScalars() throws IOException {
        String base = startPrometheus(Map.of(
                "node_cpu_seconds_total", "34.5",
                "node_memory_MemAvailable_bytes", "61.2",
                "sum(up)", "11",
                "count(up)", "12"));

        SystemHealthProbe.ClusterFacts cluster = probe(base, 0).facts().cluster();

        assertTrue(cluster.available());
        assertNull(cluster.detail());
        assertEquals(11L, cluster.targetsUp());
        assertEquals(12L, cluster.targetsTotal());
        assertEquals(34.5, cluster.cpuPercent());
        assertEquals(61.2, cluster.memoryPercent());
    }

    @Test
    @DisplayName("Prometheus 查询失败：available=false 且带上异常类型，页面显示未接入而不是 0")
    void clusterReportsQueryFailure() throws IOException {
        String base = startFailingPrometheus();

        SystemHealthProbe.ClusterFacts cluster = probe(base, 0).facts().cluster();

        assertFalse(cluster.available());
        assertNull(cluster.targetsUp());
        assertNotNull(cluster.detail());
        assertTrue(cluster.detail().contains("查询失败"), cluster.detail());
    }

    @Test
    @DisplayName("存储容量未配置（0）：只报已用字节，不给百分比、不算写满天数")
    void storageOmitsPercentWhenCapacityIsNotConfigured() {
        SystemHealthProbe.StorageFacts storage = probe("", 0).facts().storage();

        assertEquals(0L, storage.capacityBytes());
        assertNull(storage.capacitySource(), "没配置也没探测到时来源为空，页面写「容量未接入」");
        assertNull(storage.usedPercent());
        assertNull(storage.projectedDaysToFull());
        assertFalse(storage.available(), "没有 DataSource 时存储格必须自报不可用");
    }

    @Test
    @DisplayName("容量未配置时自动探测 MinIO 卷：capacitySource=MINIO，读不到已用也不影响分母")
    void storageProbesMinioCapacityWhenNotConfigured() throws IOException {
        long total = 1_026_108_821_504L;
        long free = 941_099_032_576L;
        String base = startPrometheus(Map.of(
                "minio_cluster_capacity_usable_total_bytes", String.valueOf(total),
                "minio_cluster_capacity_usable_free_bytes", String.valueOf(free)));

        SystemHealthProbe.StorageFacts storage = probe(base, 0).facts().storage();

        assertEquals(total, storage.capacityBytes());
        assertEquals("MINIO", storage.capacitySource());
        assertEquals(free, storage.freeBytes().longValue(), "剩余优先用存储侧真值，不被媒体表口径影响");
        assertFalse(storage.available(), "没有 DataSource 时仍自报不可用，容量不冒充健康");
    }

    @Test
    @DisplayName("显式配置容量优先于探测：capacitySource=CONFIG，探测值不覆盖人工配额")
    void storagePrefersConfiguredCapacityOverProbe() throws IOException {
        long capacity = 10L * 1024 * 1024 * 1024;
        String base = startPrometheus(Map.of(
                "minio_cluster_capacity_usable_total_bytes", "1026108821504",
                "minio_cluster_capacity_usable_free_bytes", "941099032576"));

        SystemHealthProbe.StorageFacts storage = probe(base, capacity).facts().storage();

        assertEquals(capacity, storage.capacityBytes());
        assertEquals("CONFIG", storage.capacitySource());
        assertNull(storage.freeBytes(), "人工配的是 OSS 套餐额度，与本地卷剩余不是一回事，不混填");
    }

    @Test
    @DisplayName("探测不到 MinIO 指标（Prometheus 空结果）：回落为未接入，不编容量")
    void storageFallsBackWhenProbeIsEmpty() throws IOException {
        String base = startPrometheus(Map.of("node_cpu_seconds_total", "34.5"));

        SystemHealthProbe.StorageFacts storage = probe(base, 0).facts().storage();

        assertEquals(0L, storage.capacityBytes());
        assertNull(storage.capacitySource());
        assertNull(storage.usedPercent());
        assertNull(storage.projectedDaysToFull());
    }

    @Test
    @DisplayName("容量已配置但读不到 media_object：仍自报不可用，不拿 0 当百分比")
    void storageKeepsCapacityButStaysUnavailableWithoutDatabase() {
        long capacity = 10L * 1024 * 1024 * 1024;
        SystemHealthProbe.StorageFacts storage = probe("", capacity).facts().storage();

        assertEquals(capacity, storage.capacityBytes(), "容量分母来自配置，不受库读取影响");
        assertFalse(storage.available());
        assertNull(storage.usedPercent());
        assertNull(storage.projectedDaysToFull());
    }

    /** 起一个假的 Prometheus：按 query 里命中的指标名回不同的即时值。 */
    private String startPrometheus(Map<String, String> byMetric) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/query", exchange -> {
            String raw = exchange.getRequestURI().getRawQuery();
            String query = raw == null ? "" : URLDecoder.decode(raw, StandardCharsets.UTF_8);
            String value = null;
            for (Map.Entry<String, String> entry : byMetric.entrySet()) {
                if (query.contains(entry.getKey())) {
                    value = entry.getValue();
                    break;
                }
            }
            String body = value == null
                    ? "{\"status\":\"success\",\"data\":{\"result\":[]}}"
                    : "{\"status\":\"success\",\"data\":{\"result\":[{\"value\":[1700000000,\""
                            + value + "\"]}]}}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private String startFailingPrometheus() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/query", exchange -> {
            byte[] bytes = "{\"status\":\"error\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }
}
