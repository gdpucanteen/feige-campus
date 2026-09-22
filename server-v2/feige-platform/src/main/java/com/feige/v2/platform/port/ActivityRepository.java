package com.feige.v2.platform.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.Activity;

/** {@code activity} 仓储端口（V7，TENANT_OWNED）。管理端建单用；报名/签到事实归 signup 用例所有。 */
public interface ActivityRepository {

    boolean insert(Activity activity);

    Optional<Activity> findById(PublicId id);

    /** 活动容量与报名事实的联查入口留给 signup 用例（本期未装配），这里只有聚合自身的 CRUD 前置。 */
    long countSignedUp(PublicId activityId);
}
