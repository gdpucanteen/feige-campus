package com.feige.v2.infrastructure.db.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Optional;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.content.domain.SchoolAccessPolicy;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

/**
 * {@link JooqContentAccessPolicyRepository} 的读取断言：当前策略按 school_id 主键取，
 * 无记录回退 OFF 版本 0（缺配置不得变成全站拒绝），脏 mode 必须可定位。
 */
class JooqContentAccessPolicyRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-18T08:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqContentAccessPolicyRepository repository = new JooqContentAccessPolicyRepository(db.dsl());

    @Test
    @DisplayName("按租户取当前策略：mode/版本/时刻完整还原，谓词只落在 school_id 主键")
    void findPolicyMapsRow() {
        Field<String> mode = DSL.field(DSL.name("school_access_policy", "mode"), String.class);
        Field<Long> version = DSL.field(DSL.name("school_access_policy", "policy_version"), Long.class);
        Field<java.time.LocalDateTime> updatedAt = DSL.field(DSL.name("school_access_policy", "updated_at"),
                java.time.LocalDateTime.class);
        db.enqueueRows(new Field<?>[] {mode, version, updatedAt},
                new Object[] {"VERIFIED_SAME_SCHOOL", 6L,
                        java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC)});

        Optional<SchoolAccessPolicy> policy = repository.findPolicy(7L);

        assertThat(policy).isPresent();
        assertThat(policy.get().tenantId()).isEqualTo(7L);
        assertThat(policy.get().mode()).isEqualTo(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        assertThat(policy.get().policyVersion()).isEqualTo(6L);
        assertThat(policy.get().updatedAt()).isEqualTo(T0);
        assertThat(policy.get().enabled()).isTrue();
        assertThat(db.wherePart()).contains("`school_id` = ?");
        assertThat(db.lastBindings()).contains(7L);
    }

    @Test
    @DisplayName("无记录：empty → 端口 default 回退 OFF 版本 0（缺配置不是全站拒绝）")
    void missingPolicyFallsBackToOff() {
        assertThat(repository.findPolicy(7L)).isEmpty();
        db.reset();

        SchoolAccessPolicy fallback = repository.currentPolicy(7L, T0);

        assertThat(fallback.mode()).isEqualTo(SchoolAccessPolicyMode.OFF);
        assertThat(fallback.policyVersion()).isZero();
        assertThat(db.statementCount()).as("回退路径只查一次库").isEqualTo(1);
    }

    @Test
    @DisplayName("库里的未知 mode：INTERNAL_ERROR 可定位，绝不静默当 OFF")
    void unknownModeIsDataError() {
        Field<String> mode = DSL.field(DSL.name("school_access_policy", "mode"), String.class);
        Field<Long> version = DSL.field(DSL.name("school_access_policy", "policy_version"), Long.class);
        Field<java.time.LocalDateTime> updatedAt = DSL.field(DSL.name("school_access_policy", "updated_at"),
                java.time.LocalDateTime.class);
        db.enqueueRows(new Field<?>[] {mode, version, updatedAt},
                new Object[] {"SUPER_PUBLIC", 6L,
                        java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC)});

        V2Exception error = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.findPolicy(7L), V2Exception.class);

        assertThat(error).isNotNull();
        assertThat(error.errorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(error.detail()).contains("SUPER_PUBLIC").contains("7");
    }
}
