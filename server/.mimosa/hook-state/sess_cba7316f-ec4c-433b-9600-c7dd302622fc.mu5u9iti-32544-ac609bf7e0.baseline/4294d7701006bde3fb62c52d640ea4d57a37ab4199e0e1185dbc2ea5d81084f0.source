package com.feige.service.domain.ai.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.dto.ExamineAnswerItem;
import com.feige.service.domain.ai.entity.ExamineQuestion;

import java.util.List;
import java.util.Map;

/**
 * 答题认证服务接口
 * 重构: 将 ExamineQuestionController 中的业务逻辑下沉到 Service 层
 * 职责: 随机出题 / 提交判分 / 题库 Admin CRUD
 */
public interface ExamineQuestionService {

    /**
     * 随机获取认证题目（隐藏正确答案）
     * @param schoolId 学校ID（可为null，null时取全局题库）
     * @param count 题目数量（1~50）
     */
    List<ExamineQuestion> getQuestions(Long schoolId, int count);

    /**
     * 提交答题认证并判分
     * @param userId 用户ID
     * @param answers 答题列表
     * @return 判分结果 {passed, correctCount, totalCount, wrongIds}
     */
    Map<String, Object> submitAnswers(String userId, List<ExamineAnswerItem> answers);

    // ============ Admin ============

    /** 题库分页列表 */
    Page<ExamineQuestion> adminPage(int page, int pageSize, Long schoolId);

    /** 新增题目 */
    ExamineQuestion adminCreate(ExamineQuestion question);

    /** 更新题目 */
    void adminUpdate(Long id, ExamineQuestion question);

    /** 删除题目 */
    void adminDelete(Long id);
}
