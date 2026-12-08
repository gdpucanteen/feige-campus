package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.time.Instant;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.social.domain.CommentPin;
import com.feige.v2.social.port.CommentPinRepository.PinEvent;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.Test;

class JooqCommentPinRepositoryTest {
    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqCommentPinRepository repository = new JooqCommentPinRepository(db.dsl());
    private final PublicId post = PublicId.random();
    private CommentPin pin(long revision) {
        return new CommentPin(7, post, PublicId.random(), CommentPin.Source.AUTHOR, PublicId.random(), revision, Instant.EPOCH);
    }
    @Test void threadLockAndReadAreTenantScoped() {
        assertThat(repository.lockThread(7, post)).isFalse();
        assertThat(db.last().normalised()).contains("tenant_id", "for update");
        assertThat(repository.findByContent(7, post)).isEmpty();
        assertThat(db.wherePart()).contains("tenant_id", "content_id");
    }
    @Test void replaceAndClearUseSourceAndRevisionCas() {
        repository.save(pin(3), 2);
        assertThat(db.wherePart()).contains("tenant_id", "content_id", "source", "revision");
        repository.remove(7, post, CommentPin.Source.AUTHOR, 3);
        assertThat(db.wherePart()).contains("tenant_id", "content_id", "source", "revision");
    }
    @Test void conflictingInsertAndUpdateAreRejected() {
        db.enqueueDuplicateKey("PRIMARY");
        assertThatThrownBy(() -> repository.save(pin(1), 0)).isInstanceOf(V2Exception.class);
        db.enqueueUpdateCount(0);
        assertThatThrownBy(() -> repository.save(pin(3), 2)).isInstanceOf(V2Exception.class);
    }
    @Test void lifecycleEventOnlyAppends() {
        var pin = pin(1);
        repository.append(new PinEvent(PublicId.random(), 7, post, pin.commentId(), pin.source(),
                "PIN", pin.actorId(), Instant.EPOCH));
        assertThat(db.last().normalised()).startsWith("insert into `comment_pin_event`");
        assertThat(db.lastBindings()).contains(7L, "PIN", "AUTHOR");
    }
}
