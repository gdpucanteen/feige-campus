package com.feige.v2.identity.application;

import com.feige.v2.contracts.access.*;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.domain.HighRiskAction;
import com.feige.v2.identity.port.SchoolPolicyWorkflowRepository;
import com.feige.v2.identity.port.SchoolPolicyWorkflowRepository.*;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

public final class SchoolPolicyWorkflow implements ActionDecisionPort {
    private final SchoolPolicyWorkflowRepository store;
    private final StudentVerificationApplicationService identity;
    private final AdminMfaService mfa;
    private final TimeProvider time;
    private final UnitOfWork tx;
    private final List<Restriction> restrictions;
    private static final System.Logger LOG = System.getLogger(SchoolPolicyWorkflow.class.getName());
    private long afterSchool;

    public SchoolPolicyWorkflow(SchoolPolicyWorkflowRepository store, StudentVerificationApplicationService identity,
            AdminMfaService mfa, TimeProvider time, UnitOfWork tx, List<Restriction> restrictions) {
        this.store = store;
        this.identity = identity;
        this.mfa = mfa;
        this.time = time;
        this.tx = tx;
        this.restrictions = List.copyOf(restrictions);
    }
    public record Row(String key, String label, String group, BusinessAction.Wiring wiring, String requirements,
                      ActionDecision unverified, ActionDecision verified) {}
    public record Workspace(String tenantId, long policyVersion, Revision current, Draft draft, List<Row> actions,
                            List<Revision> history, List<OperationEntry> operations, Long nextHistoryBefore, Long nextOperationBefore) {
        public Workspace {
            actions = List.copyOf(actions);
            history = List.copyOf(history);
            operations = List.copyOf(operations);
        }
    }
    public record Command(Operation operation, long expectedVersion, long expectedDraftVersion, Proposal proposal,
                          Long rollbackVersion, Instant scheduledAt, String reason, String otpCode) {
        @Override public String toString() { return "SchoolPolicyCommand[redacted]"; }
    }
    private record Result(Receipt receipt, V2Exception denied) {}

    private static void authorize(ActiveTenant actor, long school, boolean write) {
        if (!actor.role().schoolAdministrator()) throw ErrorCode.ACCESS_DENIED.of("需要学校准入管理权限");
        if (write) actor.requireSameTenant(school);
        if (!actor.viewScopeAllowed(school)) throw ErrorCode.TENANT_MISMATCH.of("学校不在授权范围");
    }

    public Workspace workspace(ActiveTenant actor, long school, Long historyBefore, Long operationBefore) {
        authorize(actor, school, false);
        return tx.inTransaction(() -> {
            var policy = identity.requirePolicy(school);
            var current = store.revision(school, policy.policyVersion());
            var history = store.history(school,historyBefore);
            var operations = store.operations(school,operationBefore);
            return new Workspace(String.valueOf(school), current.version(), current, store.draft(school),
                    rows(current.proposal(), current.version()), history.stream().limit(100).toList(),operations.stream().limit(100).toList(),
                    history.size()>100 ? history.get(99).version() : null, operations.size()>100 ? operations.get(99).draftVersion() : null);
        });
    }
    public record Preview(List<Row> actions, boolean newApplications, boolean pendingReviewContinues,
                          boolean unverifiedReader, boolean verifiedSameSchoolReader, boolean verifiedOtherSchoolReader) {
        public Preview {
            actions = List.copyOf(actions);
        }
    }
    public Preview preview(ActiveTenant actor, long school, long expectedVersion, Proposal proposal) {
        authorize(actor, school, false);
        var revision = identity.requirePolicy(school);
        checkVersion(revision.policyVersion(), expectedVersion);
        validate(proposal);
        var mode = proposal.mode();
        return new Preview(rows(proposal,expectedVersion),proposal.studentVerificationEnabled(),true,
                mode.allowsVerifiedAuthorRead(false,true), mode.allowsVerifiedAuthorRead(true,true), mode.allowsVerifiedAuthorRead(true,false));
    }
    private static List<Row> rows(Proposal proposal, long version) {
        return Arrays.stream(BusinessAction.values()).map(action -> new Row(action.key,action.label,action.group,
                action.wiring,action.requirements,evaluate(action,false,proposal,version),evaluate(action,true,proposal,version))).toList();
    }
    public record EffectiveActions(String tenantId, long policyVersion, boolean studentVerificationEnabled,
                                   String verificationStatus, String helpPath, List<ActionDecision> actions) {
        public EffectiveActions {
            actions = List.copyOf(actions);
        }
    }

