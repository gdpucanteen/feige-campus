package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.feige.v2.commerce.domain.policy.SecondhandPayoutHoldSettings;
import com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings;
import com.feige.v2.commerce.domain.policy.SecondhandTradeTiming;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 独立运营设置：首次插 revision=1；后续 UPDATE 必须同时带 revision 谓词并递增。 */
class JooqSecondhandIndependentSettingsCasTest {

    private static final long TENANT = 91L;
    private static final Instant AT = Instant.parse("2026-11-25T02:00:00Z");
    private static final PublicId ACTOR = PublicId.random();

    @FunctionalInterface
    interface VersionedWriter {
        boolean write(long expectedVersion);
    }

    private static VersionedWriter payout(RecordingDatabase db) {
        var repo = new JooqSecondhandPayoutHoldSettingsRepository(db.dsl());
        return expected -> repo.saveVersioned(TENANT, SecondhandPayoutHoldSettings.of(3), ACTOR, AT, expected);
    }

    private static VersionedWriter timing(RecordingDatabase db) {
        var repo = new JooqSecondhandTradeTimingRepository(db.dsl());
        return expected -> repo.saveVersioned(TENANT, SecondhandTradeTiming.of(48, 6), ACTOR, AT, expected);
    }

    private static VersionedWriter nodes(RecordingDatabase db) {
        var repo = new JooqSecondhandTradeNodeSettingsRepository(db.dsl());
        return expected -> repo.saveVersioned(TENANT, SecondhandTradeNodeSettings.of(15, 72), ACTOR, AT, expected);
    }

    @Test
    @DisplayName("三类设置均为无先查的 revision CAS：0 插入、非零条件更新、冲突 false")
    void allIndependentSettingsUseRevisionCas() {
        for (java.util.function.Function<RecordingDatabase, VersionedWriter> factory :
                java.util.List.<java.util.function.Function<RecordingDatabase, VersionedWriter>>of(
                        JooqSecondhandIndependentSettingsCasTest::payout,
                        JooqSecondhandIndependentSettingsCasTest::timing,
                        JooqSecondhandIndependentSettingsCasTest::nodes)) {
            RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
            VersionedWriter writer = factory.apply(db);
            assertThat(writer.write(0)).isTrue();
            assertThat(db.last().normalised()).startsWith("insert into");
            assertThat(db.last().bindings()).contains(1);
            assertThat(db.statementCount()).isEqualTo(1);

            db.enqueueUpdateCount(1);
            assertThat(writer.write(7)).isTrue();
            assertThat(db.last().normalised()).startsWith("update ");
            assertThat(db.wherePart()).contains("revision").contains("= ?");
            // 新 revision = expected + 1 走参数绑定（不再内联字面量），所以按绑定值断言而不是 SQL 文本里找 "8"
            assertThat(db.setPart()).contains("revision").contains("= ?");
            assertThat(db.last().bindings()).as("新 revision 按 +1 绑定").contains(8);
            assertThat(db.last().bindings()).contains(7);

            db.enqueueUpdateCount(0);
            assertThat(writer.write(7)).isFalse();
        }
    }

    @Test
    @DisplayName("首次初始化撞唯一键只返回 CAS 冲突，不升级为 500")
    void duplicateInitializationReturnsFalse() {
        RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
        db.enqueueDuplicateKey("PRIMARY");
        assertThat(payout(db).write(0)).isFalse();
        db.enqueueDuplicateKey("PRIMARY");
        assertThat(timing(db).write(0)).isFalse();
        db.enqueueDuplicateKey("PRIMARY");
        assertThat(nodes(db).write(0)).isFalse();
    }
}
