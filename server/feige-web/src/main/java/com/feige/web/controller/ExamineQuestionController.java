package com.feige.web.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.entity.ExamineQuestion;
import com.feige.service.mapper.ExamineQuestionMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 答题认证题库控制器
 * 任务 #5: 迁移云函数 answerExamineSQL
 * 提供随机获取题目、提交答案判断、Admin CRUD
 */
@Slf4j
@RestController
@RequestMapping("/v1/examine")
@RequiredArgsConstructor
@Tag(name = "答题认证", description = "题库管理/随机出题/答案判定")
public class ExamineQuestionController {

    private final ExamineQuestionMapper examineQuestionMapper;

    @Operation(summary = "随机获取认证题目")
    @GetMapping("/questions")
    @SuppressWarnings("java:S2245") // 题目顺序随机化不涉及安全令牌
    public CommonResult<List<ExamineQuestion>> getQuestions(
            @RequestParam(required = false) Long schoolId,
            @RequestParam(defaultValue = "5") int count) {
        // 修复: 限制count范围，防止恶意请求拉取全表数据
        if (count < 1) count = 1;
        if (count > 50) count = 50;
        // Bug#85修复: 使用SQL分页查询替代全表加载+内存shuffle，避免大题库OOM
        Page<ExamineQuestion> questionPage = examineQuestionMapper.selectPage(
                new Page<>(1, count),
                new LambdaQueryWrapper<ExamineQuestion>()
                        .eq(ExamineQuestion::getIsActive, 1)
                        .and(w -> w.eq(ExamineQuestion::getSchoolId, schoolId != null ? schoolId : 0)
                                .or().isNull(ExamineQuestion::getSchoolId)));
        List<ExamineQuestion> all = questionPage.getRecords();
        // 随机打乱取前N条 — 题目顺序随机化不涉及安全令牌
        java.util.Collections.shuffle(all, java.util.concurrent.ThreadLocalRandom.current());
        // 修复: subList 返回的是原列表的视图，序列化或后续操作可能出问题，用 new ArrayList 创建独立副本
        List<ExamineQuestion> result = new ArrayList<>(all.subList(0, Math.min(count, all.size())));
        // 隐藏正确答案
        result.forEach(q -> q.setCorrectAnswer(null));
        return CommonResult.ok(result);
    }

    @Operation(summary = "提交答题认证")
    @PostMapping("/submit")
    public CommonResult<Map<String, Object>> submitAnswers(
            @Valid @RequestBody SubmitAnswersRequest req,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "未登录");
        }
        if (req.getAnswers() == null || req.getAnswers().isEmpty()) {
            return CommonResult.fail(ErrorCode.BAD_REQUEST, "答题内容不能为空");
        }

        int correctCount = 0;
        int totalCount = req.getAnswers().size();
        List<Long> wrongIds = new ArrayList<>();

        // 修复N+1查询: 批量获取所有题目，替代循环逐条查询
        List<Long> questionIds = req.getAnswers().stream()
                .map(AnswerItem::getQuestionId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, ExamineQuestion> questionMap = new HashMap<>();
        if (!questionIds.isEmpty()) {
            List<ExamineQuestion> questions = examineQuestionMapper.selectBatchIds(questionIds);
            for (ExamineQuestion q : questions) {
                questionMap.put(q.getId(), q);
            }
        }

        for (AnswerItem item : req.getAnswers()) {
            ExamineQuestion q = questionMap.get(item.getQuestionId());
            // 修复: isActive 为 Integer 类型，null 时自动拆箱会 NPE
            if (q == null || q.getIsActive() == null || q.getIsActive() != 1) {
                continue;
            }
            // 修复: answer 为 null 时 trim() 会 NPE
            String userAnswer = item.getAnswer();
            if (userAnswer == null) {
                wrongIds.add(item.getQuestionId());
                continue;
            }
            if (q.getCorrectAnswer() != null && q.getCorrectAnswer().equalsIgnoreCase(userAnswer.trim())) {
                correctCount++;
            } else {
                wrongIds.add(item.getQuestionId());
            }
        }

        boolean passed = totalCount > 0 && correctCount >= (totalCount * 0.6); // 60%及格

        Map<String, Object> result = new HashMap<>();
        result.put("passed", passed);
        result.put("correctCount", correctCount);
        result.put("totalCount", totalCount);
        result.put("wrongIds", wrongIds);

        log.info("答题认证: userId={}, passed={}, correct={}/{}", userId, passed, correctCount, totalCount);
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
        LambdaQueryWrapper<ExamineQuestion> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null) {
            wrapper.eq(ExamineQuestion::getSchoolId, schoolId);
        }
        wrapper.orderByDesc(ExamineQuestion::getCreateTime);
        Page<ExamineQuestion> p = examineQuestionMapper.selectPage(new Page<>(page, pageSize), wrapper);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "[Admin] 新增题目")
    @PostMapping("/admin/create")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<ExamineQuestion> adminCreate(@Valid @RequestBody ExamineQuestion question) {
        question.setIsActive(1);
        question.setCreateTime(LocalDateTime.now());
        examineQuestionMapper.insert(question);
        log.info("新增认证题目: id={}, schoolId={}", question.getId(), question.getSchoolId());
        return CommonResult.ok(question, "创建成功");
    }

    @Operation(summary = "[Admin] 更新题目")
    @PutMapping("/admin/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> adminUpdate(@PathVariable Long id, @Valid @RequestBody ExamineQuestion question) {
        question.setId(id);
        examineQuestionMapper.updateById(question);
        return CommonResult.ok(null, "更新成功");
    }

    @Operation(summary = "[Admin] 删除题目")
    @DeleteMapping("/admin/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> adminDelete(@PathVariable Long id) {
        examineQuestionMapper.deleteById(id);
        return CommonResult.ok(null, "删除成功");
    }

    // ============ DTO ============

    @Data
    public static class SubmitAnswersRequest {
        private List<AnswerItem> answers;
    }

    @Data
    public static class AnswerItem {
        private Long questionId;
        private String answer;
    }
}
