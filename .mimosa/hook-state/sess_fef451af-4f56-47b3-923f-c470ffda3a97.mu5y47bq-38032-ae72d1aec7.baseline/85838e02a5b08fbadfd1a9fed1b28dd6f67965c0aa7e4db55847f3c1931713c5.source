package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.ai.entity.ExamineQuestion;
import com.feige.service.domain.ai.mapper.ExamineQuestionMapper;
import com.feige.service.domain.ai.service.impl.ExamineQuestionServiceImpl;
import com.feige.service.dto.ExamineAnswerItem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ExamineQuestionServiceImpl：抽题/提交答案(全分支)/admin 全分支
 */
class ExamineQuestionServiceCoverage2Test {

    @Mock private ExamineQuestionMapper mapper;
    @Mock private org.springframework.data.redis.core.StringRedisTemplate redisTemplate;
    @Mock private org.springframework.data.redis.core.ValueOperations<String, String> redisOps;

    private ExamineQuestionServiceImpl service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        // BUG-7 修复后 submitAnswers 依赖 Redis 限流/失败计数，默认放行（mock 返回 null/未超限）
        lenient().when(redisTemplate.opsForValue()).thenReturn(redisOps);
        service = new ExamineQuestionServiceImpl(mapper, redisTemplate);
    }

    private ExamineQuestion q(Long id, Integer active, String correct) {
        return new ExamineQuestion().setId(id).setIsActive(active).setCorrectAnswer(correct);
    }

    private static ExamineAnswerItem item(Long id, String ans) {
        ExamineAnswerItem i = new ExamineAnswerItem();
        i.setQuestionId(id);
        i.setAnswer(ans);
        return i;
    }

    @Test
    void getQuestions_branches() {
        // BUG-8 修复后: 使用 selectList + ORDER BY RAND() LIMIT n 真随机抽样
        when(mapper.selectList(any())).thenReturn(Arrays.asList(q(1L, 1, "A"), q(2L, 1, "B")));
        List<ExamineQuestion> list = service.getQuestions(1L, 3);
        assertEquals(2, list.size());
        assertTrue(list.stream().allMatch(x -> x.getCorrectAnswer() == null));
        // count 越界收敛
        service.getQuestions(null, 0);
        service.getQuestions(null, 100);
        verify(mapper, times(3)).selectList(any());
    }

    @Test
    void submitAnswers_emptyTooMany() {
        assertThrows(BusinessException.class, () -> service.submitAnswers("u1", null));
        assertThrows(BusinessException.class, () -> service.submitAnswers("u1", Collections.emptyList()));
        List<ExamineAnswerItem> many = Collections.nCopies(101, item(1L, "A"));
        assertThrows(BusinessException.class, () -> service.submitAnswers("u1", many));
    }

    @Test
    void submitAnswers_gradingBranches() {
        // 无题目 ID → 跳过查询，q==null → continue（不计错）
        Map<String, Object> r1 = service.submitAnswers("u1", Collections.singletonList(item(null, "A")));
        assertEquals(0, ((Number) r1.get("wrongCount")).intValue());
        assertFalse((Boolean) r1.get("passed"));

        // q 不存在/未激活 → continue（不计错）
        when(mapper.selectByIds(anyList())).thenReturn(Collections.singletonList(q(1L, 0, "A")));
        Map<String, Object> r2 = service.submitAnswers("u1", Arrays.asList(item(1L, "A"), item(2L, "B")));
        assertEquals(0, ((Number) r2.get("wrongCount")).intValue());

        // answer null → 错
        when(mapper.selectByIds(anyList())).thenReturn(Collections.singletonList(q(1L, 1, "A")));
        Map<String, Object> r3 = service.submitAnswers("u1", Collections.singletonList(item(1L, null)));
        assertEquals(1, ((Number) r3.get("wrongCount")).intValue());
        // BUG-7 修复: 未通过时不返回 wrongIds 逐题明细
        assertFalse(r3.containsKey("wrongIds"));

        // 正确（忽略大小写与空白）→ 通过
        when(mapper.selectByIds(anyList())).thenReturn(Collections.singletonList(q(1L, 1, "A")));
        Map<String, Object> r4 = service.submitAnswers("u1", Collections.singletonList(item(1L, "  a ")));
        assertEquals(1, r4.get("correctCount"));
        assertTrue((Boolean) r4.get("passed"));

        // correctAnswer null → 错
        when(mapper.selectByIds(anyList())).thenReturn(Collections.singletonList(q(1L, 1, null)));
        Map<String, Object> r5 = service.submitAnswers("u1", Collections.singletonList(item(1L, "a")));
        assertEquals(1, ((Number) r5.get("wrongCount")).intValue());
    }

    @Test
    void admin_branches() {
        Page<ExamineQuestion> page = new Page<>(1, 10);
        when(mapper.selectPage(any(), any())).thenReturn(page);
        assertSame(page, service.adminPage(1, 10, null));
        assertSame(page, service.adminPage(1, 10, 2L));

        ExamineQuestion q1 = new ExamineQuestion().setSchoolId(1L);
        service.adminCreate(q1);
        assertEquals(1, q1.getIsActive());
        verify(mapper).insert(q1);

        service.adminUpdate(5L, new ExamineQuestion());
        verify(mapper).updateById(argThat((org.mockito.ArgumentMatcher<ExamineQuestion>) x -> x.getId() == 5L));
        service.adminDelete(5L);
        verify(mapper).deleteById(5L);
    }
}
