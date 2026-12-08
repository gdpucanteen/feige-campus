package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.application.SecondhandHandoffService;
import com.feige.v2.commerce.application.SecondhandHandoffService.Status;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeEscrowState;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.domain.trade.TradeShippingState;
import com.feige.v2.commerce.port.SecondhandHandoffRepository;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SecondhandHandoffServiceTest {
    private static final long SCHOOL = 3301;
    private static final Instant START = Instant.parse("2026-12-05T00:00:00Z");
    private final PublicId orderId = PublicId.random();
    private final ActiveTenant buyer = ActiveTenant.of(SCHOOL, PublicId.random());
    private final ActiveTenant seller = ActiveTenant.of(SCHOOL, PublicId.random());
    private final SecondhandOrderRepository orders = mock(SecondhandOrderRepository.class);
    private final SecondhandOrder order = mock(SecondhandOrder.class);
    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(START);
    private final SecondhandHandoffRepository handoffs = mock(SecondhandHandoffRepository.class);
    private final AuditTrailPort audit = mock(AuditTrailPort.class);
    private SecondhandHandoffRepository.Entry saved;
    private long policyRevision = 1;
    private final SecondhandHandoffService service = new SecondhandHandoffService(orders, handoffs,
            new SecondhandHandoffService.CodeCipher() {
                @Override
                public byte[] encrypt(String plain, String aad) {
                    return plain.getBytes(StandardCharsets.US_ASCII);
                }

                @Override
                public String decrypt(byte[] ciphertext, String aad) {
                    return new String(ciphertext, StandardCharsets.US_ASCII);
                }

                @Override
                public String codeFingerprint(String scopedCode) {
                    return scopedCode;
                }
            }, time, UnitOfWork.passthrough(), audit, (currentOrder, forWrite) -> policyRevision,
            new CommerceFakes.Idempotency());

    @BeforeEach
    void setUp() {
        when(order.orderId()).thenReturn(orderId);
        when(order.tenantId()).thenReturn(SCHOOL);
        when(order.buyerId()).thenReturn(buyer.actorId());
        when(order.sellerId()).thenReturn(seller.actorId());
        when(order.carrierCode()).thenReturn("IN_PERSON");
        when(order.orderState()).thenReturn(TradeOrderState.SHIPPED);
        when(order.shippingState()).thenReturn(TradeShippingState.SHIPPED);
        when(order.paymentState()).thenReturn(PaymentState.values()[0]);
        when(order.escrowState()).thenReturn(TradeEscrowState.values()[0]);
        when(order.settlementState()).thenReturn(SettlementState.values()[0]);
        when(order.version()).thenReturn(3L);
        when(orders.findByIdInTenant(orderId, SCHOOL)).thenReturn(Optional.of(order));
        when(orders.findByIdInTenantForUpdate(orderId, SCHOOL)).thenReturn(Optional.of(order));
        when(handoffs.find(SCHOOL, orderId)).thenAnswer(invocation -> Optional.ofNullable(saved));
        org.mockito.Mockito.doAnswer(invocation -> {
            saved = invocation.getArgument(2);
            return null;
        }).when(handoffs).save(org.mockito.ArgumentMatchers.eq(SCHOOL), org.mockito.ArgumentMatchers.eq(orderId),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void onlyBuyerSeesCodeAndSellerCanCreateOneVerificationFact() {
        var issued = issue(buyer, orderId, 0, true);
        assertThat(issued.status()).isEqualTo(Status.ACTIVE);
        assertThat(issued.code()).matches("[0-9]{8}");
        assertThat(service.status(buyer, orderId).code()).isEqualTo(issued.code());
        assertThat(service.status(seller, orderId).code()).isNull();
        assertError(ErrorCode.ACCESS_DENIED, () -> verify(buyer, orderId, issued.version(), issued.code()));

        var confirmed = verify(seller, orderId, issued.version(), issued.code());
        assertThat(confirmed.status()).isEqualTo(Status.VERIFIED);
        assertThat(confirmed.verifiedAt()).isEqualTo(START);
        assertThat(saved.codeCiphertext()).isNull();
        assertThat(service.status(buyer, orderId).code()).isNull();
        assertError(ErrorCode.CONFLICT, () -> verify(seller, orderId, issued.version(), issued.code()));
        assertError(ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                () -> issue(buyer, orderId, confirmed.version(), true));
        assertThat(saved.verifiedAt()).isEqualTo(START);
        org.mockito.Mockito.verify(audit).record(org.mockito.ArgumentMatchers.argThat(move ->
                SecondhandHandoffService.VERIFIED_ACTION.equals(move.action()) && !move.changedAnything()));
    }

    @Test
    void oldCodeAndRepeatedFailedSubmissionCannotBypassAttemptLimit() {
        var first = issue(buyer, orderId, 0, true);
        assertError(ErrorCode.RATE_LIMITED, () -> issue(buyer, orderId, first.version(), true));
        time.advance(Duration.ofSeconds(30));
        var current = issue(buyer, orderId, first.version(), true);
        assertThat(current.code()).isNotEqualTo(first.code());
        var invalid = verify(seller, orderId, current.version(), first.code());
        assertThat(invalid.status()).isEqualTo(Status.ACTIVE);
        assertThat(invalid.remainingAttempts()).isEqualTo(4);
        assertError(ErrorCode.CONFLICT, () -> verify(seller, orderId, current.version(), first.code()));

        for (int attempt = 0; attempt < 4; attempt++) {
            invalid = verify(seller, orderId, invalid.version(), first.code());
        }
        assertThat(invalid.status()).isEqualTo(Status.LOCKED);
        assertThat(invalid.remainingAttempts()).isZero();
        long lockedVersion = invalid.version();
        assertError(ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                () -> verify(seller, orderId, lockedVersion, current.code()));
    }

    @Test
    void expiryRevocationAndOrderDisputeAllDisableVerification() {
        var issued = issue(buyer, orderId, 0, true);
        time.advance(Duration.ofMinutes(10));
        assertThat(service.status(seller, orderId).status()).isEqualTo(Status.EXPIRED);
        assertError(ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                () -> verify(seller, orderId, issued.version(), issued.code()));

        var replaced = issue(buyer, orderId, issued.version(), true);
        var revoked = revoke(buyer, orderId, replaced.version());
        assertThat(revoked.status()).isEqualTo(Status.REVOKED);
        assertThat(revoked.code()).isNull();
        assertError(ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                () -> verify(seller, orderId, revoked.version(), replaced.code()));

        when(order.hasUnexecutedArbitration()).thenReturn(true);
        assertThat(service.status(buyer, orderId).status()).isEqualTo(Status.UNAVAILABLE);
        assertError(ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                () -> issue(buyer, orderId, revoked.version(), true));
    }

    @Test
    void unauthorizedScopeOrderAndUninspectedGoodsCannotIssue() {
        assertError(ErrorCode.RESOURCE_NOT_FOUND,
                () -> service.status(ActiveTenant.of(3302, buyer.actorId()), orderId));
        assertError(ErrorCode.RESOURCE_NOT_FOUND, () -> issue(buyer, PublicId.random(), 0, true));
        assertError(ErrorCode.ACCESS_DENIED,
                () -> service.status(ActiveTenant.of(SCHOOL, PublicId.random()), orderId));
        assertError(ErrorCode.ACCESS_DENIED, () -> issue(seller, orderId, 0, true));
        assertError(ErrorCode.VALIDATION_FAILED, () -> issue(buyer, orderId, 0, false));
        when(order.carrierCode()).thenReturn("ERRAND");
        assertError(ErrorCode.TRADE_STATE_TRANSITION_DENIED, () -> issue(buyer, orderId, 0, true));
        assertThat(saved).isNull();
        verifyNoInteractions(audit);
    }

    @Test
    void disablingAndReopeningPolicyInvalidatesOutstandingCode() {
        var issued = issue(buyer, orderId, 0, true);
        policyRevision = 0;
        assertThat(service.status(buyer, orderId).status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(service.status(buyer, orderId).code()).isNull();
        assertError(ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                () -> verify(seller, orderId, issued.version(), issued.code()));
        policyRevision = 3;
        assertThat(service.status(buyer, orderId).status()).isEqualTo(Status.REVOKED);
        assertError(ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                () -> verify(seller, orderId, issued.version(), issued.code()));
    }

    @Test
    void sameKeyReplaysSameCodeOnlyWhileItIsCurrentAndReturnsPreviouslyCountedFailure() {
        var issueKey = IdempotencyKey.of("same-handoff-issue");
        var first = service.issue(buyer, orderId, 0, true, issueKey);
        assertThat(service.issue(buyer, orderId, 0, true, issueKey)).isEqualTo(first);
        assertError(ErrorCode.IDEMPOTENT_KEY_REUSED, () -> service.issue(buyer, orderId, 1, true, issueKey));
        var guessKey = IdempotencyKey.of("same-handoff-guess");
        var wrong = service.verify(seller, orderId, first.version(), "00000000", guessKey);
        assertThat(wrong.remainingAttempts()).isEqualTo(4);
        assertThat(service.verify(seller, orderId, first.version(), "00000000", guessKey)).isEqualTo(wrong);
        assertError(ErrorCode.IDEMPOTENT_KEY_REUSED,
                () -> service.verify(seller, orderId, first.version(), first.code(), guessKey));
        assertError(ErrorCode.CONFLICT, () -> service.issue(buyer, orderId, 0, true, issueKey));
    }

    private SecondhandHandoffService.View issue(ActiveTenant actor, PublicId id, long version, boolean inspected) {
        return service.issue(actor, id, version, inspected, newKey());
    }

    private SecondhandHandoffService.View revoke(ActiveTenant actor, PublicId id, long version) {
        return service.revoke(actor, id, version, newKey());
    }

    private SecondhandHandoffService.View verify(ActiveTenant actor, PublicId id, long version, String code) {
        return service.verify(actor, id, version, code, newKey());
    }

    private static IdempotencyKey newKey() {
        return IdempotencyKey.of(PublicId.random().value());
    }

    private static void assertError(ErrorCode code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(V2Exception.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }
}
