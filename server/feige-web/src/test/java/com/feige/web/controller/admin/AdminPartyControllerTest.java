package com.feige.web.controller.admin;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.social.service.PartyService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * AdminPartyController 单元测试
 * 覆盖: 管理端强制关闭组局
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("管理后台-组局管理控制器测试")
class AdminPartyControllerTest extends AdminTestBase {

    @Mock
    private PartyService partyService;

    @InjectMocks
    private AdminPartyController controller;

    @org.junit.jupiter.api.BeforeEach
    void setUpRequestContext() {
        // 管理端新契约: 控制器经 SecurityUtils.getCurrentUserId() 传入操作者，
        // 模拟 JwtAuthenticationFilter 写入的 userId request attribute
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setAttribute("userId", "admin-1");
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(request));
    }

    @org.junit.jupiter.api.AfterEach
    void tearDownRequestContext() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @DisplayName("关闭组局-委托Service层并返回成功")
    void testCloseParty_success() {
        doNothing().when(partyService).adminCloseParty(anyString(), anyString());

        CommonResult<Void> result = controller.closeParty("42");

        assertEquals(200, result.getCode());
        assertEquals("组局已关闭", result.getMessage());
        verify(partyService).adminCloseParty(eq("42"), anyString());
    }

    @Test
    @DisplayName("关闭组局-组局不存在时Service抛NOT_FOUND向上传递")
    void testCloseParty_notFound() {
        doThrow(new BusinessException(ErrorCode.NOT_FOUND, "组局不存在"))
                .when(partyService).adminCloseParty(anyString(), anyString());

        BusinessException ex = assertThrows(BusinessException.class, () -> controller.closeParty("missing"));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("关闭组局-已结束幂等时Service不抛异常")
    void testCloseParty_idempotent() {
        doNothing().when(partyService).adminCloseParty(anyString(), anyString());

        assertEquals(200, controller.closeParty("42").getCode());
        verify(partyService, times(1)).adminCloseParty(eq("42"), anyString());
    }
}
