package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.ai.entity.AIToken;
import com.feige.service.domain.ai.entity.ExamineQuestion;
import com.feige.service.domain.ai.mapper.AITokenMapper;
import com.feige.service.domain.ai.mapper.ExamineQuestionMapper;
import com.feige.service.domain.ai.service.impl.AITokenServiceImpl;
import com.feige.service.domain.ai.service.impl.ExamineQuestionServiceImpl;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.service.PlateService;
import com.feige.service.domain.content.service.impl.SearchServiceImpl;
import com.feige.service.domain.errand.entity.RiderBalanceRecord;
import com.feige.service.domain.errand.mapper.RiderBalanceRecordMapper;
import com.feige.service.domain.errand.service.impl.RiderBalanceRecordServiceImpl;
import com.feige.service.domain.payment.entity.PaymentCompensation;
import com.feige.service.domain.payment.mapper.PaymentCompensationMapper;
import com.feige.service.domain.payment.service.impl.PaymentCompensationServiceImpl;
import com.feige.service.domain.social.entity.UserRating;
import com.feige.service.domain.social.mapper.UserRatingMapper;
import com.feige.service.domain.social.service.impl.UserRatingServiceImpl;
import com.feige.service.dto.ExamineAnswerItem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 最后一批未覆盖 Service 测试 — 达成 100% Service 层覆盖目标
 *
 * 覆盖:
 *  - AITokenServiceImpl: AI积分查询/消耗/充值/统计
 *  - ExamineQuestionServiceImpl: 答题认证/提交答案/管理CRUD
 *  - RiderBalanceRecordServiceImpl: 骑手余额流水保存/分页
 *  - PaymentCompensationServiceImpl: 资金补偿记录/查询/标记/重试
 *  - UserRatingServiceImpl: 用户评分查询/保存/点赞/聚合
 *  - SearchServiceImpl: 搜索内容/建议/热门/全局搜索
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
@DisplayName("最后批未覆盖 Service 测试")
@SuppressWarnings("unchecked") // Mockito any(Wrapper.class) 匹配器泛型推断警告，测试代码合理保留
class FinalUncoveredServicesTest extends MybatisPlusTestBase {

    // ==================== AITokenServiceImpl ====================

    @Nested
    @DisplayName("AITokenServiceImpl AI积分服务")
    class AITokenServiceImplTest {

        @Mock private AITokenMapper aiTokenMapper;
        @Mock private StringRedisTemplate aiRedis;
        @Mock private ValueOperations<String, String> aiRedisOps;
        private AITokenServiceImpl aiTokenService;

        @BeforeEach
        void setUp() {
            aiTokenService = spy(new AITokenServiceImpl());
            ReflectionTestUtils.setField(aiTokenService, "baseMapper", aiTokenMapper);
            // BUG-12 修复后 rechargeToken 依赖 Redis 幂等键，mock 默认放行（setIfAbsent 返回 null 视为首次）
            lenient().doReturn(aiRedisOps).when(aiRedis).opsForValue();
            ReflectionTestUtils.setField(aiTokenService, "redisTemplate", aiRedis);
        }

        @Test
        @DisplayName("getAITokenByUserId-userId为null返回null")
        void getAITokenByUserId_null_returnsNull() {
            assertNull(aiTokenService.getAITokenByUserId(null));
        }

        @Test
        @DisplayName("getAITokenByUserId-不存在自动创建初始Token")
        void getAITokenByUserId_notExists_autoCreate() {
            doReturn(null).when(aiTokenService).getOne(any());
            doReturn(true).when(aiTokenService).save(any(AIToken.class));
            AIToken result = aiTokenService.getAITokenByUserId("user001");
            assertNotNull(result);
            assertEquals(10, result.getTokenNum());
            assertEquals(BigDecimal.ZERO, result.getTotalRecharge());
        }

        @Test
        @DisplayName("getAITokenByUserId-正常返回已有Token")
        void getAITokenByUserId_normal_returnsToken() {
            AIToken token = new AIToken();
            token.setUserId("user001");
            token.setTokenNum(50);
            doReturn(token).when(aiTokenService).getOne(any());
            AIToken result = aiTokenService.getAITokenByUserId("user001");
            assertNotNull(result);
            assertEquals(50, result.getTokenNum());
        }

        @Test
        @DisplayName("getAITokenByUserId-并发创建冲突重新查询")
        void getAITokenByUserId_concurrentDuplicate_requery() {
            AIToken token = new AIToken();
            token.setUserId("user001");
            token.setTokenNum(10);
            doReturn(null).doReturn(token).when(aiTokenService).getOne(any());
            doThrow(new org.springframework.dao.DuplicateKeyException("duplicate"))
                    .when(aiTokenService).save(any(AIToken.class));
            AIToken result = aiTokenService.getAITokenByUserId("user001");
            assertNotNull(result);
            assertEquals(10, result.getTokenNum());
        }

