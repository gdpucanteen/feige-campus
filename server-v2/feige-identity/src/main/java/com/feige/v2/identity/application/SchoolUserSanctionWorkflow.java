package com.feige.v2.identity.application;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.domain.HighRiskAction;
import com.feige.v2.identity.domain.SchoolUserSanction;
import com.feige.v2.identity.port.SchoolUserSanctionRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/** 校级个人处分建单、定向解除、本人回执与申诉。所有写路径在事务内重核租户关系和版本。 */
public final class SchoolUserSanctionWorkflow {

    public static final String DIRECTORY_SOURCE = "ADMIN_USER_DIRECTORY";

    private final SchoolUserSanctionRepository store;
    private final SanctionSecondFactor secondFactor;
    private final Function<ActiveTenant, Set<String>> permissionKeys;
    private final TimeProvider time;
    private final UnitOfWork tx;

    public SchoolUserSanctionWorkflow(SchoolUserSanctionRepository store, AdminMfaService mfa,
            AdminPermissionService permissions, TimeProvider time, UnitOfWork tx) {
        this.store = Objects.requireNonNull(store);
        Objects.requireNonNull(mfa);
        Objects.requireNonNull(permissions);
        this.secondFactor = (actor, context, code) ->
                mfa.requireSecondFactor(actor, context, HighRiskAction.SCHOOL_USER_SANCTION, code);
        this.permissionKeys = actor -> permissions.effectivePermissions(actor).keys();
        this.time = Objects.requireNonNull(time);
        this.tx = Objects.requireNonNull(tx);
    }

    @FunctionalInterface
    private interface SanctionSecondFactor {
        void require(ActiveTenant actor, RequestContext context, String code);
    }

    public record CreateCommand(PublicId subjectId, String sourceType, String sourceId, String sourceRole,
            Set<BusinessAction> actions, Instant startsAt, Instant endsAt, String publicReason,
            String internalEvidence, String caseReference, String otpCode) {
        public CreateCommand {
            Objects.requireNonNull(subjectId);
            actions = actions == null ? Set.of() : Set.copyOf(actions);
        }

        @Override public String toString() { return "SchoolUserSanctionCreateCommand[redacted]"; }
    }

    public record RevokeCommand(PublicId sanctionId, long expectedVersion, String sourceType,
            String sourceId, String sourceRole, String publicReason, String internalEvidence,
            String caseReference, String otpCode) {
        public RevokeCommand { Objects.requireNonNull(sanctionId); }
        @Override public String toString() { return "SchoolUserSanctionRevokeCommand[redacted]"; }
    }

    public record AppealCommand(PublicId sanctionId, String reason) {
        public AppealCommand { Objects.requireNonNull(sanctionId); }
        @Override public String toString() { return "SchoolUserSanctionAppealCommand[redacted]"; }
    }

    public record AppealDecisionCommand(PublicId appealId, long expectedAppealVersion,
            long expectedSanctionVersion, boolean uphold, String reviewReason, String otpCode) {
        public AppealDecisionCommand { Objects.requireNonNull(appealId); }
        @Override public String toString() { return "SchoolUserSanctionAppealDecisionCommand[redacted]"; }
    }

    public record Receipt(PublicId sanctionId, long version, boolean replayed) {}

    public record ActionPreview(String actionKey, String label, int overlappingSanctions) {}

    public record Preview(PublicId subjectId, Instant startsAt, Instant endsAt,
            List<ActionPreview> actions, String appealPath, List<String> fulfillmentPaths) {
        public Preview { actions = List.copyOf(actions); fulfillmentPaths = List.copyOf(fulfillmentPaths); }
    }

    public record AdminView(PublicId sanctionId, PublicId subjectId, Set<BusinessAction> actions,
            Instant startsAt, Instant endsAt, Instant revokedAt, String publicReason,
            String internalEvidence, String caseReference, PublicId operatorId, long version) {
        public AdminView { actions = Set.copyOf(actions); }
    }

