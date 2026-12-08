package com.feige.v2.social.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import java.time.Instant;
import java.util.*;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.*;
import com.feige.v2.kernel.error.*;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.domain.*;
import com.feige.v2.social.port.*;
import org.junit.jupiter.api.Test;

class CommentPinApplicationServiceTest {
    private static final long SCHOOL = 17L;
    private final PublicId owner = PublicId.random();
    private final PublicId other = PublicId.random();
    private final PublicId post = PublicId.random();
    private final CommentRepository comments = mock(CommentRepository.class);
    private final ContentAccessQueryPort content = mock(ContentAccessQueryPort.class);
    private final Pins pins = new Pins();
    private final IdempotentCommandRepository idempotency = new Idem();
    private final V2Metrics metrics = mock(V2Metrics.class);
    private final CommentPinApplicationService service = new CommentPinApplicationService(pins, comments, content,
            idempotency, UnitOfWork.passthrough(), TimeProvider.fixed(Instant.EPOCH));

    private SocialCommandContext ctx(PublicId actor, ActorRole role, String key) {
        return new SocialCommandContext(new ActiveTenant(actor, SCHOOL, SCHOOL, role, 1, Set.of()),
                VerificationStatus.VERIFIED, SCHOOL, IdempotencyKey.of(key), 1, "trace");
    }
    private Comment comment(PublicId id, PublicId author, CommentStatus status) {
        return Comment.post(id, post, SCHOOL, author, false, null, VerificationStatus.VERIFIED,
                "body", Instant.EPOCH, List.of());
    }
    private void register(Comment value) { when(comments.findById(value.id())).thenReturn(Optional.of(value)); }

    @Test void adminPinOverridesAuthorAndUnpinRestoresAuthorSlot() {
        var authorComment = comment(PublicId.random(), owner, CommentStatus.VISIBLE);
        var adminComment = comment(PublicId.random(), other, CommentStatus.VISIBLE);
        register(authorComment); register(adminComment);
        when(content.authorOf(SCHOOL, post)).thenReturn(Optional.of(owner));
        service.pinByAuthor(ctx(owner, ActorRole.STUDENT, "author-pin"), post, authorComment.id());
        service.pinByAdmin(ctx(PublicId.random(), ActorRole.SCHOOL_ADMIN, "admin-pin"), post, adminComment.id());
        assertThat(service.effectivePin(SCHOOL, post).orElseThrow().commentId()).isEqualTo(adminComment.id());
        service.unpinByAdmin(ctx(PublicId.random(), ActorRole.SCHOOL_ADMIN, "admin-unpin"), post, adminComment.id());
        assertThat(service.effectivePin(SCHOOL, post).orElseThrow().commentId()).isEqualTo(authorComment.id());
    }

