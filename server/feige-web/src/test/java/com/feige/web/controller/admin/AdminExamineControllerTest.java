package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.ai.entity.ExamineQuestion;
import com.feige.service.domain.ai.service.ExamineQuestionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AdminExamineController 单元测试
 * 覆盖: 题库列表/新增/更新/删除
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("管理后台-题库管理控制器测试")
class AdminExamineControllerTest {

    @Mock
    private ExamineQuestionService examineQuestionService;

    @InjectMocks
    private AdminExamineController controller;

    // ==================== list ====================

    @Test
    @DisplayName("题库列表-正常分页查询应返回数据")
    void testList_success() {
        Page<ExamineQuestion> page = new Page<>(1, 10);
        page.setRecords(List.of(new ExamineQuestion()));
        page.setTotal(1);
        when(examineQuestionService.adminPage(eq(1), eq(10), isNull())).thenReturn(page);

        CommonResult<PageResult<ExamineQuestion>> result = controller.list(1, 10, null);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertEquals(1, result.getData().getTotal());
    }

    @Test
    @DisplayName("题库列表-带schoolId查询")
    void testList_withSchoolId() {
        Page<ExamineQuestion> page = new Page<>(1, 10);
        page.setRecords(List.of(new ExamineQuestion(), new ExamineQuestion()));
        page.setTotal(2);
        when(examineQuestionService.adminPage(eq(1), eq(10), eq(1L))).thenReturn(page);

        CommonResult<PageResult<ExamineQuestion>> result = controller.list(1, 10, 1L);

        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().getTotal());
    }

    @Test
    @DisplayName("题库列表-空结果集")
    void testList_emptyResult() {
        Page<ExamineQuestion> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(examineQuestionService.adminPage(anyInt(), anyInt(), any())).thenReturn(page);

        CommonResult<PageResult<ExamineQuestion>> result = controller.list(1, 10, null);

        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getTotal());
    }

    // ==================== create ====================

    @Test
    @DisplayName("新增题目-正常创建应返回数据")
    void testCreate_success() {
        AdminExamineController.ExamineQuestionDTO question = new AdminExamineController.ExamineQuestionDTO();
        question.setQuestion("测试题目");
        question.setOptions("A,B,C,D");
        question.setCorrectAnswer("A");
        ExamineQuestion saved = new ExamineQuestion();
        saved.setId(1L);
        saved.setQuestion("测试题目");
        when(examineQuestionService.adminCreate(any(ExamineQuestion.class))).thenReturn(saved);

        CommonResult<ExamineQuestion> result = controller.create(question);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertEquals(1L, result.getData().getId());
        assertEquals("创建成功", result.getMessage());
    }

    // ==================== update ====================

    @Test
    @DisplayName("更新题目-正常更新应成功")
    void testUpdate_success() {
        AdminExamineController.ExamineQuestionDTO question = new AdminExamineController.ExamineQuestionDTO();
        question.setQuestion("更新题目");
        question.setOptions("A,B,C,D");
        question.setCorrectAnswer("A");
        doNothing().when(examineQuestionService).adminUpdate(eq(1L), any(ExamineQuestion.class));

        CommonResult<Void> result = controller.update(1L, question);

        assertEquals(200, result.getCode());
        assertEquals("更新成功", result.getMessage());
        verify(examineQuestionService, times(1)).adminUpdate(eq(1L), any(ExamineQuestion.class));
    }

    @Test
    @DisplayName("更新题目-验证不同ID传递正确")
    void testUpdate_differentId() {
        AdminExamineController.ExamineQuestionDTO question = new AdminExamineController.ExamineQuestionDTO();
        question.setQuestion("另一道题");
        question.setOptions("A,B,C,D");
        question.setCorrectAnswer("A");
        doNothing().when(examineQuestionService).adminUpdate(eq(2L), any(ExamineQuestion.class));

        CommonResult<Void> result = controller.update(2L, question);

        assertEquals(200, result.getCode());
        verify(examineQuestionService).adminUpdate(eq(2L), any(ExamineQuestion.class));
    }

    // ==================== delete ====================

    @Test
    @DisplayName("删除题目-正常删除应成功")
    void testDelete_success() {
        doNothing().when(examineQuestionService).adminDelete(1L);

        CommonResult<Void> result = controller.delete(1L);

        assertEquals(200, result.getCode());
        assertEquals("删除成功", result.getMessage());
        verify(examineQuestionService, times(1)).adminDelete(1L);
    }

    @Test
    @DisplayName("删除题目-验证不同ID正确传递")
    void testDelete_differentId() {
        doNothing().when(examineQuestionService).adminDelete(99L);

        CommonResult<Void> result = controller.delete(99L);

        assertEquals(200, result.getCode());
        assertEquals("删除成功", result.getMessage());
        verify(examineQuestionService).adminDelete(99L);
    }
}
