package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Locale;

import com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffRow;
import com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffStatus;
import com.feige.v2.kernel.id.PublicId;

import org.jooq.SQLDialect;
import org.jooq.exception.DataAccessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JooqErrandHandoffRepository} 的形状与语义断言（P1-11 的适配器侧）。
 *
 * <p>这一层此前没有任何测试，而 P1-11 的两个关键点**只在这一层能验证**：
 * <ul>
 *   <li><b>判重翻译</b>：把行推进到终态的是 {@code compareAndSet}（UPDATE），旧实现只 catch 了
 *       insert 的重复键 ⇒ 1062 裸抛成 500。本测锁定"UPDATE 也判重、返 false 而不抛"；</li>
 *   <li><b>生成列不显式写入</b>：V87 给 {@code errand_handoff} 加了生成列 {@code open_token}
 *       （{@code uk_handoff_open} 的判别列），MySQL 对"显式写生成列"报 3105 ⇒ INSERT 的列清单
 *       必须**不含** open_token。这条断言防止后来者往 {@code .set(...)} 里加列。</li>
 * </ul>
 */
class JooqErrandHandoffRepositoryTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-10-14T10:00:00Z");
    private static final PublicId ORDER = PublicId.parse("018f0000-0000-7000-8000-0000000000a1");
    private static final PublicId RIDER_A = PublicId.parse("018f0000-0000-7000-8000-0000000000a2");
    private static final PublicId RIDER_B = PublicId.parse("018f0000-0000-7000-8000-0000000000a3");

    private RecordingDatabase db;
    private JooqErrandHandoffRepository repo;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        repo = new JooqErrandHandoffRepository(db.dsl());
    }

    @Test
    @DisplayName("compareAndSet：UPDATE 撞唯一键翻译成 false（→ 服务层 CONFLICT），不抛裸 1062")
    void compareAndSetTranslatesDuplicateKeyToFalse() {
        // P1-11 的第二层防线：V87 已让终态行不占键位，正常不再撞键；此处保证"万一 schema 回归"，
        // 调用方拿到的是 false（409 CONFLICT）而不是裸 DataAccessException（500）。
        db.enqueueDuplicateKey("uk_handoff_open");

        assertThat(repo.compareAndSet(cancelledFrom(offered()), 1L)).isFalse();
    }

    @Test
    @DisplayName("compareAndSet：非唯一键的失败原样上抛（不把连接断/语法错吞成冲突）")
    void compareAndSetRethrowsNonDuplicateFailure() {
        db.enqueueFailure(new DataAccessException("connection reset by peer"));

        assertThatThrownBy(() -> repo.compareAndSet(cancelledFrom(offered()), 1L))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("connection reset");
    }

    @Test
    @DisplayName("compareAndSet：谓词仍带 status='OFFERED' 与期望 row_version，版本落在 set 段自增")
    void compareAndSetCarriesOfferedPredicateAndExpectedVersion() {
        // 并发单胜靠这两个谓词：漏了 status 会让"已终态的行"被二次推进，漏了 row_version 会丢更新。
        db.enqueueUpdateCount(1);

        assertThat(repo.compareAndSet(cancelledFrom(offered()), 7L)).isTrue();

        String where = db.wherePart();
        assertThat(where).as("谓词带 status='OFFERED'").contains("`status` = ?");
        assertThat(where).as("谓词带期望版本").contains("`row_version` = ?");
        String set = db.setPart();
        assertThat(set).as("版本在 set 段自增为期望值+1").contains("`row_version` = ?");

        assertThat(db.lastBindings())
                .as("SET 段含终态与自增版本；WHERE 段含 'OFFERED' 与期望版本 7")
                .contains(HandoffStatus.CANCELLED.name(), HandoffStatus.OFFERED.name(), 7L, 8L);
    }

    @Test
    @DisplayName("insert：列清单不含生成列 open_token（MySQL 显式写生成列报 3105）")
    void insertDoesNotExplicitlyWriteGeneratedOpenTokenColumn() {
        db.enqueueUpdateCount(1);

        assertThat(repo.insert(offered())).isTrue();

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).as("INSERT 到交接表").startsWith("insert into `errand_handoff`");
        assertThat(sql).as("不得显式写生成列 open_token").doesNotContain("open_token");
        assertThat(sql).as("OFFERED 行 to_confirmed_at 为 NULL").contains("`to_confirmed_at`");
        assertThat(db.lastBindings()).as("落库状态为词表名").contains(HandoffStatus.OFFERED.name());
    }

    @Test
    @DisplayName("insert：撞唯一键返回 false（幂等/并发由服务层 find-existing 兜完）")
    void insertTranslatesDuplicateKeyToFalse() {
        db.enqueueDuplicateKey("uk_handoff_open");

        assertThat(repo.insert(offered())).isFalse();
    }

    // ------------------------------------------------------------------ 夹具

    private static HandoffRow offered() {
        return new HandoffRow(PublicId.random(), TENANT, ORDER, RIDER_A, RIDER_B, "ACCEPTED",
                null, T0, null, HandoffStatus.OFFERED, RIDER_A, T0, T0, 1L);
    }

    /** 由 OFFERED 行推进到 CANCELLED 的终态行（row_version 1 → 2，与 CAS 期望一致）。 */
    private static HandoffRow cancelledFrom(HandoffRow open) {
        return new HandoffRow(open.id(), TENANT, ORDER, RIDER_A, RIDER_B, "ACCEPTED",
                null, open.fromConfirmedAt(), null, HandoffStatus.CANCELLED, RIDER_A, T0,
                T0.plusSeconds(60), 2L);
    }
}