    public EffectiveActions effective(ActiveTenant actor) {
        return tx.inTransaction(() -> {
            var snapshot = identity.snapshotFor(actor.actorId(), actor.tenantId());
            var revision = store.revision(actor.tenantId(), snapshot.policyVersion());
            var scoped = scopedRestrictions(actor);
            var decisions = Arrays.stream(BusinessAction.values()).map(action -> applyRestrictions(
                    new ActionRequest(actor,action,null,null),snapshot.status().verified(),revision,scoped)).toList();
            return new EffectiveActions(String.valueOf(actor.tenantId()),revision.version(),revision.proposal().studentVerificationEnabled(),
                    snapshot.status().name(),"/api/v2/contact-support",decisions);
        });
    }

    private record ReaderRules(VerificationStatus status, Revision revision) {}

    private ReaderRules currentRules(ActiveTenant actor) {
        if (actor.actorId() == null) {
            var policy = identity.requirePolicy(actor.tenantId());
            return new ReaderRules(VerificationStatus.UNVERIFIED, store.revision(actor.tenantId(), policy.policyVersion()));
        }
        var snapshot = identity.snapshotFor(actor.actorId(), actor.tenantId());
        return new ReaderRules(snapshot.status(), store.revision(actor.tenantId(), snapshot.policyVersion()));
    }

    public ActionDecision decide(ActionRequest request) {
        return tx.inTransaction(() -> {
            var rules = currentRules(request.actor());
            return applyRestrictions(request, rules.status().verified(), rules.revision(), scopedRestrictions(request.actor()));
        });
    }

    private SchoolActionDenied denial(ActionRequest request, ReaderRules rules, ActionDecision decision) {
        var status = rules.status();
        var revision = rules.revision();
        var action = request.action();
        if (decision.outcome() == ActionDecision.Outcome.CONTINUE) return null;
        var recovery = SchoolActionDenied.Recovery.SCHOOL_HELP;
        if (!status.verified() && request.actor().actorId() != null && revision.proposal().studentVerificationEnabled()
                && evaluate(action, false, revision.proposal(), revision.version()).outcome() == ActionDecision.Outcome.DENIED
                && evaluate(action, true, revision.proposal(), revision.version()).outcome() == ActionDecision.Outcome.CONTINUE) {
            recovery = status == VerificationStatus.UNVERIFIED ? SchoolActionDenied.Recovery.VERIFY
                    : SchoolActionDenied.Recovery.VERIFICATION_PROGRESS;
        }
        return new SchoolActionDenied(decision, status, recovery);
    }

    @Override
    public Reader forReadPage(ActiveTenant actor) {
        var pageRules = tx.inTransaction(() -> new PageRules(currentRules(actor), scopedRestrictions(actor)));
        var rules = pageRules.rules();
        return (objectId, peerId, actions) -> {
            for (var action : actions) {
                var request = new ActionRequest(actor, action, objectId, peerId);
                var decision = applyRestrictions(request, rules.status().verified(), rules.revision(), pageRules.restrictions());
                var denied = denial(request, rules, decision);
                if (denied != null) throw denied;
            }
        };
    }

    @Override
    public void require(ActiveTenant actor, PublicId objectId, PublicId peerId, Collection<BusinessAction> actions) {
        tx.inTransaction(() -> {
            var rules = currentRules(actor);
            var scoped = scopedRestrictions(actor);
            for (var action : actions) {
                var request = new ActionRequest(actor, action, objectId, peerId);
                var decision = applyRestrictions(request, rules.status().verified(), rules.revision(), scoped);
                var denied = denial(request, rules, decision);
                if (denied != null) throw denied;
            }
            return null;
        });
    }

    @Override
    public Map<PublicId, SchoolActionDenied> deniedTargets(ActiveTenant actor, List<Target> targets) {
        if (targets.isEmpty()) return Map.of();
        return tx.inTransaction(() -> {
            var rules = currentRules(actor);
            var scoped = scopedRestrictions(actor);
            var failures = new HashMap<PublicId, SchoolActionDenied>();
            for (var target : targets) {
                var request = new ActionRequest(actor, target.action(), target.objectId(), target.peerId());
                var decision = applyRestrictions(request, rules.status().verified(), rules.revision(), scoped);
                var denied = denial(request, rules, decision);
                if (denied != null) failures.put(target.objectId(), denied);
            }
            return Map.copyOf(failures);
        });
    }

    private ActionDecision applyRestrictions(ActionRequest request, boolean verified, Revision revision,
            List<Restriction> scoped) {
        var result = evaluate(request.action(),verified,revision.proposal(),revision.version());
        if (request.actor().actorId() != null && request.action().wiring != BusinessAction.Wiring.PROTECTED) {
            for (var rule : scoped) {
                if (rule.denied(request)) {
                    return new ActionDecision(request.action().key, rule.denialOutcome(request), result.baseline(), revision.version());
                }
            }
        }
        return result;
    }

    private List<Restriction> scopedRestrictions(ActiveTenant actor) {
        return restrictions.stream().map(rule -> rule.forRequestScope(actor)).toList();
    }

