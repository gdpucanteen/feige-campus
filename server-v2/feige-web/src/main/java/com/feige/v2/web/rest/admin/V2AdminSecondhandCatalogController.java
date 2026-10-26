package com.feige.v2.web.rest.admin;

import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandCatalogApplicationService;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 二手类目/成色字典管理端（V118，P2-5）。
 *
 * <p>只做 CRUD + 启停；权限由管理端 Security 过滤器统一拦截（ADMIN 角色），
 * 不在本类重抄鉴权。code 是业务主键，大小写与字符集在应用服务校验。
 */
@RestController
@RequestMapping("/api/v2/admin/secondhand")
public class V2AdminSecondhandCatalogController {

    private final SecondhandCatalogApplicationService catalog;

    public V2AdminSecondhandCatalogController(SecondhandCatalogApplicationService catalog) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
    }

    // ------------------------------------------------------------------ 类目

    @GetMapping("/categories")
    public CategoriesView listCategories() {
        return new CategoriesView(catalog.adminCategories().stream()
                .map(c -> new CatalogRowView(c.code(), c.name(), c.sortOrder(), c.enabled())).toList());
    }

    @PostMapping("/categories")
    public CatalogRowView createCategory(@Valid @RequestBody UpsertCategoryRequest body) {
        SecondhandCatalogApplicationService.CategoryAdminView view =
                catalog.createCategory(body.code(), body.name(), body.sortOrder(), body.enabled());
        return new CatalogRowView(view.code(), view.name(), view.sortOrder(), view.enabled());
    }

    @PutMapping("/categories/{code}")
    public CatalogRowView updateCategory(@PathVariable String code,
                                         @Valid @RequestBody UpdateCategoryRequest body) {
        SecondhandCatalogApplicationService.CategoryAdminView view =
                catalog.updateCategory(code, body.name(), body.sortOrder(), body.enabled());
        return new CatalogRowView(view.code(), view.name(), view.sortOrder(), view.enabled());
    }

    @DeleteMapping("/categories/{code}")
    public void deleteCategory(@PathVariable String code) {
        catalog.deleteCategory(code);
    }

    // ------------------------------------------------------------------ 成色

    @GetMapping("/conditions")
    public ConditionsView listConditions() {
        return new ConditionsView(catalog.adminConditions().stream()
                .map(c -> new CatalogRowView(c.code(), c.name(), c.sortOrder(), c.enabled())).toList());
    }

    @PostMapping("/conditions")
    public CatalogRowView createCondition(@Valid @RequestBody UpsertCategoryRequest body) {
        SecondhandCatalogApplicationService.ConditionAdminView view =
                catalog.createCondition(body.code(), body.name(), body.sortOrder(), body.enabled());
        return new CatalogRowView(view.code(), view.name(), view.sortOrder(), view.enabled());
    }

    @PutMapping("/conditions/{code}")
    public CatalogRowView updateCondition(@PathVariable String code,
                                          @Valid @RequestBody UpdateCategoryRequest body) {
        SecondhandCatalogApplicationService.ConditionAdminView view =
                catalog.updateCondition(code, body.name(), body.sortOrder(), body.enabled());
        return new CatalogRowView(view.code(), view.name(), view.sortOrder(), view.enabled());
    }

    @DeleteMapping("/conditions/{code}")
    public void deleteCondition(@PathVariable String code) {
        catalog.deleteCondition(code);
    }

    // ------------------------------------------------------------------ 请求体

    public record UpsertCategoryRequest(@NotBlank @Size(max = 32) String code,
                                       @NotBlank @Size(max = 64) String name,
                                       int sortOrder,
                                       boolean enabled) {
    }

    public record UpdateCategoryRequest(@Size(max = 64) String name,
                                       int sortOrder,
                                       Boolean enabled) {
    }

    public record CatalogRowView(String code, String name, int sortOrder, boolean enabled) {
    }

    public record CategoriesView(List<CatalogRowView> items) {
    }

    public record ConditionsView(List<CatalogRowView> items) {
    }
}
