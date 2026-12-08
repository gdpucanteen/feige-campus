package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.time.Instant;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.social.domain.ReactionDisplayAdjustment;
import com.feige.v2.social.domain.ReactionTargetType;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.Test;

class JooqReactionDisplayAdjustmentRepositoryTest {
    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqReactionDisplayAdjustmentRepository repository = new JooqReactionDisplayAdjustmentRepository(db.dsl());

    private ReactionDisplayAdjustment row(long revision) {
        return new ReactionDisplayAdjustment(7, ReactionTargetType.COMMENT, PublicId.random(), -3,
                revision, PublicId.random(), Instant.EPOCH);
    }

    @Test void readIsTenantAndTargetScoped() {
        assertThat(repository.find(7, ReactionTargetType.COMMENT, PublicId.random())).isEmpty();
        assertThat(db.wherePart()).contains("tenant_id", "target_type", "target_id");
        assertThat(db.lastBindings()).contains(7L, "COMMENT");
    }
    @Test void creationBindsSignedAdjustmentAndVersion() {
        repository.save(row(1), 0);
        assertThat(db.last().normalised()).startsWith("insert into `reaction_display_adjustment`");
        assertThat(db.lastBindings()).contains(-3L, 1L);
    }
    @Test void updateUsesTenantTargetAndExpectedVersionCas() {
        repository.save(row(3), 2);
        assertThat(db.wherePart()).contains("tenant_id", "target_type", "target_id", "revision");
        assertThat(db.lastBindings()).contains(2L, 3L);
    }
    @Test void staleVersionAndConcurrentCreationAreConflicts() {
        db.enqueueUpdateCount(0);
        assertThatThrownBy(() -> repository.save(row(3), 2)).isInstanceOf(V2Exception.class);
        db.enqueueDuplicateKey("PRIMARY");
        assertThatThrownBy(() -> repository.save(row(1), 0)).isInstanceOf(V2Exception.class);
    }
}