    private record PageRules(ReaderRules rules, List<Restriction> restrictions) {}
    private static ActionDecision evaluate(BusinessAction action, boolean verified, Proposal proposal, long version) {
        var baseline = verified ? action.verified : action.unverified;
        var outcome = ActionDecision.Outcome.CONTINUE;
        if (action.wiring == BusinessAction.Wiring.UNAVAILABLE) outcome = ActionDecision.Outcome.UNAVAILABLE;
        var columns = proposal.actions().get(action.key);
        if (action.wiring == BusinessAction.Wiring.CONFIGURABLE && columns != null
                && (verified ? columns.verified() : columns.unverified()) == Setting.DENY) outcome = ActionDecision.Outcome.DENIED;
        return new ActionDecision(action.key, outcome, baseline, version);
    }
    private static void validate(Proposal proposal) {
        if (proposal == null || proposal.mode() == null) throw ErrorCode.VALIDATION_FAILED.of("缺少学校策略");
        for (var entry : proposal.actions().entrySet()) {
            BusinessAction action;
            try { action = BusinessAction.fromKey(entry.getKey()); }
            catch (IllegalArgumentException unknown) { throw ErrorCode.VALIDATION_FAILED.of("未知动作"); }
            if (action.wiring != BusinessAction.Wiring.CONFIGURABLE) throw ErrorCode.VALIDATION_FAILED.of("动作暂不可配置：" + action.key);
            Columns columns = entry.getValue();
            if (columns == null || columns.verified() == null || columns.unverified() == null)
                throw ErrorCode.VALIDATION_FAILED.of("必须指定两列设置");
        }
    }
    private static void checkVersion(long current, long expected) {
        if (current != expected) throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("策略或草稿版本已变更");
    }
    public Receipt execute(ActiveTenant actor, long school, RequestContext context, Command cmd) {
        authorize(actor, school, true);
        if (!context.hasIdempotencyKey() || cmd.operation() == null || cmd.reason() == null || cmd.reason().isBlank()
                || cmd.reason().length() > 512) throw ErrorCode.VALIDATION_FAILED.of("缺少操作、幂等键或有效理由");
        if (cmd.operation() == Operation.SAVE) validate(cmd.proposal());
        String digest = digest(cmd);
        String key = context.idempotencyKey().value();
        identity.requireWritablePolicy(school);
        Result result = tx.inTransaction(() -> {
            long current = store.lock(school);
            var logged = store.logged(school, actor.actorId(), cmd.operation(), key);
            if (logged != null) {
                if (!digest.equals(logged.digest())) throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键对应的参数已变化");
                return new Result(logged.receipt(), null);
            }
            checkVersion(current, cmd.expectedVersion());
            Draft draft = store.draft(school);
            checkVersion(draft == null ? 0 : draft.version(), cmd.expectedDraftVersion());
            if (cmd.operation() != Operation.SAVE) {
                try { mfa.requireSecondFactor(actor,context,HighRiskAction.ACCESS_POLICY_CHANGE,cmd.otpCode()); }
                catch (V2Exception denied) {
                    if (denied.errorCode() == ErrorCode.AUTH_MFA_REQUIRED || denied.errorCode() == ErrorCode.AUTH_MFA_INVALID)
                        return new Result(null, denied);
                    throw denied;
                }
            }
            var saved = transition(actor.actorId(),school,current,draft,cmd,context.traceId());
            store.log(school,actor.actorId(),key,digest,cmd.operation(),cmd.reason(),time.now(),cmd.scheduledAt(),cmd.rollbackVersion(),saved);
            return new Result(saved,null);
        });
        if (result.denied() != null) throw result.denied();
        return result.receipt();
    }
    private Receipt transition(PublicId actor,long school,long current,Draft draft,Command cmd,String trace) {
        long next = cmd.expectedDraftVersion() + 1;
        Proposal proposal;
        String status;
        Instant due = null;
        switch (cmd.operation()) {
            case SAVE -> {
                if (draft != null && "SCHEDULED".equals(draft.status()))
                    throw ErrorCode.CONFLICT.of("请先取消当前预约，再编辑草稿");
                proposal = cmd.proposal();
                status = "DRAFT";
            }
            case ROLLBACK -> {
                if (cmd.rollbackVersion() == null || cmd.rollbackVersion() >= current) throw ErrorCode.VALIDATION_FAILED.of("请选择旧版本");
                proposal = store.revision(school,cmd.rollbackVersion()).proposal();
                publish(school,current,proposal,actor,cmd.reason(),trace);
                current++;
                status = "PUBLISHED";
            }
            case CANCEL -> {
                if (draft == null || !"SCHEDULED".equals(draft.status())) throw ErrorCode.CONFLICT.of("没有该预约");
                status = "CANCELLED";
                proposal = draft.proposal();
            }
            case PUBLISH, SCHEDULE -> {
                boolean retry = draft != null && "FAILED".equals(draft.status()) && cmd.operation() == Operation.SCHEDULE;
                if (draft == null || !retry && !Set.of("DRAFT","SCHEDULED").contains(draft.status()))
                    throw ErrorCode.CONFLICT.of("请先保存草稿");
                checkVersion(current,draft.baseVersion());
                proposal = draft.proposal();
                validate(proposal);
                if (cmd.operation() == Operation.SCHEDULE) {
                    due = cmd.scheduledAt();
                    if (due == null || !due.isAfter(time.now())) throw ErrorCode.VALIDATION_FAILED.of("预约时间须晚于当前时间");
                    status = "SCHEDULED";
                } else {
                    publish(school,current,proposal,actor,cmd.reason(),trace);
                    current++;
                    status = "PUBLISHED";
                }
            }
            default -> throw new IllegalStateException();
        }
        store.saveDraft(school,new Draft(next,current,proposal,status,due,actor.value(),cmd.reason()));
        return new Receipt(current,next);
    }
    private void publish(long school,long current,Proposal proposal,PublicId actor,String reason,String trace) {
        validate(proposal);
        store.publish(school,current,proposal,actor,reason,time.now());
        identity.workflowPublished(school,actor,trace);
    }
    public synchronized void dispatchDue() {
        var appointments = store.due(time.now(),afterSchool);
        if (appointments.isEmpty() && afterSchool != 0) {
            afterSchool = 0;
            appointments = store.due(time.now(),0);
        }
        for (var appointment : appointments) {
            // Advance even if the failure receipt cannot be persisted. The following batch can reach another school.
            afterSchool = appointment.school();
            try {
                tx.inTransaction(() -> { dispatch(appointment); return null; });
            } catch (RuntimeException failure) {
                recordFailure(appointment,failure);
            }
        }
    }

