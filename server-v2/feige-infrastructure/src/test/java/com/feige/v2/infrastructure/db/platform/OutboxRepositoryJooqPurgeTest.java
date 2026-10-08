package com.feige.v2.infrastructure.db.platform;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.infrastructure.db.OutboxRepositoryJooq;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.infrastructure.security.AesGcmCipher;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link OutboxRepositoryJooq#purgePublished} 的语句形状契约（fullaudit-20261006 D-FA-034）：
 * 回收只许命中 PUBLISHED 终态、按 published_at 截止并带 LIMIT——DEAD/FAILED 是死信重放
 * 与审计的事实行，一条都不许被清理路径碰到。方言行为（DATETIME 比较、LIMIT 语义）归真库 IT。
 */
class OutboxRepositoryJooqPurgeTest {

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);

    @Test
    @DisplayName("回收语句：DELETE 限定 status='PUBLISHED' 且 published_at <= 截止（UTC）并带 LIMIT")
    void purgeTargetsPublishedRowsOnly() {
        RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
        OutboxRepositoryJooq repository = new OutboxRepositoryJooq(db.dsl(),
                new JacksonEventCodec(new AesGcmCipher(KEY_32)), 8);
        Instant cutoff = Instant.parse("2026-09-20T00:00:00Z");

        int deleted = repository.purgePublished(cutoff, 500);

        assertThat(deleted).as("RecordingDatabase 对 DML 默认返回影响 1 行").isEqualTo(1);
        RecordingDatabase.Executed delete = db.executed().get(0);
        assertThat(delete.normalised()).startsWith("delete from `outbox_event`")
                .contains("`status` = ?")
                .contains("`published_at` <= ?")
                .contains(" limit ?");
        assertThat(delete.bindings()).contains("PUBLISHED");
        assertThat(delete.bindings()).contains(LocalDateTime.ofInstant(cutoff, ZoneOffset.UTC));
        assertThat(delete.bindings()[delete.bindings().length - 1]).as("末位绑定是 LIMIT").isEqualTo(500);
    }
}
