package com.feige.v2.platform.port;

import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.kernel.id.PublicId;

/**
 * 运营推送的目标收件人枚举端口。
 *
 * <p>三种过滤维度与 {@code admin_push_task.target_type} 一一对应：
 * <ul>
 *   <li>{@link AdminPushTask#TYPE_ALL}：全部有效账号（校级管理员在应用层把可见范围收窄到本校）；</li>
 *   <li>{@link AdminPushTask#TYPE_SCHOOLS}：按校区（学校）集合——应用层已逐校校验 viewScope；</li>
 *   <li>{@link AdminPushTask#TYPE_TIER}：按活跃度分层（user_points.total_points 划档）。</li>
 * </ul>
 * 只数有效账号（status=ACTIVE 且未删除）；账号必须有归属学校（home_school_id 非空），
 * 否则通知事实的 tenant_id 落不下来——这类账号由网关排除。
 */
public interface AdminPushTargetGateway {

    /** 活跃度分层取值域（与 GrowthLevel 档位对齐：<100 / 100..999 / >=1000）。 */
    Set<String> TIERS = Set.of("NEW", "ACTIVE", "LOYAL");

    record Recipient(PublicId accountId, long homeSchoolId) {
        public Recipient {
            Objects.requireNonNull(accountId, "accountId");
        }
    }

    /**
     * 目标过滤器。
     *
     * @param restrictTenantId 非空时把结果收窄到本校（校级管理员的"全部"=本校全部）
     * @param schoolIds        TYPE_SCHOOLS 的学校集合（应用层已校验可视范围）
     * @param tiers            TYPE_TIER 的分层集合
     */
    record Filter(String targetType, Long restrictTenantId, Set<Long> schoolIds, Set<String> tiers) {
        public Filter {
            Objects.requireNonNull(targetType, "targetType");
            schoolIds = schoolIds == null ? Set.of() : Set.copyOf(schoolIds);
            tiers = tiers == null ? Set.of() : Set.copyOf(tiers);
        }
    }

    /**
     * 游标分批读：按账号 id 升序，只取 id 严格大于 cursor 的行。
     * cursor 为 null 表示从头开始。
     */
    List<Recipient> listBatch(Filter filter, PublicId cursorAccount, int limit);

    /** 创建时估算目标数（预览用）：与 listBatch 同一套过滤口径。 */
    long estimate(Filter filter);
}
