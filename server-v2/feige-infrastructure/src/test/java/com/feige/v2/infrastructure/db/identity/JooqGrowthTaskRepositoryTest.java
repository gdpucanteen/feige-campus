package com.feige.v2.infrastructure.db.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import com.feige.v2.identity.domain.TaskClaim;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("每日任务领取仓储 SQL 形状（V134）")
class JooqGrowthTaskRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-10-31T04:00:00Z");
    private static final LocalDate DAY = LocalDate.parse("2026-10-31");
    private static final LocalDateTime T0_UTC = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqGrowthTaskRepository repository = new JooqGrowthTaskRepository(db.dsl());

    @Test
    @DisplayName("insert：绑定账号/任务码/自然日/奖励；撞 uk_task_claim 返回 false")
    void insertBindsAndTranslatesDuplicate() {
        TaskClaim claim = new TaskClaim(PublicId.random(), PublicId.random(), "POST", DAY, 5, T0);

        assertThat(repository.insert(claim)).isTrue();
        assertThat(db.lastBindings()).contains(UuidBytes.toBytes(claim.id().uuid()),
                UuidBytes.toBytes(claim.accountId().uuid()), "POST", java.sql.Date.valueOf(DAY), 5, T0_UTC);

        db.enqueueDuplicateKey("uk_task_claim");
        assertThat(repository.insert(claim)).isFalse();

        db.enqueueFailure(new IllegalStateException("table missing"));
        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> repository.insert(claim))
                .withMessageContaining("table missing");
    }

    @Test
    @DisplayName("claimsOn / findClaim：账号 + 自然日谓词固定；findClaim 再钉任务码")
    void readsAreScoped() {
        PublicId account = PublicId.random();
        repository.claimsOn(account, DAY);
        assertThat(db.wherePart()).contains("`account_id` = ?").contains("`claim_date` = ?");
        assertThat(db.lastBindings()).contains(UuidBytes.toBytes(account.uuid()), java.sql.Date.valueOf(DAY));

        repository.findClaim(account, "POST", DAY);
        assertThat(db.wherePart()).contains("`account_id` = ?").contains("`task_code` = ?")
                .contains("`claim_date` = ?");
    }

    @Test
    @DisplayName("findClaim：行映射回领取事实（id/账号/任务/日期/奖励/时间）")
    void mapsRow() {
        PublicId claimId = PublicId.random();
        PublicId account = PublicId.random();
        db.enqueueRows(new Field<?>[]{
                        DSL.field(DSL.name("id"), byte[].class),
                        DSL.field(DSL.name("account_id"), byte[].class),
                        DSL.field(DSL.name("task_code"), String.class),
                        DSL.field(DSL.name("claim_date"), LocalDate.class),
                        DSL.field(DSL.name("reward_points"), Integer.class),
                        DSL.field(DSL.name("created_at"), LocalDateTime.class)},
                new Object[]{UuidBytes.toBytes(claimId.uuid()), UuidBytes.toBytes(account.uuid()), "SIGN_IN",
                        DAY, 2, T0_UTC});

        TaskClaim claim = repository.findClaim(account, "SIGN_IN", DAY).orElseThrow();
        assertThat(claim.id()).isEqualTo(claimId);
        assertThat(claim.accountId()).isEqualTo(account);
        assertThat(claim.taskCode()).isEqualTo("SIGN_IN");
        assertThat(claim.claimDate()).isEqualTo(DAY);
        assertThat(claim.rewardPoints()).isEqualTo(2);
        assertThat(claim.createdAt()).isEqualTo(T0);
    }
}