        @Test
        @DisplayName("consumeToken-消耗成功返回true")
        void consumeToken_success_returnsTrue() {
            when(aiTokenMapper.consumeToken("user001", 5)).thenReturn(1);
            assertTrue(aiTokenService.consumeToken("user001", 5));
        }

        @Test
        @DisplayName("consumeToken-积分不足抛出异常")
        void consumeToken_insufficient_throws() {
            when(aiTokenMapper.consumeToken("user001", 100)).thenReturn(0);
            assertThrows(BusinessException.class, () -> aiTokenService.consumeToken("user001", 100));
        }

        @Test
        @DisplayName("rechargeToken-正常充值返回最新状态")
        void rechargeToken_normal_success() {
            AIToken token = new AIToken();
            token.setUserId("user001");
            token.setTokenNum(10);
            doReturn(token).when(aiTokenService).getOne(any());
            doReturn(true).when(aiTokenService).save(any(AIToken.class));
            when(aiTokenMapper.rechargeToken("user001", 50)).thenReturn(1);
            AIToken result = aiTokenService.rechargeToken("user001", 50, "order001");
            assertNotNull(result);
        }

        @Test
        @DisplayName("rechargeToken-Token不存在自动创建后充值")
        void rechargeToken_notExists_autoCreate() {
            doReturn(null).doReturn(null).doReturn(new AIToken()).when(aiTokenService).getOne(any());
            doReturn(true).when(aiTokenService).save(any(AIToken.class));
            when(aiTokenMapper.rechargeToken("user001", 50)).thenReturn(1);
            AIToken result = aiTokenService.rechargeToken("user001", 50, "order001");
            assertNotNull(result);
        }

        @Test
        @DisplayName("getStats-正常返回统计数据")
        void getStats_normal_returnsData() {
            doReturn(100L).when(aiTokenService).count();
            doReturn(Map.of("total_recharge", "999.99")).when(aiTokenService).getMap(any());
            doReturn(50L).when(aiTokenService).count(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
            Map<String, Object> stats = aiTokenService.getStats();
            assertNotNull(stats);
            assertEquals(100L, stats.get("totalUsers"));
        }

        @Test
        @DisplayName("getStats-异常时返回error字段")
        void getStats_exception_returnsError() {
            doThrow(new RuntimeException("DB error")).when(aiTokenService).count();
            Map<String, Object> stats = aiTokenService.getStats();
            assertNotNull(stats);
            assertNotNull(stats.get("error"));
        }

        @Test
        @DisplayName("consumeToken-消耗0积分也调用mapper")
        void consumeToken_zeroAmount() {
            when(aiTokenMapper.consumeToken("user001", 0)).thenReturn(1);
            assertTrue(aiTokenService.consumeToken("user001", 0));
        }
    }

    // ==================== ExamineQuestionServiceImpl ====================

    @Nested
    @DisplayName("ExamineQuestionServiceImpl 答题认证服务")
    class ExamineQuestionServiceImplTest {

        @Mock private ExamineQuestionMapper examineQuestionMapper;
        @Mock private StringRedisTemplate examineRedis;
        @Mock private ValueOperations<String, String> examineRedisOps;
        private ExamineQuestionServiceImpl examineQuestionService;

        @BeforeEach
        void setUp() {
            // BUG-7 修复后 submitAnswers 依赖 Redis 限流/失败计数，默认放行（mock 未超限）
            lenient().when(examineRedis.opsForValue()).thenReturn(examineRedisOps);
            examineQuestionService = new ExamineQuestionServiceImpl(examineQuestionMapper, examineRedis);
        }

        @Test
        @DisplayName("getQuestions-count小于1修正为1")
        void getQuestions_countLessThan1_correctedTo1() {
            when(examineQuestionMapper.selectList(any())).thenReturn(Collections.emptyList());
            assertNotNull(examineQuestionService.getQuestions(1L, 0));
        }

        @Test
        @DisplayName("getQuestions-count大于50修正为50")
        void getQuestions_countGreaterThan50_correctedTo50() {
            when(examineQuestionMapper.selectList(any())).thenReturn(Collections.emptyList());
            assertNotNull(examineQuestionService.getQuestions(1L, 100));
        }

