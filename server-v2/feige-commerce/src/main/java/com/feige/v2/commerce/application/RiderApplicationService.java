package com.feige.v2.commerce.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.RiderDocument;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.commerce.domain.errand.RiderSelfService;
import com.feige.v2.commerce.domain.errand.RiderStanding;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.RiderDocumentRepository;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.commerce.port.RiderProfileRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 骑手自助服务用例（{@code GET/PUT /api/v2/errand/riders/me}、
 * {@code GET/PUT /api/v2/errand/riders/me/eligibility}）。
 *
 * <h2>本类存在的核心理由：把"骑手能改的"与"平台才许改的"分成两套事实</h2>
 * <p>{@code errand_rider_profile} 一行里住着两个半区。V1 的越权面是自助更新接口把
 * {@code qualification_level}（以及连带审批/停用字段）一起收下来写回，于是骑手可以把自己
 * 提成 PRO 去接高价单。这里的三条防线是层层递进的：
 * <ol>
 *   <li><b>类型层</b>：所有写方法的入参都是 {@link RiderSelfService}，它没有资质/审批/停用字段可传；
 *       平台半区在 {@link com.feige.v2.commerce.domain.errand.RiderQualification} 里，
 *       而 {@link RiderProfileRepository} 没有任何写它的方法；</li>
 *   <li><b>SQL 层</b>：{@code insert} 由适配器把资质钉成 BASIC、{@code approved_at}/{@code suspended_until}
 *       钉成 NULL，不取参数值；{@code compareAndSet} 的 SET 清单里没有那三列；</li>
 *   <li><b>状态层</b>：{@code state}（契约 RiderProfile.state）由 {@link RiderProfile#stateAt} 现推，
 *       库里那一行永远不接受调用方传来的"我已经是 ACTIVE"。</li>
 * </ol>
 *
 * <p>另两点口径：
 * <ul>
 *   <li><b>当日接单量来自订单事实</b>（{@link ErrandOrderRepository#countAcceptedBetween}），
 *       不接受客户端自报——配额判定若吃客户端数字，等于把配额交给客户端；</li>
 *   <li><b>没有档案行时 eligibility 不 404</b>：契约给这条路由只留了 401，
 *       "还没有档案"是一个正常的业务答案（{@code RIDER_INACTIVE} + 原因），不是一个找不到的资源。
 *       而 {@code GET /riders/me} 契约明确留了 404，所以那里才抛
 *       {@code RESOURCE_NOT_FOUND}。</li>
 * </ul>
 */
public class RiderApplicationService {

    /**
     * 平台当前骑手条款版本。来源：部署配置 {@code feige.v2.errand.rider-terms-version}（bootstrap 装配，
     * 缺省 {@link CommerceConfiguration#DEFAULT_RIDER_TERMS_VERSION}）。
     *
     * <p>它同时是两件事的唯一真相：{@code GET /errand/riders/me/eligibility} 响应里的
     * {@code riderTermsVersion}（端上据此渲染"要同意的条款"），与 {@code submitDocuments}
     * 对 {@code acceptedTermsVersion} 的相等性校验基准。把校验基准放在这里而不是客户端常量，
     * 是因为"客户端自带的版本号"正是本用例要修的缺口：服务端换了条款、端上没跟上时，
     * 提交必须在服务端被 400 挡下，而不是被静默接受。
     */
    private final String riderTermsVersion;

    private final RiderProfileRepository profiles;
    private final RiderDocumentRepository documents;
    private final RiderEligibilityPort eligibility;
    private final ErrandOrderRepository orders;
    private final TimeProvider time;

    public RiderApplicationService(RiderProfileRepository profiles, RiderDocumentRepository documents,
                                   RiderEligibilityPort eligibility, ErrandOrderRepository orders,
                                   TimeProvider time, String riderTermsVersion) {
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.documents = Objects.requireNonNull(documents, "documents");
        this.eligibility = Objects.requireNonNull(eligibility, "eligibility");
        this.orders = Objects.requireNonNull(orders, "orders");
        this.time = Objects.requireNonNull(time, "time");
        this.riderTermsVersion = Invariant.requireText(riderTermsVersion, ErrorCode.INTERNAL_ERROR,
                "骑手条款版本未配置（feige.v2.errand.rider-terms-version）");
    }

    // ------------------------------------------------------------------ 命令与视图

    /**
     * 契约 {@code RiderProfileUpdateRequest}：全量替换自助档案。
     *
     * <p>{@code online} 可缺席（契约未把它列为必填）——缺席即"不改这一项"，不是"关掉"。
     */
    public record UpdateRiderProfile(List<String> serviceAreas, RiderSelfService.VehicleType vehicleType,
                                     Boolean online) {

        public UpdateRiderProfile {
            serviceAreas = List.copyOf(serviceAreas == null ? List.of() : serviceAreas);
            Invariant.check(!serviceAreas.isEmpty(), ErrorCode.VALIDATION_FAILED,
                    "服务区域至少一项：清空服务区域请显式提交占位区域或先停用接单");
            Invariant.check(vehicleType != null, ErrorCode.VALIDATION_FAILED, "vehicleType 必填");
        }
    }

    /** 一份材料的提交意图（类型 + 媒体引用）。 */
    public record DocumentSubmission(RiderDocument.Type type, PublicId mediaId) {

        public DocumentSubmission {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(mediaId, "mediaId");
        }
    }

    /** 契约 {@code RiderEligibilitySubmitRequest}。 */
    public record SubmitDocuments(List<DocumentSubmission> documents, String acceptedTermsVersion) {

        public SubmitDocuments {
            documents = List.copyOf(documents == null ? List.of() : documents);
            Invariant.check(!documents.isEmpty(), ErrorCode.VALIDATION_FAILED, "提交材料不能为空");
            Invariant.check(documents.stream().map(DocumentSubmission::type).distinct().count() == documents.size(),
                    ErrorCode.VALIDATION_FAILED, "同一类材料不得在一次请求里提交两次");
            acceptedTermsVersion = Invariant.requireText(acceptedTermsVersion, ErrorCode.VALIDATION_FAILED,
                    "提交材料必须同时写明接受的条款版本");
        }
    }

    /** 撤回意图：只按类型撤回当前记录，不需要也不允许再带媒体 ID。 */
    public record WithdrawDocuments(List<RiderDocument.Type> types) {

        public WithdrawDocuments {
            types = List.copyOf(types == null ? List.of() : types);
            Invariant.check(!types.isEmpty(), ErrorCode.VALIDATION_FAILED, "撤回材料必须指明类型");
            Invariant.check(types.stream().distinct().count() == types.size(), ErrorCode.VALIDATION_FAILED,
                    "同一类型不得重复撤回");
        }
    }

    /** 契约 {@code RiderProfile} 的可交付子集（{@code state} 为派生值）。 */
    public record RiderProfileView(PublicId riderId, RiderProfile.State state, List<String> serviceAreas,
                                   RiderSelfService.VehicleType vehicleType, boolean online, String acceptedTermsVersion,
                                   Instant updatedAt) {

        public RiderProfileView {
            serviceAreas = serviceAreas == null ? null : List.copyOf(serviceAreas);
        }
    }

    /** 契约 {@code RiderEligibility} 的可交付子集。 */
    public record EligibilityView(boolean eligible, RiderEligibility.Decision decision, List<String> reasons,
                                  List<RiderDocument.Type> submittedDocuments, String acceptedTermsVersion,
                                  String riderTermsVersion, Instant evaluatedAt) {

        public EligibilityView {
            reasons = List.copyOf(reasons == null ? List.of() : reasons);
            submittedDocuments = List.copyOf(submittedDocuments == null ? List.of() : submittedDocuments);
        }
    }

    // ------------------------------------------------------------------ 读

    /** 我的骑手档案（契约 404 分支：还没有档案行）。 */
    public RiderProfileView myProfile(ActiveTenant actor) {
        Objects.requireNonNull(actor, "actor");
        Instant now = time.now();
        return viewOf(requireProfile(actor, now), now);
    }

    /**
     * 我现在的接单资格：判定来自 {@link RiderEligibilityPort}（与接单路径同一实现、同一判据顺序），
     * 材料清单与条款版本来自本用例。缺档案行不报错，见类注释。
     *
     * <p>{@code riderTermsVersion} 是平台当前条款版本（{@link #riderTermsVersion}），
     * 与 {@code acceptedTermsVersion}（骑手本人已接受的版本，可能为 null = 尚未接受）是两个事实；
     * 契约要求提交值必须等于前者。
     */
    public EligibilityView myEligibility(ActiveTenant actor) {
        Objects.requireNonNull(actor, "actor");
        Instant now = time.now();
        return eligibilityOf(standingOf(actor, now),
                documents.findByRider(actor.tenantId(), actor.actorId()),
                profiles.findByRider(actor.tenantId(), actor.actorId())
                        .map(profile -> profile.selfService().acceptedTermsVersion()).orElse(null),
                riderTermsVersion);
    }

    // ------------------------------------------------------------------ 写

    /**
     * 更新自助档案；无档案行时按"待审批的最低资质骑手"建档（幂等首写）。
     *
     * <p>契约的 PUT 请求体里没有 {@code expectedVersion}（{@code additionalProperties: false}），
     * 所以并发保护只能落在服务端读到的那一版上：本次写以 {@code 当前行版本 + 当前派生态} 为条件，
     * 影响行数 0 即 409 {@code OPTIMISTIC_LOCK_CONFLICT}，客户端重读后再提交。
     * 这不是"读—改—写"的老路——差别在于判定发生在 SQL 的 WHERE 里，而不是在内存里比一下。
     */
    public RiderProfileView updateMyProfile(ActiveTenant actor, UpdateRiderProfile command) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        Instant now = time.now();
        boolean online = command.online() != null && command.online();
        Optional<RiderProfile> current = profiles.findByRider(actor.tenantId(), actor.actorId());
        if (current.isEmpty()) {
            RiderSelfService enrolled = RiderSelfService.enroll(actor.actorId(), actor.tenantId(),
                    command.serviceAreas(), command.vehicleType(), online, null, now);
            if (profiles.insert(enrolled)) {
                // 建行由本用例完成，资质被钉成 BASIC/未审批，所以派生态就是 PENDING——
                // 这不是猜：那三列是同一条 INSERT 里写死的 NULL。
                return viewOf(enrolled, RiderProfile.State.PENDING);
            }
            // 主键冲突 = 平台侧刚建过档（或另一实例抢先），改走条件更新，绝不重复建行。
            current = Optional.of(requireProfile(actor, now));
        }
        RiderProfile profile = current.get();
        RiderSelfService next = profile.selfService().replace(command.serviceAreas(), command.vehicleType(),
                command.online(), now);
        RiderProfile.State expected = profile.stateAt(now);
        casOrConflict(profile, next, now, expected);
        return viewOf(next, expected);
    }

    /**
     * 提交/更新资质材料并接受条款。
     *
     * <p><b>条款版本必须等于平台当前版本</b>（{@link #riderTermsVersion}，由
     * {@code GET /errand/riders/me/eligibility} 的 {@code riderTermsVersion} 下发）：
     * 不符即 400。曾几何时版本号只能用客户端常量，服务端无从校验——端上拿着旧条款
     * 也能"接受成功"，骑手与平台对"同意了什么"各执一词。落库值与展示值同源后，
     * 这条相等性才有裁判。
     *
     * <p>先落条款版本（骑手的本人意思表示，必须与档案行同生共死），再逐份落材料：
     * 反过来会出现"材料已入库但条款没记住"的状态——那比"条款记了、材料还没齐"更难解释。
     * 单份材料写失败会抛出 {@code OPTIMISTIC_LOCK_CONFLICT}，此时前面已写的材料保持已写，
     * 客户端重试同一请求体会把它们重投到同一行上（按 {@code (rider,type)} 整行替换），
     * 因此重试不产生第二条记录。
     */
    public EligibilityView submitDocuments(ActiveTenant actor, SubmitDocuments command) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        if (!command.acceptedTermsVersion().equals(riderTermsVersion)) {
            throw ErrorCode.VALIDATION_FAILED.of("acceptedTermsVersion 必须等于当前条款版本 "
                    + riderTermsVersion + "（见 GET /api/v2/errand/riders/me/eligibility 的 riderTermsVersion），"
                    + "收到 " + command.acceptedTermsVersion());
        }
        Instant now = time.now();
        acceptTermsAndEnsureRow(actor, command.acceptedTermsVersion(), now);
        for (DocumentSubmission submission : command.documents()) {
            upsertDocument(actor, submission, now);
        }
        return myEligibility(actor);
    }

    /**
     * 撤回材料。返回真正发生状态迁移的条数（已撤回或不存在的类型不计）。
     *
     * <p>没有对应的 V2 路由：契约里没有 {@code DELETE /errand/riders/me/documents}，
     * 用例先就位，等契约补路由。撤回<b>不</b>改变资质与审批事实——它只让"在投材料"少一份，
     * 平台侧是否据此重开审核是管理动作，不由本人请求触发。
     */
    public int withdrawDocuments(ActiveTenant actor, WithdrawDocuments command) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        Instant now = time.now();
        int withdrawn = 0;
        for (RiderDocument.Type type : command.types()) {
            Optional<RiderDocument> found = documents.find(actor.tenantId(), actor.actorId(), type);
            if (found.isEmpty() || !found.get().submitted()) {
                continue;
            }
            RiderDocument current = found.get();
            if (documents.compareAndSet(current.withdraw(now), current.version())) {
                withdrawn++;
            }
        }
        if (withdrawn == 0) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("没有可撤回的材料记录: " + command.types());
        }
        return withdrawn;
    }

    // ------------------------------------------------------------------ 私有

    /**
     * 条款接受：没有档案行时按最低资质建档（同 {@link #updateMyProfile}），有则 CAS 只动条款列。
     *
     * <p>注意这里<b>不</b>写 serviceAreas/vehicleType：材料提交请求里没有这两项，
     * 为了"顺便补全"而把自助字段清成空值，会把骑手已设置的服务区域抹掉。
     */
    private void acceptTermsAndEnsureRow(ActiveTenant actor, String termsVersion, Instant now) {
        Optional<RiderProfile> current = profiles.findByRider(actor.tenantId(), actor.actorId());
        if (current.isEmpty()) {
            // 服务区域在库里可空（只有契约的 PUT 请求体要求"至少一项"），所以这里建的是"空区域"行：
            // 区域由骑手稍后在档案页补齐，资质仍是 BASIC、仍未审批、仍不上线。
            RiderSelfService enrolled = RiderSelfService.enroll(actor.actorId(), actor.tenantId(), List.of(), null,
                    false, termsVersion, now);
            if (profiles.insert(enrolled)) {
                return;
            }
            current = Optional.of(requireProfile(actor, now));
        }
        RiderProfile profile = current.get();
        if (termsVersion.equals(profile.selfService().acceptedTermsVersion())) {
            return;
        }
        RiderSelfService next = profile.selfService().acceptTerms(termsVersion, now);
        RiderProfile.State expected = profile.stateAt(now);
        if (!profiles.compareAndSet(next, expected, profile.version(), now)) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("条款接受条件更新失败，请重读档案后重试");
        }
    }

    private void upsertDocument(ActiveTenant actor, DocumentSubmission submission, Instant now) {
        PublicId riderId = actor.actorId();
        Optional<RiderDocument> found = documents.find(actor.tenantId(), riderId, submission.type());
        if (found.isEmpty()) {
            if (documents.insert(RiderDocument.submit(riderId, actor.tenantId(), submission.type(),
                    submission.mediaId(), now))) {
                return;
            }
            // 抢建失败说明同一行刚被别人写入（本人另一请求或平台侧），退回条件替换。
        }
        RiderDocument current = found.orElseGet(() -> documents.find(actor.tenantId(), riderId, submission.type())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("材料记录写入后读不到: " + submission.type())));
        if (!documents.compareAndSet(current.resubmit(submission.mediaId(), now), current.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("材料 " + submission.type() + " 已被并发修改，请重读后重试");
        }
    }

    private RiderProfile requireProfile(ActiveTenant actor, Instant now) {
        return profiles.findByRider(actor.tenantId(), actor.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("尚未创建骑手档案: " + actor.actorId()));
    }

    private void casOrConflict(RiderProfile profile, RiderSelfService next, Instant now,
                               RiderProfile.State expected) {
        if (!profiles.compareAndSet(next, expected, profile.version(), now)) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("骑手档案已被并发修改（或资质/停用状态刚变化），"
                    + "请重读后重试: " + profile.riderId());
        }
    }

    private RiderStanding standingOf(ActiveTenant actor, Instant now) {
        return eligibility.evaluateStanding(new RiderEligibilityPort.StandingRequest(actor.actorId(),
                actor.tenantId(), now, acceptedToday(actor, now)));
    }

    /**
     * 当日已接单量：按 UTC 自然日窗口向订单事实要一个计数。
     *
     * <p>用 UTC 而不是"学校所在时区"是有意的：{@code errand_rider_profile.active_from/active_to}
     * 在 V1/V2 里就是按 UTC 判定的（见 {@code JooqRiderEligibility#withinServiceWindow}），
     * 配额与它同框架才不会出现在 23:59 与 00:01 两套日期之间反复的边界。真要做本地时区，
     * 两处必须一起改。
     */
    private int acceptedToday(ActiveTenant actor, Instant now) {
        LocalDate today = now.atZone(ZoneOffset.UTC).toLocalDate();
        Instant dayStart = today.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant nextDayStart = today.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        return orders.countAcceptedBetween(actor.tenantId(), actor.actorId(), dayStart, nextDayStart);
    }

    private RiderProfileView viewOf(RiderProfile profile, Instant now) {
        return viewOf(profile.selfService(), profile.stateAt(now));
    }

    /**
     * 写入后直接由"刚落库的那份值 + 刚被 CAS 谓词证明成立的派生态"产出视图，不再回读一次。
     *
     * <p>派生态可以作为响应的依据，是因为 {@code compareAndSet} 的 WHERE 里就带着同一组
     * {@code approved_at}/{@code suspended_until} 条件：条件更新影响了行，就等于数据库当场承认了
     * 这个状态。少一次回读少一个"回读时已被别人改动"的窗口。
     */
    private RiderProfileView viewOf(RiderSelfService selfService, RiderProfile.State state) {
        return new RiderProfileView(selfService.riderId(), state, selfService.serviceAreas(),
                selfService.vehicleType(), selfService.online(), selfService.acceptedTermsVersion(),
                selfService.updatedAt());
    }

    private EligibilityView eligibilityOf(RiderStanding standing, List<RiderDocument> docs, String termsVersion,
                                          String currentTermsVersion) {
        List<RiderDocument.Type> submitted = docs.stream().filter(RiderDocument::submitted).map(RiderDocument::type)
                .toList();
        List<String> reasons = standing.eligible() ? List.of() : List.of(standing.describe());
        return new EligibilityView(standing.eligible(), standing.decision(), reasons, submitted, termsVersion,
                currentTermsVersion, standing.evaluatedAt());
    }
}
