package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.content.service.AdmireService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.PaymentService.PaymentResult;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("点赞/赞赏控制器测试")
class AdmireControllerTest {

    @InjectMocks
    private AdmireController admireController;

    @Mock
    private AdmireService admireService;

    @Mock
    private PaymentService paymentService;

    @Mock
    private HttpServletRequest request;

    @Test
    @DisplayName("正常场景 - 点赞成功")
    void testLike_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(admireService).toggleLike("content001", "user001", 1);

        CommonResult<Void> result = admireController.like("content001", 1, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 点踩成功")
    void testDislike_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(admireService).toggleDislike("content001", "user001", 1);

        CommonResult<Void> result = admireController.dislike("content001", 1, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 检查点赞状态(已点赞)")
    void testCheck_liked() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(admireService.isLiked("content001", "user001", 1)).thenReturn(true);

        CommonResult<Boolean> result = admireController.check("content001", 1, request);

        assertEquals(200, result.getCode());
        assertTrue(result.getData());
    }

    @Test
    @DisplayName("边界条件 - 检查点赞状态(未点赞)")
    void testCheck_notLiked() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(admireService.isLiked("content001", "user001", 1)).thenReturn(false);

        CommonResult<Boolean> result = admireController.check("content001", 1, request);

        assertEquals(200, result.getCode());
        assertFalse(result.getData());
    }

    @Test
    @DisplayName("正常场景 - 打赏作者成功")
    void testTip_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        PaymentResult realResult = new PaymentResult("nonce", "paySign", "timeStamp", "RSA", "pkg", "orderNum");
        when(paymentService.createPayment(any(), eq("user001"), eq("ADMIRE"), eq("user002"),
                any(BigDecimal.class), any())).thenReturn(realResult);

        AdmireController.TipRequest req = new AdmireController.TipRequest();
        req.setAppId("wxApp001");
        req.setTargetId("content001");
        req.setAuthorId("user002");
        req.setAmount(new BigDecimal("9.9"));

        CommonResult<PaymentResult> result = admireController.tip(req, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("权限校验 - userId为null时打赏抛出UNAUTHORIZED")
    void testTip_userIdNull_throwsException() {
        when(request.getAttribute("userId")).thenReturn(null);

        AdmireController.TipRequest req = new AdmireController.TipRequest();
        req.setAppId("wxApp001");
        req.setTargetId("content001");
        req.setAuthorId("user002");
        req.setAmount(new BigDecimal("9.9"));

        assertThrows(BusinessException.class, () -> admireController.tip(req, request));
    }

    @Test
    @DisplayName("参数校验 - 不能给自己打赏")
    void testTip_toSelf_throwsException() {
        when(request.getAttribute("userId")).thenReturn("user001");

        AdmireController.TipRequest req = new AdmireController.TipRequest();
        req.setAppId("wxApp001");
        req.setTargetId("content001");
        req.setAuthorId("user001");
        req.setAmount(new BigDecimal("9.9"));

        assertThrows(BusinessException.class, () -> admireController.tip(req, request));
    }

    @Test
    @DisplayName("边界条件 - 点赞非内容类型(isContent=0)")
    void testLike_nonContent() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(admireService).toggleLike("comment001", "user001", 0);

        CommonResult<Void> result = admireController.like("comment001", 0, request);

        assertEquals(200, result.getCode());
    }
}
