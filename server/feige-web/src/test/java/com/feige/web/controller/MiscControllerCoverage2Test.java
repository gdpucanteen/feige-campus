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
 * SecondhandController.approveRefund + PageBuilderController.actorId + CompatPage 全分支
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
    void compatPage_branches() throws Exception {
        Class<?> compat = Class.forName("com.feige.web.controller.ActivityController$CompatPage");
        var ctor = compat.getDeclaredConstructor(long.class, long.class, long.class);
        ctor.setAccessible(true);
        Method hasMore = compat.getDeclaredMethod("isHasMore");
        hasMore.setAccessible(true);
        Method getList = compat.getDeclaredMethod("getList");
        getList.setAccessible(true);
        Method getPage = compat.getDeclaredMethod("getPage");
        getPage.setAccessible(true);
        Method getPageSize = compat.getDeclaredMethod("getPageSize");
        getPageSize.setAccessible(true);

        Object more = ctor.newInstance(2L, 10L, 100L);
        assertEquals(true, hasMore.invoke(more));
        assertNotNull(getList.invoke(more));
        assertEquals(2L, getPage.invoke(more));
        assertEquals(10L, getPageSize.invoke(more));

        Object done = ctor.newInstance(10L, 10L, 100L);
        assertEquals(false, hasMore.invoke(done));
    }
}
