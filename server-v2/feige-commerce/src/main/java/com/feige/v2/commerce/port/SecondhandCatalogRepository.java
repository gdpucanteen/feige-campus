package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 二手发布类目 / 成色字典仓储端口（V118）。
 *
 * <p>code 是业务主键（DIGITAL / BRAND_NEW 等），商品行存 code 字符串，
 * 管理端改名/排序/启停不影响历史商品的展示关联。
 */
public interface SecondhandCatalogRepository {

    // ------------------------------------------------------------------ 类目

    List<CategoryRow> listCategories(boolean onlyEnabled);

    Optional<CategoryRow> findCategory(String code);

    void insertCategory(CategoryRow row);

    void updateCategory(CategoryRow row);

    void deleteCategory(String code);

    // ------------------------------------------------------------------ 成色

    List<ConditionRow> listConditions(boolean onlyEnabled);

    Optional<ConditionRow> findCondition(String code);

    void insertCondition(ConditionRow row);

    void updateCondition(ConditionRow row);

    void deleteCondition(String code);

    // ------------------------------------------------------------------ 行投影

    record CategoryRow(String code, String name, int sortOrder, boolean enabled,
                      Instant createdAt, Instant updatedAt) {
    }

    record ConditionRow(String code, String name, int sortOrder, boolean enabled,
                        Instant createdAt, Instant updatedAt) {
    }
}
