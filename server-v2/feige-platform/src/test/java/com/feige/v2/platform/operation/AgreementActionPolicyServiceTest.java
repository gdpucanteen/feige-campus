package com.feige.v2.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.time.TimeProvider;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AgreementActionPolicyServiceTest {
    @Test
    void listingPublicationStartsEmptyAndCanBeExplicitlyDisabled() {
        String action = "SECONDHAND_LISTING_PUBLISH";
        assertThat(service.get(action).clauses()).isEmpty();
        var enabled = service.replace(action, 0,
                List.of(new AgreementActionPolicy.Clause(AgreementDocument.KEY_TRADING_RULES, true)), "admin");
        assertThat(enabled.clauses()).hasSize(1);
        assertThat(service.replace(action, enabled.editRevision(), List.of(), "admin").clauses()).isEmpty();
    }

    private static final Instant NOW = Instant.parse("2026-12-04T00:00:00Z");

    private MemoryStore store;
    private AgreementService agreements;
    private AgreementActionPolicyService service;

    @BeforeEach
    void setUp() {
        store = new MemoryStore();
        MemoryAgreementStore agreementStore = new MemoryAgreementStore();
        agreementStore.seed(new AgreementDocument(AgreementDocument.KEY_TRADING_RULES, "二手交易规则",
                "<p>规则正文</p>", "v1.0", AgreementDocument.Status.PUBLISHED, "admin", NOW, NOW));
        agreementStore.seed(new AgreementDocument(AgreementDocument.KEY_PRIVACY_POLICY, "隐私政策",
                "<p>隐私正文</p>", "v1.0", AgreementDocument.Status.DRAFT, "admin", NOW, NOW));
        agreements = new AgreementService(agreementStore, TimeProvider.fixed(NOW));
        service = new AgreementActionPolicyService(store, agreements, TimeProvider.fixed(NOW));
    }

    @Test
    void orderCreationPolicyPinsPublishedClausesAndWhetherConsentIsRequired() {
        var policy = service.replace("SECONDHAND_ORDER_CREATE", 0,
                List.of(new AgreementActionPolicy.Clause(AgreementDocument.KEY_TRADING_RULES, true)), "admin");

        assertThat(policy.editRevision()).isEqualTo(1);
        assertThat(policy.clauses()).containsExactly(
                new AgreementActionPolicy.Clause(AgreementDocument.KEY_TRADING_RULES, true));
        assertThat(policy.updatedBy()).isEqualTo("admin");
        assertThat(policy.updatedAt()).isEqualTo(NOW);
        assertThat(service.get("SECONDHAND_ORDER_CREATE")).isEqualTo(policy);
    }

    @Test
    void rejectsDraftAgreementAndLeavesExistingPolicyUntouched() {
        service.replace("SECONDHAND_ORDER_CREATE", 0,
                List.of(new AgreementActionPolicy.Clause(AgreementDocument.KEY_TRADING_RULES, true)), "admin");

        assertThatThrownBy(() -> service.replace("SECONDHAND_ORDER_CREATE", 1,
                List.of(new AgreementActionPolicy.Clause(AgreementDocument.KEY_PRIVACY_POLICY, false)), "admin"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        assertThat(service.get("SECONDHAND_ORDER_CREATE").clauses())
                .containsExactly(new AgreementActionPolicy.Clause(AgreementDocument.KEY_TRADING_RULES, true));
    }

    @Test
    void compareAndSetRejectsStalePolicyRevision() {
        service.replace("SECONDHAND_ORDER_CREATE", 0,
                List.of(new AgreementActionPolicy.Clause(AgreementDocument.KEY_TRADING_RULES, false)), "admin-1");

        assertThatThrownBy(() -> service.replace("SECONDHAND_ORDER_CREATE", 0,
                List.of(new AgreementActionPolicy.Clause(AgreementDocument.KEY_TRADING_RULES, true)), "admin-2"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    private static final class MemoryStore implements AgreementActionPolicyStore {
        private AgreementActionPolicy current;

        @Override
        public Optional<AgreementActionPolicy> find(String actionKey) {
            return Optional.ofNullable(current).filter(policy -> policy.actionKey().equals(actionKey));
        }

        @Override
        public boolean replace(String actionKey, long expectedRevision,
                               List<AgreementActionPolicy.Clause> clauses, String updatedBy, Instant updatedAt) {
            long currentRevision = current == null ? 0 : current.editRevision();
            if (currentRevision != expectedRevision) return false;
            current = new AgreementActionPolicy(actionKey, currentRevision + 1, clauses, updatedBy, updatedAt);
            return true;
        }
    }

    private static final class MemoryAgreementStore implements AgreementStore {
        private final List<AgreementDocument> rows = new ArrayList<>();

        void seed(AgreementDocument document) {
            rows.add(document);
        }

        @Override public AgreementDocumentPage listSummaries(String before, boolean publishedOnly, int limit, String category) {
            throw new UnsupportedOperationException();
        }
        @Override public Optional<AgreementDocument.Summary> findSummaryByKey(String docKey) {
            return findByKey(docKey).map(AgreementDocument::toSummary);
        }
        @Override public Optional<AgreementDocument> findByKey(String docKey) {
            return rows.stream().filter(row -> row.docKey().equals(docKey)).findFirst();
        }
        @Override public Optional<AgreementDocument> findOnlineDraft(String docKey) { return Optional.empty(); }
        @Override public int saveOnlineDraft(String docKey, long expectedEditRevision, String title, String content,
                                             String version, String updatedBy, Instant at,
                                             AgreementDirectory directory) { throw new UnsupportedOperationException(); }
        @Override public int publishOnlineDraft(String docKey, long expectedDraftRevision, String updatedBy, Instant at) { throw new UnsupportedOperationException(); }
        @Override public int insertDraft(AgreementDocument document) { throw new UnsupportedOperationException(); }
        @Override public AgreementRevisionPage listPublishedRevisions(String docKey, String before) { throw new UnsupportedOperationException(); }
        @Override public Optional<AgreementPublishedRevision> findPublishedRevision(String docKey, String revisionId) { throw new UnsupportedOperationException(); }
        @Override public int updateContent(String docKey, AgreementDocument.Status expectedFrom, long expectedEditRevision,
                                           String title, String content, String version, String updatedBy, Instant at,
                                           AgreementDirectory directory) { throw new UnsupportedOperationException(); }
        @Override public int transitionStatus(String docKey, AgreementDocument.Status expectedFrom, long expectedEditRevision,
                                             AgreementDocument.Status target, String updatedBy, Instant at) { throw new UnsupportedOperationException(); }
        @Override public int publishAndArchive(String docKey, AgreementDocument.Status expectedFrom, long expectedEditRevision,
                                               String updatedBy, Instant at) { throw new UnsupportedOperationException(); }
    }
}