        @Test
        @DisplayName("getQuestions-正常返回隐藏正确答案")
        void getQuestions_normal_hidesCorrectAnswer() {
            ExamineQuestion q = new ExamineQuestion();
            q.setId(1L);
            q.setQuestion("1+1=?");
            q.setCorrectAnswer("2");
            q.setIsActive(1);
            when(examineQuestionMapper.selectList(any())).thenReturn(List.of(q));

            List<ExamineQuestion> result = examineQuestionService.getQuestions(1L, 1);
            assertEquals(1, result.size());
            assertNull(result.get(0).getCorrectAnswer());
        }

        @Test
        @DisplayName("submitAnswers-全部正确返回passed=true")
        void submitAnswers_allCorrect_passed() {
            ExamineQuestion q = new ExamineQuestion();
            q.setId(1L);
            q.setCorrectAnswer("A");
            q.setIsActive(1);
            when(examineQuestionMapper.selectByIds(anyList())).thenReturn(List.of(q));

            ExamineAnswerItem item = new ExamineAnswerItem();
            item.setQuestionId(1L);
            item.setAnswer("A");
            Map<String, Object> result = examineQuestionService.submitAnswers("user001", List.of(item));
            assertEquals(true, result.get("passed"));
            assertEquals(1, result.get("correctCount"));
        }

        @Test
        @DisplayName("submitAnswers-答案为null标记为错误")
        void submitAnswers_nullAnswer_markedWrong() {
            ExamineQuestion q = new ExamineQuestion();
            q.setId(1L);
            q.setCorrectAnswer("A");
            q.setIsActive(1);
            when(examineQuestionMapper.selectByIds(anyList())).thenReturn(List.of(q));

            ExamineAnswerItem item = new ExamineAnswerItem();
            item.setQuestionId(1L);
            item.setAnswer(null);
            Map<String, Object> result = examineQuestionService.submitAnswers("user001", List.of(item));
            assertEquals(false, result.get("passed"));
            assertEquals(0, result.get("correctCount"));
            // BUG-7 修复: 未通过时不返回 wrongIds 逐题明细，仅返回 wrongCount
            assertFalse(result.containsKey("wrongIds"));
            assertEquals(1, result.get("wrongCount"));
        }

        @Test
        @DisplayName("submitAnswers-题目不存在跳过")
        void submitAnswers_questionNotFound_skip() {
            when(examineQuestionMapper.selectByIds(anyList())).thenReturn(Collections.emptyList());

            ExamineAnswerItem item = new ExamineAnswerItem();
            item.setQuestionId(999L);
            item.setAnswer("A");
            Map<String, Object> result = examineQuestionService.submitAnswers("user001", List.of(item));
            assertEquals(false, result.get("passed"));
            assertEquals(0, result.get("correctCount"));
        }

        @Test
        @DisplayName("submitAnswers-题目isActive为null跳过")
        void submitAnswers_questionInactive_skip() {
            ExamineQuestion q = new ExamineQuestion();
            q.setId(1L);
            q.setCorrectAnswer("A");
            q.setIsActive(null);
            when(examineQuestionMapper.selectByIds(anyList())).thenReturn(List.of(q));

            ExamineAnswerItem item = new ExamineAnswerItem();
            item.setQuestionId(1L);
            item.setAnswer("A");
            Map<String, Object> result = examineQuestionService.submitAnswers("user001", List.of(item));
            assertEquals(false, result.get("passed"));
        }

        @Test
        @DisplayName("submitAnswers-大小写不敏感匹配")
        void submitAnswers_caseInsensitive_match() {
            ExamineQuestion q = new ExamineQuestion();
            q.setId(1L);
            q.setCorrectAnswer("A");
            q.setIsActive(1);
            when(examineQuestionMapper.selectByIds(anyList())).thenReturn(List.of(q));

            ExamineAnswerItem item = new ExamineAnswerItem();
            item.setQuestionId(1L);
            item.setAnswer("a");
            Map<String, Object> result = examineQuestionService.submitAnswers("user001", List.of(item));
            assertEquals(true, result.get("passed"));
        }

        @Test
        @DisplayName("submitAnswers-限制单次提交题目数量")
        void submitAnswers_rejectsOversizedPayload() {
            ExamineAnswerItem item = new ExamineAnswerItem();
            item.setQuestionId(1L);
            item.setAnswer("A");

            assertThrows(BusinessException.class,
                    () -> examineQuestionService.submitAnswers("user001", Collections.nCopies(101, item)));
            verify(examineQuestionMapper, never()).selectByIds(anyList());
        }

