package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.SensitiveWord;
import com.feige.service.domain.content.mapper.SensitiveWordMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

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

    private final SensitiveWordMapper sensitiveWordMapper;

    @Operation(summary = "敏感词列表(分页)")
    @GetMapping
    public CommonResult<PageResult<SensitiveWord>> getWords(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) Integer state,
            @RequestParam(required = false) String keyword
    ) {
        LambdaQueryWrapper<SensitiveWord> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(category)) {
            wrapper.eq(SensitiveWord::getCategory, category);
        }
        if (state != null) {
            wrapper.eq(SensitiveWord::getState, state);
        }
        if (StringUtils.hasText(keyword)) {
            wrapper.like(SensitiveWord::getWord, keyword);
        }
        wrapper.orderByDesc(SensitiveWord::getCreateTime);
        Page<SensitiveWord> p = sensitiveWordMapper.selectPage(new Page<>(page, pageSize), wrapper);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "新增敏感词")
    @PostMapping
    public CommonResult<Void> addWord(@RequestBody SensitiveWord word) {
        if (!StringUtils.hasText(word.getWord())) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "敏感词不能为空");
        }
        if (word.getState() == null) {
            word.setState(0);
        }
        if (!StringUtils.hasText(word.getCategory())) {
            word.setCategory("other");
        }
        word.setCreateTime(LocalDateTime.now());
        word.setUpdateTime(LocalDateTime.now());
        sensitiveWordMapper.insert(word);
        return CommonResult.ok();
    }

    @Operation(summary = "更新敏感词")
    @PutMapping("/{id}")
    public CommonResult<Void> updateWord(@PathVariable String id, @RequestBody SensitiveWord word) {
        word.setId(id);
        word.setUpdateTime(LocalDateTime.now());
        sensitiveWordMapper.updateById(word);
        return CommonResult.ok();
    }

    @Operation(summary = "删除敏感词")
    @DeleteMapping("/{id}")
    public CommonResult<Void> deleteWord(@PathVariable String id) {
        sensitiveWordMapper.deleteById(id);
        return CommonResult.ok();
    }

    @Operation(summary = "批量导入敏感词")
    @PostMapping("/batch")
    public CommonResult<Integer> batchImport(@RequestBody BatchImportRequest request) {
        if (request.getWords() == null || request.getWords().isEmpty()) {
            return CommonResult.ok(0);
        }
        String category = StringUtils.hasText(request.getCategory()) ? request.getCategory() : "other";
        int count = 0;
        for (String word : request.getWords()) {
            if (!StringUtils.hasText(word.trim())) continue;
            SensitiveWord sw = new SensitiveWord();
            sw.setWord(word.trim());
            sw.setCategory(category);
            sw.setState(0);
            sw.setCreateTime(LocalDateTime.now());
            sw.setUpdateTime(LocalDateTime.now());
            try {
                sensitiveWordMapper.insert(sw);
                count++;
            } catch (Exception e) {
                // 重复词跳过
            }
        }
        return CommonResult.ok(count);
    }

    /**
     * 公开接口已移至 SensitiveWordController (/v1/sensitive-words/list)
     * 使用 @PublicApi 注解，无需 ADMIN 权限
     */

    @lombok.Data
    public static class BatchImportRequest {
        private List<String> words;
        private String category;
    }
}
