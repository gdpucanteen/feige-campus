package com.feige.v2.infrastructure.storage;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.feige.v2.infrastructure.http.HttpTransport;
import com.feige.v2.infrastructure.http.ResilientHttp;
import com.feige.v2.infrastructure.observability.AdapterMetrics;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.BlobStorageGateway;

/**
 * {@link BlobStorageGateway} 的 S3 兼容实现（AWS Signature V4 手写，MinIO/AWS/多数
 * S3 兼容端点通用；V2 约定不引入厂商 SDK，JDK HttpClient + 本类签名器）。
 *
 * <p>端口语义的落点：
 * <ul>
 *   <li><b>put 是内容寻址的一次性写入</b>：带 {@code If-None-Match: *} 条件头，对象已存在时
 *       端点回 412/409 → {@link StorageConflictException}——"永不覆盖"由存储端原子保证，
 *       不靠先 HEAD 后 PUT 的竞态窗口；</li>
 *   <li><b>readPrefix 用 Range 请求</b>：只取前 N 字节做魔数复校，绝不把整文件读进应用内存；
 *       端点忽略 Range 返回 200 全量时按前缀截断；</li>
 *   <li><b>sign 是带过期与 ACL 版本的预签名 GET</b>：{@code aclVersion} 进入签名
 *       （{@code aclv} 查询参数参与 canonical request），版本推进后旧签名在签发侧立即失效；
 *       对象被物理删除后端点直接 404，签名 URL 上不存在永久公读；</li>
 *   <li>所有请求经 {@link ResilientHttp}：连接/读超时、有限重试 + 指数退避、熔断、指标。</li>
 * </ul>
 */
public final class S3BlobStorageAdapter implements BlobStorageGateway {

    private static final DateTimeFormatter AMZ_DATE =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE_STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final Set<Integer> RETRY_STATUSES = Set.of(429, 500, 502, 503, 504);
    private static final String ALGORITHM = "AWS4-HMAC-SHA256";

    private final ResilientHttp http;
    private final String schemeHost;
    private final String region;
    private final String bucket;
    private final String accessKey;
    private final String secretKey;
    private final Duration connectTimeout;
    private final Duration readTimeout;
    private final TimeProvider time;

    public S3BlobStorageAdapter(HttpTransport transport, String endpoint, String region, String bucket,
                                String accessKey, String secretKey, Duration connectTimeout, Duration readTimeout,
                                TimeProvider time, AdapterMetrics metrics) {
        this.http = new ResilientHttp(Objects.requireNonNull(transport, "transport"), "s3",
                metrics == null ? AdapterMetrics.noop() : metrics);
        String trimmed = Objects.requireNonNull(endpoint, "endpoint").trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if (!trimmed.startsWith("http")) {
            throw new IllegalArgumentException("对象存储 endpoint 必须带 scheme: " + endpoint);
        }
        this.schemeHost = trimmed;
        this.region = Objects.requireNonNull(region, "region").trim();
        this.bucket = Objects.requireNonNull(bucket, "bucket").trim();
        this.accessKey = Objects.requireNonNull(accessKey, "accessKey").trim();
        this.secretKey = Objects.requireNonNull(secretKey, "secretKey").trim();
        this.connectTimeout = Objects.requireNonNull(connectTimeout, "connectTimeout");
        this.readTimeout = Objects.requireNonNull(readTimeout, "readTimeout");
        this.time = Objects.requireNonNull(time, "time");
    }

    // ---------------------------------------------------------------- 端口实现

    @Override
    public void put(String objectKey, byte[] payload) {
        put(objectKey, payload, "application/octet-stream");
    }

    void put(String objectKey, byte[] payload, String contentType) {
        Objects.requireNonNull(payload, "payload");
        S3Request request = signedRequest("PUT", objectKey, null,
                Map.of("if-none-match", "*",
                        "content-type", contentType,
                        "x-amz-content-sha256", hex(sha256(payload))),
                payload);
        HttpTransport.Response response = http.call("s3-put", request.transportRequest(), retryPolicy());
        if (response.status() == 200) {
            return;
        }
        if (response.status() == 412 || response.status() == 409) {
            throw new StorageConflictException("对象已存在（内容寻址不允许覆盖）: " + objectKey);
        }
        throw new IllegalStateException("对象写入失败 HTTP " + response.status() + ": " + objectKey);
    }