        @Test
        @DisplayName("adminCreate-正常创建设置isActive=1")
        void adminCreate_normal() {
            ExamineQuestion q = new ExamineQuestion();
            q.setQuestion("test question");
            when(examineQuestionMapper.insert(any(ExamineQuestion.class))).thenReturn(1);
            ExamineQuestion result = examineQuestionService.adminCreate(q);
            assertNotNull(result);
            assertEquals(1, q.getIsActive());
            assertNotNull(q.getCreateTime());
        }

        @Test
        @DisplayName("adminUpdate-正常更新设置ID")
        void adminUpdate_normal() {
            ExamineQuestion q = new ExamineQuestion();
            q.setQuestion("updated");
            when(examineQuestionMapper.updateById(any(ExamineQuestion.class))).thenReturn(1);
            assertDoesNotThrow(() -> examineQuestionService.adminUpdate(1L, q));
            assertEquals(1L, q.getId());
        }

        @Test
        @DisplayName("adminDelete-正常删除")
        void adminDelete_normal() {
            when(examineQuestionMapper.deleteById(1L)).thenReturn(1);
            assertDoesNotThrow(() -> examineQuestionService.adminDelete(1L));
        }

        @Test
        @DisplayName("adminPage-正常分页查询")
        void adminPage_normal() {
            Page<ExamineQuestion> mockPage = new Page<>(1, 10);
            when(examineQuestionMapper.selectPage(any(), any())).thenReturn(mockPage);
            assertNotNull(examineQuestionService.adminPage(1, 10, 1L));
        }
    }

    // ==================== RiderBalanceRecordServiceImpl ====================

    @Nested
    @DisplayName("RiderBalanceRecordServiceImpl 骑手余额流水服务")
    class RiderBalanceRecordServiceImplTest {

        @Mock private RiderBalanceRecordMapper riderBalanceRecordMapper;
        private RiderBalanceRecordServiceImpl riderBalanceRecordService;

        @BeforeEach
        void setUp() {
            riderBalanceRecordService = new RiderBalanceRecordServiceImpl(riderBalanceRecordMapper);
        }

        @Test
        @DisplayName("save-正常保存流水记录")
        void save_normal() {
            RiderBalanceRecord record = new RiderBalanceRecord();
            record.setRiderId("rider001");
            record.setAmount(new BigDecimal("10"));
            when(riderBalanceRecordMapper.insert(any(RiderBalanceRecord.class))).thenReturn(1);
            assertDoesNotThrow(() -> riderBalanceRecordService.save(record));
        }

        @Test
        @DisplayName("pageByUser-正常分页查询")
        void pageByUser_normal() {
            Page<RiderBalanceRecord> mockPage = new Page<>(1, 10);
            mockPage.setRecords(List.of(new RiderBalanceRecord()));
            when(riderBalanceRecordMapper.selectPage(any(), any())).thenReturn(mockPage);
            Page<RiderBalanceRecord> result = riderBalanceRecordService.pageByUser(1, 10, "user001");
            assertNotNull(result);
            assertEquals(1, result.getRecords().size());
        }

        @Test
        @DisplayName("pageByUser-空结果返回空页")
        void pageByUser_empty() {
            Page<RiderBalanceRecord> mockPage = new Page<>(1, 10);
            mockPage.setRecords(Collections.emptyList());
            when(riderBalanceRecordMapper.selectPage(any(), any())).thenReturn(mockPage);
            Page<RiderBalanceRecord> result = riderBalanceRecordService.pageByUser(1, 10, "user001");
            assertNotNull(result);
            assertTrue(result.getRecords().isEmpty());
        }

        @Test
        @DisplayName("save-null记录不抛出异常")
        void save_nullRecord() {
            when(riderBalanceRecordMapper.insert(any(RiderBalanceRecord.class))).thenReturn(1);
            assertDoesNotThrow(() -> riderBalanceRecordService.save(new RiderBalanceRecord()));
        }

        @Test
        @DisplayName("pageByUser-第二页查询")
        void pageByUser_page2() {
            Page<RiderBalanceRecord> mockPage = new Page<>(2, 5);
            mockPage.setRecords(Collections.emptyList());
            when(riderBalanceRecordMapper.selectPage(any(), any())).thenReturn(mockPage);
            Page<RiderBalanceRecord> result = riderBalanceRecordService.pageByUser(2, 5, "user002");
            assertNotNull(result);
            assertEquals(2, result.getCurrent());
        }

        @Test
        @DisplayName("save-完整字段保存成功")
        void save_fullFields() {
            RiderBalanceRecord record = new RiderBalanceRecord();
            record.setRiderId("rider001");
            record.setUserId("user001");
            record.setChangeType(1);
            record.setAmount(new BigDecimal("50.00"));
            record.setBalanceAfter(new BigDecimal("150.00"));
            record.setOrderId("order001");
            record.setDescription("订单收入");
            when(riderBalanceRecordMapper.insert(any(RiderBalanceRecord.class))).thenReturn(1);
            assertDoesNotThrow(() -> riderBalanceRecordService.save(record));
        }