    public record SelfReceipt(PublicId sanctionId, Set<BusinessAction> actions, Instant startsAt,
            Instant endsAt, Instant revokedAt, String publicReason, long version, boolean active,
            String appealPath, List<String> fulfillmentPaths, List<ActionLabel> actionLabels,
            String appealStatus, Instant appealSubmittedAt, Instant appealReviewedAt, String appealReviewReason) {
        public SelfReceipt {
            actions = Set.copyOf(actions);
            fulfillmentPaths = List.copyOf(fulfillmentPaths);
            actionLabels = List.copyOf(actionLabels);
        }
    }

    public record ActionLabel(String actionKey, String label) {}

    public Receipt create(ActiveTenant actor, RequestContext context, CreateCommand command) {
        authorizeAdmin(actor);
        requireIdempotency(context);
        validateCreate(command);
        Instant now = time.now();
        PublicId sanctionId = PublicId.random();
        String key = context.idempotencyKey().value();
        String digest = digest("CREATE", command.subjectId(), new java.util.TreeSet<>(command.actions()),
                command.startsAt(), command.endsAt(), command.publicReason(), command.internalEvidence(),
                command.caseReference(), command.sourceType(), command.sourceId(), command.sourceRole());
        return tx.inTransaction(() -> {
            store.lockDirectorySubject(actor.tenantId(), command.subjectId(), command.sourceType(),
                    command.sourceId(), command.sourceRole());
            requireActionPermissions(actor, command.actions());
            var previous = store.command(actor.tenantId(), actor.actorId(), "CREATE", key);
            if (previous.isPresent()) {
                var logged = previous.orElseThrow();
                if (!digest.equals(logged.digest())) throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键对应的处分参数已变化");
                return new Receipt(logged.sanctionId(), logged.version(), true);
            }
            secondFactor.require(actor, context, command.otpCode());
            var sanction = new SchoolUserSanction(sanctionId, actor.tenantId(), command.subjectId(),
                    command.actions(), command.startsAt(), command.endsAt(), command.publicReason(),
                    command.internalEvidence(), command.caseReference(), actor.actorId(), 1L, now, null);
            store.create(sanction, key, digest, command.sourceType(), command.sourceId(), command.sourceRole());
            return new Receipt(sanctionId, 1L, false);
        });
    }

    public Preview preview(ActiveTenant actor, CreateCommand command) {
        authorizeAdmin(actor);
        validateCreate(command);
        return tx.inTransaction(() -> {
            store.lockDirectorySubject(actor.tenantId(), command.subjectId(), command.sourceType(),
                    command.sourceId(), command.sourceRole());
            requirePermission(actor, "users.sanctions.read");
            requireActionPermissions(actor, command.actions());
            var counts = store.countOverlaps(actor.tenantId(), command.subjectId(),
                    command.startsAt(), command.endsAt());
            var previews = command.actions().stream().sorted(java.util.Comparator.comparing(action -> action.key))
                    .map(action -> new ActionPreview(action.key, action.label, counts.getOrDefault(action, 0)))
                    .toList();
            return new Preview(command.subjectId(), command.startsAt(), command.endsAt(), previews,
                    "/api/v2/me/sanctions", fulfillmentPaths(command.actions()));
        });
    }

