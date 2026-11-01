package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.ImRetentionPort.RetentionBatch;
import com.feige.v2.social.port.ImRetentionPort.ExpiredMessage;

/**
 * IM 保留期销毁的 SQL 形状（V-04，2026-11-02）：销毁 UPDATE 必须**同一条语句**清掉
 * 密文正文、明文检索副本 body_search 与附件——少清任何一列，"90 天不可逆销毁"承诺就落空
 * （台账 V-04：此前只清 body_ciphertext，body_search 明文副本残留可被会话内 LIKE 检索）。
 * 幂等谓词 destroyed_at IS NULL 与审计写入是既有契约，这里一并钉住防回退。
 */
@DisplayName("IM 销毁批处理：正文/明文检索副本/附件同语句清空（V-04）")
class JooqImRetentionPortTest {

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqImRetentionPort port = new JooqImRetentionPort(db.dsl());

    @Test
    @DisplayName("destroyBatch：SET 子句同时含 body_ciphertext / body_search / media_id / destroyed_at，且幂等谓词在场")
    void destroyClearsBodySearchAlongsideCiphertext() {
        db.enqueueUpdateCount(1);
        var messageId = PublicId.random();
        var conversationId = PublicId.random();
        int destroyed = port.destroyBatch(new RetentionBatch(7301L,
                List.of(new ExpiredMessage(messageId, conversationId, null))), Instant.EPOCH, "batch-1");

        assertThat(destroyed).isEqualTo(1);
        assertThat(db.statementCount()).as("清空与审计是两条语句（同一事务）").isEqualTo(2);
        // setPart()/wherePart() 只解析最后一条语句（这里是审计 INSERT），UPDATE 的形状从首语句原文解析。
        String update = db.executed().get(0).normalised().toLowerCase();
        int set = update.indexOf(" set ");
        int where = update.lastIndexOf(" where ");
        assertThat(set).as("UPDATE 带 SET 子句").isGreaterThanOrEqualTo(0);
        String setPart = update.substring(set, where < 0 ? update.length() : where);
        String wherePart = where < 0 ? "" : update.substring(where);
        assertThat(setPart).as("密文正文").contains("body_ciphertext");
        assertThat(setPart).as("明文检索副本（V-04 修复点）").contains("body_search");
        assertThat(setPart).as("附件").contains("media_id");
        assertThat(setPart).as("销毁时间戳").contains("destroyed_at");
        assertThat(wherePart).as("幂等：只清未销毁行").contains("destroyed_at").contains("is null");
    }
}
