package com.feige.service.domain.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.dto.ExamineAnswerItem;
import com.feige.service.domain.ai.entity.ExamineQuestion;
import com.feige.service.domain.ai.mapper.ExamineQuestionMapper;
import com.feige.service.domain.ai.service.ExamineQuestionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 答题认证服务实现
 * 重构: 从 ExamineQuestionController 下沉全部业务逻辑
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExamineQuestionServiceImpl implements ExamineQuestionService {

    private final ExamineQuestionMapper examineQuestionMapper;

    @Override
    public List<ExamineQuestion> getQuestions(Long schoolId, int count) {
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
        Collections.shuffle(all, ThreadLocalRandom.current());
        // 修复: subList 返回的是原列表的视图，用 new ArrayList 创建独立副本
        List<ExamineQuestion> result = new ArrayList<>(all.subList(0, Math.min(count, all.size())));
        // 隐藏正确答案
        result.forEach(q -> q.setCorrectAnswer(null));
        return result;
    }

    @Override
    public Map<String, Object> submitAnswers(String userId, List<ExamineAnswerItem> answers) {
        if (answers == null || answers.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "answers must not be empty");
        }
        if (answers.size() > 100) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "too many answers in one submission");
        }
        int correctCount = 0;
        int totalCount = answers.size();
        List<Long> wrongIds = new ArrayList<>();

        // 修复N+1查询: 批量获取所有题目，替代循环逐条查询
        List<Long> questionIds = answers.stream()
                .map(ExamineAnswerItem::getQuestionId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, ExamineQuestion> questionMap = new HashMap<>();
        if (!questionIds.isEmpty()) {
            List<ExamineQuestion> questions = examineQuestionMapper.selectByIds(questionIds);
            for (ExamineQuestion q : questions) {
                questionMap.put(q.getId(), q);
            }
        }

        for (ExamineAnswerItem item : answers) {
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
        return result;
    }

    // ============ Admin ============

    @Override
    public Page<ExamineQuestion> adminPage(int page, int pageSize, Long schoolId) {
        LambdaQueryWrapper<ExamineQuestion> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null) {
            wrapper.eq(ExamineQuestion::getSchoolId, schoolId);
        }
        wrapper.orderByDesc(ExamineQuestion::getCreateTime);
        return examineQuestionMapper.selectPage(new Page<>(page, pageSize), wrapper);
    }

    @Override
    public ExamineQuestion adminCreate(ExamineQuestion question) {
        question.setIsActive(1);
        question.setCreateTime(LocalDateTime.now());
        examineQuestionMapper.insert(question);
        log.info("新增认证题目: id={}, schoolId={}", question.getId(), question.getSchoolId());
        return question;
    }

    @Override
    public void adminUpdate(Long id, ExamineQuestion question) {
        question.setId(id);
        examineQuestionMapper.updateById(question);
    }

    @Override
    public void adminDelete(Long id) {
        examineQuestionMapper.deleteById(id);
    }
}
