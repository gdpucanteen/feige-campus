package com.feige.v2.contracts;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.money.PaymentBizType;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Test;

class ContractsValueTest {

    @Test
    void paymentBizType_hasStableValues() {
        assertThat(PaymentBizType.values()).contains(
                PaymentBizType.WALLET_TOP_UP, PaymentBizType.ERRAND, PaymentBizType.SECONDHAND);
        assertThat(PaymentBizType.valueOf("VIP")).isEqualTo(PaymentBizType.VIP);
    }

    @Test
    void verificationStatus_helpers() {
        assertThat(VerificationStatus.VERIFIED.verified()).isTrue();
        assertThat(VerificationStatus.PENDING.verified()).isFalse();
        assertThat(VerificationStatus.PENDING.reviewable()).isTrue();
        assertThat(VerificationStatus.VERIFIED.reviewable()).isFalse();
        assertThat(VerificationStatus.fromStorage(null)).isEqualTo(VerificationStatus.UNVERIFIED);
        assertThat(VerificationStatus.fromStorage("  verified ")).isEqualTo(VerificationStatus.VERIFIED);
    }

    @Test
    void authorSnapshot_muteAndActive() {
        Instant now = Instant.parse("2026-05-01T00:00:00Z");
        Instant later = now.plusSeconds(7200);

        AuthorSnapshot plain = new AuthorSnapshot(PublicId.random(), "handle", 71L,
                VerificationStatus.VERIFIED, false);
        assertThat(plain.active()).isTrue();
        assertThat(plain.mutedNow(now)).isFalse();

        AuthorSnapshot muted = new AuthorSnapshot(PublicId.random(), "handle", 71L,
                VerificationStatus.VERIFIED, false, later, "spam");
        assertThat(muted.mutedNow(now)).isTrue();
        assertThat(muted.mutedMessage(now)).contains("spam").contains("2 小时");

        AuthorSnapshot masked = AuthorSnapshot.masked(PublicId.random());
        assertThat(masked.verification()).isEqualTo(VerificationStatus.VERIFIED);
    }

    @Test
    void visibilitySnapshot_exposesPseudonymWhenAnonymous() {
        PublicId author = PublicId.random();
        PublicId pseudonym = PublicId.random();

        ContentVisibilitySnapshot publicPost = new ContentVisibilitySnapshot(
                PublicId.random(), 71L, author, VerificationStatus.VERIFIED, 71L,
                false, null, ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY, 3L);
        assertThat(publicPost.exposedAuthorId()).isEqualTo(author);
        assertThat(publicPost.authorVerifiedAt(71L)).isTrue();
        assertThat(publicPost.authorVerifiedAt(72L)).isFalse();
        assertThat(publicPost.referencedIds()).containsExactly(author);

        ContentVisibilitySnapshot anon = new ContentVisibilitySnapshot(
                PublicId.random(), 71L, author, VerificationStatus.UNVERIFIED, null,
                true, pseudonym, ContentVisibilitySnapshot.Visibility.VERIFIED_ONLY, 3L);
        assertThat(anon.exposedAuthorId()).isEqualTo(pseudonym);
        assertThat(anon.authorVerifiedAt(71L)).isFalse();
        assertThat(anon.referencedIds()).containsExactly(pseudonym);
        assertThat(anon.denialCode().name()).isEqualTo("STUDENT_VERIFICATION_REQUIRED");
    }
}
