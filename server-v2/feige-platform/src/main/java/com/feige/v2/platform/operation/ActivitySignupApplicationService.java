package com.feige.v2.platform.operation;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.port.ActivityRepository;
import com.feige.v2.platform.port.ActivitySignupRepository;
import com.feige.v2.platform.port.OperationAuditGateway;

/**
 * 活动报名用例（V94 / CT-A1）：报名、取消、候补递补、签到、名单。
 *
 * <p><b>这个类存在的理由</b>：在 V94 之前，活动域只有"建单"和"列表"两条路，报名事实表连表都没有
 * （V7 建过、孤儿表清零时删了），于是活动状态恒为 OPEN、名额永不递减、过期仍显示"报名中"——
 * 建出来的活动是一张海报，不是一场可以报名、可以核验签到的活动。
 *
 * <p><b>两条纪律，改这个类之前先读</b>：
 * <ol>
 *   <li><b>名额裁决权只在 SQL</b>（{@link ActivitySignupRepository#claimSeat}）。本类里所有
 *       {@code activity.full()} / {@code signupOpenAt(now)} 的预读<b>只用来生成错误消息</b>，
 *       不能当裁决依据——把预读当裁决就是 TOCTOU：两个请求同时读到"还剩 1 个座位"，
 *       然后都放行，名额被击穿。真正的裁决是那条条件 UPDATE 的 affected rows。</li>
 *   <li><b>占座与报名行必须同一事务</b>。顺序是"先落报名行（WAITLISTED）→ 再占座 → 占到了提升为
 *       SIGNED_UP"，不是"先占座再落行"：后者一旦落行失败（并发重复提交撞唯一键），座位已经加过 1，
 *       只能靠手写补偿还回去，而补偿写漏一处就是永久漏座。现在任何一步抛异常都由
 *       {@link UnitOfWork} 回滚把计数一起撤销，不需要补偿代码。</li>
 * </ol>
 */