    @Test void authorCannotPinAnotherUsersCommentOrAnyCommentOnAnotherUsersPost() {
        var peerComment = comment(PublicId.random(), other, CommentStatus.VISIBLE); register(peerComment);
        when(content.authorOf(SCHOOL, post)).thenReturn(Optional.of(owner));
        assertThatThrownBy(() -> service.pinByAuthor(ctx(owner, ActorRole.STUDENT, "bad-comment"), post, peerComment.id()))
                .isInstanceOf(V2Exception.class).extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
        when(content.authorOf(SCHOOL, post)).thenReturn(Optional.of(other));
        var ownComment = comment(PublicId.random(), owner, CommentStatus.VISIBLE); register(ownComment);
        assertThatThrownBy(() -> service.pinByAuthor(ctx(owner, ActorRole.STUDENT, "bad-post"), post, ownComment.id()))
                .isInstanceOf(V2Exception.class).extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test void hiddenCommentCannotBePinnedAndModerationDeactivationClearsBothSlots() {
        var target = comment(PublicId.random(), owner, CommentStatus.VISIBLE); register(target);
        when(content.authorOf(SCHOOL, post)).thenReturn(Optional.of(owner));
        service.pinByAuthor(ctx(owner, ActorRole.STUDENT, "author-key"), post, target.id());
        service.pinByAdmin(ctx(PublicId.random(), ActorRole.SCHOOL_ADMIN, "admin-key"), post, target.id());
        service.deactivateForComment(SCHOOL, post, target.id(), "HIDDEN", PublicId.random());
        assertThat(service.effectivePin(SCHOOL, post)).isEmpty();
        assertThat(pins.events).extracting(CommentPinRepository.PinEvent::action)
                .containsExactly("PIN", "PIN", "DEACTIVATE_HIDDEN", "DEACTIVATE_HIDDEN");
    }

    @Test void historicalAnonymousCommentCannotBePinnedAgain() {
        var target = Comment.post(PublicId.random(), post, SCHOOL, owner, true, PublicId.random(),
                VerificationStatus.VERIFIED, "legacy anonymous", Instant.EPOCH, List.of(), "秋天的木", "fox");
        register(target);
        when(content.authorOf(SCHOOL, post)).thenReturn(Optional.of(owner));

        assertThatThrownBy(() -> service.pinByAuthor(ctx(owner, ActorRole.STUDENT, "legacy-anon-pin"), post,
                target.id()))
                .isInstanceOf(V2Exception.class).extracting("errorCode").isEqualTo(ErrorCode.CONFLICT);
        assertThat(pins.rows).isEmpty();
    }

    @Test void sameAuthorPinKeyReplaysWithoutAppendingAnotherPinEvent() {
        var target = comment(PublicId.random(), owner, CommentStatus.VISIBLE); register(target);
        when(content.authorOf(SCHOOL, post)).thenReturn(Optional.of(owner));
        var context = ctx(owner, ActorRole.STUDENT, "same-pin-command");

        var first = service.pinByAuthor(context, post, target.id());
        var replay = service.pinByAuthor(context, post, target.id());

        assertThat(first.replayed()).isFalse();
        assertThat(replay.replayed()).isTrue();
        assertThat(pins.events).extracting(CommentPinRepository.PinEvent::action).containsExactly("PIN");
    }

    @Test void pinMetricUsesOnlySourceActionAndOutcomeEnums() {
        var target = comment(PublicId.random(), owner, CommentStatus.VISIBLE); register(target);
        when(content.authorOf(SCHOOL, post)).thenReturn(Optional.of(owner));
        service.setMetrics(metrics);

        service.pinByAuthor(ctx(owner, ActorRole.STUDENT, "metric-pin"), post, target.id());

        verify(metrics).commentPin("AUTHOR", "PIN", "success");
    }

    private static final class Pins implements CommentPinRepository {
        final Map<CommentPin.Source, CommentPin> rows = new EnumMap<>(CommentPin.Source.class);
        final List<PinEvent> events = new ArrayList<>();
        public boolean lockThread(long tenant, PublicId post) { return true; }
        public List<CommentPin> findByContent(long tenant, PublicId post) { return List.copyOf(rows.values()); }
        public void save(CommentPin pin, long expected) {
            CommentPin current = rows.get(pin.source());
            if ((current == null ? 0 : current.revision()) != expected) throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("race");
            rows.put(pin.source(), pin);
        }
        public void remove(long tenant, PublicId post, CommentPin.Source source, long rev) {
            CommentPin current = rows.get(source);
            if (current == null || current.revision() != rev) throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("race");
            rows.remove(source);
        }
        public void append(PinEvent event) { events.add(event); }
        private long tenant(CommentPin p) { return p.tenantId(); }
    }
    private static final class Idem implements IdempotentCommandRepository {
        private final Set<String> keys = new HashSet<>();
        public State start(String key, PublicId actor, String action) { return keys.add(key) ? State.PROCEED : State.REPLAY; }
        private final Map<String, String> results = new HashMap<>();
        public Optional<String> existingResult(String key) { return Optional.ofNullable(results.get(key)); }
        public void complete(String key, String result) { results.put(key, result); }
        public void abandon(String key) { }
    }
}
