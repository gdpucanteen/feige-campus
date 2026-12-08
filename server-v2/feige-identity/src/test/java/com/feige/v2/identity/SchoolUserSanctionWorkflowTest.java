package com.feige.v2.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.AdminMfaService;
import com.feige.v2.identity.application.AdminPermissionService;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.application.SchoolUserSanctionWorkflow;
import com.feige.v2.identity.domain.SchoolUserSanction;
import com.feige.v2.identity.port.SchoolUserSanctionRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SchoolUserSanctionWorkflowTest {

    private static final Instant NOW = Instant.parse("2026-11-30T05:00:00Z");

    @Test
    void revokingOneOverlappingRecordLeavesTheOtherActionRestrictionInPlace() {
        var actor = schoolAdmin();
        var store = new MemoryStore();
        var workflow = workflow(store);
        var first = workflow.create(actor, context("create-001"), createCommand(actor.actorId(),
                BusinessAction.FORUM_POST_NORMAL, "forum-case-1"));
        var second = workflow.create(actor, context("create-002"), createCommand(actor.actorId(),
                BusinessAction.FORUM_POST_NORMAL, "forum-case-2"));
        var effectiveBefore = store.effectiveActions(actor.tenantId(), actor.actorId(), NOW);

        workflow.revoke(actor, context("revoke-001"), revokeCommand(first.sanctionId(), 1));

        assertThat(effectiveBefore).contains(BusinessAction.FORUM_POST_NORMAL);
        assertThat(store.effectiveActions(actor.tenantId(), actor.actorId(), NOW))
                .containsExactly(BusinessAction.FORUM_POST_NORMAL);
        assertThat(store.find(actor.tenantId(), first.sanctionId()).orElseThrow().revokedAt()).isEqualTo(NOW);
        assertThat(store.find(actor.tenantId(), second.sanctionId()).orElseThrow().revokedAt()).isNull();
    }

    @Test
    void staleVersionCannotRevokeAndRepeatedKeyWithChangedPayloadIsRejected() {
        var actor = schoolAdmin();
        var store = new MemoryStore();
        var workflow = workflow(store);
        var created = workflow.create(actor, context("create-003"), createCommand(actor.actorId(),
                BusinessAction.DM_MESSAGE_SEND, "dm-case-1"));
        workflow.revoke(actor, context("revoke-002"), revokeCommand(created.sanctionId(), 1));

        assertThatThrownBy(() -> workflow.revoke(actor, context("revoke-003"),
                revokeCommand(created.sanctionId(), 1)))
                .hasMessageContaining("版本已变化");
        assertThatThrownBy(() -> workflow.create(actor, context("create-003"), createCommand(actor.actorId(),
                BusinessAction.DM_MESSAGE_SEND, "changed-case")))
                .hasMessageContaining("幂等键对应的处分参数已变化");
    }

    @Test
    void previewReadsCountsWithoutLoadingSensitiveHistory() {
        var actor = schoolAdmin();
        var store = new MemoryStore() {
            @Override public Map<BusinessAction, Integer> countOverlaps(long schoolId, PublicId subjectId,
                    Instant startsAt, Instant endsAt) {
                assertThat(schoolId).isEqualTo(actor.tenantId());
                assertThat(subjectId).isEqualTo(actor.actorId());
                assertThat(startsAt).isEqualTo(NOW.minusSeconds(1));
                assertThat(endsAt).isEqualTo(NOW.plusSeconds(3600));
                return Map.of(BusinessAction.FORUM_POST_NORMAL, 3);
            }

            @Override public List<SchoolUserSanction> list(long schoolId, PublicId subjectId) {
                throw new AssertionError("preview loaded the full history");
            }
        };
        var action = BusinessAction.FORUM_POST_NORMAL;
        var preview = workflow(store).preview(actor, createCommand(actor.actorId(), action, "case-preview"));

        assertThat(preview.actions()).containsExactly(new SchoolUserSanctionWorkflow.ActionPreview(
                action.key, action.label, 3));
    }

    @Test
    void myHistoryUsesTrustedScopeAndLastReturnedRowAsTheCursor() {
        var actor = schoolAdmin();
        var first = sanctionFor(actor);
        var second = sanctionFor(actor);
        var store = new MemoryStore() {
            @Override public List<SchoolUserSanction> page(long schoolId, PublicId subjectId, PublicId cursor,
                    int limit, Instant startedBy) {
                assertThat(schoolId).isEqualTo(actor.tenantId());
                assertThat(subjectId).isEqualTo(actor.actorId());
                assertThat(limit).isEqualTo(2);
                assertThat(startedBy).isEqualTo(NOW);
                if (cursor == null) return List.of(first, second);
                assertThat(cursor).isEqualTo(first.id());
                return List.of(second);
            }
        };
        var workflow = workflow(store);

        var page = workflow.mine(actor, null, 1);
        assertThat(page.items()).extracting(SchoolUserSanctionWorkflow.SelfReceipt::sanctionId).containsExactly(first.id());
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).isEqualTo(first.id().value());
        var last = workflow.mine(actor, page.nextCursor(), 1);
        assertThat(last.items()).extracting(SchoolUserSanctionWorkflow.SelfReceipt::sanctionId).containsExactly(second.id());
        assertThat(last.hasMore()).isFalse();
        assertThat(last.nextCursor()).isNull();
    }

    @Test
    void historyRejectsInvalidCursorAndOutOfRangeLimitBeforeQueryingSanctions() {
        var actor = schoolAdmin();
        var workflow = workflow(new MemoryStore());

        assertThatThrownBy(() -> workflow.mine(actor, "invalid", 20)).hasMessageContaining("cursor");
        assertThatThrownBy(() -> workflow.mine(actor, null, 0)).hasMessageContaining("limit");
        assertThatThrownBy(() -> workflow.history(actor, actor.actorId(), SchoolUserSanctionWorkflow.DIRECTORY_SOURCE,
                actor.actorId().value(), "SUBJECT", null, 101)).hasMessageContaining("limit");
    }

    @Test
    void appealQueueSkipsRowsOutsideOperatorActionPermissionsBeforePageLimit() {
        var actor = schoolAdmin();
        var store = new MemoryStore();
        store.queuedAppeals.add(appealFor(BusinessAction.DM_MESSAGE_SEND));
        store.queuedAppeals.add(appealFor(BusinessAction.FORUM_POST_NORMAL));
        var mfa = mock(AdminMfaService.class);
        var permissions = mock(AdminPermissionService.class);
        when(permissions.effectivePermissions(org.mockito.ArgumentMatchers.any()))
                .thenReturn(AdminPermissionService.EffectivePermissions.builtIn(Set.of(
                        "users.sanctions.read", "users.sanction.forum.post.normal")));
        var workflow = new SchoolUserSanctionWorkflow(store, mfa, permissions, () -> NOW,
                UnitOfWork.passthrough());

        var page = workflow.appeals(actor, null, 1);

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().actions()).containsExactly(BusinessAction.FORUM_POST_NORMAL);
        assertThat(page.hasMore()).isFalse();
        assertThat(store.lastAppealPermissionFilter).containsExactly("forum.post.normal");
    }

    private static SchoolUserSanctionRepository.SanctionAppeal appealFor(BusinessAction action) {
        return new SchoolUserSanctionRepository.SanctionAppeal(PublicId.random(), PublicId.random(),
                PublicId.random(), "申诉理由", "OPEN", NOW, null, null, null, 1, 1, Set.of(action),
                List.of(new SchoolUserSanctionRepository.ActionLabel(action.key, action.label)),
                NOW.minusSeconds(1), NOW.plusSeconds(60), null, "公开理由");
    }

    private static SchoolUserSanction sanctionFor(ActiveTenant actor) {
        return new SchoolUserSanction(PublicId.random(), actor.tenantId(), actor.actorId(),
                Set.of(BusinessAction.FORUM_POST_NORMAL), NOW, null, "本人可见理由",
                "内部证据摘要", "case-page", actor.actorId(), 1, NOW, null);
    }

    private static SchoolUserSanctionWorkflow workflow(MemoryStore store) {
        var mfa = mock(AdminMfaService.class);
        var permissions = mock(AdminPermissionService.class);
        when(permissions.effectivePermissions(org.mockito.ArgumentMatchers.any()))
                .thenReturn(AdminPermissionService.EffectivePermissions.builtIn(Set.of(
                        "users.sanctions.read", "users.sanctions.manage",
                        "users.sanction.forum.post.normal", "users.sanction.dm.message.send")));
        TimeProvider time = () -> NOW;
        return new SchoolUserSanctionWorkflow(store, mfa, permissions, time, UnitOfWork.passthrough());
    }

    private static ActiveTenant schoolAdmin() {
        return new ActiveTenant(PublicId.random(), 51L, 51L, ActorRole.SCHOOL_ADMIN, 1L, Set.of());
    }

    private static RequestContext context(String key) {
        return RequestContext.of("trace-11d").withIdempotencyKey(IdempotencyKey.of(key));
    }

    private static SchoolUserSanctionWorkflow.CreateCommand createCommand(PublicId subject,
            BusinessAction action, String caseReference) {
        return new SchoolUserSanctionWorkflow.CreateCommand(subject,
                SchoolUserSanctionWorkflow.DIRECTORY_SOURCE, subject.value(), "SUBJECT", Set.of(action),
                NOW.minusSeconds(1), NOW.plusSeconds(3600), "本人可见理由", "内部证据摘要", caseReference, "123456");
    }

    private static SchoolUserSanctionWorkflow.RevokeCommand revokeCommand(PublicId sanctionId, long version) {
        return new SchoolUserSanctionWorkflow.RevokeCommand(sanctionId, version,
                SchoolUserSanctionWorkflow.DIRECTORY_SOURCE, "source-placeholder", "SUBJECT",
                "解除理由", "解除证据", "case-revoke", "123456");
    }

    private static class MemoryStore implements SchoolUserSanctionRepository {
        private final Map<PublicId, SchoolUserSanction> sanctions = new HashMap<>();
        private final Map<String, CommandReceipt> commands = new HashMap<>();
        private final List<SanctionAppeal> queuedAppeals = new ArrayList<>();
        private List<String> lastAppealPermissionFilter = List.of();

        @Override public List<SanctionAppeal> appeals(long schoolId, String status, PublicId cursor, int limit,
                Set<String> permittedActionKeys) {
            lastAppealPermissionFilter = List.copyOf(permittedActionKeys);
            return queuedAppeals.stream()
                    .filter(appeal -> appeal.actions().stream().allMatch(action -> permittedActionKeys.contains(action.key)))
                    .limit(limit).toList();
        }

        @Override public Set<BusinessAction> effectiveActions(long schoolId, PublicId subjectId, Instant now) {
            return SchoolUserSanction.effectiveActions(list(schoolId, subjectId), now);
        }

        @Override public void lockDirectorySubject(long schoolId, PublicId subjectId, String sourceType,
                String sourceId, String sourceRole) {
            if (!SchoolUserSanctionWorkflow.DIRECTORY_SOURCE.equals(sourceType)
                    || !subjectId.value().equals(sourceId) && !"source-placeholder".equals(sourceId)
                    || !"SUBJECT".equals(sourceRole)) throw new AssertionError("trusted source resolution failed");
        }

        @Override public Optional<CommandReceipt> command(long schoolId, PublicId actorId,
                String operation, String requestKey) {
            return Optional.ofNullable(commands.get(actorId.value() + ":" + operation + ":" + requestKey));
        }

        @Override public Optional<SchoolUserSanction> find(long schoolId, PublicId sanctionId) {
            return Optional.ofNullable(sanctions.get(sanctionId));
        }

        public List<SchoolUserSanction> list(long schoolId, PublicId subjectId) {
            return sanctions.values().stream().filter(row -> row.schoolId() == schoolId
                    && row.subjectId().equals(subjectId)).toList();
        }

        @Override public void create(SchoolUserSanction sanction, String requestKey, String requestDigest,
                String sourceType, String sourceId, String sourceRole) {
            sanctions.put(sanction.id(), sanction);
            commands.put(sanction.operatorId().value() + ":CREATE:" + requestKey,
                    new CommandReceipt(sanction.id(), sanction.version(), requestDigest));
        }

        @Override public SchoolUserSanction revoke(long schoolId, PublicId sanctionId, PublicId actorId,
                long expectedVersion, Instant revokedAt, String publicReason, String internalEvidence,
                String caseReference, String requestKey, String requestDigest, String sourceType,
                String sourceId, String sourceRole) {
            var current = sanctions.get(sanctionId);
            var updated = new SchoolUserSanction(current.id(), current.schoolId(), current.subjectId(), current.actions(),
                    current.startsAt(), current.endsAt(), current.publicReason(), current.internalEvidence(),
                    current.caseReference(), current.operatorId(), current.version() + 1, current.createdAt(), revokedAt);
            sanctions.put(sanctionId, updated);
            commands.put(actorId.value() + ":REVOKE:" + requestKey,
                    new CommandReceipt(sanctionId, updated.version(), requestDigest));
            return updated;
        }

        @Override public void createAppeal(long schoolId, PublicId subjectId, PublicId sanctionId,
                String appeal, Instant submittedAt, String requestKey, String requestDigest) {
            commands.put(subjectId.value() + ":APPEAL:" + requestKey,
                    new CommandReceipt(sanctionId, sanctions.get(sanctionId).version(), requestDigest));
        }
    }
}
