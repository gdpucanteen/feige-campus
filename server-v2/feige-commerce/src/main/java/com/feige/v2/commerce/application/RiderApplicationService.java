package com.feige.v2.commerce.application;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.RiderDocument;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.commerce.domain.errand.RiderQualification;
import com.feige.v2.commerce.domain.errand.RiderSelfService;
import com.feige.v2.commerce.domain.errand.RiderServiceDay;
import com.feige.v2.commerce.domain.errand.RiderStanding;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.MinuteOfDayWindow;
import com.feige.v2.commerce.application.ErrandCampusZoneService;
import com.feige.v2.commerce.port.ErrandEvidenceMediaPort;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.RiderDocumentRepository;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.commerce.port.RiderProfileRepository;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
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

    private volatile com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        this.actionDecisions = Objects.requireNonNull(actionDecisions, "actionDecisions");
    }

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
    private final ErrandEvidenceMediaPort media;
    private final DomainEventPublisher events;
    private final OrderNumberGenerator identifiers;
    private final TimeProvider time;
    private volatile com.feige.v2.kernel.tx.UnitOfWork unitOfWork =
            com.feige.v2.kernel.tx.UnitOfWork.passthrough();

    /** 材料审核事实与媒体行锁必须共享一个事务。 */
    public void setUnitOfWork(com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    public RiderApplicationService(RiderProfileRepository profiles, RiderDocumentRepository documents,
                                   RiderEligibilityPort eligibility, ErrandOrderRepository orders,
                                   ErrandEvidenceMediaPort media, DomainEventPublisher events,
                                   OrderNumberGenerator identifiers,
                                   TimeProvider time, String riderTermsVersion) {
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.documents = Objects.requireNonNull(documents, "documents");
        this.eligibility = Objects.requireNonNull(eligibility, "eligibility");
        this.orders = Objects.requireNonNull(orders, "orders");
        this.media = Objects.requireNonNull(media, "media");
        this.events = Objects.requireNonNull(events, "events");
        this.identifiers = Objects.requireNonNull(identifiers, "identifiers");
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
                                  String riderTermsVersion, String deniedReason, Instant evaluatedAt) {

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

    /** 收益区间桶（契约 {@code ErrandRiderEarningsView} 逐字段对应；金额为分，未结算单计 0）。 */
    public record EarningsBucketView(long completedCount, long incomeMinor) {
    }

    /**
     * 骑手收益看板（P1）：今日 / 近 7 天 / 近 30 天 / 累计（lifetime）四档的完成单量与结算收入合计。
     * 口径 = 完结订单的 rider_income_minor 合计（结算事实）；未结算单计 0，不虚计未到账收益。
     * 今日桶按本校配置时区的本地日界；本人视角（actor 即骑手），无档案行也回零值桶——新骑手首屏不报错。
     */
    public record EarningsView(EarningsBucketView today, EarningsBucketView week, EarningsBucketView month,
                                EarningsBucketView lifetime) {
    }

    public EarningsView myEarnings(ActiveTenant actor) {
        Objects.requireNonNull(actor, "actor");
        Instant now = time.now();
        ErrandCampusZoneService zones = campusZones;
        ZoneId schoolZone = zones == null ? ZoneOffset.UTC
                : ZoneId.of(zones.schoolPolicy(actor.tenantId()).timeZoneId());
        Instant todayStart = now.atZone(schoolZone).toLocalDate().atStartOfDay(schoolZone).toInstant();
        return new EarningsView(
                bucketOf(actor, todayStart),
                bucketOf(actor, now.minus(Duration.ofDays(7))),
                bucketOf(actor, now.minus(Duration.ofDays(30))),
                // 累计桶：[纪元起, ∞) 的完结事实全量，与三档同一条 riderEarningsSince 口径，不另设聚合。
                bucketOf(actor, Instant.EPOCH));
    }

    /**
     * 管理端收益看板（尾项收口）：单个骑手的累计完结收入汇总，目标骑手由参数指定
     * （不是 actor 本人）。口径与骑手本人看板同一条
     * {@link ErrandOrderRepository#riderEarningsSince}（完结订单 rider_income_minor 合计，
     * 未结算单计 0），时间下界为纪元——不另设聚合视图。目标必须有骑手档案（缺行 404，
     * 与 approve/suspend 等管理动作同一事实源）。
     */
    public EarningsBucketView adminLifetimeEarnings(ActiveTenant admin, PublicId riderId) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(riderId, "riderId");
        requireRiderProfile(admin.tenantId(), riderId);
        ErrandOrderRepository.EarningsBucket bucket = orders.riderEarningsSince(admin.tenantId(), riderId,
                Instant.EPOCH);
        return new EarningsBucketView(bucket.completedCount(), bucket.incomeMinor());
    }

    private EarningsBucketView bucketOf(ActiveTenant actor, Instant from) {
        ErrandOrderRepository.EarningsBucket bucket = orders.riderEarningsSince(actor.tenantId(),
                actor.actorId(), from);
        return new EarningsBucketView(bucket.completedCount(), bucket.incomeMinor());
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

    /** 返回本版本题目 ID 与及格线。正确答案只存在于服务端策略中。 */
    public TrainingExamCatalog trainingExamCatalog(ActiveTenant actor) {
        Objects.requireNonNull(actor, "actor");
        requireAction(actor, com.feige.v2.contracts.access.BusinessAction.ERRAND_RIDER_TRAINING_READ);
        return new TrainingExamCatalog(RiderTrainingExamPolicy.CURRENT_VERSION, RiderTrainingExamPolicy.PASS_SCORE,
                profiles.findTrainingPassedAt(actor.tenantId(), actor.actorId()).isPresent(),
                RiderTrainingExamPolicy.questionIds());
    }

    /** 服务端按版本化题库核分；请求体没有客户端成绩字段。 */
    public TrainingExamResult submitTrainingExam(ActiveTenant actor, String examVersion,
                                                List<TrainingExamAnswer> answers) {
        Objects.requireNonNull(actor, "actor");
        requireAction(actor, com.feige.v2.contracts.access.BusinessAction.ERRAND_RIDER_TRAINING_SUBMIT);
        RiderTrainingExamPolicy.Grade grade = RiderTrainingExamPolicy.grade(examVersion, answers);
        Instant now = time.now();
        // 首次考试发生在提交材料之前。有效作答可建立最小待审档案承载服务端判分事实；
        // 不设置服务区域、上线状态或已接受条款，后续仍由本人提交材料并明确同意条款。
        ensureProfileForTrainingAttempt(actor, now);
        boolean passed = grade.score() >= RiderTrainingExamPolicy.PASS_SCORE;
        Instant passedAt = profiles.recordTrainingAttempt(actor.tenantId(), actor.actorId(), examVersion,
                        grade.score(), grade.answerFactsJson(), now, passed)
                .orElse(null);
        return new TrainingExamResult(passed, grade.score(), grade.correctCount(), examVersion, passedAt);
    }

    public record TrainingExamAnswer(String questionId, int selectedOption) {
    }

    public record TrainingExamCatalog(String examVersion, int passScore, boolean passed, List<String> questionIds) {
        public TrainingExamCatalog {
            questionIds = List.copyOf(questionIds);
        }
    }

    public record TrainingExamResult(boolean passed, int score, int correctCount, String examVersion,
                                     Instant passedAt) {
    }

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
        requireAction(actor, com.feige.v2.contracts.access.BusinessAction.ERRAND_RIDER_APPLY);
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
        return unitOfWork.inTransaction(() -> submitDocumentsInTransaction(actor, command));
    }

    private EligibilityView submitDocumentsInTransaction(ActiveTenant actor, SubmitDocuments command) {
        requireAction(actor, com.feige.v2.contracts.access.BusinessAction.ERRAND_RIDER_APPLY);
        // V91 后端硬闸：未通过骑手规则培训考试（training_passed_at IS NULL）直接拒绝——
        // 前端 storage 只是体验优化，这一列才是最终闸。先于条款版本/材料写入判定。
        if (profiles.findTrainingPassedAt(actor.tenantId(), actor.actorId()).isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("请先完成骑手规则培训考试（80 分及以上）再提交资质材料");
        }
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
        // P0-1 重新审核：被驳回的骑手重新提交材料即申请重新审核——清除驳回事实（三列归零），
        // 派生态 DENIED → PENDING。clearDenial 的谓词带 denied_at IS NOT NULL，未驳回档案本就 0 行，
        // 因此这条对非驳回态骑手是幂等空操作，不会误改其它状态。
        Optional<RiderProfile> after = profiles.findByRider(actor.tenantId(), actor.actorId());
        after.ifPresent(current -> {
            if (current.qualification().denied()) {
                if (!profiles.clearDenial(actor.tenantId(), actor.actorId(), now, current.version())) {
                    // 重读竞态下又变化了（如管理员刚再次驳回）：交回 myEligibility 的真实状态，
                    // 下一次重试会重新尝试清除，不在此处抛错打断材料入库。
                }
            }
        });
        return myEligibility(actor);
    }

    private void requireAction(ActiveTenant actor, com.feige.v2.contracts.access.BusinessAction action) {
        if (actionDecisions != null) actionDecisions.require(actor, null, null, action);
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

    // ------------------------------------------------------------------ 平台半区（P0-1：审批 / 停用）

    /**
     * 管理员审批骑手：写 {@code approved_at}/{@code approved_by}，审批后派生态即 {@code ACTIVE}。
     *
     * <p>这是跑腿供给侧唯一能改变"待审"事实的入口（P0-1）。仓储谓词带
     * {@code approved_at IS NULL}，所以重复审批影响 0 行——这里把它翻译成 {@code CONFLICT}
     * 而不是"成功"：把"已审批"报成"审批成功"会让审计记下一次从未发生的审批。
     */
    public RiderProfileView approve(ActiveTenant admin, PublicId riderId, String traceId) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(riderId, "riderId");
        Instant now = time.now();
        RiderProfile profile = requireRiderProfile(admin.tenantId(), riderId);
        Invariant.check(!profile.qualification().approved(), ErrorCode.CONFLICT,
                "骑手已审批，不可重复审批: " + riderId);
        requireAction(ActiveTenant.of(profile.tenantId(), profile.riderId()),
                com.feige.v2.contracts.access.BusinessAction.ERRAND_RIDER_APPLY);
        if (!profiles.setApproval(admin.tenantId(), riderId, admin.actorId(), now, profile.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("骑手档案已被并发修改（或刚被审批），请重读后重试: "
                    + riderId);
        }
        // S3: 审批落库后通知骑手本人——此前骑手提交后必须自己回来刷状态才知道结果。
        // 事件由 TradeOrderNotificationHandler 消费并调用 NotificationApplicationService 发站内通知。
        publishRiderEvent(EventKind.ERRAND_RIDER_APPROVED, admin.tenantId(), riderId, admin.actorId(), traceId,
                Map.of());
        // 审批落库 ⇒ 派生态当场成立（未停用的已审批档案就是 ACTIVE），不回读第二次。
        metrics.riderApproval("approved");
        return viewOf(profile.selfService(), RiderProfile.State.ACTIVE);
    }

    /**
     * 管理员停用 / 解除停用骑手。{@code suspendedUntil} 为 {@code null} 即解除停用。
     *
     * <p>停用只能作用于已审批档案（仓储谓词同样这么收窄，这里是同一规则的提前说明，
     * 让"待审"直接拿 409 而不是等到 SQL 影响 0 行再被翻译成乐观锁冲突）。
     */
    public RiderProfileView suspend(ActiveTenant admin, PublicId riderId, Instant suspendedUntil) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(riderId, "riderId");
        Instant now = time.now();
        RiderProfile profile = requireRiderProfile(admin.tenantId(), riderId);
        Invariant.check(profile.qualification().approved(), ErrorCode.CONFLICT,
                "待审档案不可停用，请先审批: " + riderId);
        Invariant.check(suspendedUntil == null || suspendedUntil.isAfter(now), ErrorCode.VALIDATION_FAILED,
                "停用截止必须晚于当前时刻（解除停用请不要传 suspendedUntil）: " + riderId);
        if (!profiles.setSuspension(admin.tenantId(), riderId, suspendedUntil, profile.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("骑手档案已被并发修改，请重读后重试: " + riderId);
        }
        return viewOf(profile.selfService(),
                suspendedUntil == null ? RiderProfile.State.ACTIVE : RiderProfile.State.SUSPENDED);
    }

    /**
     * 管理员驳回骑手资质（P0-1）：写 {@code denied_at}/{@code denied_by}/{@code denied_reason}，
     * 派生态 {@code PENDING → DENIED}；被驳回骑手不能接单，可在 {@code submitMyRiderEligibility}
     * 重新提交材料触发 {@link #clearDenial} 回到 PENDING（重新审核）。
     *
     * <p>重复驳回、对已审批档案驳回、对已驳回档案再驳回，都由仓储谓词
     * {@code approved_at IS NULL AND denied_at IS NULL} 挡住并翻成 409：把"已驳回"报成"驳回成功"
     * 会让审计记下一次从未发生的驳回；把"已审批"也驳回则会和停用语义打架。
     */
    public RiderProfileView deny(ActiveTenant admin, PublicId riderId, String reason, String traceId) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(riderId, "riderId");
        Objects.requireNonNull(reason, "reason");
        Instant now = time.now();
        RiderProfile profile = requireRiderProfile(admin.tenantId(), riderId);
        // 已审批档案走停用、已驳回档案走重新审核，驳回只对"还没下结论"的待审档案生效：
        // 谓词取反后才和仓储 setDenial 的 approved_at IS NULL AND denied_at IS NULL 同口径。
        Invariant.check(!profile.qualification().approved(), ErrorCode.CONFLICT,
                "已审批的档案不能驳回，请改用停用: " + riderId);
        Invariant.check(!profile.qualification().denied(), ErrorCode.CONFLICT,
                "骑手已驳回，不可重复驳回: " + riderId);
        if (!profiles.setDenial(admin.tenantId(), riderId, admin.actorId(), reason, now, profile.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("骑手档案已被并发修改（或刚被审批/驳回），请重读后重试: "
                    + riderId);
        }
        // S3: 驳回落库后通知骑手本人（含驳回原因，便于补件重提）。
        publishRiderEvent(EventKind.ERRAND_RIDER_DENIED, admin.tenantId(), riderId, admin.actorId(), traceId,
                Map.of("reason", reason));
        // 驳回落库 ⇒ 派生态当场成立（未审批且已驳回即 DENIED），不回读第二次。
        metrics.riderApproval("denied");
        return viewOf(profile.selfService(), RiderProfile.State.DENIED);
    }

    /**
     * 管理员调整骑手资质等级（P1-13）。{@code BASIC(1) → VERIFIED(2) → PRO(3)}，
     * 与订单的 {@code requiredRiderTier} 同一尺度。
     *
     * <p>在此之前 {@code qualification_level} 在生产链路上只有建档一个写入点且恒为 BASIC：
     * 每一名骑手的资质永远是 1，任何 {@code requiredRiderTier >= 2} 的订单全员
     * {@code TIER_TOO_LOW}、永久无人可接，而发布者看到的只是"没人接我的单"，
     * 无法归因到"平台里没有人有等级"——契约允许的取值区间里有一部分必然失败。
     * 本用例把那个区间真正打开。
     *
     * <p>降级同样走这里（{@code PRO → BASIC} 是合法动作：骑手被投诉查实后收回等级）。
     * 只作用于已审批档案（仓储谓词同一口径），派生态不变（等级不参与 {@code stateAt}），
     * 因此不回读第二次。
     */
    public RiderProfileView setQualification(ActiveTenant admin, PublicId riderId,
                                             RiderQualification.Level level) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(riderId, "riderId");
        Objects.requireNonNull(level, "level");
        RiderProfile profile = requireRiderProfile(admin.tenantId(), riderId);
        Invariant.check(profile.qualification().approved(), ErrorCode.CONFLICT,
                "待审档案不可调整资质等级，请先审批: " + riderId);
        if (profile.qualification().level() == level) {
            // 同级调整是空操作：返回现状而不是报错——重复点击不该让页面弹错误
            return viewOf(profile.selfService(), profile.stateAt(time.now()));
        }
        if (!profiles.setQualification(admin.tenantId(), riderId, level, profile.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("骑手档案已被并发修改，请重读后重试: " + riderId);
        }
        return viewOf(profile.selfService(), profile.stateAt(time.now()));
    }

    /**
     * 管理员配置骑手可服务时段（P3-29）。两端皆空 = 不限制（也是取消限制的唯一入口）。
     *
     * <p>{@code active_from}/{@code active_to} 在此之前<b>零写入口</b>：生产恒 NULL 于是
     * 时段判定恒真、{@code OUT_OF_SERVICE_WINDOW} 是死决策码。本用例与判定侧的语义修正
     * （跨零点/零宽，{@link MinuteOfDayWindow}）必须一起来——只开写入不改语义，等于把
     * "永关窗口"从 SQL 里搬进 API。
     *
     * <p><b>零宽窗口（{@code from == to}）在写入侧直接 400</b>：它等于"永关"，
     * 而骑手侧只会看到"此刻不在可服务时段内"，没有任何提示能归因到"时段配成了永关"。
     * 想要不限制就两个都留空，那是有明确语义的配置。
     */
    public RiderProfileView setServiceWindow(ActiveTenant admin, PublicId riderId, LocalTime activeFrom,
                                             LocalTime activeTo) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(riderId, "riderId");
        RiderProfile profile = requireRiderProfile(admin.tenantId(), riderId);
        Invariant.check(profile.qualification().approved(), ErrorCode.CONFLICT,
                "待审档案不可配置可服务时段，请先审批: " + riderId);
        requireWholeMinute(activeFrom, "起始时刻");
        requireWholeMinute(activeTo, "结束时刻");
        MinuteOfDayWindow window = MinuteOfDayWindow.of(activeFrom, activeTo);
        Invariant.check(!window.zeroWidth(), ErrorCode.VALIDATION_FAILED,
                "起止时刻相同是零宽窗口（等于永关）；不限制请两个都留空");
        if (!profiles.setServiceWindow(admin.tenantId(), riderId, activeFrom, activeTo, profile.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("骑手档案已被并发修改，请重读后重试: " + riderId);
        }
        // 时段不参与派生态（stateAt 只看审批/停用），因此不回读第二次。
        return viewOf(profile.selfService(), profile.stateAt(time.now()));
    }

    /**
     * 管理员配置骑手可服务校园区域（P3-29）。{@code allowedZone} 空 = 取消限制。
     *
     * <p>这一列此前<b>零写入口 + 零判定读者</b>："骑手可服务校园"这个限制根本没有实现。
     * 写入侧在这里，读侧在 {@code RiderEligibilityPort#evaluate}（非空时要求订单校园存在
     * 一条同名且当前开放的可服务区域）。
     *
     * <p>区域名必须在<b>本租户</b>已存在：写错一个字的后果是骑手永远接不了任何一单
     * （判定按名字精确匹配），而骑手侧只会看到"区域不含本单校园"——那是无法自证的故障，
     * 所以在写入侧就 fail-fast。不要求"骑手所在校园也有该名字"：档案没有校园列，
     * 跨校园同名区域是常见运营形态。
     */
    public RiderProfileView setAllowedZone(ActiveTenant admin, PublicId riderId, String allowedZone) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(riderId, "riderId");
        RiderProfile profile = requireRiderProfile(admin.tenantId(), riderId);
        Invariant.check(profile.qualification().approved(), ErrorCode.CONFLICT,
                "待审档案不可配置可服务区域，请先审批: " + riderId);
        String zone = allowedZone == null || allowedZone.isBlank() ? null : allowedZone.trim();
        if (zone != null) {
            Invariant.check(zone.length() <= 64, ErrorCode.VALIDATION_FAILED, "区域名长度必须落在 1~64");
            ErrandCampusZoneService zones = this.campusZones;
            if (zones == null) {
                // 配置缺失必须吵：静默跳过校验会让"写错区域名等于骑手永远接不了单"重新变成不可归因故障
                throw ErrorCode.INTERNAL_ERROR.of("校园服务区域服务未注入，无法校验区域名 "
                        + zone + " 是否存在（P3-29 的 allowed_zone 写入依赖装配根后置注入）");
            }
            Invariant.check(zones.zoneNameExists(admin.tenantId(), zone), ErrorCode.VALIDATION_FAILED,
                    "本租户没有名为「" + zone + "」的服务区域，请先在校园区域配置里创建");
        }
        if (zone == null && (profile.qualification().allowedZone() == null
                || profile.qualification().allowedZone().isBlank())) {
            // 本来就没有限制：空操作，返回现状而不是报错——重复点击不该让页面弹错误
            return viewOf(profile.selfService(), profile.stateAt(time.now()));
        }
        if (zone != null && zone.equals(profile.qualification().allowedZone())) {
            return viewOf(profile.selfService(), profile.stateAt(time.now()));
        }
        if (!profiles.setAllowedZone(admin.tenantId(), riderId, zone, profile.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("骑手档案已被并发修改，请重读后重试: " + riderId);
        }
        return viewOf(profile.selfService(), profile.stateAt(time.now()));
    }

    /**
     * 校园服务区域服务后置注入（P3-29）：{@link #setAllowedZone} 的区域名存在性校验要用它。
     *
     * <p>与 {@code ErrandApplicationService#setCampusZoneService} 同一模式（构造器签名不动、
     * 装配根在 compose 之后注入一次）。未注入时本类其余用例完全不受影响，只有
     * {@link #setAllowedZone} 会显式报错——校验缺失必须吵，不能静默跳过。
     */
    public void setCampusZoneService(ErrandCampusZoneService campusZones) {
        this.campusZones = campusZones;
    }

    // 关键操作结果埋点（骑手审批）：默认 noop，纯单测零感知；生产装配期由 bootstrap 注入。
    private volatile com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();

    /** 业务指标端口：装配根在 compose 之后调用一次。 */
    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = metrics == null ? com.feige.v2.kernel.observability.V2Metrics.noop() : metrics;
    }

    /** 整分钟口径：秒/纳秒非零就 400——库里存得下、判定却只看到分钟，"配了 22:00:30 而 22:00 开门"是暗坑。 */
    private static void requireWholeMinute(LocalTime at, String label) {
        if (at != null && (at.getSecond() != 0 || at.getNano() != 0)) {
            throw ErrorCode.VALIDATION_FAILED.of(label + "只支持整分钟（秒与纳秒必须为 0），收到 " + at);
        }
    }

    // ------------------------------------------------------------------ 私有

    /** 校园服务区域服务（P3-29 后置注入）：只被 setAllowedZone 的区域名校验用到。 */
    private volatile ErrandCampusZoneService campusZones;

    /** 按 (租户, 骑手) 读档案；缺行按 404 报出（管理端不需要"顺手建档"的语义）。 */
    private RiderProfile requireRiderProfile(long tenantId, PublicId riderId) {
        return profiles.findByRider(tenantId, riderId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("尚无骑手档案: " + riderId));
    }

    // ------------------------------------------------------------------ S1：管理端证件查询

    /**
     * 管理端查看某骑手的全部证件材料（含已撤回）。
     *
     * <p>S1：此前全仓库没有任何管理端接口返回 errand_rider_document 的记录，管理员审批是"盲审"。
     * 本方法只回领域事实（doc_type + mediaId + state + 时间戳），<b>不签发签名 URL</b>——
     * 签名 URL 由交付层（控制器）调 MediaApplicationService.issueAdminAuditUrl 逐张签发，
     * 因为交易域不直接依赖媒体上下文。管理端权限校验由控制器的 administrator(request) 承担。
     */
    public List<RiderDocument> adminDocuments(ActiveTenant admin, PublicId riderId) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(riderId, "riderId");
        requireRiderProfile(admin.tenantId(), riderId);
        return documents.findByRider(admin.tenantId(), riderId);
    }

    // ------------------------------------------------------------------ S3：审批结果事件

    /**
     * 发布骑手审批结果事件（outbox 落库，由 durable worker 投递到 trade 队列）。
     *
     * <p>事件与档案 CAS 在同一事务里落 outbox——审批事实不会因为进程崩溃而"落库了却没通知骑手"。
     * 通知失败不阻塞审批：事件由 outbox 重投，骑手端最终一致性收到站内信。
     */
    private void publishRiderEvent(EventKind kind, long tenantId, PublicId riderId, PublicId adminId,
                                   String traceId, Map<String, String> payload) {
        events.publish(DomainEventEnvelope.of(kind, identifiers.nextPublicId().value(), riderId.value(),
                tenantId, time.now(), traceId, payload));
    }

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
        // S2: 客户端传来的 mediaId 必须先过媒体事实校验——同租户、上传人=本人、审核通过、
        // 未隔离、未删除。此前 mediaId 直接落库，不校验媒体是否存在/是否本人上传/是否过审，
        // 等于让骑手用任意媒体 ID（甚至别人的图）冒充证件。校验口径与跑腿阶段证据
        // （ErrandEvidenceService#submitInTx）共用同一个 ErrandEvidenceMediaPort。
        media.requireUsableEvidence(actor.tenantId(), submission.mediaId(), riderId);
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

    private void ensureProfileForTrainingAttempt(ActiveTenant actor, Instant now) {
        if (profiles.findByRider(actor.tenantId(), actor.actorId()).isPresent()) return;
        RiderSelfService draft = RiderSelfService.enroll(actor.actorId(), actor.tenantId(), List.of(), null,
                false, null, now);
        if (!profiles.insert(draft)) {
            // 首次考试与同账号另一条建档请求并发时，只有一个 INSERT 获胜；不能以空档案或跨校行继续。
            requireProfile(actor, now);
        }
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
     * <p>日窗口统一由 {@link RiderServiceDay} 定义（P3-31）：此前本方法自己手算了一份同样的
     * UTC 日窗口，与抢单写路径的 {@code RiderServiceDay.containing} 各算各的。当前两份都是
     * "UTC 零点 → 次日零点"、行为暂无分歧，但等真要换成分校本地日（须先给 {@code school} 补
     * timezone 列）时，漏改一处就会让"我能接单吗"与"抢单时判定的配额"给出两个不同的"今天"。
     * 判据与理由见 {@link RiderServiceDay} 的类注释（配额窗口必须与可服务时段窗口同一条时间轴）。
     */
    private int acceptedToday(ActiveTenant actor, Instant now) {
        RiderServiceDay day = RiderServiceDay.containing(now);
        return orders.countAcceptedBetween(actor.tenantId(), actor.actorId(), day.from(), day.to());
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
                currentTermsVersion, standing.deniedReason(), standing.evaluatedAt());
    }
}
