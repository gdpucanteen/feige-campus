package com.feige.v2.contracts.access;

/** 学校级内容访问策略开关（主执行文档 §5.2）。 */
public enum SchoolAccessPolicyMode {

    /** 未开启学生认证：认证用户内容对全校可见。 */
    OFF,
    /** 只有已认证学生可以读取认证用户发布的内容，不区分学校。 */
    VERIFIED_ONLY,
    /** 只有与作者同校且已认证的学生可以读取。 */
    VERIFIED_SAME_SCHOOL;

    /** 仅适用于普通读者读取已认证作者的 PUBLIC 帖，其他对象约束由内容域另行验证。 */
    public boolean allowsVerifiedAuthorRead(boolean viewerVerified,boolean sameSchool) {
        return this == OFF || viewerVerified && (this == VERIFIED_ONLY || sameSchool);
    }

    public boolean enabled() {
        return this != OFF;
    }

    public static SchoolAccessPolicyMode fromStorage(String raw) {
        if (raw == null || raw.isBlank()) {
            return OFF;
        }
        return valueOf(raw.trim().toUpperCase());
    }
}
