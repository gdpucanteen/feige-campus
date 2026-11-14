package com.feige.v2.platform.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.ActivitySignup;

/**
 * {@code activity_signup} 仓储端口（V94，TENANT_OWNED）。
 *
 * <p><b>为什么把"占座"单独做成一个端口方法，而不是让服务层先 count 再 insert</b>：
 * 名额裁决必须是**一条单行条件 UPDATE**（{@code signed_up_count = signed_up_count + 1
 * WHERE ... AND signed_up_count < capacity}），由 InnoDB 行锁保证原子。若写成
 * "应用层 COUNT(*) 再 INSERT"，在默认隔离级别下是 TOCTOU——两个事务各自读到"还剩 1 个座位"
 * 然后都插入，名额被击穿。所以裁决权只能落在 {@link #claimSeat} 的返回值和 affected rows 上，
 * 服务层的预读只用来**生成错误消息**，不得当裁决依据。
 *
 * <p>占座计数与报名行必须在同一事务内一增一插（{@code UnitOfWork}）：任一步抛异常靠回滚把座位还回去，
 * 不要在 catch 里手写补偿（会二次扣减）。
 */
public interface ActivitySignupRepository {

    /** 一人一活动唯一行（{@code uk_activity_signup}）。 */
    Optional<ActivitySignup> find(PublicId activityId, PublicId accountId);

    Optional<ActivitySignup> findById(PublicId signupId);

    /** 首次报名落行；撞唯一键返回 false（并发重复提交）。 */
    boolean insert(ActivitySignup signup);

    /** 按 {@code version} 做 CAS 更新状态；返回 false 表示版本已被别人推进。 */
    boolean updateState(ActivitySignup signup, long expectedVersion);

    /**
     * 原子占座：{@code UPDATE activity SET signed_up_count = signed_up_count + 1
     * WHERE id = ? AND tenant_id = ? AND state IN ('OPEN','FULL')
     *   AND 报名未截止 AND 已开始前 AND (capacity = 0 OR signed_up_count < capacity)}，
     * 成功后再按事实把状态收敛成 FULL/OPEN。返回 true = 抢到座位。
     *
     * <p>返回 false 的成因（满员 / 已截止 / 状态不可报）不在这里区分——调用方重新读一次活动
     * 用真实状态生成消息，因为"猜原因"和"报原因"是两件事。
     */
    boolean claimSeat(PublicId activityId, long tenantId, java.time.Instant now);

    /** 原子释放一个座位（{@code signed_up_count > 0} 才减），随后把 FULL 收敛回 OPEN。 */
    boolean releaseSeat(PublicId activityId, long tenantId);

    /** 候补队列里最早的一位（按 id 升序 = 报名先后），用于取消后的自动递补。 */
    Optional<ActivitySignup> nextWaitlisted(PublicId activityId);

    /**
     * 锁座超时的待支付报名（V132）：{@code state = PENDING_PAYMENT AND hold_expires_at <= now}，
     * 按 id 升序取一批。清扫器逐行「CAS 置 EXPIRED + 释放座位」，不在这里做批量改状态——
     * 每个活动各减一个座位，必须逐行与报名行同一事务。
     */
    java.util.List<ActivitySignup> findExpiredHolds(java.time.Instant now, int limit);

    /** 我的报名（含已取消，让用户能看见自己取消过什么）。 */
    CursorPage<ActivitySignup> listMine(long tenantId, PublicId accountId, PublicId cursor, int limit);

    /** 某活动的报名名单（管理端核验签到用），按报名先后排序。 */
    CursorPage<ActivitySignup> listOfActivity(long tenantId, PublicId activityId, PublicId cursor, int limit);

    /**
     * 封账快照（V161）：按状态聚合某活动的报名行数。
     *
     * <p>结算写入口必须能回答"这场活动到底来了多少人、候补多少、取消多少、失效多少、还有几笔钱没付"。
     * 用一次 {@code GROUP BY state} 取全量计数，而不是在服务层翻页遍历名单——
     * 翻页既慢又会在并发取消时漏行；聚合读的是同一时刻的单表快照。
     */
    SignupCounts countsOf(long tenantId, PublicId activityId);

    /** 报名状态计数；{@code total()} 是全部行数（含已取消/已失效）。 */
    record SignupCounts(int signedUp, int waitlisted, int checkedIn, int cancelled, int expired,
                        int pendingPayment) {
        public int total() {
            return signedUp + waitlisted + checkedIn + cancelled + expired + pendingPayment;
        }
    }
}
