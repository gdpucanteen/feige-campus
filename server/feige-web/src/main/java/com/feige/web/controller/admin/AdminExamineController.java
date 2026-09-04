package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.ai.entity.ExamineQuestion;
import com.feige.service.domain.ai.service.ExamineQuestionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 管理后台 - 题库管理
 * 路径: /v1/admin/examine/**
 *
 * B-6: 补建管理后端Controller — 题库管理
 * 功能: 题库列表/新增/更新/删除
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/examine")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-题库管理", description = "题库CRUD接口")
public class AdminExamineController {

    private final ExamineQuestionService examineQuestionService;

    @Operation(summary = "题库列表(管理)")
    @GetMapping("/list")
    public CommonResult<PageResult<ExamineQuestion>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Long schoolId) {
        Page<ExamineQuestion> p = examineQuestionService.adminPage(page, pageSize, schoolId);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "新增题目")
    @PostMapping
    public CommonResult<ExamineQuestion> create(@Valid @RequestBody ExamineQuestionDTO dto) {
        // SEC修复: 使用DTO防止Mass Assignment，敏感字段服务端赋值
        ExamineQuestion question = new ExamineQuestion();
        question.setSchoolId(dto.getSchoolId());
        question.setQuestion(dto.getQuestion());
        question.setOptions(dto.getOptions());
        question.setCorrectAnswer(dto.getCorrectAnswer());
        question.setIsActive(dto.getIsActive() != null ? dto.getIsActive() : 1);
        return CommonResult.ok(examineQuestionService.adminCreate(question), "创建成功");
    }

    @Operation(summary = "更新题目")
    @PutMapping("/{id}")
    public CommonResult<Void> update(@PathVariable Long id, @Valid @RequestBody ExamineQuestionDTO dto) {
        // SEC修复: 使用DTO防止Mass Assignment，id由路径参数提供
        ExamineQuestion question = new ExamineQuestion();
        question.setId(id);
        question.setSchoolId(dto.getSchoolId());
        question.setQuestion(dto.getQuestion());
        question.setOptions(dto.getOptions());
        question.setCorrectAnswer(dto.getCorrectAnswer());
        question.setIsActive(dto.getIsActive());
        examineQuestionService.adminUpdate(id, question);
        return CommonResult.ok(null, "更新成功");
    }

    // ============ DTO ============

    /**
     * SEC修复: 题目DTO，防止Mass Assignment
     */
    @Data
    public static class ExamineQuestionDTO {
        private Long schoolId;
        @NotBlank(message = "题目内容不能为空")
        private String question;
        @NotBlank(message = "选项不能为空")
        private String options;
        @NotBlank(message = "正确答案不能为空")
        private String correctAnswer;
        private Integer isActive;
    }

    @Operation(summary = "删除题目")
    @DeleteMapping("/{id}")
    public CommonResult<Void> delete(@PathVariable Long id) {
        examineQuestionService.adminDelete(id);
        return CommonResult.ok(null, "删除成功");
    }
}
