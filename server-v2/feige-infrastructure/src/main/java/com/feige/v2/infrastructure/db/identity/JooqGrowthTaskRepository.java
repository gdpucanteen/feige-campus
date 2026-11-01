package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.IdentityValues.bytes;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.id;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.instant;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.domain.TaskClaim;
import com.feige.v2.identity.port.GrowthTaskRepository;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@code growth_task_claim} 的 jOOQ 仓储（V134）。
 *
 * <p>一天一次由 {@code uk_task_claim} 唯一键裁决：{@link #insert} 撞键返回 false，
 * 调用方回读首次领取并幂等返回。
 */
public final class JooqGrowthTaskRepository implements GrowthTaskRepository {

    private static final Table<?> CLAIM = table(name("growth_task_claim"));
    private static final Field<byte[]> C_ID = field(name("id"), byte[].class);
    private static final Field<byte[]> C_ACCOUNT = field(name("account_id"), byte[].class);
    private static final Field<String> C_TASK = field(name("task_code"), String.class);
    private static final Field<LocalDate> C_DATE = field(name("claim_date"), LocalDate.class);
    private static final Field<Integer> C_REWARD = field(name("reward_points"), Integer.class);
    private static final Field<LocalDateTime> C_CREATED = field(name("created_at"), LocalDateTime.class);
    private static final Field<?>[] COLUMNS = {C_ID, C_ACCOUNT, C_TASK, C_DATE, C_REWARD, C_CREATED};

    private final DSLContext dsl;

    public JooqGrowthTaskRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public List<TaskClaim> claimsOn(PublicId accountId, LocalDate claimDate) {
        return dsl.select(COLUMNS)
                .from(CLAIM)
                .where(C_ACCOUNT.eq(bytes(accountId)))
                .and(C_DATE.eq(claimDate))
                .fetch(this::map);
    }

    @Override
    public Optional<TaskClaim> findClaim(PublicId accountId, String taskCode, LocalDate claimDate) {
        return dsl.select(COLUMNS)
                .from(CLAIM)
                .where(C_ACCOUNT.eq(bytes(accountId)))
                .and(C_TASK.eq(taskCode))
                .and(C_DATE.eq(claimDate))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public boolean insert(TaskClaim claim) {
        Objects.requireNonNull(claim, "claim");
        try {
            dsl.insertInto(CLAIM)
                    .set(C_ID, bytes(claim.id()))
                    .set(C_ACCOUNT, bytes(claim.accountId()))
                    .set(C_TASK, claim.taskCode())
                    .set(C_DATE, claim.claimDate())
                    .set(C_REWARD, claim.rewardPoints())
                    .set(C_CREATED, utc(claim.createdAt()))
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
    }

    private TaskClaim map(org.jooq.Record row) {
        PublicId claimId = IdentityValues.requireColumn(id(row.get(C_ID)), "id", "TaskClaim", null);
        return new TaskClaim(claimId,
                IdentityValues.requireColumn(id(row.get(C_ACCOUNT)), "account_id", "TaskClaim", claimId),
                IdentityValues.requireColumn(row.get(C_TASK), "task_code", "TaskClaim", claimId),
                IdentityValues.requireColumn(row.get(C_DATE), "claim_date", "TaskClaim", claimId),
                IdentityValues.requireColumn(row.get(C_REWARD), "reward_points", "TaskClaim", claimId),
                IdentityValues.requireInstant(row.get(C_CREATED), "created_at", "TaskClaim", claimId));
    }
}
