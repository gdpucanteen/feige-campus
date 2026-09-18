package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.Optional;

/**
 * 对象存储端口（OSS/S3 实现在 infrastructure）。
 *
 * <p>平台侧只拿到两样东西：字节的有限前缀（用于魔数复校）与带签名的临时 URL。
 * 永久公读 URL 不允许存在 —— 签名必须带过期时间与 ACL 版本，媒体被删除或转隔离后旧签名立即失效。
 */
public interface BlobStorageGateway {

    /** 写入对象。实现必须拒绝覆盖已存在的 key（内容寻址），冲突时抛 {@code StorageConflictException}。 */
    void put(String objectKey, byte[] payload);

    /**
     * 只读回对象前 {@code maxBytes} 字节，用于服务端魔数复校与缩略图判定。
     * 不得用于把整文件读进应用内存。
     */
    byte[] readPrefix(String objectKey, int maxBytes);

    boolean exists(String objectKey);

    /** 物理删除。调用方必须先确认已过回收期，否则违反回收语义。 */
    void delete(String objectKey);

    /**
     * 生成带签名与过期时间的读取 URL。
     *
     * @param aclVersion ACL 版本；媒体状态（审核结论/隔离位/删除）变化时必须改变，使旧签名失效
     */
    SignedUrl sign(String objectKey, Instant expiresAt, String aclVersion);

    Optional<MediaMetadata> stat(String objectKey);

    /** 签名读取凭据。 */
    record SignedUrl(String url, Instant expiresAt, String aclVersion, String signature) {
        public boolean expiredAt(Instant now) {
            return !now.isBefore(expiresAt);
        }
    }

    record MediaMetadata(long byteSize, String contentType, String etag) {
    }

    /** key 冲突（内容寻址不允许覆盖）。 */
    class StorageConflictException extends RuntimeException {
        public StorageConflictException(String message) {
            super(message);
        }
    }
}