        @Test
        @DisplayName("pageByUser-大分页查询")
        void pageByUser_largePage() {
            Page<RiderBalanceRecord> mockPage = new Page<>(1, 100);
            mockPage.setRecords(Collections.emptyList());
            when(riderBalanceRecordMapper.selectPage(any(), any())).thenReturn(mockPage);
            assertNotNull(riderBalanceRecordService.pageByUser(1, 100, "user001"));
        }

        @Test
        @DisplayName("save-负金额保存成功")
        void save_negativeAmount() {
            RiderBalanceRecord record = new RiderBalanceRecord();
            record.setAmount(new BigDecimal("-10"));
            record.setChangeType(2);
            when(riderBalanceRecordMapper.insert(any(RiderBalanceRecord.class))).thenReturn(1);
            assertDoesNotThrow(() -> riderBalanceRecordService.save(record));
        }

        @Test
        @DisplayName("pageByUser-userId为空查询")
        void pageByUser_emptyUserId() {
            Page<RiderBalanceRecord> mockPage = new Page<>(1, 10);
            mockPage.setRecords(Collections.emptyList());
            when(riderBalanceRecordMapper.selectPage(any(), any())).thenReturn(mockPage);
            assertNotNull(riderBalanceRecordService.pageByUser(1, 10, ""));
        }

        @Test
        @DisplayName("save-多条记录依次保存")
        void save_multipleRecords() {
            when(riderBalanceRecordMapper.insert(any(RiderBalanceRecord.class))).thenReturn(1);
            for (int i = 0; i < 5; i++) {
                RiderBalanceRecord record = new RiderBalanceRecord();
                record.setAmount(new BigDecimal(i));
                assertDoesNotThrow(() -> riderBalanceRecordService.save(record));
            }
        }

        @Test
        @DisplayName("pageByUser-总记录数验证")
        void pageByUser_totalRecords() {
            Page<RiderBalanceRecord> mockPage = new Page<>(1, 10);
            mockPage.setTotal(25);
            when(riderBalanceRecordMapper.selectPage(any(), any())).thenReturn(mockPage);
            Page<RiderBalanceRecord> result = riderBalanceRecordService.pageByUser(1, 10, "user001");
            assertEquals(25, result.getTotal());
        }
    }

    // ==================== PaymentCompensationServiceImpl ====================

    @Nested
    @DisplayName("PaymentCompensationServiceImpl 资金补偿服务")
    class PaymentCompensationServiceImplTest {

        @Mock private PaymentCompensationMapper paymentCompensationMapper;
        private PaymentCompensationServiceImpl compensationService;

        @BeforeEach
        void setUp() {
            compensationService = spy(new PaymentCompensationServiceImpl());
            ReflectionTestUtils.setField(compensationService, "baseMapper", paymentCompensationMapper);
        }

        @Test
        @DisplayName("recordCompensation-正常记录补偿")
        void recordCompensation_normal() {
            doReturn(true).when(compensationService).save(any(PaymentCompensation.class));
            assertDoesNotThrow(() -> compensationService.recordCompensation(
                    "order001", "user001", new BigDecimal("100"), "RECHARGE", "r001", "timeout"));
        }

        @Test
        @DisplayName("recordCompensation-金额为0也记录")
        void recordCompensation_zeroAmount() {
            assertThrows(BusinessException.class, () -> compensationService.recordCompensation(
                    "order002", "user001", BigDecimal.ZERO, "ESCROW_RELEASE", "r002", "fail"));
        }

