package com.feige.v2.infrastructure.storage;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link com.feige.v2.platform.port.BlobStorageGateway} 的**拒绝式**实现：当前环境没有接入
 * 对象存储时，媒体的每一条读写路径都显式失败（CAPABILITY_NOT_CONFIGURED，HTTP 503）。
 *
 * <p>为什么是 fail-closed 而不是本地盘/内存降级（主执行文档计划 11.2 硬要求）：
 * <ul>
 *   <li>媒体安全模型建立在"对象存储侧没有永久公读 URL、签名带过期与 ACL 版本"之上。
 *       本地盘/内存降级天然没有这两样，装作成功等于把隔离/回收语义整个架空；</li>
 *   <li>上传失败不可补救的错误窗口在用户侧（选课材料、失物照片），而"落了本地盘"在
 *       多副本部署下必然出现"上传成功的文件读不回来"，这是比显式 503 更深的坑。</li>
 * </ul>
 *
 * <p>接入方式：实现 OSS/S3 适配器（put 以内容寻址 key 校验不存在后写入、
 * {@code readPrefix} 只读前 N 字节、{@code sign} 生成带过期与 aclVersion 的预签名 URL、
 * key 冲突抛 {@code StorageConflictException}），在装配处用 {@code @Primary} 替换本类并删除注册；
 * 替换前本类的注册点必须打印 WARN（见 static 块），避免"看起来已启用媒体"的错觉。
 */
public final class UnconfiguredBlobStorageAdapter implements com.feige.v2.platform.port.BlobStorageGateway {

    private static final Logger log = LoggerFactory.getLogger(UnconfiguredBlobStorageAdapter.class);
    private static final String WHY = "媒体对象需要对象存储（OSS/S3）与带 ACL 版本的签名 URL；"
            + "当前环境未配置，按 fail-closed 拒绝而不是降级到本地盘，避免隔离/回收语义被架空";

    static {
        log.warn("BlobStorageGateway 使用拒绝式实现：媒体上传/读取/签名均返回 CAPABILITY_NOT_CONFIGURED。"
                + "接入对象存储后请用真实适配器替换。");
    }

    @Override
    public void put(String objectKey, byte[] payload) {
        throw refuse("put");
    }

    @Override
    public byte[] readPrefix(String objectKey, int maxBytes) {
        throw refuse("readPrefix");
    }

    @Override
    public boolean exists(String objectKey) {
        throw refuse("exists");
    }

    @Override
    public void delete(String objectKey) {
        throw refuse("delete");
    }

    @Override
    public SignedUrl sign(String objectKey, Instant expiresAt, String aclVersion) {
        throw refuse("sign");
    }

    @Override
    public Optional<MediaMetadata> stat(String objectKey) {
        throw refuse("stat");
    }

    private com.feige.v2.kernel.error.V2Exception refuse(String operation) {
        return ErrorCode.CAPABILITY_NOT_CONFIGURED.of("媒体对象存储不可用（" + operation + "）：" + WHY);
    }
}
