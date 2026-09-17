package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.social.service.LotteryService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("抽奖控制器测试")
class LotteryControllerTest {

    @InjectMocks
    private LotteryController lotteryController;

    @Mock
    private LotteryService lotteryService;

    @Mock
    private HttpServletRequest request;

    @BeforeEach
    void setUpRequestContext() {
        when(request.getAttribute("schoolId")).thenReturn(1);
    }

    private LotteryController.LotteryCreateRequest buildValidRequest() {
        LotteryController.LotteryCreateRequest req = new LotteryController.LotteryCreateRequest();
        req.setContentId("content001");
        req.setSchoolId(1);
        req.setTitle("开学抽奖");
        req.setDescription("欢迎新同学");
        req.setJoinCondition("仅限在校生");
        req.setMinParticipants(10);
        req.setDeadline("2025-12-31");
        req.setPrizes(List.of(Map.of("name", "一等奖", "count", 1)));
        return req;
    }

    @Test
    @DisplayName("正常场景 - 创建抽奖活动成功")
    void testCreateLottery_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(lotteryService.createLottery(eq("user001"), eq("content001"), eq(1),
                any(), any(), any(), any(), any(), any()))
                .thenReturn("lottery001");

        CommonResult<String> result = lotteryController.createLottery(buildValidRequest(), request);

        assertEquals(200, result.getCode());
        assertEquals("lottery001", result.getData());
        verify(lotteryService).createLottery(eq("user001"), eq("content001"), eq(1),
                any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("参数校验 - schoolId从JWT获取")
    void testCreateLottery_schoolIdFromJwt() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(2);
        when(lotteryService.createLottery(eq("user001"), any(), eq(2),
                any(), any(), any(), any(), any(), any()))
                .thenReturn("lottery002");

        LotteryController.LotteryCreateRequest req = buildValidRequest();
        req.setSchoolId(999); // 与JWT不同，应被覆盖

        CommonResult<String> result = lotteryController.createLottery(req, request);
        assertEquals(200, result.getCode());
        assertEquals("lottery002", result.getData());
    }

    @Test
    @DisplayName("参数校验 - schoolId为null时使用DTO中的值")
    void testCreateLottery_schoolIdNull_fallbackToDto() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        LotteryController.LotteryCreateRequest req = buildValidRequest();
        req.setSchoolId(1);

        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> lotteryController.createLottery(req, request));
    }

    @Test
    @DisplayName("正常场景 - 用户参与抽奖成功")
    void testParticipate_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(lotteryService).participate("lottery001", "user001", 1);

        CommonResult<Void> result = lotteryController.participate("lottery001", request);

        assertEquals(200, result.getCode());
        verify(lotteryService).participate("lottery001", "user001", 1);
    }

    @Test
    void testParticipate_stringSchoolId_isParsedSafely() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn("2");
        doNothing().when(lotteryService).participate("lottery001", "user001", 2);

        CommonResult<Void> result = lotteryController.participate("lottery001", request);

        assertEquals(200, result.getCode());
        verify(lotteryService).participate("lottery001", "user001", 2);
    }

    @Test
    @DisplayName("正常场景 - 手动开奖成功")
    void testDrawLottery_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        Map<String, Object> drawResult = Map.of("winners", List.of("user001", "user002"));
        when(lotteryService.drawLottery("lottery001", "user001", 1)).thenReturn(drawResult);

        CommonResult<Map<String, Object>> result = lotteryController.drawLottery("lottery001", request);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertTrue(result.getData().containsKey("winners"));
    }

    @Test
    @DisplayName("正常场景 - 根据帖子ID获取抽奖详情")
    void testGetLotteryByContentId_success() {
        when(lotteryService.getLotteryByContentId("content001", 1))
                .thenReturn(Map.of("lotteryId", "lottery001", "title", "开学抽奖"));

        CommonResult<Map<String, Object>> result = lotteryController.getLotteryByContentId("content001", request);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("正常场景 - 获取奖项列表及中奖名单")
    void testGetPrizesWithWinners_success() {
        when(lotteryService.getPrizes("lottery001", 1))
                .thenAnswer(invocation -> List.of((Object)Map.of("name", "一等奖", "winner", "user001")));

        CommonResult<List<?>> result = lotteryController.getPrizesWithWinners("lottery001", request);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertFalse(result.getData().isEmpty());
    }

    @Test
    @DisplayName("正常场景 - 取消抽奖活动成功")
    void testCancelLottery_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(lotteryService).cancelLottery("lottery001", "user001", 1);

        CommonResult<Void> result = lotteryController.cancelLottery("lottery001", request);

        assertEquals(200, result.getCode());
        verify(lotteryService).cancelLottery("lottery001", "user001", 1);
    }

    @Test
    @DisplayName("正常场景 - 检查用户是否已参与(已参与)")
    void testCheckParticipated_true() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(lotteryService.checkParticipated("lottery001", "user001", 1)).thenReturn(true);

        CommonResult<Map<String, Object>> result = lotteryController.checkParticipated("lottery001", request);

        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("participated"));
    }

    @Test
    @DisplayName("边界条件 - 检查用户是否已参与(未参与)")
    void testCheckParticipated_false() {
        when(request.getAttribute("userId")).thenReturn("user002");
        when(lotteryService.checkParticipated("lottery001", "user002", 1)).thenReturn(false);

        CommonResult<Map<String, Object>> result = lotteryController.checkParticipated("lottery001", request);

        assertEquals(200, result.getCode());
        assertEquals(false, result.getData().get("participated"));
    }
}
