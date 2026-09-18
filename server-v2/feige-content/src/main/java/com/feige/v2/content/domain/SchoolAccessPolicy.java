package com.feige.v2.content.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;

/**
 * 学校级内容访问策略。
 *
 * <p>{@code policyVersion} 由策略写入方递增，是缓存 key 的组成部分：版本递增即可整体失效，
 * 不需要枚举历史 key（Redis 无法按前缀安全批量删除）。
 */
public record SchoolAccessPolicy(long tenantId, SchoolAccessPolicyMode mode, long policyVersion,
                                 Instant updatedAt) {

    public SchoolAccessPolicy {
        Objects.requireNonNull(mode, "mode");
        if (tenantId < 0) {
            throw new IllegalArgumentException("策略租户 ID 非法: " + tenantId);
        }
        if (policyVersion < 0) {
            throw new IllegalArgumentException("策略版本必须 >= 0");
        }
    }

    /** 未配置策略的学校一律按 OFF 处理，避免"缺配置即拒绝"导致全站白屏。 */
    public static SchoolAccessPolicy off(long tenantId, Instant updatedAt) {
        return new SchoolAccessPolicy(tenantId, SchoolAccessPolicyMode.OFF, 0L, Objects.requireNonNull(updatedAt, "updatedAt"));
    }

    public boolean enabled() {
        return mode.enabled();
    }

    public boolean sameVersionAs(long version) {
        return policyVersion == version;
    }

    public SchoolAccessPolicy nextVersion(Instant at) {
        return new SchoolAccessPolicy(tenantId, mode, policyVersion + 1, at);
    }
}
