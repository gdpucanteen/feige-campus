package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.util.Arrays;
import java.util.Locale;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStatus;
import com.feige.v2.kernel.id.PublicId;

class JooqErrandEvidenceRepositoryTest {

    private RecordingDatabase db;
    private JooqErrandEvidenceRepository repository;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        repository = new JooqErrandEvidenceRepository(db.dsl());
    }

    @Test
    @DisplayName("张数上限计数只含当前骑手本阶段 PENDING 和 ACCEPTED 证据")
    void countsPendingAndAcceptedEvidenceForRiderAndStage() {
        PublicId orderId = PublicId.random();
        PublicId riderId = PublicId.random();
        Field<?>[] count = {field(name("count"), Integer.class)};
        db.enqueueRows(count, new Object[] {2});

        assertThat(repository.countPendingOrAccepted(3001L, orderId, ErrandEvidenceStage.DELIVERY, riderId))
                .isEqualTo(2);

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).startsWith("select count(*) from `errand_evidence`")
                .contains("`tenant_id` = ?")
                .contains("`order_id` = ?")
                .contains("`stage` = ?")
                .contains("`uploaded_by` = ?")
                .contains("`review_status` in (?, ?)");
        assertThat(Arrays.asList(db.lastBindings())).containsExactly(3001L,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(orderId.uuid()),
                ErrandEvidenceStage.DELIVERY.name(),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(riderId.uuid()),
                ErrandEvidenceStatus.PENDING.name(), ErrandEvidenceStatus.ACCEPTED.name());
    }
}
