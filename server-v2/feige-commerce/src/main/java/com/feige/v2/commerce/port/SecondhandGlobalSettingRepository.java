package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手闲置全局设置仓储：单行/租户、版本化（乐观锁）。
 *
 * <p>实现注意：{@code settings_json} 的序列化属于适配器细节，领域只见 record。
 * {@code save} 的 {@code expectedVersion} 语义：
 * <ul>
 *   <li>null —— 首次初始化：仅当该租户还没有任何行时成功；</li>
 *   <li>非 null —— 常规更新：库内 version 必须相等，否则并发冲突（返回 empty，调用方转 409）。</li>
 * </ul>
 * 成功时返回更新后的最新行（version 已递增）。
 */
public interface SecondhandGlobalSettingRepository {

    Optional<Saved> find(long tenantId);

    /** 通知发送事务持共享锁重读规则，避免配置已经提交停用后仍发旧提醒。 */
    default Optional<Saved> findForShare(long tenantId) {
        return find(tenantId);
    }

    default List<Long> findSaleReminderTenantsAfter(long afterTenantId, int limit) {
        return List.of();
    }

    Optional<Saved> save(long tenantId, SecondhandGlobalSettings settings, PublicId updatedBy,
                         Integer expectedVersion, Instant at);

    /** @param version 配置版本，从 1 起；从未配置的租户读不到行 */
    record Saved(long version, SecondhandGlobalSettings settings, PublicId updatedBy, Instant updatedAt) {

        public Saved {
            Objects.requireNonNull(settings, "settings");
            Objects.requireNonNull(updatedBy, "updatedBy");
            Objects.requireNonNull(updatedAt, "updatedAt");
        }
    }
}
