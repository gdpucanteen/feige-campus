package com.feige.web.controller.admin;

import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.SensitiveWord;
import com.feige.service.domain.content.service.SensitiveWordService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * P1-9: 管理后台 - 敏感词管理
 * 路径: /v1/admin/sensitive-words/**
 *
 * 功能: CRUD 敏感词，前端启动时从 API 拉取词库
 */
@RestController
@RequestMapping("/v1/admin/sensitive-words")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-敏感词管理", description = "敏感词管理接口")
public class AdminSensitiveWordController {

    private final SensitiveWordService sensitiveWordService;

    @Operation(summary = "敏感词列表(分页)")
    @GetMapping
    public CommonResult<PageResult<SensitiveWord>> getWords(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) Integer state,
            @RequestParam(required = false) String keyword
    ) {
        var p = sensitiveWordService.pageWords(page, pageSize, category, state, keyword);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "新增敏感词")
    @PostMapping
    public CommonResult<Void> addWord(@Valid @RequestBody SensitiveWordDTO dto) {
        // SEC修复: 使用DTO防止Mass Assignment
        SensitiveWord word = new SensitiveWord();
        word.setWord(dto.getWord());
        word.setCategory(dto.getCategory());
        word.setState(dto.getState() != null ? dto.getState() : 1);
        sensitiveWordService.addWord(word);
        return CommonResult.ok();
    }

    @Operation(summary = "更新敏感词")
    @PutMapping("/{id}")
    public CommonResult<Void> updateWord(@PathVariable String id, @Valid @RequestBody SensitiveWordDTO dto) {
        // SEC修复: 使用DTO防止Mass Assignment，id由路径参数提供
        SensitiveWord word = new SensitiveWord();
        word.setId(id);
        word.setWord(dto.getWord());
        word.setCategory(dto.getCategory());
        word.setState(dto.getState());
        sensitiveWordService.updateWord(id, word);
        return CommonResult.ok();
    }

    @Operation(summary = "删除敏感词")
    @DeleteMapping("/{id}")
    public CommonResult<Void> deleteWord(@PathVariable String id) {
        sensitiveWordService.deleteWord(id);
        return CommonResult.ok();
    }

    @Operation(summary = "批量导入敏感词")
    @PostMapping("/batch")
    public CommonResult<Integer> batchImport(@RequestBody BatchImportRequest request) {
        int count = sensitiveWordService.batchImport(request.getWords(), request.getCategory());
        return CommonResult.ok(count);
    }

    /**
     * 公开接口已移至 SensitiveWordController (/v1/sensitive-words/list)
     * 使用 @PublicApi 注解，无需 ADMIN 权限
     */

    @lombok.Data
    public static class BatchImportRequest {
        private java.util.List<String> words;
        private String category;
    }

    /**
     * SEC修复: 敏感词DTO，防止Mass Assignment
     */
    @Data
    public static class SensitiveWordDTO {
        @NotBlank(message = "敏感词不能为空")
        private String word;
        private String category;
        private Integer state;
    }
}