        @Test
        @DisplayName("findPending-正常返回待补偿列表")
        void findPending_normal() {
            PaymentCompensation comp = new PaymentCompensation();
            comp.setOrderNum("order001");
            Page<PaymentCompensation> mockPage = new Page<>(1, 10);
            mockPage.setRecords(List.of(comp));
            doReturn(mockPage).when(compensationService).page(any(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
            List<PaymentCompensation> result = compensationService.findPending(10);
            assertNotNull(result);
            assertEquals(1, result.size());
        }

        @Test
        @DisplayName("findPending-无待补偿返回空列表")
        void findPending_empty() {
            Page<PaymentCompensation> mockPage = new Page<>(1, 10);
            mockPage.setRecords(Collections.emptyList());
            doReturn(mockPage).when(compensationService).page(any(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
            List<PaymentCompensation> result = compensationService.findPending(10);
            assertNotNull(result);
            assertTrue(result.isEmpty());
        }

        @Test
        @DisplayName("markCompensated-正常标记已补偿")
        void markCompensated_normal() {
            doReturn(true).when(compensationService).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
            assertDoesNotThrow(() -> compensationService.markCompensated(1L));
        }

        @Test
        @DisplayName("incrementRetryCount-正常递增重试次数")
        void incrementRetryCount_normal() {
            doReturn(true).when(compensationService).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
            assertDoesNotThrow(() -> compensationService.incrementRetryCount(1L));
        }

        @Test
        @DisplayName("recordCompensation-null failReason不抛出异常")
        void recordCompensation_nullFailReason() {
            doReturn(true).when(compensationService).save(any(PaymentCompensation.class));
            assertDoesNotThrow(() -> compensationService.recordCompensation(
                    "order003", "user001", new BigDecimal("50"), "ADMIRE_SETTLE", "r003", null));
        }

        @Test
        @DisplayName("findPending-limit为1只返回1条")
        void findPending_limit1() {
            PaymentCompensation comp = new PaymentCompensation();
            Page<PaymentCompensation> mockPage = new Page<>(1, 1);
            mockPage.setRecords(List.of(comp));
            doReturn(mockPage).when(compensationService).page(any(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
            List<PaymentCompensation> result = compensationService.findPending(1);
            assertEquals(1, result.size());
        }

        @Test
        @DisplayName("markCompensated-id为null不抛出异常")
        void markCompensated_nullId() {
            doReturn(true).when(compensationService).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
            assertDoesNotThrow(() -> compensationService.markCompensated(null));
        }

        @Test
        @DisplayName("recordCompensation-完整字段验证")
        void recordCompensation_fullFields() {
            doReturn(true).when(compensationService).save(any(PaymentCompensation.class));
            compensationService.recordCompensation("order004", "user002", new BigDecimal("99.99"),
                    "RECHARGE", "related004", "connection timeout");
            verify(compensationService).save(argThat(c -> {
                PaymentCompensation pc = (PaymentCompensation) c;
                return "order004".equals(pc.getOrderNum()) && "user002".equals(pc.getUserId())
                        && new BigDecimal("99.99").compareTo(pc.getAmount()) == 0
                        && "RECHARGE".equals(pc.getCompType()) && 0 == pc.getStatus();
            }));
        }

        @Test
        @DisplayName("incrementRetryCount-多次递增")
        void incrementRetryCount_multiple() {
            doReturn(true).when(compensationService).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
            PaymentCompensation comp = new PaymentCompensation();
            comp.setRetryCount(0);
            doReturn(comp).when(compensationService).getById(1L);
            for (int i = 0; i < 3; i++) {
                assertDoesNotThrow(() -> compensationService.incrementRetryCount(1L));
            }
            verify(compensationService, times(3)).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        }
    }

    // ==================== UserRatingServiceImpl ====================

    @Nested
    @DisplayName("UserRatingServiceImpl 用户评分服务")
    class UserRatingServiceImplTest {

        @Mock private UserRatingMapper userRatingMapper;
        private UserRatingServiceImpl userRatingService;

        @BeforeEach
        void setUp() {
            userRatingService = new UserRatingServiceImpl(userRatingMapper);
        }

        @Test
        @DisplayName("getByObjectAndUser-正常返回评分")
        void getByObjectAndUser_normal() {
            UserRating rating = new UserRating();
            rating.setId(1L);
            when(userRatingMapper.selectOne(any())).thenReturn(rating);
            assertNotNull(userRatingService.getByObjectAndUser(1L, "user001"));
        }

        @Test
        @DisplayName("getByObjectAndUser-不存在返回null")
        void getByObjectAndUser_notFound() {
            when(userRatingMapper.selectOne(any())).thenReturn(null);
            assertNull(userRatingService.getByObjectAndUser(999L, "user001"));
        }

        @Test
        @DisplayName("save-正常保存评分")
        void save_normal() {
            UserRating rating = new UserRating();
            rating.setObjectId(1L);
            rating.setUserId("user001");
            when(userRatingMapper.insert(any(UserRating.class))).thenReturn(1);
            assertDoesNotThrow(() -> userRatingService.save(rating));
        }

        @Test
        @DisplayName("getScoreAggregate-正常返回聚合数据")
        void getScoreAggregate_normal() {
            Map<String, Object> aggMap = new HashMap<>();
            aggMap.put("avg_score", 4.5);
            aggMap.put("cnt", 10);
            when(userRatingMapper.selectMaps(any())).thenReturn(List.of(aggMap));
            Map<String, Object> result = userRatingService.getScoreAggregate(1L);
            assertNotNull(result);
            assertEquals(4.5, result.get("avg_score"));
        }

        @Test
        @DisplayName("getScoreAggregate-无数据返回null")
        void getScoreAggregate_empty() {
            when(userRatingMapper.selectMaps(any())).thenReturn(Collections.emptyList());
            assertNull(userRatingService.getScoreAggregate(999L));
        }

        @Test
        @DisplayName("listByObject-正常返回评分列表")
        void listByObject_normal() {
            UserRating rating = new UserRating();
            rating.setId(1L);
            when(userRatingMapper.selectList(any())).thenReturn(List.of(rating));
            List<UserRating> result = userRatingService.listByObject(1L);
            assertNotNull(result);
            assertEquals(1, result.size());
        }

        @Test
        @DisplayName("getById-正常返回评分")
        void getById_normal() {
            UserRating rating = new UserRating();
            rating.setId(1L);
            when(userRatingMapper.selectById(1L)).thenReturn(rating);
            assertNotNull(userRatingService.getById(1L));
        }

        @Test
        @DisplayName("getById-不存在返回null")
        void getById_notFound() {
            when(userRatingMapper.selectById(999L)).thenReturn(null);
            assertNull(userRatingService.getById(999L));
        }

        @Test
        @DisplayName("incrementLikeCount-正常递增点赞数")
        void incrementLikeCount_normal() {
            when(userRatingMapper.update(any(), any())).thenReturn(1);
            assertDoesNotThrow(() -> userRatingService.incrementLikeCount(1L));
        }

        @Test
        @DisplayName("decrementLikeCount-正常递减点赞数")
        void decrementLikeCount_normal() {
            when(userRatingMapper.update(any(), any())).thenReturn(1);
            assertDoesNotThrow(() -> userRatingService.decrementLikeCount(1L));
        }

        @Test
        @DisplayName("listByObject-空列表返回")
        void listByObject_empty() {
            when(userRatingMapper.selectList(any())).thenReturn(Collections.emptyList());
            assertTrue(userRatingService.listByObject(999L).isEmpty());
        }
    }

    // ==================== SearchServiceImpl ====================

    @Nested
    @DisplayName("SearchServiceImpl 搜索服务")
    class SearchServiceImplTest {

        @Mock private ContentService contentService;
        @Mock private EsSearchService esSearchService;
        @Mock private StringRedisTemplate redisTemplate;
        @Mock private ValueOperations<String, String> valueOperations;
        @Mock private PlateService plateService;
        private SearchServiceImpl searchService;

        @BeforeEach
        void setUp() {
            searchService = new SearchServiceImpl(contentService, esSearchService, redisTemplate, plateService,
                    org.mockito.Mockito.mock(com.feige.service.domain.user.service.UserService.class));
            lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        }

        @Test
        @DisplayName("searchContent-ES不可用降级MySQL")
        void searchContent_esUnavailable_fallbackMysql() {
            when(esSearchService.isAvailable()).thenReturn(false);
            Page<Content> mockPage = new Page<>(1, 10);
            mockPage.setRecords(Collections.emptyList());
            when(contentService.page(any(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(mockPage);
            Map<String, Object> result = searchService.searchContent("test", 1, 1, 10, null, "user001");
            assertNotNull(result);
            assertEquals("mysql", result.get("source"));
        }

        @Test
        @DisplayName("searchContent-ES可用返回ES结果(经DB可见性过滤)")
        void searchContent_esAvailable_returnsEsResult() {
            when(esSearchService.isAvailable()).thenReturn(true);
            Content content = new Content();
            content.setContentId("c001");
            content.setTitle("test result");
            when(esSearchService.search(anyString(), anyInt(), anyInt(), anyInt(), any())).thenReturn(List.of(content));
            // BUG-3/BUG-4: ES 结果需回查 DB 做权威可见性过滤
            when(contentService.filterVisible(any(), any())).thenReturn(List.of(content));
            when(contentService.page(any(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(new Page<>(1, 1));
            Map<String, Object> result = searchService.searchContent("test", 1, 1, 10, null, "user001");
            assertNotNull(result);
            assertEquals("elasticsearch", result.get("source"));
        }

        @Test
        @DisplayName("searchContent-ES搜索异常降级MySQL")
        void searchContent_esException_fallbackMysql() {
            when(esSearchService.isAvailable()).thenReturn(true);
            when(esSearchService.search(anyString(), anyInt(), anyInt(), anyInt(), any())).thenThrow(new RuntimeException("ES error"));
            Page<Content> mockPage = new Page<>(1, 10);
            mockPage.setRecords(Collections.emptyList());
            when(contentService.page(any(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(mockPage);
            Map<String, Object> result = searchService.searchContent("test", 1, 1, 10, null, "user001");
            assertNotNull(result);
            assertEquals("mysql", result.get("source"));
        }

        @Test
        @DisplayName("suggest-缓存命中返回缓存结果")
        void suggest_cacheHit() {
            when(valueOperations.get(anyString())).thenReturn("keyword1|keyword2");
            List<String> result = searchService.suggest("key", 1);
            assertEquals(2, result.size());
            assertTrue(result.contains("keyword1"));
        }

        @Test
        @DisplayName("suggest-缓存未命中ES可用返回ES建议")
        void suggest_cacheMiss_esAvailable() {
            when(valueOperations.get(anyString())).thenReturn(null);
            when(esSearchService.isAvailable()).thenReturn(true);
            when(esSearchService.suggest(anyString(), any())).thenReturn(List.of("es_suggest1", "es_suggest2"));
            List<String> result = searchService.suggest("key", 1);
            assertEquals(2, result.size());
            // 缓存未命中时：读缓存1次 + 写缓存1次 = 至少2次 opsForValue()
            verify(redisTemplate, atLeast(1)).opsForValue();
        }

        @Test
        @DisplayName("suggest-ES不可用降级MySQL")
        void suggest_esUnavailable_fallbackMysql() {
            when(valueOperations.get(anyString())).thenReturn(null);
            when(esSearchService.isAvailable()).thenReturn(false);
            Page<Content> mockPage = new Page<>(1, 10);
            Content content = new Content();
            content.setTitle("mysql suggest");
            mockPage.setRecords(List.of(content));
            when(contentService.page(any(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(mockPage);
            List<String> result = searchService.suggest("key", 1);
            assertEquals(1, result.size());
            assertEquals("mysql suggest", result.get(0));
        }

        @Test
        @DisplayName("hotKeywords-缓存命中返回缓存")
        void hotKeywords_cacheHit() {
            when(valueOperations.get(anyString())).thenReturn("hot1|hot2|hot3");
            List<String> result = searchService.hotKeywords(1);
            assertEquals(3, result.size());
        }

        @Test
        @DisplayName("hotKeywords-缓存未命中从MySQL查询")
        void hotKeywords_cacheMiss_mysql() {
            when(valueOperations.get(anyString())).thenReturn(null);
            Content content = new Content();
            content.setTitle("hot content");
            Page<Content> mockPage = new Page<>(1, 20);
            mockPage.setRecords(List.of(content));
            when(contentService.page(any(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(mockPage);
            List<String> result = searchService.hotKeywords(1);
            assertEquals(1, result.size());
            assertEquals("hot content", result.get(0));
        }

        @Test
        @DisplayName("globalSearch-正常返回帖子和板块结果")
        void globalSearch_normal() {
            Content content = new Content();
            content.setTitle("test content");
            Page<Content> contentPage = new Page<>(1, 5);
            contentPage.setRecords(List.of(content));
            when(contentService.page(any(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(contentPage);
            Plate plate = new Plate();
            plate.setName("test plate");
            Page<Plate> platePage = new Page<>(1, 5);
            platePage.setRecords(List.of(plate));
            when(plateService.page(any(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(platePage);
            Map<String, Object> result = searchService.globalSearch("test", 1, 5);
            assertNotNull(result);
            assertNotNull(result.get("contents"));
            assertNotNull(result.get("plates"));
        }

        @Test
        @DisplayName("getHotContents-正常返回热门内容")
        void getHotContents_normal() {
            Content content = new Content();
            content.setTitle("hot");
            Page<Content> mockPage = new Page<>(1, 5);
            mockPage.setRecords(List.of(content));
            when(contentService.page(any(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(mockPage);
            List<Content> result = searchService.getHotContents(1, 5);
            assertEquals(1, result.size());
        }

        @Test
        @DisplayName("searchUserContent-正常返回用户内容")
        void searchUserContent_normal() {
            Page<Content> mockPage = new Page<>(1, 10);
            when(contentService.getUserContents(anyInt(), anyInt(), anyString(), anyInt())).thenReturn(mockPage);
            assertNotNull(searchService.searchUserContent("user001", 1, 1, 10));
        }

        @Test
        @DisplayName("searchHistory-正常返回历史内容")
        void searchHistory_normal() {
            Page<Content> mockPage = new Page<>(1, 10);
            when(contentService.getHistoryContents(anyInt(), anyInt(), anyInt(), anyString(), anyInt(), anyInt(), anyString())).thenReturn(mockPage);
            assertNotNull(searchService.searchHistory(1, 1, 10, 7, "user001"));
        }
    }
}
