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
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 答题认证服务实现
 * 重构: 从 ExamineQuestionController 下沉全部业务逻辑
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExamineQuestionServiceImpl implements ExamineQuestionService {

    private final ExamineQuestionMapper examineQuestionMapper;
    private final StringRedisTemplate redisTemplate;

    /** BUG-7 修复: 单用户每小时最多提交判分次数（压缩答案穷举探测带宽） */
    private static final int MAX_SUBMITS_PER_HOUR = 10;

    /** BUG-7 修复: 24小时内允许的最大未通过次数，超过后锁定认证 */
    private static final int MAX_FAILS_PER_DAY = 5;

    private static final String EXAMINE_SUBMIT_LIMIT_KEY = "examine:submit:limit:";
    private static final String EXAMINE_FAIL_KEY = "examine:fail:";

    @Override
    public List<ExamineQuestion> getQuestions(Long schoolId, int count) {
        // 修复: 限制count范围，防止恶意请求拉取全表数据
        if (count < 1) count = 1;
        if (count > 50) count = 50;
        // BUG-8 修复: 真随机出题 — SQL 级随机抽样（ORDER BY RAND() LIMIT n，题库规模有限可接受），
        // 替代"固定取前 N 条仅打乱顺序"的伪随机，避免题目集合可预测、可提前背题/共享答案。
        // count 为服务端收敛后的 int，无注入风险。
        List<ExamineQuestion> result = new ArrayList<>(examineQuestionMapper.selectList(
                new LambdaQueryWrapper<ExamineQuestion>()
                        .eq(ExamineQuestion::getIsActive, 1)
                        .and(w -> w.eq(ExamineQuestion::getSchoolId, schoolId != null ? schoolId : 0)
                                .or().isNull(ExamineQuestion::getSchoolId))
                        .last("ORDER BY RAND() LIMIT " + count)));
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
        // BUG-7 修复: 提交频率限制 + 失败次数上限，压缩答案穷举空间
        checkSubmitLimit(userId);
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

        // BUG-7 修复: 未通过时累计失败次数，超过上限后 24 小时内锁定认证
        if (passed) {
            redisTemplate.delete(EXAMINE_FAIL_KEY + userId);
        } else {
            recordFailure(userId);
        }

        Map<String, Object> result = new HashMap<>();
        result.put("passed", passed);
        result.put("correctCount", correctCount);
        result.put("totalCount", totalCount);
        // BUG-7 修复: 未通过时不返回 wrongIds 逐题明细（仅返回数量 wrongCount），
        // 消除"逐题提交单选项→依据明细判断对错"的答案穷举预言机；通过后明细无泄露风险，保留展示
        result.put("wrongCount", wrongIds.size());
        if (passed) {
            result.put("wrongIds", wrongIds);
        }

        log.info("答题认证: userId={}, passed={}, correct={}/{}", userId, passed, correctCount, totalCount);
        return result;
    }

    /**
     * BUG-7 修复: 用户维度提交频率限制（10次/小时）与失败次数上限（5次/24小时）校验。
     * 两者叠加使逐题穷举（每题最多 4 次探测）不可行。
     */
    private void checkSubmitLimit(String userId) {
        String limitKey = EXAMINE_SUBMIT_LIMIT_KEY + userId;
        Long submits = redisTemplate.opsForValue().increment(limitKey);
        if (submits != null) {
            if (submits == 1) {
                redisTemplate.expire(limitKey, Duration.ofHours(1));
            }
            if (submits > MAX_SUBMITS_PER_HOUR) {
                log.warn("答题认证提交超频: userId={}, count={}", userId, submits);
                throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "提交过于频繁，请稍后再试");
            }
        }
        String failVal = redisTemplate.opsForValue().get(EXAMINE_FAIL_KEY + userId);
        if (failVal != null && Long.parseLong(failVal) >= MAX_FAILS_PER_DAY) {
            log.warn("答题认证失败次数超限锁定: userId={}, fails={}", userId, failVal);
            throw new BusinessException(ErrorCode.FORBIDDEN, "认证失败次数过多，请24小时后再试");
        }
    }

    private void recordFailure(String userId) {
        try {
            String failKey = EXAMINE_FAIL_KEY + userId;
            Long fails = redisTemplate.opsForValue().increment(failKey);
            if (fails != null && fails == 1) {
                redisTemplate.expire(failKey, Duration.ofHours(24));
            }
        } catch (Exception e) {
            // 失败计数不阻塞判分结果返回
            log.warn("记录答题认证失败次数异常: userId={}, err={}", userId, e.getMessage());
        }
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
