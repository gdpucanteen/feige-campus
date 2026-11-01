package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Optional;

/**
 * 平台客服联系方式存储端口（V137 {@code platform_contact_config}，GLOBAL 单行）。
 *
 * <p>端口只搬运"配置体 + 乐观锁版本 + 最近变更事实"，BINARY(16) 编解码是基础设施细节。
 * 与 {@link NavConfigStore} 同一范式：0 行区分"首次保存"与"并发冲突"由实现裁决；
 * 变更理由不经过本端口（随审计动作进 operation_audit，见 {@link AdminAuditService}）。
 */
public interface PlatformContactConfigStore {

    Optional<StoredConfig> load();

    /**
     * @return 新版本号；0 行受影响 = 乐观锁冲突（并发方已先行保存）
     */
    long casUpdate(PlatformContactConfigService.ContactConfig config, long expectedVersion,
                   String updatedBy, Instant at);

    record StoredConfig(PlatformContactConfigService.ContactConfig config, long version,
                        String updatedBy, Instant updatedAt) {
        public StoredConfig {
            config = PlatformContactConfigService.ContactConfig.copyOf(config);
        }
    }
}
