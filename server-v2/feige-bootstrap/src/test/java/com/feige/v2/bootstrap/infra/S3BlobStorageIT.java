package com.feige.v2.bootstrap.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import com.feige.v2.identity.domain.VerificationType;
import com.feige.v2.identity.port.VerificationEvidencePort;
import com.feige.v2.infrastructure.http.JdkHttpTransport;
import com.feige.v2.infrastructure.storage.S3BlobStorageAdapter;
import com.feige.v2.infrastructure.storage.S3VerificationEvidenceAdapter;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.BlobStorageGateway;

/**
 * {@link S3BlobStorageAdapter} 在<b>真 MinIO</b>（S3 兼容端点）上的端到端：这是对
 * 手写 SigV4 的真裁决——签名错一个字节，端点直接 403，假传输单测判不出来。
 * 覆盖：条件写（内容寻址不覆盖）、Range 前缀读、HEAD 元数据、删除、预签名 GET/PUT、
 * 以及认证材料端口的 stage→seal→signForRead 顺序与 purge 语义。
 */
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("真 MinIO：S3 SigV4 端到端 + 认证材料存储")
class S3BlobStorageIT {

    private final GenericContainer<?> minio = new GenericContainer<>(
            DockerImageName.parse("minio/minio:latest"))
            .withCommand("server /data")
            .withExposedPorts(9000)
            .waitingFor(Wait.forHttp("/minio/health/live").forStatusCode(200)
                    .withStartupTimeout(Duration.ofMinutes(2)));

    private S3BlobStorageAdapter storage;
    private S3VerificationEvidenceAdapter evidence;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    @BeforeAll
    void start() {
        minio.start();
        String endpoint = "http://" + minio.getHost() + ":" + minio.getMappedPort(9000);
        storage = new S3BlobStorageAdapter(new JdkHttpTransport(Duration.ofSeconds(2), false),
                endpoint, "us-east-1", "feige-it-bucket", "minioadmin", "minioadmin",
                Duration.ofSeconds(2), Duration.ofSeconds(10), TimeProvider.system(), null);
        storage.ensureBucket();
        evidence = new S3VerificationEvidenceAdapter(storage);
    }

    @AfterAll
    void stop() {
        minio.stop();
    }

    private int statusOf(String url, String method, byte[] body) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url));
        if ("PUT".equals(method)) {
            builder.PUT(HttpRequest.BodyPublishers.ofByteArray(body));
        } else {
            builder.GET();
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray()).statusCode();
    }

    @Test
    @DisplayName("put/exists/readPrefix/stat/delete：S3 全形状（含内容寻址冲突）")
    void objectLifecycleOnRealMinio() {
        String key = "it/media/" + PublicId.random().value() + ".bin";
        byte[] payload = "0123456789abcdef".getBytes(StandardCharsets.UTF_8);
        storage.put(key, payload);
        assertThat(storage.exists(key)).isTrue();
        // 内容寻址：同 key 二次写入被端点拒绝，而不是静默覆盖
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> storage.put(key, new byte[1]))
                .isInstanceOf(BlobStorageGateway.StorageConflictException.class);
        // Range 前缀读
        assertThat(new String(storage.readPrefix(key, 4), StandardCharsets.UTF_8)).isEqualTo("0123");
        // 元数据
        assertThat(storage.stat(key)).isPresent();
        assertThat(storage.stat(key).get().byteSize()).isEqualTo(payload.length);
        // 物理删除 → 不存在
        storage.delete(key);
        assertThat(storage.exists(key)).isFalse();
    }

    @Test
    @DisplayName("预签名 GET：aclv 参与签名、URL 可直接取回原字节")
    void presignedGetRoundTripsBytes() throws Exception {
        String key = "it/media/" + PublicId.random().value() + ".txt";
        byte[] payload = "签名字节回读验证".getBytes(StandardCharsets.UTF_8);
        storage.put(key, payload);

        var signedUrl = storage.sign(key, Instant.now().plus(Duration.ofMinutes(2)), "acl-1");
        HttpResponse<byte[]> response = http.send(
                HttpRequest.newBuilder(URI.create(signedUrl.url())).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(new String(response.body(), StandardCharsets.UTF_8))
                .isEqualTo(new String(payload, StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("认证材料：stage 上传位可直传；未封存拒绝读取；seal 后签名可读；purge 后拒绝")
    void evidenceLifecycleOnRealStorage() throws Exception {
        PublicId actor = PublicId.random();
        // 1) stage：一次性上传位，直传字节（预签名 PUT）
        VerificationEvidencePort.StagedEvidence staged =
                evidence.stage(actor, 3L, VerificationType.STUDENT_CARD, Instant.now(), Duration.ofMinutes(5));
        assertThat(staged.uploadUrl()).doesNotContain("***");
        assertThat(statusOf(staged.uploadUrl(), "PUT", "学籍材料字节流".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo(200);
        // 2) 未封存：读取被拒绝
        assertThat(catchThrowableOfType(
                () -> evidence.signForRead(staged.evidenceRef(), Instant.now(), Duration.ofMinutes(1)),
                V2Exception.class)).isNotNull();
        // 3) seal 后：签名 URL 取回原字节
        evidence.seal(staged.evidenceRef(), PublicId.random(), Instant.now());
        VerificationEvidencePort.SignedEvidenceUrl signed =
                evidence.signForRead(staged.evidenceRef(), Instant.now(), Duration.ofMinutes(1));
        HttpResponse<byte[]> response = http.send(
                HttpRequest.newBuilder(URI.create(signed.url())).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(new String(response.body(), StandardCharsets.UTF_8)).contains("学籍材料");
        // 4) 排程清除：签名立即拒绝；到期物理删除后对象不存在
        evidence.schedulePurge(staged.evidenceRef(), Instant.now().plusSeconds(3600), "IT 清理");
        assertThat(catchThrowableOfType(
                () -> evidence.signForRead(staged.evidenceRef(), Instant.now(), Duration.ofMinutes(1)),
                V2Exception.class)).isNotNull();
        evidence.purgeNow(staged.evidenceRef());
        assertThat(storage.exists(staged.evidenceRef())).isFalse();
    }
}
