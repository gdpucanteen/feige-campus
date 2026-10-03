package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * 论坛设置存储端口（论坛执行计划 B5）：单行 {@code forum_setting}（GLOBAL）。
 * JSON 编解码是基础设施细节，端口只搬运"键→值"的合并视图与乐观锁版本。
 */
public interface ForumSettingStore {

    Optional<StoredSettings> load();

    /** @return 新版本号；0 行受影响 = 乐观锁冲突（并发方已先行保存） */
    long casUpdate(Map<String, Object> values, long expectedVersion, String reason, String updatedBy, Instant at);

    record StoredSettings(Map<String, Object> values, long version, Instant updatedAt) {
        public StoredSettings {
            values = Map.copyOf(values);
        }
    }
}
