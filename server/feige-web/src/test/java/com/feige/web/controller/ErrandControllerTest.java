package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.web.dto.ErrandPublishDTO;
import com.feige.web.dto.ErrandRateDTO;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("跑腿订单控制器测试")
@org.mockito.junit.jupiter.MockitoSettings(strictness = org.mockito.quality.Strictness.LENIENT)
class ErrandControllerTest {

    @Mock private ErrandOrderService errandOrderService;
    @InjectMocks private ErrandController controller;

    @Test
    @DisplayName("发布跑腿订单-正常应成功")
    void testPublish_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        ErrandOrder order = new ErrandOrder();
        order.setId("order001");
        when(errandOrderService.publishErrand(any(ErrandOrder.class))).thenReturn(order);
        ErrandPublishDTO dto = new ErrandPublishDTO();
        dto.setOrderTitle("代取快递");
        dto.setOrderContent("取快递");
        CommonResult<ErrandOrder> result = controller.publish(dto, request);
        assertEquals(200, result.getCode());
        assertEquals("发布成功", result.getMessage());
    }

    @Test
    @DisplayName("发布跑腿订单-schoolId为null应跳过赋值")
    void testPublish_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(errandOrderService.publishErrand(any(ErrandOrder.class))).thenReturn(new ErrandOrder());
        ErrandPublishDTO dto = new ErrandPublishDTO();
        dto.setOrderTitle("代取快递");
        CommonResult<ErrandOrder> result = controller.publish(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("发布跑腿订单-isPublic为null应默认为1")
    void testPublish_isPublicNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(errandOrderService.publishErrand(any(ErrandOrder.class))).thenReturn(new ErrandOrder());
        ErrandPublishDTO dto = new ErrandPublishDTO();
        dto.setOrderTitle("代取快递");
        dto.setIsPublic(null);
        CommonResult<ErrandOrder> result = controller.publish(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取跑腿大厅列表-正常应返回数据")
    void testList_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<ErrandOrder> page = new Page<>(1, 10);
        page.setRecords(List.of(new ErrandOrder()));
        page.setTotal(1);
        when(errandOrderService.pageErrandList(1, 10, 1, null, null, null, null)).thenReturn(page);
        CommonResult<PageResult<ErrandOrder>> result = controller.list(1, 10, 1, null, null, null, null, request);
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
    }

    @Test
    @DisplayName("获取跑腿大厅列表-跨校访问应抛出FORBIDDEN")
    void testList_crossSchool_forbidden() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(2);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.list(1, 10, 1, null, null, null, null, request));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("获取跑腿大厅列表-jwtSchoolId为null应正常查询")
    void testList_jwtSchoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        Page<ErrandOrder> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(errandOrderService.pageErrandList(1, 10, 1, null, null, null, null)).thenReturn(page);
        CommonResult<PageResult<ErrandOrder>> result = controller.list(1, 10, 1, null, null, null, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取订单详情-正常应返回数据")
    void testDetail_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        ErrandOrder order = new ErrandOrder();
        order.setId("order001");
        when(errandOrderService.getErrandDetail("order001")).thenReturn(order);
        CommonResult<ErrandOrder> result = controller.detail("order001", request);
        assertEquals(200, result.getCode());
        assertEquals("order001", result.getData().getId());
    }

    // ========== F1(P1): 联系方式/支付凭证号脱敏 — 三方视角断言 ==========

    /** 构造含敏感字段的订单 */
    private ErrandOrder sensitiveOrder() {
        ErrandOrder order = new ErrandOrder();
        order.setId("order001");
        order.setPublisherId("publisher001");
        order.setApplicantId("rider001");
        order.setOrderContact("13812341234");
        order.setOrderPayNumber("PAY-20260910-0001");
        // V10-7(P2): 骑手资质凭证图 — 陌生人视角必须置空
        order.setApplicantQualification("https://oss.example.com/qualification/rider-cert.jpg");
        return order;
    }

    @Test
    @DisplayName("F1脱敏-发布者本人查看详情可见联系方式与支付凭证号原文")
    void testDetail_publisherSeesOriginal() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("publisher001");
        when(errandOrderService.getErrandDetail("order001")).thenReturn(sensitiveOrder());
        CommonResult<ErrandOrder> result = controller.detail("order001", request);
        assertEquals("13812341234", result.getData().getOrderContact());
        assertEquals("PAY-20260910-0001", result.getData().getOrderPayNumber());
        assertEquals("https://oss.example.com/qualification/rider-cert.jpg", result.getData().getApplicantQualification());
    }

    @Test
    @DisplayName("F1脱敏-接单骑手本人查看详情可见原文")
    void testDetail_riderSeesOriginal() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("rider001");
        when(errandOrderService.getErrandDetail("order001")).thenReturn(sensitiveOrder());
        CommonResult<ErrandOrder> result = controller.detail("order001", request);
        assertEquals("13812341234", result.getData().getOrderContact());
        assertEquals("PAY-20260910-0001", result.getData().getOrderPayNumber());
        assertEquals("https://oss.example.com/qualification/rider-cert.jpg", result.getData().getApplicantQualification());
    }

    @Test
    @DisplayName("F1脱敏-陌生用户查看详情联系方式脱敏且支付凭证号/骑手资质图置空(V10-7)")
    void testDetail_strangerGetsMasked() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("stranger001");
        when(errandOrderService.getErrandDetail("order001")).thenReturn(sensitiveOrder());
        CommonResult<ErrandOrder> result = controller.detail("order001", request);
        assertEquals("138****1234", result.getData().getOrderContact());
        assertNull(result.getData().getOrderPayNumber());
        assertNull(result.getData().getApplicantQualification(), "骑手资质凭证图对陌生人必须置空");
    }

    @Test
    @DisplayName("F1脱敏-大厅列表中非本人订单联系方式脱敏且支付凭证号/骑手资质图置空(V10-7)")
    void testList_masksSensitiveFieldsForOthers() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("stranger001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<ErrandOrder> page = new Page<>(1, 10);
        page.setRecords(List.of(sensitiveOrder()));
        page.setTotal(1);
        when(errandOrderService.pageErrandList(1, 10, 1, null, null, null, null)).thenReturn(page);
        CommonResult<PageResult<ErrandOrder>> result = controller.list(1, 10, 1, null, null, null, null, request);
        assertEquals(200, result.getCode());
        assertEquals("138****1234", result.getData().getList().get(0).getOrderContact());
        assertNull(result.getData().getList().get(0).getOrderPayNumber());
        assertNull(result.getData().getList().get(0).getApplicantQualification(), "列表视角同样置空资质图");
    }

    @Test
    @DisplayName("F1脱敏-大厅列表中发布者本人的订单保留原文")
    void testList_publisherKeepsOriginal() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("publisher001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<ErrandOrder> page = new Page<>(1, 10);
        page.setRecords(List.of(sensitiveOrder()));
        page.setTotal(1);
        when(errandOrderService.pageErrandList(1, 10, 1, null, null, null, null)).thenReturn(page);
        CommonResult<PageResult<ErrandOrder>> result = controller.list(1, 10, 1, null, null, null, null, request);
        assertEquals("13812341234", result.getData().getList().get(0).getOrderContact());
        assertEquals("PAY-20260910-0001", result.getData().getList().get(0).getOrderPayNumber());
        assertEquals("https://oss.example.com/qualification/rider-cert.jpg",
                result.getData().getList().get(0).getApplicantQualification());
    }

    @Test
    @DisplayName("F1脱敏-短联系方式仅保留首尾字符；1~3位极短串统一掩为**(V10-8)")
    void testMaskContact_shortValue() {
        assertEquals("1****4", ErrandController.maskContact("1234"));
        assertNull(ErrandController.maskContact(null));
        assertEquals("", ErrandController.maskContact(""));
        // V10-8: 长度1~3的串首尾式掩码近明文（如 "a" → "a****a" 泄露唯一字符）
        assertEquals("**", ErrandController.maskContact("a"));
        assertEquals("**", ErrandController.maskContact("ab"));
        assertEquals("**", ErrandController.maskContact("abc"));
    }

    @Test
    @DisplayName("接单-正常应成功")
    void testAccept_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(errandOrderService).acceptErrand("order001", "user001");
        CommonResult<Void> result = controller.accept("order001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("确认完成-正常应成功")
    void testFinish_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(errandOrderService).confirmFinish("order001", "user001");
        CommonResult<Void> result = controller.finish("order001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("取消订单-正常应成功")
    void testCancel_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(errandOrderService).cancelErrand("order001", "user001");
        CommonResult<Void> result = controller.cancel("order001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("我的订单-发布者角色应返回数据")
    void testMyOrders_publisher() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        Page<ErrandOrder> page = new Page<>(1, 10);
        page.setRecords(List.of(new ErrandOrder()));
        page.setTotal(1);
        when(errandOrderService.pageMyErrand(1, 10, "user001", 0)).thenReturn(page);
        CommonResult<PageResult<ErrandOrder>> result = controller.myOrders(1, 10, 0, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("我的订单-骑手角色应返回数据")
    void testMyOrders_rider() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        Page<ErrandOrder> page = new Page<>(1, 10);
        page.setRecords(List.of(new ErrandOrder(), new ErrandOrder()));
        page.setTotal(2);
        when(errandOrderService.pageMyErrand(1, 10, "user001", 1)).thenReturn(page);
        CommonResult<PageResult<ErrandOrder>> result = controller.myOrders(1, 10, 1, request);
        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().getTotal());
    }

    @Test
    @DisplayName("申诉订单-正常应成功")
    void testAppeal_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(errandOrderService).appealErrand("order001", "user001", "骑手未送达");
        CommonResult<Void> result = controller.appeal("order001", "骑手未送达", request);
        assertEquals(200, result.getCode());
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("发布跑腿订单-isPublic非null应直接使用")
    void testPublish_isPublicNotNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(errandOrderService.publishErrand(any(ErrandOrder.class))).thenReturn(new ErrandOrder());
        ErrandPublishDTO dto = new ErrandPublishDTO();
        dto.setOrderTitle("代取快递");
        dto.setIsPublic(0);
        CommonResult<ErrandOrder> result = controller.publish(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取跑腿大厅列表-带orderKind参数")
    void testList_withOrderKind() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<ErrandOrder> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(errandOrderService.pageErrandList(1, 10, 1, "代取", null, null, null)).thenReturn(page);
        CommonResult<PageResult<ErrandOrder>> result = controller.list(1, 10, 1, "代取", null, null, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取跑腿大厅列表-排序与金额区间应透传Service")
    void testList_withSortAndCostRange() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<ErrandOrder> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(errandOrderService.pageErrandList(1, 10, 1, "代取", "price_desc",
                new java.math.BigDecimal("1.00"), new java.math.BigDecimal("9.99"))).thenReturn(page);
        CommonResult<PageResult<ErrandOrder>> result = controller.list(1, 10, 1, "代取", "price_desc",
                new java.math.BigDecimal("1.00"), new java.math.BigDecimal("9.99"), request);
        assertEquals(200, result.getCode());
        verify(errandOrderService).pageErrandList(1, 10, 1, "代取", "price_desc",
                new java.math.BigDecimal("1.00"), new java.math.BigDecimal("9.99"));
    }

    @Test
    @DisplayName("评价订单-应透传当前用户与评分参数至Service")
    void testRate_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("publisher001");
        com.feige.service.domain.errand.entity.ErrandRating rating =
                new com.feige.service.domain.errand.entity.ErrandRating();
        rating.setOrderId("order001").setRaterId("publisher001").setScore(5);
        when(errandOrderService.rateErrand("order001", "publisher001", 5, "快", "好评")).thenReturn(rating);
        ErrandRateDTO dto = new ErrandRateDTO();
        dto.setScore(5);
        dto.setTags("快");
        dto.setContent("好评");
        CommonResult<com.feige.service.domain.errand.entity.ErrandRating> result =
                controller.rate("order001", dto, request);
        assertEquals(200, result.getCode());
        assertEquals(5, result.getData().getScore());
        verify(errandOrderService).rateErrand("order001", "publisher001", 5, "快", "好评");
    }

    @Test
    @DisplayName("评价订单-tags/content为null应原样透传")
    void testRate_optionalFieldsNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("publisher001");
        when(errandOrderService.rateErrand("order001", "publisher001", 3, null, null))
                .thenReturn(new com.feige.service.domain.errand.entity.ErrandRating());
        ErrandRateDTO dto = new ErrandRateDTO();
        dto.setScore(3);
        CommonResult<com.feige.service.domain.errand.entity.ErrandRating> result =
                controller.rate("order001", dto, request);
        assertEquals(200, result.getCode());
        verify(errandOrderService).rateErrand("order001", "publisher001", 3, null, null);
    }

    @Test
    @DisplayName("评价订单-DTO校验应拦截空评分与越界评分")
    void testRateDto_validation() {
        ErrandRateDTO missing = new ErrandRateDTO();
        assertThrows(jakarta.validation.ValidationException.class, () -> validate(missing));

        ErrandRateDTO outOfRange = new ErrandRateDTO();
        outOfRange.setScore(6);
        assertThrows(jakarta.validation.ValidationException.class, () -> validate(outOfRange));
    }

    /** 手工触发 jakarta 校验（单测无 Web 层校验器上下文） */
    private void validate(ErrandRateDTO dto) {
        jakarta.validation.Validator validator = jakarta.validation.Validation.buildDefaultValidatorFactory()
                .getValidator();
        var violations = validator.validate(dto);
        if (!violations.isEmpty()) {
            throw new jakarta.validation.ValidationException(violations.iterator().next().getMessage());
        }
    }

    @Test
    @DisplayName("获取订单评价列表-应返回Service结果")
    void testRatings_success() {
        com.feige.service.domain.errand.entity.ErrandRating rating =
                new com.feige.service.domain.errand.entity.ErrandRating().setOrderId("order001").setScore(4);
        when(errandOrderService.getRatingsByOrderId("order001")).thenReturn(List.of(rating));
        CommonResult<java.util.List<com.feige.service.domain.errand.entity.ErrandRating>> result =
                controller.ratings("order001");
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().size());
        assertEquals(4, result.getData().get(0).getScore());
    }

    @Test
    @DisplayName("获取订单评价列表-空列表应正常返回")
    void testRatings_empty() {
        when(errandOrderService.getRatingsByOrderId("order001")).thenReturn(List.of());
        CommonResult<java.util.List<com.feige.service.domain.errand.entity.ErrandRating>> result =
                controller.ratings("order001");
        assertEquals(200, result.getCode());
        assertTrue(result.getData().isEmpty());
    }
}
