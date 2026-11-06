package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.infrastructure.db.DuplicateKeyFault;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.Board;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JooqBoardRepository} 的 insert 判重分岔。
 *
 * <p>这个文件存在的理由是 {@code DuplicateKeys#conflictsOn} 的判据分母：board 只有 9 列，
 * 它的真 SQL 短到 {@code DuplicateKeys.detail} 的 300 字符窗口根本装不满，于是
 * "撞错键还是撞对键"在这里天然没有截断压力——把夹具换成真库消息形状后它也一条都不红。
 * 判据要有牙就得显式借宽表的消息形状再跑一遍（最后一条用例）。
 */
class JooqBoardRepositoryTest {

    private RecordingDatabase db;
    private JooqBoardRepository repository;
    private Board board;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(org.jooq.SQLDialect.MYSQL);
        repository = new JooqBoardRepository(db.dsl());
        board = Board.create(PublicId.random(), 1L, "canteen", "食堂", false, 10, null);
    }

    @Test
    @DisplayName("insert：uk_board_code 的 1062 = 同校板块代码已占用，返回 false 给应用层定措辞")
    void insertCodeTaken() {
        assertThat(repository.insert(board)).isTrue();
        assertThat(db.lastBindings()).contains("canteen", "食堂", "NORMAL", 10, 1L);

        db.enqueueDuplicateKey("uk_board_code");
        assertThat(repository.insert(board)).isFalse();
    }

    @Test
    @DisplayName("insert：PRIMARY 的 1062 是 id 被复用，照抛 CONFLICT，不翻译成就绪")
    void insertIdReuseRethrows() {
        db.enqueueDuplicateKey("PRIMARY");

        assertThatThrownBy(() -> repository.insert(board))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("非唯一键冲突（连接失败）原样上抛，不变成 CONFLICT")
    void nonDuplicateFailurePropagates() {
        db.enqueueFailure(new IllegalStateException("boom"));

        assertThatThrownBy(() -> repository.insert(board)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("宽表消息形状（SQL 前缀吃光 detail 窗口）：撞对键仍命中，撞错键仍上抛")
    void classificationSurvivesTheTruncationWindow() {
        // 借宽表占位 INSERT：board 自己的 9 列语句装不满 300 字符窗口，截断在这一表上不会自然发生
        db.enqueueFailure(DuplicateKeyFault.of(null, "uk_board_code"));
        assertThat(repository.insert(board))
                .as("文案被截断也必须认得 uk_board_code").isFalse();

        db.enqueueFailure(DuplicateKeyFault.of(null, "PRIMARY"));
        assertThatThrownBy(() -> repository.insert(board))
                .as("主键重复不能因为读不到键名就被吞成代码占用")
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
    }
}