    private void dispatch(Appointment appointment) {
        long school = appointment.school();
        long current = store.lock(school);
        var draft = store.draft(school);
        if (!matches(appointment,draft) || draft.scheduledAt().isAfter(time.now())
                || draft.retryAt() != null && draft.retryAt().isAfter(time.now())) return;
        String status = "SUPERSEDED";
        if (current == draft.baseVersion()) {
            identity.requireWritablePolicy(school);
            publish(school,current,draft.proposal(),PublicId.parse(draft.actor()),draft.reason(),"policy-scheduled-"+school);
            current++;
            status = "PUBLISHED";
        }
        store.saveDraft(school,new Draft(draft.version()+1,current,draft.proposal(),status,null,draft.actor(),draft.reason()));
    }

    private static boolean matches(Appointment appointment,Draft draft) {
        return draft != null && "SCHEDULED".equals(draft.status()) && draft.version()==appointment.draftVersion();
    }

    private void recordFailure(Appointment appointment, RuntimeException failure) {
        var code = failure instanceof V2Exception denied ? denied.errorCode() : ErrorCode.INTERNAL_ERROR;
        LOG.log(System.Logger.Level.WARNING,"学校策略预约未执行 school={0} draft={1} code={2}",
                appointment.school(),appointment.draftVersion(),code.name());
        try {
            tx.inTransaction(() -> {
                long current = store.lock(appointment.school());
                var draft = store.draft(appointment.school());
                if (!matches(appointment,draft)) return null;
                int attempts = draft.attempts() + 1;
                String status = current != draft.baseVersion() ? "SUPERSEDED"
                        : code == ErrorCode.TENANT_DISABLED || attempts >= 3 ? "FAILED" : "SCHEDULED";
                Instant retryAt = "SCHEDULED".equals(status) ? time.now().plusSeconds(30L * attempts) : null;
                store.saveDraft(appointment.school(),new Draft(draft.version()+1,draft.baseVersion(),draft.proposal(),
                        status,draft.scheduledAt(),draft.actor(),draft.reason(),attempts,code.name(),retryAt));
                return null;
            });
        } catch (RuntimeException storageFailure) {
            LOG.log(System.Logger.Level.ERROR,"学校策略预约失败回执写入失败 school={0} draft={1}",
                    appointment.school(),appointment.draftVersion());
        }
    }

    private static String digest(Command cmd) {
        // Length prefix free text so different reasons cannot collide with neighbouring fields.
        var p = cmd.proposal();
        String params = cmd.operation()+"|"+cmd.expectedVersion()+"|"+cmd.expectedDraftVersion()+"|"+cmd.rollbackVersion()+"|"
                +cmd.scheduledAt()+"|"+(p == null ? "" : p.mode()+"|"+p.studentVerificationEnabled()+"|"+new TreeMap<>(p.actions()))
                +"|"+cmd.reason().length()+"|"+cmd.reason();
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(params.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