public class ActivitySignupApplicationService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final int PROMOTION_ATTEMPTS = 3;

    /**
     * 付费报名的锁座时长。与资金域 {@code MoneyPolicy} 的支付单有效期（缺省 30 分钟）对齐：
     * 座位不能先于支付单释放，否则「支付单还活着、座位已被别人买走」会造出一笔必须退款的支付。
     * 创建支付意图后，本值会被改写为支付单的真实 {@code expiresAt}。
     */
    public static final Duration PAYMENT_HOLD_TTL = Duration.ofMinutes(30);

    private final ActivityRepository activities;
    private final ActivitySignupRepository signups;
    private final OperationAuditGateway audit;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;
    private volatile com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        this.actionDecisions = Objects.requireNonNull(actionDecisions, "actionDecisions");
    }

    public ActivitySignupApplicationService(ActivityRepository activities, ActivitySignupRepository signups,
                                            OperationAuditGateway audit, UnitOfWork unitOfWork, TimeProvider time) {
        this.activities = Objects.requireNonNull(activities, "activities");
        this.signups = Objects.requireNonNull(signups, "signups");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
    }

    /**
     * 报名回执：状态可能是 SIGNED_UP（抢到座）或 WAITLISTED（满员进候补）。
     *
     * <p>{@code created = false} 表示"这次没有新建事实，返回的是已存在的报名"——
     * 报名是幂等的（目标状态就是"我报上了"），重复提交不该报错。
     */
    public record SignupReceipt(ActivitySignup signup, Activity activity, boolean created) {
    }

    /** 取消回执：{@code promoted} 非空表示这次取消把一位候补递补上了座；{@code refund} 非空=需原路退款。 */
    public record CancelReceipt(ActivitySignup cancelled, Optional<ActivitySignup> promoted, Activity activity,
                                Optional<RefundInstruction> refund) {
    }

    /**
     * 已支付报名的退款指令：由交付层在**同一事务**内发起退款（先撤销权益、再承诺退钱）。
     *
     * <p>指令不携带金额：金额必须取自支付单本体的实付额（回调强校验 paidAmount == order.amount()），
     * 不能由取消方声称——活动票价在支付后可被管理员调整，用"当前票价"当退款额，
     * 调低=用户被少退，调高=退款受理按 REFUND_EXCEEDS_PAID 拒绝、整个取消事务回滚卡死用户。
     */
    public record RefundInstruction(PublicId paymentOrderId, PublicId requestedBy) {
    }

    /**
     * 支付成功事件的通知事实。只携带已核验的支付上下文（金额/时刻），不信任事件负载里的业务声明。
     */
    public record PaymentSucceededNotice(long tenantId, PublicId signupId, PublicId paymentId, Money amount,
                                         Instant paidAt, String traceId) {
    }

    /**
     * 支付成功消费结论：{@code refundRequired = true} 表示这笔钱没有对应的有效锁座
     * （报名已取消/已失效），必须原路退回；本次调用<b>不改写报名状态</b>。
     */
    public record PaymentConsumption(ActivitySignup signup, boolean refundRequired, PublicId payerAccountId,
                                     Money paidAmount, String reason) {
    }

    // ------------------------------------------------------------------ 用户侧

    public SignupReceipt signup(ActiveTenant tenant, PublicId activityId) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(activityId, "activityId");
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            Activity activity = requireVisibleActivity(tenant, activityId);
            if (actionDecisions != null) actionDecisions.require(tenant, activityId, null,
                    com.feige.v2.contracts.access.BusinessAction.CAMPUS_ACTIVITY_SIGNUP);
            // 预读只为消息：真裁决在 claimSeat 的 SQL 谓词上
            require(activity.signupOpenAt(now), ErrorCode.CONFLICT,
                    "活动当前不可报名（state=" + activity.state() + "，报名截止 " + activity.signupClosesAt()
                            + "）——已截止或已结束的活动不再接受报名");
            PublicId accountId = tenant.actorId();
            Optional<ActivitySignup> existing = signups.find(activityId, accountId);
            if (existing.isPresent() && existing.get().active()) {
                // 报名是幂等的：目标状态就是"我报上了"。重复提交（弱网重试、手抖双击）
                // 返回现状而不是 409——把重试判成冲突会让用户以为没报上，然后再点一次。
                // 这里也是"取消后重新报名"与"重复提交"的分界线：CANCELLED/EXPIRED 不算 active。
                return new SignupReceipt(existing.get(), activity, false);
            }
            if (activity.fee().isPositive()) {
                return paidSignup(tenant, activity, existing, now);
            }
            ActivitySignup row = existing
                    .map(cancelled -> cancelled.revived(now))
                    .orElseGet(() -> ActivitySignup.waitlisted(PublicId.random(), tenant.tenantId(), activityId,
                            accountId, now));
            if (existing.isPresent()) {
                require(signups.updateState(row, existing.get().version()), ErrorCode.CONFLICT,
                        "报名状态已被并发修改，请重试");
            } else {
                require(signups.insert(row), ErrorCode.CONFLICT, "已报名，请勿重复提交");
            }
            if (signups.claimSeat(activityId, tenant.tenantId(), now)) {
                ActivitySignup seated = row.promoted(now);
                require(signups.updateState(seated, row.version()), ErrorCode.CONFLICT,
                        "占座成功但报名状态被并发修改，请重试（座位已由事务回滚释放）");
                row = seated;
            }
            return new SignupReceipt(row, activities.findById(activityId).orElse(activity), true);
        });
    }

    /**
     * 付费报名：先锁座、再交给交付层创建支付意图（同一外层事务）。
     *
     * <p>顺序是「占座 → 落 PENDING_PAYMENT 行」而不是免费路径的「落行 → 占座」：
     * 付费报名没有候补，占不到座就必须整单拒绝；占用失败时没有任何行落库，
     * 而占座成功后若落行失败（并发重复提交撞唯一键），外层事务回滚会把座位一并还回去。
     */
    private SignupReceipt paidSignup(ActiveTenant tenant, Activity activity, Optional<ActivitySignup> existing,
                                     Instant now) {
        require(signups.claimSeat(activity.id(), tenant.tenantId(), now), ErrorCode.CONFLICT,
                "活动名额已满或不可报名（state=" + activity.state() + "）——付费活动不支持候补，请稍后再试");
        Instant holdExpiresAt = now.plus(PAYMENT_HOLD_TTL);
        ActivitySignup row = existing
                .map(cancelled -> cancelled.reopenedForPayment(holdExpiresAt, now))
                .orElseGet(() -> ActivitySignup.pendingPayment(PublicId.random(), tenant.tenantId(),
                        activity.id(), tenant.actorId(), holdExpiresAt, now));
        if (existing.isPresent()) {
            require(signups.updateState(row, existing.get().version()), ErrorCode.CONFLICT,
                    "报名状态已被并发修改，请重试（座位已由事务回滚释放）");
        } else {
            require(signups.insert(row), ErrorCode.CONFLICT, "已报名，请勿重复提交");
        }
        return new SignupReceipt(row, activities.findById(activity.id()).orElse(activity), true);
    }

    /**
     * 绑定支付意图：把锁座截止改写成支付单的过期时刻。
     *
     * <p>幂等：同一张支付单重复绑定返回现状；换一张支付单则 409——一笔报名只能被一笔支付喂饱。
     */
    public ActivitySignup attachPayment(ActiveTenant tenant, PublicId signupId, PublicId paymentOrderId,
                                        Instant holdExpiresAt) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(signupId, "signupId");
        Objects.requireNonNull(paymentOrderId, "paymentOrderId");
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            ActivitySignup row = signups.findById(signupId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("报名记录不存在: " + signupId));
            tenant.requireSameTenant(row.tenantId());
            require(row.accountId().equals(tenant.actorId()), ErrorCode.ACCESS_DENIED,
                    "只能为自己的报名创建支付意图");
            if (paymentOrderId.equals(row.paymentOrderId())) {
                return row;
            }
            require(row.paymentOrderId() == null, ErrorCode.CONFLICT,
                    "该报名已绑定支付单 " + row.paymentOrderId() + "，不能换单");
            require(ActivitySignup.PENDING_PAYMENT.equals(row.state()), ErrorCode.CONFLICT,
                    "当前报名状态为 " + row.state() + "，不能创建支付意图");
            ActivitySignup attached = row.paymentAttached(paymentOrderId, holdExpiresAt, now);
            require(signups.updateState(attached, row.version()), ErrorCode.CONFLICT,
                    "报名状态已被并发修改，请重试");
            return attached;
        });
    }

    /**
     * 支付成功事件消费（V132）：PENDING_PAYMENT → SIGNED_UP。
     *
     * <p>座位在报名时就已锁住，这里只确认交易事实，不再抢座。若报名已取消/已失效
     * （用户在支付回调前取消、或锁座超时被清扫），<b>不改写报名状态</b>，返回
     * {@code refundRequired=true} 由交付层在同一事务里发起原路退款——钱不能停在平台账上。
     *
     * <p>幂等：同一支付单重复投递返回已确认的现状；报名绑定了另一张支付单则 409（事实冲突）。
     */
    public PaymentConsumption consumePaymentSucceeded(PaymentSucceededNotice notice) {
        Objects.requireNonNull(notice, "notice");
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            ActivitySignup row = signups.findById(notice.signupId())
                    .orElseThrow(() -> ErrorCode.VALIDATION_FAILED.of(
                            "支付成功事件指向不存在的报名: " + notice.signupId()));
            if (row.tenantId() != notice.tenantId()) {
                throw ErrorCode.TENANT_MISMATCH.of("支付事件租户与报名不一致");
            }
            if (row.paidAt() != null && notice.paymentId().equals(row.paymentOrderId())) {
                return new PaymentConsumption(row, false, row.accountId(), notice.amount(), "REPLAY");
            }
            if (!ActivitySignup.PENDING_PAYMENT.equals(row.state())) {
                return new PaymentConsumption(row, true, row.accountId(), notice.amount(),
                        "报名状态为 " + row.state() + "，支付无对应锁座，需原路退款");
            }
            if (row.paymentOrderId() != null && !row.paymentOrderId().equals(notice.paymentId())) {
                throw ErrorCode.CONFLICT.of("报名 " + row.id().value() + " 已绑定支付单 "
                        + row.paymentOrderId().value() + "，事件携带 " + notice.paymentId().value());
            }
            Activity activity = activities.findById(row.activityId())
                    .orElseThrow(() -> ErrorCode.VALIDATION_FAILED.of(
                            "报名 " + row.id().value() + " 指向不存在的活动"));
            if (!activity.fee().equals(notice.amount())) {
                throw ErrorCode.CONFLICT.of("支付金额 " + notice.amount() + " 与活动票价 "
                        + activity.fee() + " 不一致");
            }
            ActivitySignup confirmed = row.confirmed(notice.paymentId(),
                    notice.paidAt() == null ? now : notice.paidAt(), now);
            if (!signups.updateState(confirmed, row.version())) {
                ActivitySignup latest = signups.findById(row.id())
                        .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("报名记录不存在: " + row.id()));
                if (latest.paidAt() != null && notice.paymentId().equals(latest.paymentOrderId())) {
                    return new PaymentConsumption(latest, false, latest.accountId(), notice.amount(), "REPLAY");
                }
                throw ErrorCode.CONFLICT.of("报名状态已被并发修改，请重试");
            }
            return new PaymentConsumption(confirmed, false, confirmed.accountId(), notice.amount(), "CONFIRMED");
        });
    }

    /**
     * 锁座超时清扫：PENDING_PAYMENT 且 {@code hold_expires_at <= now} → EXPIRED + 释放座位。
     *
     * <p>逐行事务：CAS 置状态、释放座位、给免费活动的候补递补必须在同一事务里完成；
     * 任意一步失败只回滚这一行，下一轮再试。付费活动不存在候补队列（满员直接拒绝报名）。
     *
     * @return 本次真正收敛的行数
     */
    public int expirePendingPayments(int limit) {
        int batch = Math.max(1, Math.min(limit, 500));
        Instant now = time.now();
        List<ActivitySignup> candidates = signups.findExpiredHolds(now, batch);
        int expired = 0;
        for (ActivitySignup candidate : candidates) {
            Boolean changed = unitOfWork.inTransaction(() -> expireOne(candidate.id(), now));
            if (Boolean.TRUE.equals(changed)) {
                expired++;
            }
        }
        return expired;
    }

    private boolean expireOne(PublicId signupId, Instant now) {
        ActivitySignup current = signups.findById(signupId).orElse(null);
        if (current == null || !ActivitySignup.PENDING_PAYMENT.equals(current.state())) {
            return false;
        }
        if (current.holdExpiresAt() != null && current.holdExpiresAt().isAfter(now)) {
            return false;
        }
        ActivitySignup expired = current.expiredHold(now);
        if (!signups.updateState(expired, current.version())) {
            return false;
        }
        if (current.occupiesSeat()) {
            signups.releaseSeat(current.activityId(), current.tenantId());
        }
        Activity activity = activities.findById(current.activityId()).orElse(null);
        if (activity != null && !activity.fee().isPositive()) {
            promoteNext(activity, current.tenantId(), now);
        }
        return true;
    }


    /**
     * 取消报名；若释放了座位且有候补，按报名先后自动递补一位。
     *
     * <p><b>两道闸</b>：状态闸（CANCELLED/CHECKED_IN）+ 时间闸（{@link Activity#cancelOpenAt}，
     * 开场后名单冻结、停退停取消——台账 V-15 的正面修法）。
     *
     * <p><b>票据作废与退款同事务（台账 AC-08 的活动面取证结论）</b>：本方法把报名行落到
     * CANCELLED，交付层（{@code V2CampusController#cancelSignUp}）在同一外层事务里登记原路退款——
     * 即"退款受理"与"出票权益作废"原子成立；核销路由 {@link #checkIn} 对 CANCELLED/EXPIRED
     * 一律 409，所以取消与核销天然互斥，不需要新的作废状态。晚到支付的自我退款路径
     * （{@code consumePaymentSucceeded} 返回 {@code refundRequired=true}）同样只发生在
     * 非 PENDING_PAYMENT 行上，票保持不可核销。
     */
    public CancelReceipt cancel(ActiveTenant tenant, PublicId activityId) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(activityId, "activityId");
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            Activity activity = requireVisibleActivity(tenant, activityId);
            ActivitySignup row = signups.find(activityId, tenant.actorId())
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("尚未报名该活动"));
            if (ActivitySignup.CANCELLED.equals(row.state())) {
                throw ErrorCode.CONFLICT.of("报名已是取消态，无需重复取消");
            }
            // 领域方法对 CHECKED_IN 会抛 IllegalStateException（500）；请求与事实冲突应是 409，
            // 所以这里先判一次，领域守卫留作第二道防线（同 CT-A4 的 restoreRating 做法）
            if (ActivitySignup.CHECKED_IN.equals(row.state())) {
                throw ErrorCode.CONFLICT.of("已签到的报名不能取消（已到场）");
            }
            // 时间闸（V-15）：判定在聚合内（cancelOpenAt），这里只做错误码映射（与 signupOpenAt 同构）。
            // 边界口径：now == startsAt 即视为已开场（isBefore，与报名截止一致）。付费票防"看完再全额退"，
            // 免费票同样停取消——开场后候补递补已无意义，名单冻结口径一致。
            require(activity.cancelOpenAt(now), ErrorCode.CONFLICT,
                    "活动已开始，不可退票（开场时刻 " + activity.startsAt()
                            + " 之后名单冻结，不再受理取消与退款）");
            boolean released = row.occupiesSeat() && signups.releaseSeat(activityId, tenant.tenantId());
            // 退款指令不带金额：交付层按支付单实付额发起退款（票价支付后可调，"当前票价"不可作退款依据），
            // 理由见 RefundInstruction 注释。
            Optional<RefundInstruction> refund = row.paidAt() != null && row.paymentOrderId() != null
                    ? Optional.of(new RefundInstruction(row.paymentOrderId(), row.accountId()))
                    : Optional.empty();
            ActivitySignup cancelled = row.cancelled(now);
            require(signups.updateState(cancelled, row.version()), ErrorCode.CONFLICT,
                    "报名状态已被并发修改，请重试");
            Optional<ActivitySignup> promoted = released ? promoteNext(activity, tenant.tenantId(), now)
                    : Optional.empty();
            return new CancelReceipt(cancelled, promoted, activities.findById(activityId).orElse(activity),
                    refund);
        });
    }

    /**
     * 候补递补：取队列最早的一位，占座成功后提升。
     *
     * <p>为什么失败时只是"这次没递补"而不是抛错：递补是取消的**附带效果**，
     * 不能让"某位候补恰好同时取消"把用户的取消请求打回 409。座位已经释放，
     * 下一次取消/清扫还会再尝试——宁可晚一位递补，也不能让取消本身失败。
     */
    private Optional<ActivitySignup> promoteNext(Activity activity, long tenantId, Instant now) {
        // 付费活动不存在候补：满员时报名在入口就被拒绝，不能让一位未付款的候补坐进座位
        if (activity.fee().isPositive()) {
            return Optional.empty();
        }
        for (int attempt = 0; attempt < PROMOTION_ATTEMPTS; attempt++) {
            Optional<ActivitySignup> next = signups.nextWaitlisted(activity.id());
            if (next.isEmpty()) {
                return Optional.empty();
            }
            ActivitySignup candidate = next.get();
            // 座位刚由本事务释放，activity 行锁持有到提交，因此这里的占座不会被别人抢走；
            // 仍可能失败的唯一成因是"报名已截止"——那种情况下本来就不该递补
            if (!signups.claimSeat(activity.id(), tenantId, now)) {
                return Optional.empty();
            }
            ActivitySignup seated = candidate.promoted(now);
            if (signups.updateState(seated, candidate.version())) {
                return Optional.of(seated);
            }
            // 该候补行被并发改过（多半是他自己同时取消了）：先把刚占的座还回去，再重读队首重试。
            // 不还座就直接重试会让 signed_up_count 随每次 CAS 失败永久 +1：活动越用越"满"、
            // 真实座位丢失；占座数越过容量后 Activity 构造期不变量直接抛错——读活动变成 500。
            if (!signups.releaseSeat(activity.id(), tenantId)) {
                // 还座失败说明活动行已不可还（例如被并发关停）：宁可本轮不递补，也不留假占座。
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    /** 我对某活动的报名事实；没有报名则 404（不返回"空壳 200"，前端不必猜）。 */
    public ActivitySignup mySignup(ActiveTenant tenant, PublicId activityId) {
        Objects.requireNonNull(tenant, "tenant");
        requireVisibleActivity(tenant, activityId);
        return signups.find(activityId, tenant.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("尚未报名该活动"));
    }

    /** 我的报名列表（含已取消，让用户能看见自己取消过什么）。 */
    public CursorPage<ActivitySignup> listMine(ActiveTenant tenant, PublicId cursor, int limit) {
        Objects.requireNonNull(tenant, "tenant");
        requirePageSize(limit);
        return signups.listMine(tenant.tenantId(), tenant.actorId(), cursor, limit);
    }

    // ------------------------------------------------------------------ 管理侧

    /** 报名名单（核验签到用），按报名先后排序。 */
    public CursorPage<ActivitySignup> roster(ActiveTenant tenant, PublicId activityId, PublicId cursor, int limit) {
        requireAdmin(tenant, "查看活动报名名单");
        requirePageSize(limit);
        Activity activity = activities.findById(activityId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("活动不存在: " + activityId));
        tenant.requireSameTenant(activity.tenantId());
        return signups.listOfActivity(tenant.tenantId(), activityId, cursor, limit);
    }

    /**
     * 签到核验：只有占着座的报名可以核销，重复扫码幂等（返回当前事实，不重复记账）。
     *
     * <p>幂等是刻意的：现场扫码必然有重试（网络抖动、手抖连点），把重试判成 409 会让
     * 检票口卡住一个人。而"候补/已取消来签到"是真实的状态冲突，必须 409 说清原因。
     */
    public ActivitySignup checkIn(ActiveTenant tenant, PublicId signupId) {
        requireAdmin(tenant, "核验活动签到");
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            ActivitySignup row = signups.findById(signupId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("报名记录不存在: " + signupId));
            tenant.requireSameTenant(row.tenantId());
            if (ActivitySignup.CHECKED_IN.equals(row.state())) {
                return row;
            }
            Activity activity = activities.findById(row.activityId())
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("活动不存在: " + row.activityId()));
            if (Activity.STATE_SETTLED.equals(activity.state())) {
                // 结算即封账：签到事实已进入封账快照，再核销会让"到场人数"与回执对不上
                throw ErrorCode.CONFLICT.of("活动已结算，不能再签到");
            }
            if (ActivitySignup.WAITLISTED.equals(row.state())) {
                throw ErrorCode.CONFLICT.of("该用户处于候补队列、未占座，不能签到");
            }
            if (ActivitySignup.CANCELLED.equals(row.state())) {
                throw ErrorCode.CONFLICT.of("该报名已取消，不能签到");
            }
            if (ActivitySignup.PENDING_PAYMENT.equals(row.state())) {
                throw ErrorCode.CONFLICT.of("该报名尚未支付，支付确认后才能签到");
            }
            if (ActivitySignup.EXPIRED.equals(row.state())) {
                throw ErrorCode.CONFLICT.of("该报名锁座已失效（超时未支付），不能签到");
            }
            // 校方管理员发起核销，但学校动作按签名报名主体判定。主体 ID 和活动 ID
            // 只取已核验的报名行，客户端不能替换报名人或活动。
            if (actionDecisions != null) actionDecisions.require(
                    ActiveTenant.of(row.tenantId(), row.accountId()), activity.id(), null,
                    com.feige.v2.contracts.access.BusinessAction.CAMPUS_ACTIVITY_CHECKIN);
            ActivitySignup checkedIn = row.checkedIn(now);
            require(signups.updateState(checkedIn, row.version()), ErrorCode.CONFLICT,
                    "报名状态已被并发修改，请重新扫码");
            audit(AdminAuditService.SensitiveAction.ACTIVITY_CHECK_IN, tenant, checkedIn.activityId(),
                    "signup=" + signupId.value() + " account=" + checkedIn.accountId().value());
            return checkedIn;
        });
    }

    /**
     * 管理端取消活动后的名单收口（V159）：把该活动所有有效报名落 CANCELLED、释放座位，
     * 并把已支付报名的退款指令交给交付层在同一外层事务里执行。
     *
     * <p>为什么必须单独做而不是只改活动状态：报名行就是票。活动 CANCELLED 后如果报名行还是
     * SIGNED_UP/PENDING_PAYMENT，用户看到的是“报名成功”，核销口也还能扫出有效票；钱更不会自动退。
     *
     * <p>调用前提是活动已经是 CANCELLED（由 {@link ActivityApplicationService#cancel} 在同一事务先落）；
     * 本方法只负责名单，不负责活动状态与开场时间判定。
     */
    public ActivityCancelReceipt cancelAllForActivity(ActiveTenant tenant, PublicId activityId) {
        requireAdmin(tenant, "取消活动报名");
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            Activity activity = activities.findById(activityId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("活动不存在: " + activityId));
            tenant.requireSameTenant(activity.tenantId());
            require(Activity.STATE_CANCELLED.equals(activity.state()), ErrorCode.CONFLICT,
                    "活动尚未取消，不能先作废报名（当前 state=" + activity.state() + "）");
            List<ActivitySignup> cancelled = new ArrayList<>();
            List<RefundInstruction> refunds = new ArrayList<>();
            String cursor = null;
            boolean hasMore;
            do {
                CursorPage<ActivitySignup> page = signups.listOfActivity(tenant.tenantId(), activityId,
                        cursor == null ? null : PublicId.parse(cursor), MAX_PAGE_SIZE);                for (ActivitySignup row : page.items()) {
                    if (ActivitySignup.CANCELLED.equals(row.state())
                            || ActivitySignup.EXPIRED.equals(row.state())) {
                        continue;
                    }
                    if (ActivitySignup.CHECKED_IN.equals(row.state())) {
                        throw ErrorCode.CONFLICT.of("已有签到记录，不能取消整场活动（报名 " + row.id().value() + "）");
                    }
                    if (row.occupiesSeat()) {
                        require(signups.releaseSeat(activityId, tenant.tenantId()), ErrorCode.CONFLICT,
                                "报名占座计数与状态不一致，取消已回滚，请刷新后重试");
                    }
                    if (row.paidAt() != null && row.paymentOrderId() != null) {
                        refunds.add(new RefundInstruction(row.paymentOrderId(), row.accountId()));
                    }
                    ActivitySignup next = row.cancelled(now);
                    require(signups.updateState(next, row.version()), ErrorCode.CONFLICT,
                            "报名状态已被并发修改，取消已回滚，请重试");
                    cancelled.add(next);
                }
                cursor = page.nextCursor();
                hasMore = page.hasMore();
            } while (hasMore);
            audit(AdminAuditService.SensitiveAction.ACTIVITY_CANCEL, tenant, activityId,
                    "cancelledSignups=" + cancelled.size() + " refundInstructions=" + refunds.size());
            return new ActivityCancelReceipt(cancelled, refunds);
        });
    }

    /** 整场取消的名单收口结果：{@code refundInstructions} 由交付层逐笔发起原路退款。 */
    public record ActivityCancelReceipt(List<ActivitySignup> cancelled, List<RefundInstruction> refundInstructions) {
        public ActivityCancelReceipt {
            // 交付层拿到的必须是这一批的定稿名单：调用方事后往自己的集合里加删，不能改到已返回的回执
            // （SpotBugs EI_EXPOSE_REP / EI_EXPOSE_REP2）。
            cancelled = List.copyOf(cancelled);
            refundInstructions = List.copyOf(refundInstructions);
        }
    }

    // ------------------------------------------------------------------ 状态清扫

    /**
     * 把"报名已截止"的活动从 OPEN/FULL 落到 CLOSED。由清扫器周期调用。
     *
     * <p>这是"过期仍显示报名中"的正面修法：只拦写侧（报名入口）时，读侧看到的仍是 OPEN。
     *
     * @return 本次真正收敛的行数
     */
    public int closeExpired(int limit) {
        int batch = Math.max(1, Math.min(limit, 500));
        return activities.closeExpired(time.now(), batch);
    }

    // ------------------------------------------------------------------ 内部

    /** 跨租户 id 一律 404（不泄露别校有这个活动），与 {@code ActivityApplicationService#byId} 同口径。 */
    private Activity requireVisibleActivity(ActiveTenant tenant, PublicId activityId) {
        Activity activity = activities.findById(activityId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("活动不存在: " + activityId));
        tenant.requireSameTenant(activity.tenantId());
        return activity;
    }

    private static void requireAdmin(ActiveTenant tenant, String action) {
        Objects.requireNonNull(tenant, "tenant");
        if (!tenant.isAdmin()) {
            throw ErrorCode.ACCESS_DENIED.of("执行 " + action + " 需要管理员角色");
        }
    }

    private static void requirePageSize(int limit) {
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~" + MAX_PAGE_SIZE);
        }
    }

    private void audit(AdminAuditService.SensitiveAction action, ActiveTenant tenant, PublicId targetId,
                       String detail) {
        audit.append(new OperationAuditGateway.OperationAuditEntry(PublicId.random(), tenant.tenantId(),
                tenant.actorId(), tenant.role(), action.actionCode(), "activity", targetId, null, detail, null,
                null, null, null, time.now(), OperationAuditGateway.Outcome.ALLOWED));
    }

    private static void require(boolean condition, ErrorCode code, String detail) {
        if (!condition) {
            throw code.of(detail);
        }
    }
}