    public Receipt revoke(ActiveTenant actor, RequestContext context, RevokeCommand command) {
        authorizeAdmin(actor);
        requireIdempotency(context);
        validateRevoke(command);
        String key = context.idempotencyKey().value();
        String digest = digest("REVOKE", command.sanctionId(), command.expectedVersion(), command.publicReason(),
                command.internalEvidence(), command.caseReference(), command.sourceType(), command.sourceId(), command.sourceRole());
        return tx.inTransaction(() -> {
            var current = store.find(actor.tenantId(), command.sanctionId())
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("本校处分不存在"));
            store.lockDirectorySubject(actor.tenantId(), current.subjectId(), command.sourceType(),
                    command.sourceId(), command.sourceRole());
            requireActionPermissions(actor, current.actions());
            var previous = store.command(actor.tenantId(), actor.actorId(), "REVOKE", key);
            if (previous.isPresent()) {
                var logged = previous.orElseThrow();
                if (!digest.equals(logged.digest())) throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键对应的解除参数已变化");
                return new Receipt(logged.sanctionId(), logged.version(), true);
            }
            if (current.version() != command.expectedVersion()) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("处分版本已变化，请刷新后重试");
            }
            if (current.revokedAt() != null) throw ErrorCode.CONFLICT.of("该处分已解除");
            secondFactor.require(actor, context, command.otpCode());
            var saved = store.revoke(actor.tenantId(), command.sanctionId(), actor.actorId(),
                    command.expectedVersion(), time.now(), command.publicReason(), command.internalEvidence(),
                    command.caseReference(), key, digest, command.sourceType(), command.sourceId(), command.sourceRole());
            return new Receipt(saved.id(), saved.version(), false);
        });
    }

    public CursorPage<AdminView> history(ActiveTenant actor, PublicId subjectId,
            String sourceType, String sourceId, String sourceRole, String cursor, int limit) {
        authorizeAdmin(actor);
        PublicId anchor = validatePage(cursor, limit);
        return tx.inTransaction(() -> {
            store.lockDirectorySubject(actor.tenantId(), subjectId, sourceType, sourceId, sourceRole);
            requirePermission(actor, "users.sanctions.read");
            return toPage(store.page(actor.tenantId(), subjectId, anchor, limit + 1, null),
                    limit, SchoolUserSanctionWorkflow::adminView);
        });
    }

    public CursorPage<SelfReceipt> mine(ActiveTenant actor, String cursor, int limit) {
        if (actor.actorId() == null) throw ErrorCode.TENANT_CONTEXT_MISSING.of("需要本人登录");
        PublicId anchor = validatePage(cursor, limit);
        Instant now = time.now();
        var sanctions = store.page(actor.tenantId(), actor.actorId(), anchor, limit + 1, now);
        var appealSummaries = store.latestAppeals(actor.tenantId(), actor.actorId(),
                sanctions.stream().map(SchoolUserSanction::id).toList());
        return toPage(sanctions, limit,
                row -> {
                    var appeal = appealSummaries.get(row.id());
                    return new SelfReceipt(row.id(), row.actions(), row.startsAt(), row.endsAt(), row.revokedAt(),
                        row.publicReason(), row.version(), row.activeAt(now),
                        "/api/v2/me/sanctions/" + row.id() + "/appeals", fulfillmentPaths(row.actions()),
                        row.actions().stream().sorted(java.util.Comparator.comparing((BusinessAction action) -> action.key))
                                .map(action -> new ActionLabel(action.key, action.label)).toList(),
                        appeal == null ? null : appeal.status(), appeal == null ? null : appeal.submittedAt(),
                        appeal == null ? null : appeal.reviewedAt(), appeal == null ? null : appeal.reviewReason());
                });
    }

    public CursorPage<SchoolUserSanctionRepository.SanctionAppeal> appeals(ActiveTenant actor,
            String cursor, int limit) {
        authorizeAdmin(actor);
        PublicId anchor = validatePage(cursor, limit);
        return tx.inTransaction(() -> {
            requirePermission(actor, "users.sanctions.read");
            var permissionsForActor = permissionKeys.apply(actor);
            var permittedActionKeys = java.util.Arrays.stream(BusinessAction.values())
                    .filter(action -> action.wiring == BusinessAction.Wiring.CONFIGURABLE)
                    .map(action -> action.key)
                    .filter(actionKey -> permissionsForActor.contains("users.sanction." + actionKey))
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
            var rows = store.appeals(actor.tenantId(), "OPEN", anchor, limit + 1, permittedActionKeys);
            boolean hasMore = rows.size() > limit;
            return CursorPage.of(rows.stream().limit(limit).toList(),
                    hasMore ? rows.get(limit - 1).appealId().value() : null);
        });
    }

    public SchoolUserSanctionRepository.SanctionAppeal decideAppeal(ActiveTenant actor,
            RequestContext context, AppealDecisionCommand command) {
        authorizeAdmin(actor);
        requireIdempotency(context);
        if (command.expectedAppealVersion() < 1 || command.expectedSanctionVersion() < 1
                || blank(command.reviewReason(), 512)) {
            throw ErrorCode.VALIDATION_FAILED.of("申诉裁决需要有效版本与不超过512字的理由");
        }
        requirePermission(actor, "users.sanctions.manage");
        String key = context.idempotencyKey().value();
        String operation = command.uphold() ? "APPEAL_UPHELD" : "APPEAL_REJECTED";
        String digest = digest(operation, command.appealId(), command.expectedAppealVersion(),
                command.expectedSanctionVersion(), command.reviewReason());
        return tx.inTransaction(() -> {
            var appeal = store.findAppeal(actor.tenantId(), command.appealId())
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("申诉不存在"));
            requirePermission(actor, "users.sanctions.read");
            requireActionPermissions(actor, appeal.actions());
            var previous = store.command(actor.tenantId(), actor.actorId(), "APPEAL_DECISION", key);
            if (previous.isPresent()) {
                var logged = previous.orElseThrow();
                if (!digest.equals(logged.digest())) throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键对应的申诉裁决参数已变化");
                return store.findAppeal(actor.tenantId(), command.appealId())
                        .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("申诉不存在"));
            }
            secondFactor.require(actor, context, command.otpCode());
            return store.decideAppeal(actor.tenantId(), command.appealId(), actor.actorId(),
                    command.expectedAppealVersion(), command.expectedSanctionVersion(), command.uphold(),
                    command.reviewReason(), time.now(), key, digest);
        });
    }

    private static PublicId validatePage(String cursor, int limit) {
        if (limit < 1 || limit > 100) throw ErrorCode.VALIDATION_FAILED.of("limit 必须在 1 至 100 之间");
        if (cursor == null) return null;
        if (!PublicId.isValid(cursor)) throw ErrorCode.VALIDATION_FAILED.of("cursor 必须是合法 UUIDv7");
        return PublicId.parse(cursor);
    }

    private static <T> CursorPage<T> toPage(List<SchoolUserSanction> rows, int limit,
            Function<SchoolUserSanction, T> mapper) {
        boolean hasMore = rows.size() > limit;
        return CursorPage.of(rows.stream().limit(limit).map(mapper).toList(),
                hasMore ? rows.get(limit - 1).id().value() : null);
    }

    public Receipt appeal(ActiveTenant actor, RequestContext context, AppealCommand command) {
        if (actor.actorId() == null) throw ErrorCode.TENANT_CONTEXT_MISSING.of("需要本人登录");
        requireIdempotency(context);
        if (command.reason() == null || command.reason().isBlank() || command.reason().length() > 2000) {
            throw ErrorCode.VALIDATION_FAILED.of("申诉理由必须为1至2000字");
        }
        String key = context.idempotencyKey().value();
        String digest = digest("APPEAL", command.sanctionId(), command.reason());
        return tx.inTransaction(() -> {
            var sanction = store.find(actor.tenantId(), command.sanctionId())
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("处分不存在"));
            if (!sanction.subjectId().equals(actor.actorId())) throw ErrorCode.RESOURCE_NOT_FOUND.of("处分不存在");
            var previous = store.command(actor.tenantId(), actor.actorId(), "APPEAL", key);
            if (previous.isPresent()) {
                var logged = previous.orElseThrow();
                if (!digest.equals(logged.digest())) throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键对应的申诉内容已变化");
                return new Receipt(logged.sanctionId(), logged.version(), true);
            }
            store.createAppeal(actor.tenantId(), actor.actorId(), sanction.id(), command.reason(), time.now(), key, digest);
            return new Receipt(sanction.id(), sanction.version(), false);
        });
    }

    private static AdminView adminView(SchoolUserSanction row) {
        return new AdminView(row.id(), row.subjectId(), row.actions(), row.startsAt(), row.endsAt(), row.revokedAt(),
                row.publicReason(), row.internalEvidence(), row.caseReference(), row.operatorId(), row.version());
    }

    private static void authorizeAdmin(ActiveTenant actor) {
        if (actor.actorId() == null || actor.role() == null || !actor.role().schoolAdministrator()) {
            throw ErrorCode.ACCESS_DENIED.of("需要校级用户处分管理权限");
        }
    }

    private void requireActionPermissions(ActiveTenant actor, Set<BusinessAction> actions) {
        var keys = permissionKeys.apply(actor);
        for (var action : actions) {
            if (!keys.contains("users.sanction." + action.key)) {
                throw ErrorCode.ACCESS_DENIED.of("缺少该处分动作的专项写权限");
            }
        }
    }

    private void requirePermission(ActiveTenant actor, String permission) {
        if (!permissionKeys.apply(actor).contains(permission)) {
            throw ErrorCode.ACCESS_DENIED.of("缺少处分查看权限");
        }
    }

    private static void requireIdempotency(RequestContext context) {
        if (context == null || !context.hasIdempotencyKey()) throw ErrorCode.VALIDATION_FAILED.of("缺少幂等键");
    }

    private static void validateCreate(CreateCommand command) {
        if (command.actions().isEmpty() || command.startsAt() == null) throw ErrorCode.VALIDATION_FAILED.of("至少选择一个动作并设置开始时刻");
        if (command.actions().stream().anyMatch(action -> action.wiring != BusinessAction.Wiring.CONFIGURABLE)) {
            throw ErrorCode.VALIDATION_FAILED.of("所选动作当前不可配置处分");
        }
        if (!directorySource(command.sourceType(), command.sourceId(), command.sourceRole(), command.subjectId())) {
            throw ErrorCode.VALIDATION_FAILED.of("处分来源无效或与目标账号不符");
        }
        new SchoolUserSanction(PublicId.random(), 1, command.subjectId(), command.actions(), command.startsAt(),
                command.endsAt(), command.publicReason(), command.internalEvidence(), command.caseReference(),
                PublicId.random(), 1, command.startsAt(), null);
    }

    private static void validateRevoke(RevokeCommand command) {
        if (command.expectedVersion() < 1 || !directorySource(command.sourceType(), command.sourceId(),
                command.sourceRole(), null) || blank(command.publicReason(), 512) || blank(command.internalEvidence(), 4000)
                || blank(command.caseReference(), 128)) {
            throw ErrorCode.VALIDATION_FAILED.of("解除需要有效来源、版本、理由、证据和案件编号");
        }
    }

    private static boolean directorySource(String type, String id, String role, PublicId subject) {
        return DIRECTORY_SOURCE.equals(type) && id != null && id.length() <= 128
                && "SUBJECT".equals(role) && (subject == null || subject.value().equals(id));
    }

    private static boolean blank(String value, int max) {
        return value == null || value.isBlank() || value.length() > max;
    }

    private static List<String> fulfillmentPaths(Set<BusinessAction> actions) {
        var paths = new java.util.LinkedHashSet<String>();
        if (actions.stream().anyMatch(action -> action.key.startsWith("secondhand.order.")
                || action.key.startsWith("secondhand.membership."))) {
            paths.add("/v2/pages-trade/secondhand-order/index?tab=BUYER");
            paths.add("/v2/pages-trade/secondhand-order/index?tab=SELLER");
        }
        if (actions.stream().anyMatch(action -> action.key.startsWith("errand.order.")
                || action.key.startsWith("errand.rider."))) {
            paths.add("/v2/pages-trade/errand-order/index?role=PUBLISHER");
            paths.add("/v2/pages-trade/errand-order/index?role=RIDER");
        }
        return List.copyOf(paths);
    }

    private static String digest(String operation, Object... parameters) {
        String value = operation + "|" + java.util.Arrays.deepToString(parameters);
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
