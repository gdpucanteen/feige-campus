package com.feige.v2.fixture;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * 门禁夹具（坏例）：ON DUPLICATE KEY UPDATE 的更新式里自引用**不带表名限定**。
 *
 * <p>这正是要拦的形状——jOOQ 对 MySQL 8.0.19+ 把插入值渲染成行别名 `AS excluded`，
 * 不限定的 `hits` 同时可能是 `search_hot_word.hits` 与 `excluded.hits`，
 * MySQL 在语句准备期就报 ERROR 1052 歧义列（与是否真撞主键无关）。
 */
final class BadSelfRef {

    private static final Table<?> HOT_WORD = table(name("search_hot_word"));
    private static final Field<Long> HW_HITS = field(name("hits"), Long.class);

    private final DSLContext dsl;

    BadSelfRef(DSLContext dsl) {
        this.dsl = dsl;
    }

    void upsert(long delta) {
        dsl.insertInto(HOT_WORD)
                .set(HW_HITS, delta)
                .onDuplicateKeyUpdate()
                .set(HW_HITS, HW_HITS.add(delta))
                .execute();
    }
}
