package com.feige.v2.commerce.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * 二手用户归属学校查询端口：卖家概览的租户闸事实源。
 *
 * <p>交易域只见端口不见身份模块（与 {@link StudentVerificationSnapshotPort} 同一口径）；
 * 实现侧（装配层）直读 {@code account.home_school_id}（身份事实的写入方是身份上下文，本端口只读）。
 * 存在性与归属是两个不同的事实，不能合并成一个布尔：读不到行 = 用户不存在（上层 404）；
 * 行存在但 {@code home_school_id} 为空或与查看者租户不等 = 跨校（上层 403）。
 */
public interface SecondhandSellerDirectoryPort {

    /** 用户归属事实：{@code exists=false} = 用户不存在；{@code schoolId=null} = 行存在但归属缺失。 */
    HomeSchool findHomeSchool(PublicId userId);

    /** 归属事实视图：{@code schoolId} 允许为 null（历史行的归属缺失是合法事实，由上层按 403 收口）。 */
    record HomeSchool(boolean exists, Long schoolId) {

        public static HomeSchool missing() {
            return new HomeSchool(false, null);
        }
    }
}
