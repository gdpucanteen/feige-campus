package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;

import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * V36 用户侧列表的语句形状断言：可见状态集合与租户谓词都固定在 SQL 里，
 * 不存在"调用方漏传条件就把 DRAFT/CANCELLED/INACTIVE 推给客户端"的形态。
 */
@DisplayName("活动/板块用户侧列表的 SQL 形状（V36）")
class JooqActivityBoardListTest {

    private RecordingDatabase db;
    private JooqActivityRepository activities;
    private JooqBoardRepository boards;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        activities = new JooqActivityRepository(db.dsl(), new com.feige.v2.infrastructure.security.AesGcmCipher(key));
        boards = new JooqBoardRepository(db.dsl());
    }

    @Test
    @DisplayName("listVisible：租户谓词 + 可见状态 IN 集合，limit+1 探测式翻页")
    void listVisibleBindsTenantAndVisibleStates() {
        activities.listVisible(101L, null, 20);

        String where = db.wherePart();
        assertThat(where).contains("`tenant_id` = ?");
        assertThat(where.replace(" ", "")).contains("`state`in(?,?,?,?)");
        assertThat(db.lastBindings()).contains("OPEN", "FULL", "CLOSED", "SETTLED", 101L, 21L);
        assertThat(db.last().normalised()).contains("order by `id`").contains("limit ?");
    }

    @Test
    @DisplayName("listVisible：游标落在 id 键集上（UUIDv7 即创建序）")
    void listVisibleKeysetOnId() {
        activities.listVisible(101L, com.feige.v2.kernel.id.PublicId.random(), 20);

        assertThat(db.wherePart()).contains("`id` > ?");
    }

    @Test
    @DisplayName("listActive：租户谓词 + active=1；INACTIVE 板块不进客户端导航")
    void listActiveBindsTenantAndActiveFlag() {
        boards.listActive(101L, null, 20);

        String where = db.wherePart();
        assertThat(where).contains("`tenant_id` = ?").contains("`active` = ?");
        assertThat(db.lastBindings()).contains(101L, true);
        assertThat(db.last().normalised()).contains("order by `id`").contains("limit ?");
    }
}
