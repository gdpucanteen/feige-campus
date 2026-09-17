package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.trade.service.SecondhandService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * SecondhandController.approveRefund + PageBuilderController.actorId + ActivityController.toPageResult 分支
 */
class MiscControllerCoverage2Test {

    @Mock private SecondhandService secondhandService;
    @Mock private HttpServletRequest request;

    private SecondhandController secondhandController;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        secondhandController = new SecondhandController(secondhandService);
        when(request.getAttribute("userId")).thenReturn("u1");
    }

    @Test
    void approveRefund_branches() {
        secondhandController.approveRefund("s1", request);
        verify(secondhandService).approveRefund("s1", "u1");
        when(request.getAttribute("userId")).thenReturn(null);
        assertThrows(BusinessException.class, () -> secondhandController.approveRefund("s1", request));
    }

    @Test
    void actorId_branches() {
        PageBuilderController pb = new PageBuilderController();
        // principal 优先
        when(request.getUserPrincipal()).thenReturn(() -> "pname");
        assertEquals("pname", ReflectionTestUtils.invokeMethod(pb, "actorId", request));
        // 无 principal → userId 属性
        when(request.getUserPrincipal()).thenReturn(null);
        when(request.getAttribute("userId")).thenReturn("u7");
        assertEquals("u7", ReflectionTestUtils.invokeMethod(pb, "actorId", request));
        // 无 userId → admin
        when(request.getAttribute("userId")).thenReturn(null);
        assertEquals("admin", ReflectionTestUtils.invokeMethod(pb, "actorId", request));
        // request null → admin
        assertEquals("admin", ReflectionTestUtils.invokeMethod(pb, "actorId", (HttpServletRequest) null));
    }

    @Test
    void toPageResult_branches() {
        // DIM-A2: CompatPage 已移除，原双写语义改由 toPageResult → PageResult 承载
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<Object> more =
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(2L, 10L, 100L);
        more.setRecords(java.util.List.of(new Object()));
        com.feige.common.result.PageResult<?> moreResult =
                ReflectionTestUtils.invokeMethod(ActivityController.class, "toPageResult", more);
        assertNotNull(moreResult);
        assertNotNull(moreResult.getList());
        assertEquals(2L, moreResult.getPage());
        assertEquals(10L, moreResult.getPageSize());
        assertEquals(100L, moreResult.getTotal());
        assertEquals(true, moreResult.isHasMore());

        com.baomidou.mybatisplus.extension.plugins.pagination.Page<Object> done =
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(10L, 10L, 100L);
        com.feige.common.result.PageResult<?> doneResult =
                ReflectionTestUtils.invokeMethod(ActivityController.class, "toPageResult", done);
        assertEquals(false, doneResult.isHasMore());
    }
}
