package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.SecondhandCatalogRepository;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code listing_category} / {@code listing_condition}（V118）的 jOOQ 仓储。
 *
 * <p>GLOBAL 字典表，无 tenant_id。code 是业务主键。启停通过 enabled 列。
 */
public final class JooqSecondhandCatalogRepository implements SecondhandCatalogRepository {

    private static final Table<?> CATEGORY_TABLE = table(name("listing_category"));
    private static final Table<?> CONDITION_TABLE = table(name("listing_condition"));

    private static final Field<String> CODE = field(name("listing_category", "code"), String.class);
    private static final Field<String> NAME = field(name("listing_category", "name"), String.class);
    private static final Field<Integer> SORT_ORDER = field(name("listing_category", "sort_order"), Integer.class);
    private static final Field<Boolean> ENABLED = field(name("listing_category", "enabled"), Boolean.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("listing_category", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("listing_category", "updated_at"), LocalDateTime.class);

    private static final Field<String> COND_CODE = field(name("listing_condition", "code"), String.class);
    private static final Field<String> COND_NAME = field(name("listing_condition", "name"), String.class);
    private static final Field<Integer> COND_SORT =
            field(name("listing_condition", "sort_order"), Integer.class);
    private static final Field<Boolean> COND_ENABLED =
            field(name("listing_condition", "enabled"), Boolean.class);
    private static final Field<LocalDateTime> COND_CREATED =
            field(name("listing_condition", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> COND_UPDATED =
            field(name("listing_condition", "updated_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqSecondhandCatalogRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    // ------------------------------------------------------------------ 类目

    @Override
    public List<CategoryRow> listCategories(boolean onlyEnabled) {
        var query = dsl.select(CODE, NAME, SORT_ORDER, ENABLED, CREATED_AT, UPDATED_AT).from(CATEGORY_TABLE);
        return (onlyEnabled ? query.where(ENABLED.isTrue()) : query)
                .orderBy(SORT_ORDER, CODE)
                .fetch(this::mapCategory);
    }

    @Override
    public Optional<CategoryRow> findCategory(String code) {
        return dsl.select(CODE, NAME, SORT_ORDER, ENABLED, CREATED_AT, UPDATED_AT)
                .from(CATEGORY_TABLE).where(CODE.eq(code))
                .limit(1).fetchOptional().map(this::mapCategory);
    }

    @Override
    public void insertCategory(CategoryRow row) {
        dsl.insertInto(CATEGORY_TABLE)
                .set(CODE, row.code())
                .set(NAME, row.name())
                .set(SORT_ORDER, row.sortOrder())
                .set(ENABLED, row.enabled())
                .set(CREATED_AT, utc(row.createdAt()))
                .set(UPDATED_AT, utc(row.updatedAt()))
                .execute();
    }

    @Override
    public void updateCategory(CategoryRow row) {
        dsl.update(CATEGORY_TABLE)
                .set(NAME, row.name())
                .set(SORT_ORDER, row.sortOrder())
                .set(ENABLED, row.enabled())
                .set(UPDATED_AT, utc(row.updatedAt()))
                .where(CODE.eq(row.code()))
                .execute();
    }

    @Override
    public void deleteCategory(String code) {
        dsl.deleteFrom(CATEGORY_TABLE).where(CODE.eq(code)).execute();
    }

    // ------------------------------------------------------------------ 成色

    @Override
    public List<ConditionRow> listConditions(boolean onlyEnabled) {
        var query = dsl.select(COND_CODE, COND_NAME, COND_SORT, COND_ENABLED, COND_CREATED, COND_UPDATED)
                .from(CONDITION_TABLE);
        return (onlyEnabled ? query.where(COND_ENABLED.isTrue()) : query)
                .orderBy(COND_SORT, COND_CODE)
                .fetch(this::mapCondition);
    }

    @Override
    public Optional<ConditionRow> findCondition(String code) {
        return dsl.select(COND_CODE, COND_NAME, COND_SORT, COND_ENABLED, COND_CREATED, COND_UPDATED)
                .from(CONDITION_TABLE).where(COND_CODE.eq(code))
                .limit(1).fetchOptional().map(this::mapCondition);
    }

    @Override
    public void insertCondition(ConditionRow row) {
        dsl.insertInto(CONDITION_TABLE)
                .set(COND_CODE, row.code())
                .set(COND_NAME, row.name())
                .set(COND_SORT, row.sortOrder())
                .set(COND_ENABLED, row.enabled())
                .set(COND_CREATED, utc(row.createdAt()))
                .set(COND_UPDATED, utc(row.updatedAt()))
                .execute();
    }

    @Override
    public void updateCondition(ConditionRow row) {
        dsl.update(CONDITION_TABLE)
                .set(COND_NAME, row.name())
                .set(COND_SORT, row.sortOrder())
                .set(COND_ENABLED, row.enabled())
                .set(COND_UPDATED, utc(row.updatedAt()))
                .where(COND_CODE.eq(row.code()))
                .execute();
    }

    @Override
    public void deleteCondition(String code) {
        dsl.deleteFrom(CONDITION_TABLE).where(COND_CODE.eq(code)).execute();
    }

    // ------------------------------------------------------------------ 映射

    private CategoryRow mapCategory(Record row) {
        return new CategoryRow(
                row.get(CODE),
                row.get(NAME),
                row.get(SORT_ORDER),
                Boolean.TRUE.equals(row.get(ENABLED)),
                instant(row.get(CREATED_AT)),
                instant(row.get(UPDATED_AT)));
    }

    private ConditionRow mapCondition(Record row) {
        return new ConditionRow(
                row.get(COND_CODE),
                row.get(COND_NAME),
                row.get(COND_SORT),
                Boolean.TRUE.equals(row.get(COND_ENABLED)),
                instant(row.get(COND_CREATED)),
                instant(row.get(COND_UPDATED)));
    }
}
