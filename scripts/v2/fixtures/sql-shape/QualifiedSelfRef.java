package com.feige.v2.fixture;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * 门禁夹具（好例）：更新式里的"当前行"带表名限定。
 *
 * <p>{@code HW_HITS} 与 {@code HW_HITS_OF_ROW} 渲染成同一个列，但后者带
 * {@code search_hot_word.} 前缀，MySQL 因此能把它与 `AS excluded` 行别名区分开。
 */
final class QualifiedSelfRef {

    private static final Table<?> HOT_WORD = table(name("search_hot_word"));
    private static final Field<Long> HW_HITS = field(name("hits"), Long.class);
    private static final Field<Long> HW_HITS_OF_ROW = field(name("search_hot_word", "hits"), Long.class);

    private final DSLContext dsl;

    QualifiedSelfRef(DSLContext dsl) {
        this.dsl = dsl;
    }

    void upsert(long delta) {
        dsl.insertInto(HOT_WORD)
                .set(HW_HITS, delta)
                .onDuplicateKeyUpdate()
                .set(HW_HITS, HW_HITS_OF_ROW.add(delta))
                .execute();
    }
}
