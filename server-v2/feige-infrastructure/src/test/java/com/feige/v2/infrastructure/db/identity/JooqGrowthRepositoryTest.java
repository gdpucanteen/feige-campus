package com.feige.v2.infrastructure.db.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 积分落库的 business_event 接线（V-01/GR-02 库层幂等，2026-11-07）：
 * <ul>
 *   <li>正分 + 业务事实定位 refType（含 ':'）→ 流水 INSERT 必须携带 business_event 绑定
 *       （V150 的 uk_points_business_event 据此裁决），且撞键（0 行）时汇总 upsert 被跳过；</li>
 *   <li>非业务事件（refType 无 ':'，如签到/任务）→ 不带键、汇总照常累加；</li>
 *   <li>负分对冲行（OFFSET）→ 即使 refType 含 ':' 也不带键——对冲行必须永远可落，否则
 *       删除回收会被幂等键误杀。</li>
 * </ul>
 */
@DisplayName("积分落库 business_event 三态（V-01/GR-02）")
class JooqGrowthRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-11-07T02:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqGrowthRepository repository =
            new JooqGrowthRepository(db.dsl(), UnitOfWork.passthrough());

    @BeforeEach
    void setUp() {
        db.enqueueUpdateCount(1);
    }

    private String logInsertSql() {
        // applyPointsDelta 事务内先插流水、后 upsert 汇总：首条即流水 INSERT。
        return db.executed().get(0).sql().toLowerCase();
    }

    private boolean logInsertCarriesBusinessEvent() {
        Object[] bindings = db.executed().get(0).bindings();
        for (Object binding : bindings) {
            if (binding instanceof String value && value.contains(":") && value.contains(":content:")) {
                return true;
            }
        }
        return false;
    }

    @Test
    @DisplayName("正分 + 业务 refType：流水 INSERT 带 business_event 绑定，汇总 upsert 照常")
    void businessAwardCarriesBusinessEvent() {
        repository.applyPointsDelta(PublicId.random(), 5, "POST",
                "content:" + PublicId.random().value());

        assertThat(db.statementCount()).isEqualTo(2);
        assertThat(logInsertSql()).contains("user_points_log");
        assertThat(logInsertCarriesBusinessEvent())
                .as("业务事件行必须携带 reason:refType 键（uk_points_business_event 裁决依据）")
                .isTrue();
        assertThat(db.lastSql()).as("键在册时汇总 upsert 照常执行").contains("user_points");
    }

    @Test
    @DisplayName("非业务事件（refType 无 ':'，如 sign_in）：不带键，汇总照常累加")
    void nonBusinessAwardOmitsKey() {
        repository.applyPointsDelta(PublicId.random(), 3, "SIGN_IN", "sign_in");

        assertThat(db.statementCount()).isEqualTo(2);
        assertThat(logInsertCarriesBusinessEvent()).isFalse();
        assertThat(db.lastSql()).contains("user_points");
    }

    @Test
    @DisplayName("负分对冲行（OFFSET）：即使 refType 含 ':' 也不带键——回收必须永远可落")
    void offsetRowOmitsKeyEvenWithBusinessRef() {
        repository.applyPointsDelta(PublicId.random(), -5, "POST_OFFSET",
                "content:" + PublicId.random().value());

        assertThat(logInsertCarriesBusinessEvent()).isFalse();
        assertThat(db.lastSql()).contains("user_points");
    }

    @Test
    @DisplayName("撞键（0 行）：汇总 upsert 被跳过——重放不得把 total 加两次")
    void duplicateBusinessEventSkipsUpsert() {
        // 先耗掉 setUp 预置的 1 行（一次正常加分：流水 + 汇总两条语句），
        // 再预置 0 行驱动撞键分支。
        repository.applyPointsDelta(PublicId.random(), 5, "POST",
                "content:" + PublicId.random().value());
        assertThat(db.statementCount()).isEqualTo(2);

        db.enqueueUpdateCount(0); // uk_points_business_event 撞键 → 流水 INSERT 0 行
        repository.applyPointsDelta(PublicId.random(), 5, "POST",
                "content:" + PublicId.random().value());

        assertThat(db.statementCount()).as("撞键时只有流水一条语句，无汇总 upsert").isEqualTo(3);
        Object[] duplicateBindings = db.executed().get(2).bindings();
        boolean carriesKey = false;
        for (Object binding : duplicateBindings) {
            if (binding instanceof String value && value.startsWith("POST:content:")) {
                carriesKey = true;
            }
        }
        assertThat(carriesKey).as("撞键流水仍携带 business_event 键").isTrue();
    }

    @Test
    @DisplayName("UUID 入参形状：log 主键随每次调用随机生成（append-only 事实）")
    void logIdIsRandomPerCall() {
        PublicId accountId = PublicId.random();
        repository.applyPointsDelta(accountId, 2, "COMMENT", "comment:" + PublicId.random().value());
        Object[] first = db.executed().get(0).bindings();

        db.enqueueUpdateCount(1);
        repository.applyPointsDelta(accountId, 2, "COMMENT", "comment:" + PublicId.random().value());
        Object[] second = db.executed().get(2).bindings();

        assertThat((byte[]) first[0]).as("主键为随机 UUIDv7，非确定性").isNotEqualTo((byte[]) second[0]);
        UUID parsed = com.feige.v2.kernel.id.PublicId
                .of(com.feige.v2.infrastructure.db.UuidBytes.fromBytes((byte[]) first[0])).uuid();
        assertThat(parsed.version()).isEqualTo(7);
    }
}
