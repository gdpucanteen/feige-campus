package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Optional;

/**
 * 底部导航配置存储端口（V107 {@code nav_config}，GLOBAL 单行）。
 *
 * <p>JSON 编解码是基础设施细节，端口只搬运"配置体 + 乐观锁版本 + 最近变更事实"。
 * 与 {@link ForumSettingStore} 同一范式：0 行区分"首次保存"与"并发冲突"由实现裁决。
 */
public interface NavConfigStore {

    Optional<StoredConfig> load();

    /**
     * @return 新版本号；0 行受影响 = 乐观锁冲突（并发方已先行保存）
     */
    long casUpdate(NavConfigService.NavConfig config, long expectedVersion,
                   String reason, String updatedBy, Instant at);

    record StoredConfig(NavConfigService.NavConfig config, long version, Instant updatedAt) {
        public StoredConfig {
            config = NavConfigService.NavConfig.copyOf(config);
        }
    }
}
