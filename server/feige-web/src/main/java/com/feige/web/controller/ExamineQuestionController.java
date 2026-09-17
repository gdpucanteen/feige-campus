package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.dto.ExamineAnswerItem;
import com.feige.service.domain.ai.entity.ExamineQuestion;
import com.feige.service.domain.ai.service.ExamineQuestionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 答题认证题库控制器
 * 任务 #5: 迁移云函数 answerExamineSQL
 * 重构: 业务逻辑全部下沉至 ExamineQuestionService，Controller 仅做参数接收/校验/返回
 */
@RestController
@RequestMapping("/v1/examine")
@RequiredArgsConstructor
@Tag(name = "答题认证", description = "题库管理/随机出题/答案判定")
public class ExamineQuestionController {

    private final ExamineQuestionService examineQuestionService;

    @Operation(summary = "随机获取认证题目")
    @GetMapping("/questions")
    public CommonResult<List<ExamineQuestion>> getQuestions(
            @RequestParam(required = false) Long schoolId,
            @RequestParam(defaultValue = "5") int count) {
        // B14/S2修复: 返回题目时清除correctAnswer字段，防止客户端提取正确答案
        List<ExamineQuestion> questions = examineQuestionService.getQuestions(schoolId, count);
        questions.forEach(q -> q.setCorrectAnswer(null));
        return CommonResult.ok(questions);
    }

    @Operation(summary = "提交答题认证")
    @PostMapping("/submit")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 3600, name = "examine-submit")
    public CommonResult<Map<String, Object>> submitAnswers(
            @Valid @RequestBody SubmitAnswersRequest req,
            HttpServletRequest request) {
        // 收尾17修复: 补齐 @RateLimit（10次/小时，与 service 侧 Redis 限频同口径双保险），
        // 防止脚本刷答题接口绕过认证限频
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "未登录");
        }
        if (req.getAnswers() == null || req.getAnswers().isEmpty()) {
            return CommonResult.fail(ErrorCode.BAD_REQUEST, "答题内容不能为空");
        }
        Map<String, Object> result = examineQuestionService.submitAnswers(userId, req.getAnswers());
        boolean passed = Boolean.TRUE.equals(result.get("passed"));
        return CommonResult.ok(result, passed ? "认证通过" : "认证未通过，请重试");
    }

    // ============ Admin CRUD ============

    @Operation(summary = "[Admin] 题库列表")
    @GetMapping("/admin/list")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<PageResult<ExamineQuestion>> adminList(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Long schoolId) {
        Page<ExamineQuestion> p = examineQuestionService.adminPage(page, pageSize, schoolId);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "[Admin] 新增题目")
    @PostMapping("/admin/create")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<ExamineQuestion> adminCreate(@Valid @RequestBody ExamineQuestionDTO dto) {
        // SEC-EXAM-01修复: 使用DTO防止Mass Assignment，敏感字段服务端赋值
        ExamineQuestion question = new ExamineQuestion();
        question.setSchoolId(dto.getSchoolId());
        question.setQuestion(dto.getQuestion());
        question.setOptions(dto.getOptions());
        question.setCorrectAnswer(dto.getCorrectAnswer());
        question.setIsActive(dto.getIsActive() != null ? dto.getIsActive() : 1);
        return CommonResult.ok(examineQuestionService.adminCreate(question), "创建成功");
    }

    @Operation(summary = "[Admin] 更新题目")
    @PutMapping("/admin/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> adminUpdate(@PathVariable Long id, @Valid @RequestBody ExamineQuestionDTO dto) {
        // SEC-EXAM-01修复: 使用DTO防止Mass Assignment，id由路径参数提供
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

    @Operation(summary = "[Admin] 删除题目")
    @DeleteMapping("/admin/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> adminDelete(@PathVariable Long id) {
        examineQuestionService.adminDelete(id);
        return CommonResult.ok(null, "删除成功");
    }

    // ============ DTO ============

    @Data
    public static class SubmitAnswersRequest {
        private List<ExamineAnswerItem> answers;
    }

    // SEC-EXAM-01修复: 题目DTO，防止Mass Assignment
    @Data
    public static class ExamineQuestionDTO {
        private Long schoolId;
        @jakarta.validation.constraints.NotBlank(message = "题目内容不能为空")
        private String question;
        @jakarta.validation.constraints.NotBlank(message = "选项不能为空")
        private String options;
        @jakarta.validation.constraints.NotBlank(message = "正确答案不能为空")
        private String correctAnswer;
        private Integer isActive;
    }
}
