package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.ai.entity.ExamineQuestion;
import com.feige.service.domain.ai.service.ExamineQuestionService;
import com.feige.service.dto.ExamineAnswerItem;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("答题认证题库控制器测试")
class ExamineQuestionControllerTest {

    @InjectMocks
    private ExamineQuestionController examineQuestionController;

    @Mock
    private ExamineQuestionService examineQuestionService;

    @Mock
    private HttpServletRequest request;

    @Test
    @DisplayName("正常场景 - 随机获取认证题目")
    void testGetQuestions_success() {
        ExamineQuestion q = new ExamineQuestion();
        q.setId(1L);
        q.setCorrectAnswer("A");
        when(examineQuestionService.getQuestions(null, 5)).thenReturn(List.of(q));

        CommonResult<List<ExamineQuestion>> result = examineQuestionController.getQuestions(null, 5);

        assertEquals(200, result.getCode());
        assertNull(result.getData().get(0).getCorrectAnswer()); // correctAnswer应被清除
    }

    @Test
    @DisplayName("正常场景 - 提交答题认证(通过)")
    void testSubmitAnswers_passed() {
        when(request.getAttribute("userId")).thenReturn("user001");
        Map<String, Object> serviceResult = Map.of("passed", true, "score", 100);
        when(examineQuestionService.submitAnswers(eq("user001"), anyList())).thenReturn(serviceResult);

        ExamineQuestionController.SubmitAnswersRequest req = new ExamineQuestionController.SubmitAnswersRequest();
        req.setAnswers(List.of(new ExamineAnswerItem()));

        CommonResult<Map<String, Object>> result = examineQuestionController.submitAnswers(req, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 答题认证未通过")
    void testSubmitAnswers_failed() {
        when(request.getAttribute("userId")).thenReturn("user001");
        Map<String, Object> serviceResult = Map.of("passed", false, "score", 50);
        when(examineQuestionService.submitAnswers(eq("user001"), anyList())).thenReturn(serviceResult);

        ExamineQuestionController.SubmitAnswersRequest req = new ExamineQuestionController.SubmitAnswersRequest();
        req.setAnswers(List.of(new ExamineAnswerItem()));

        CommonResult<Map<String, Object>> result = examineQuestionController.submitAnswers(req, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 答题为空")
    void testSubmitAnswers_emptyAnswers() {
        when(request.getAttribute("userId")).thenReturn("user001");

        ExamineQuestionController.SubmitAnswersRequest req = new ExamineQuestionController.SubmitAnswersRequest();
        req.setAnswers(Collections.emptyList());

        CommonResult<Map<String, Object>> result = examineQuestionController.submitAnswers(req, request);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 答题为null")
    void testSubmitAnswers_nullAnswers() {
        when(request.getAttribute("userId")).thenReturn("user001");

        ExamineQuestionController.SubmitAnswersRequest req = new ExamineQuestionController.SubmitAnswersRequest();
        req.setAnswers(null);

        CommonResult<Map<String, Object>> result = examineQuestionController.submitAnswers(req, request);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("权限校验 - 未登录")
    void testSubmitAnswers_notLoggedIn() {
        when(request.getAttribute("userId")).thenReturn(null);

        ExamineQuestionController.SubmitAnswersRequest req = new ExamineQuestionController.SubmitAnswersRequest();
        req.setAnswers(List.of(new ExamineAnswerItem()));

        CommonResult<Map<String, Object>> result = examineQuestionController.submitAnswers(req, request);

        assertEquals(401, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - Admin题库列表")
    void testAdminList_success() {
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<ExamineQuestion>(1, 10);
        when(examineQuestionService.adminPage(1, 10, null)).thenReturn(page);

        CommonResult<?> result = examineQuestionController.adminList(1, 10, null);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - Admin新增题目")
    void testAdminCreate_success() {
        ExamineQuestion question = new ExamineQuestion();
        question.setId(1L);
        when(examineQuestionService.adminCreate(any())).thenReturn(question);

        ExamineQuestionController.ExamineQuestionDTO dto = new ExamineQuestionController.ExamineQuestionDTO();
        dto.setQuestion("测试题目");
        dto.setOptions("A,B,C,D");
        dto.setCorrectAnswer("A");
        CommonResult<ExamineQuestion> result = examineQuestionController.adminCreate(dto);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - Admin更新题目")
    void testAdminUpdate_success() {
        doNothing().when(examineQuestionService).adminUpdate(eq(1L), any());

        ExamineQuestionController.ExamineQuestionDTO dto = new ExamineQuestionController.ExamineQuestionDTO();
        dto.setQuestion("更新题目");
        dto.setOptions("A,B,C,D");
        dto.setCorrectAnswer("A");
        CommonResult<Void> result = examineQuestionController.adminUpdate(1L, dto);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - Admin删除题目")
    void testAdminDelete_success() {
        doNothing().when(examineQuestionService).adminDelete(1L);

        CommonResult<Void> result = examineQuestionController.adminDelete(1L);

        assertEquals(200, result.getCode());
    }
}