    @Override
    public byte[] readPrefix(String objectKey, int maxBytes) {
        if (maxBytes < 1) {
            throw new IllegalArgumentException("readPrefix 的 maxBytes 必须 >= 1");
        }
        S3Request request = signedRequest("GET", objectKey,
                Map.of("range", "bytes=0-" + (maxBytes - 1)), Map.of(), null);
        HttpTransport.Response response = http.call("s3-read-prefix", request.transportRequest(), retryPolicy());
        requireStatus(response, 200, 206, objectKey, "读取");
        byte[] body = response.body();
        if (body == null) {
            return new byte[0];
        }
        // 端点忽略 Range 时回 200 全量：按前缀截断，调用方永远只拿到 maxBytes 以内
        return body.length <= maxBytes ? body : java.util.Arrays.copyOf(body, maxBytes);
    }

    @Override
    public boolean exists(String objectKey) {
        S3Request request = signedRequest("HEAD", objectKey, Map.of(), Map.of(), null);
        HttpTransport.Response response = http.call("s3-head", request.transportRequest(), retryPolicy());
        if (response.status() == 200) {
            return true;
        }
        if (response.status() == 404) {
            return false;
        }
        throw new IllegalStateException("对象存在性检查失败 HTTP " + response.status() + ": " + objectKey);
    }

    @Override
    public void delete(String objectKey) {
        S3Request request = signedRequest("DELETE", objectKey, Map.of(), Map.of(), null);
        HttpTransport.Response response = http.call("s3-delete", request.transportRequest(), retryPolicy());
        requireStatus(response, 204, 404, objectKey, "删除");
    }

    @Override
    public SignedUrl sign(String objectKey, Instant expiresAt, String aclVersion) {
        return presign("GET", objectKey, expiresAt, Map.of("aclv", Objects.requireNonNull(aclVersion, "aclVersion")));
    }

    @Override
    public Optional<MediaMetadata> stat(String objectKey) {
        S3Request request = signedRequest("HEAD", objectKey, Map.of(), Map.of(), null);
        HttpTransport.Response response = http.call("s3-stat", request.transportRequest(), retryPolicy());
        if (response.status() == 404) {
            return Optional.empty();
        }
        requireStatus(response, 200, 0, objectKey, "元数据");
        long byteSize = Long.parseLong(response.header("content-length"));
        return Optional.of(new MediaMetadata(byteSize, response.header("content-type"),
                response.header("etag")));
    }

    @Override
    public byte[] readAll(String objectKey, long maxBytes) {
        if (maxBytes < 1 || maxBytes > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("readAll maxBytes 必须在 1..Integer.MAX_VALUE 范围内");
        }
        S3Request request = signedRequest("GET", objectKey, Map.of(), Map.of(), null);
        HttpTransport.Response response = http.call("s3-read-all", request.transportRequest().withMaxResponseBytes(Math.toIntExact(maxBytes)), retryPolicy());
        requireStatus(response, 200, 0, objectKey, "读取");
        byte[] body = response.body();
        if (body == null) return new byte[0];
        if (body.length > maxBytes) {
            throw new HttpTransport.ResponseLimitExceeded();
        }
        return body;
    }

    // ---------------------------------------------------------------- 扩展：桶管理与认证材料上传位

    /**
     * 桶不存在时创建（幂等：BucketAlreadyOwnedByYou/409 视为已存在）。自建端点（MinIO 等）
     * 不会自动建桶；应用无建桶权限的环境由部署侧预建，本方法仅作兜底。
     */
    public void ensureBucket() {
        S3Request request = signedRequest("PUT", "", null, Map.of(), null);
        HttpTransport.Response response = http.call("s3-ensure-bucket", request.transportRequest(), retryPolicy());
        if (response.status() == 200 || response.status() == 409) {
            return;
        }
        throw new IllegalStateException("建桶失败 HTTP " + response.status());
    }

