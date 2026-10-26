package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.port.SecondhandCatalogRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 二手类目/成色字典用例（V118，P2-5）。
 *
 * <p>公开读（发布页）只回 enabled=1；管理端 CRUD 返回全量（含停用）。
 * code 是业务主键，新增/修改/删除都在本用例收口。
 */
public final class SecondhandCatalogApplicationService {

    private final SecondhandCatalogRepository catalog;
    private final TimeProvider time;

    public SecondhandCatalogApplicationService(SecondhandCatalogRepository catalog, TimeProvider time) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.time = Objects.requireNonNull(time, "time");
    }

    // ------------------------------------------------------------------ 公开读

    public List<CategoryView> publicCategories() {
        return catalog.listCategories(true).stream()
                .map(r -> new CategoryView(r.code(), r.name(), r.sortOrder()))
                .toList();
    }

    public List<ConditionView> publicConditions() {
        return catalog.listConditions(true).stream()
                .map(r -> new ConditionView(r.code(), r.name(), r.sortOrder()))
                .toList();
    }

    // ------------------------------------------------------------------ 管理端 CRUD（类目）

    public List<CategoryAdminView> adminCategories() {
        return catalog.listCategories(false).stream()
                .map(r -> new CategoryAdminView(r.code(), r.name(), r.sortOrder(), r.enabled()))
                .toList();
    }

    public CategoryAdminView createCategory(String code, String name, int sortOrder, boolean enabled) {
        validateCode(code);
        validateName(name);
        if (catalog.findCategory(code).isPresent()) {
            throw ErrorCode.CONFLICT.of("类目 code 已存在: " + code);
        }
        Instant now = time.now();
        catalog.insertCategory(new SecondhandCatalogRepository.CategoryRow(
                code, name, sortOrder, enabled, now, now));
        return new CategoryAdminView(code, name, sortOrder, enabled);
    }

    public CategoryAdminView updateCategory(String code, String name, int sortOrder, Boolean enabled) {
        SecondhandCatalogRepository.CategoryRow existing = catalog.findCategory(code)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("类目不存在: " + code));
        if (name != null) {
            validateName(name);
        }
        SecondhandCatalogRepository.CategoryRow updated = new SecondhandCatalogRepository.CategoryRow(
                code,
                name == null ? existing.name() : name,
                sortOrder == 0 ? existing.sortOrder() : sortOrder,
                enabled == null ? existing.enabled() : enabled,
                existing.createdAt(), time.now());
        catalog.updateCategory(updated);
        return new CategoryAdminView(code, updated.name(), updated.sortOrder(), updated.enabled());
    }

    public void deleteCategory(String code) {
        catalog.deleteCategory(code);
    }

    // ------------------------------------------------------------------ 管理端 CRUD（成色）

    public List<ConditionAdminView> adminConditions() {
        return catalog.listConditions(false).stream()
                .map(r -> new ConditionAdminView(r.code(), r.name(), r.sortOrder(), r.enabled()))
                .toList();
    }

    public ConditionAdminView createCondition(String code, String name, int sortOrder, boolean enabled) {
        validateCode(code);
        validateName(name);
        if (catalog.findCondition(code).isPresent()) {
            throw ErrorCode.CONFLICT.of("成色 code 已存在: " + code);
        }
        Instant now = time.now();
        catalog.insertCondition(new SecondhandCatalogRepository.ConditionRow(
                code, name, sortOrder, enabled, now, now));
        return new ConditionAdminView(code, name, sortOrder, enabled);
    }

    public ConditionAdminView updateCondition(String code, String name, int sortOrder, Boolean enabled) {
        SecondhandCatalogRepository.ConditionRow existing = catalog.findCondition(code)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("成色不存在: " + code));
        if (name != null) {
            validateName(name);
        }
        SecondhandCatalogRepository.ConditionRow updated = new SecondhandCatalogRepository.ConditionRow(
                code,
                name == null ? existing.name() : name,
                sortOrder == 0 ? existing.sortOrder() : sortOrder,
                enabled == null ? existing.enabled() : enabled,
                existing.createdAt(), time.now());
        catalog.updateCondition(updated);
        return new ConditionAdminView(code, updated.name(), updated.sortOrder(), updated.enabled());
    }

    public void deleteCondition(String code) {
        catalog.deleteCondition(code);
    }

    // ------------------------------------------------------------------ 内部

    private static void validateCode(String code) {
        if (code == null || code.isBlank() || code.length() > 32) {
            throw ErrorCode.VALIDATION_FAILED.of("code 必填且不超过 32 字符");
        }
        if (!code.chars().allMatch(c -> Character.isUpperCase(c) || Character.isDigit(c) || c == '_')) {
            throw ErrorCode.VALIDATION_FAILED.of("code 只能由大写字母、数字、下划线组成");
        }
    }

    private static void validateName(String name) {
        if (name == null || name.isBlank() || name.length() > 64) {
            throw ErrorCode.VALIDATION_FAILED.of("名称必填且不超过 64 字符");
        }
    }

    // ------------------------------------------------------------------ 契约形状

    public record CategoryView(String code, String name, int sortOrder) {
    }

    public record ConditionView(String code, String name, int sortOrder) {
    }

    public record CategoryAdminView(String code, String name, int sortOrder, boolean enabled) {
    }

    public record ConditionAdminView(String code, String name, int sortOrder, boolean enabled) {
    }
}
