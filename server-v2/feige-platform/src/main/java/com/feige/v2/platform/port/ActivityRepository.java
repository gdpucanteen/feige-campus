package com.feige.v2.platform.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.Activity;

/**
 * {@code activity} 仓储端口（V7，TENANT_OWNED）。管理端建单用；报名/签到事实归 signup 用例所有。
 */
public interface ActivityRepository {

    boolean insert(Activity activity);

    Optional<Activity> findById(PublicId id);

    /**
     * 编辑活动文案三格（V158）：按 {@code version} 乐观锁只写 title/body_ciphertext/location 与
     * {@code version+1}；返回 false 表示版本已过期（0 行受影响）。
     */
    boolean updateCopy(Activity activity, long expectedVersion);

    /**
     * 只写 {@code state} 与 {@code version}（取消活动用，V159）；按版本乐观锁，返回 false = 已被并发改过。
     */
    boolean updateState(Activity activity, long expectedVersion);

    /**
     * 用户侧活动列表：租户内、排除 DRAFT/CANCELLED 的可见状态集合
     * （OPEN/FULL/CLOSED/SETTLED——报名中、已满员、已结束、已结算都对校内可见）。
     * 按 ID 升序游标翻页（UUIDv7 即创建序），与全域游标分页同口径。
     */
    CursorPage<Activity> listVisible(long tenantId, PublicId cursor, int limit);

    /** 活动容量与报名事实的联查入口留给 signup 用例（本期未装配），这里只有聚合自身的 CRUD 前置。 */
    long countSignedUp(PublicId activityId);

    /**
     * 批量把"报名已截止"的活动从 OPEN/FULL 落到 CLOSED（V94 起报名链路装配后由清扫器调用）。
     *
     * <p>为什么要有它：活动状态此前恒为 OPEN，于是过期的活动在客户端一直显示"报名中"。
     * 光在报名入口拦"已截止"只解决了写侧，读侧（列表/详情）看到的仍是 OPEN——这就是
     * "过期仍显示报名中"这个现象的真正来源。状态必须由时间事实自己推进。
     *
     * @return 本次真正改了状态的行数（多副本并发跑由 SQL 的 {@code state IN ('OPEN','FULL')}
     *         谓词裁决，后到的副本改不到同一行，返回 0 属正常）
     */
    int closeExpired(java.time.Instant now, int limit);
}