    /**
     * 覆写式写入。仅限<b>系统标记对象</b>（认证材料的 seal/purge 标记、可重排程的清除意图），
     * 媒体主链路绝不允许用——内容寻址的"永不覆盖"语义只对 {@link #put} 成立。
     */
    public void overwrite(String objectKey, byte[] payload) {
        Objects.requireNonNull(payload, "payload");
        S3Request request = signedRequest("PUT", objectKey, null,
                Map.of("content-type", "application/octet-stream",
                        "x-amz-content-sha256", hex(sha256(payload))),
                payload);
        HttpTransport.Response response = http.call("s3-overwrite", request.transportRequest(), retryPolicy());
        if (response.status() != 200) {
            throw new IllegalStateException("系统标记写入失败 HTTP " + response.status() + ": " + objectKey);
        }
    }

    /**
     * 预签名 PUT（一次性上传位）。只被 {@code S3VerificationEvidenceAdapter} 使用，
     * 不进平台端口——媒体主链路的内容寻址写入必须走 {@link #put} 的服务端直写。
     */
    public SignedUrl signPut(String objectKey, Instant expiresAt) {
        return presign("PUT", objectKey, expiresAt, Map.of());
    }

    // ---------------------------------------------------------------- SigV4

    private SignedUrl presign(String method, String objectKey, Instant expiresAt, Map<String, String> extraQuery) {
        Instant now = time.now();
        long expiresSeconds = Duration.between(now, Objects.requireNonNull(expiresAt, "expiresAt")).getSeconds();
        if (expiresSeconds < 1) {
            throw new IllegalArgumentException("签名有效期必须为正: " + expiresAt);
        }
        String scope = DATE_STAMP.format(now) + "/" + region + "/s3/aws4_request";
        String canonicalUri = canonicalUri(objectKey);
        String host = host();
        List<String[]> query = new ArrayList<>(List.of(
                new String[]{"X-Amz-Algorithm", ALGORITHM},
                new String[]{"X-Amz-Credential", accessKey + "/" + scope},
                new String[]{"X-Amz-Date", AMZ_DATE.format(now)},
                new String[]{"X-Amz-Expires", Long.toString(expiresSeconds)},
                new String[]{"X-Amz-SignedHeaders", "host"}));
        query.addAll(extraQuery.entrySet().stream()
                .map(entry -> new String[]{entry.getKey(), entry.getValue()})
                .toList());
        String canonicalQuery = canonicalQuery(query);
        String canonicalRequest = String.join("\n", method, canonicalUri, canonicalQuery,
                "host:" + host, "", "host", "UNSIGNED-PAYLOAD");
        String signature = calculateSignature(canonicalRequest, now, scope);
        return new SignedUrl(schemeHost + canonicalUri + "?" + canonicalQuery + "&X-Amz-Signature=" + signature,
                expiresAt, extraQuery.getOrDefault("aclv", ""), signature);
    }

    private S3Request signedRequest(String method, String objectKey, Map<String, String> extraHeaders,
                                    Map<String, String> baseHeaders, byte[] payload) {
        Instant now = time.now();
        String amzDate = AMZ_DATE.format(now);
        String scope = DATE_STAMP.format(now) + "/" + region + "/s3/aws4_request";
        Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        headers.put("host", host());
        headers.put("x-amz-date", amzDate);
        // 所有方法都带 x-amz-content-sha256 且与 canonical request 的 payload hash 一致：
        // MinIO 对 v4 签名请求校验这一点，GET/HEAD/DELETE 用空载荷哈希（e3b0c442…）
        String payloadHash = hex(sha256(payload == null ? new byte[0] : payload));
        headers.put("x-amz-content-sha256", payloadHash);
        headers.putAll(baseHeaders);
        headers.putAll(extraHeaders == null ? Map.<String, String>of() : extraHeaders);
        List<String> signedNames = headers.keySet().stream()
                .map(name -> name.toLowerCase(Locale.ROOT)).distinct().sorted().toList();
        StringBuilder canonicalHeaders = new StringBuilder();
        for (String name : signedNames) {
            canonicalHeaders.append(name).append(':').append(headers.get(originalKey(headers, name)).trim())
                    .append('\n');
        }
        String canonicalRequest = String.join("\n", method, canonicalUri(objectKey), "",
                canonicalHeaders.toString(), String.join(";", signedNames), payloadHash);
        String signature = calculateSignature(canonicalRequest, now, scope);
        StringBuilder authorization = new StringBuilder(ALGORITHM).append(" Credential=").append(accessKey)
                .append('/').append(scope).append(", SignedHeaders=").append(String.join(";", signedNames))
                .append(", Signature=").append(signature);
        headers.put("Authorization", authorization.toString());
        return new S3Request(new HttpTransport.Request(method, schemeHost + canonicalUri(objectKey),
                lowerCaseKeys(headers), payload, connectTimeout, readTimeout), objectKey);
    }

    private static String originalKey(Map<String, String> headers, String lowerName) {
        for (String name : headers.keySet()) {
            if (name.toLowerCase(Locale.ROOT).equals(lowerName)) {
                return name;
            }
        }
        return lowerName;
    }

    private static Map<String, String> lowerCaseKeys(Map<String, String> headers) {
        Map<String, String> mapped = new TreeMap<>();
        headers.forEach((name, value) -> mapped.put(name.toLowerCase(Locale.ROOT), value));
        return mapped;
    }

    private String calculateSignature(String canonicalRequest, Instant now, String scope) {
        byte[] dateKey = hmac(("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8), DATE_STAMP.format(now));
        byte[] dateRegionKey = hmac(dateKey, region);
        byte[] dateRegionServiceKey = hmac(dateRegionKey, "s3");
        byte[] signingKey = hmac(dateRegionServiceKey, "aws4_request");
        String stringToSign = String.join("\n", ALGORITHM, AMZ_DATE.format(now), scope,
                hex(sha256(canonicalRequest.getBytes(StandardCharsets.UTF_8))));
        return hex(hmac(signingKey, stringToSign));
    }

    private static byte[] hmac(byte[] key, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException | java.security.InvalidKeyException ex) {
            throw new IllegalStateException("SigV4 签名计算失败", ex);
        }
    }

    private static byte[] sha256(byte[] payload) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(payload);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte entry : bytes) {
            builder.append(Character.forDigit((entry >> 4) & 0xF, 16)).append(Character.forDigit(entry & 0xF, 16));
        }
        return builder.toString();
    }

    /** path-style URI（MinIO 与自建端点默认形态）；key 按 '/' 分段做 RFC3986 编码，空段跳过（桶根 = /{bucket}）。 */
    private String canonicalUri(String objectKey) {
        StringBuilder uri = new StringBuilder("/").append(bucket);
        for (String segment : Objects.requireNonNull(objectKey, "objectKey").split("/")) {
            if (segment.isEmpty()) {
                continue;
            }
            uri.append('/').append(uriEncode(segment));
        }
        return uri.toString();
    }

    private static String canonicalQuery(List<String[]> query) {
        List<String[]> encoded = new ArrayList<>(query.size());
        for (String[] entry : query) {
            encoded.add(new String[]{uriEncode(entry[0]), uriEncode(entry[1])});
        }
        encoded.sort(Comparator.comparing((String[] entry) -> entry[0]).thenComparing(entry -> entry[1]));
        StringBuilder builder = new StringBuilder();
        for (String[] entry : encoded) {
            if (builder.length() > 0) {
                builder.append('&');
            }
            builder.append(entry[0]).append('=').append(entry[1]);
        }
        return builder.toString();
    }

    private static String uriEncode(String value) {
        StringBuilder builder = new StringBuilder(value.length());
        for (byte entry : value.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (entry & 0xFF);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '.' || c == '_' || c == '~') {
                builder.append(c);
            } else {
                builder.append('%').append(String.format("%02X", (int) c));
            }
        }
        return builder.toString();
    }

    private String host() {
        String authority = schemeHost.replaceFirst("^https?://", "");
        return authority;
    }

    private static void requireStatus(HttpTransport.Response response, int okStatus, int altStatus,
                                      String objectKey, String operation) {
        if (response.status() != okStatus && (altStatus == 0 || response.status() != altStatus)) {
            throw new IllegalStateException("对象" + operation + "失败 HTTP " + response.status() + ": " + objectKey);
        }
    }

    private static ResilientHttp.ErrorPolicy retryPolicy() {
        return new ResilientHttp.ErrorPolicy() {
            @Override public Set<Integer> retryStatuses() {
                return RETRY_STATUSES;
            }

            @Override public RuntimeException translate(HttpTransport.Response response) {
                return null;
            }
        };
    }

    /** 带签名的传输请求与原始 key（错误消息用）。 */
    private record S3Request(HttpTransport.Request transportRequest, String objectKey) {
    }
}
