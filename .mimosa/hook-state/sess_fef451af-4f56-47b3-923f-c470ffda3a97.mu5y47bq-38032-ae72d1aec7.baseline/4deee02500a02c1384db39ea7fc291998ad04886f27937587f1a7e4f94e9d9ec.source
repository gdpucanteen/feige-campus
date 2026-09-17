package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.social.entity.SevenDayCouple;
import com.feige.service.domain.social.service.SocialFeatureService;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AdminSevenDayController 单元测试
 * 覆盖: 七日情侣已成对名单查询（含批次过滤）
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("管理后台-七日情侣控制器测试")
class AdminSevenDayControllerTest extends AdminTestBase {

    @Mock
    private SocialFeatureService socialFeatureService;

    @InjectMocks
    private AdminSevenDayController controller;

    /**
     * 管理端新契约: couples 按角色解析租户范围 — 以超管身份调用（schoolId 参数透传），
     * 模拟 SecurityContextHolder 中 ROLE_SUPER_ADMIN 认证（与 AdminScoreControllerTest 同模式）
     */
    private void loginAsSuperAdmin() {
        var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                "admin1", "n/a",
                List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_SUPER_ADMIN")));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @org.junit.jupiter.api.AfterEach
    void tearDownSecurityContext() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("配对名单-正常分页返回双方userId与配对信息")
    void testCouples_success() {
        loginAsSuperAdmin();
        Page<SevenDayCouple> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(new SevenDayCouple()
                .setBoyUserId("b1").setGirlUserId("g1").setBatchNum("B1").setSchoolId(2)));
        when(socialFeatureService.pageSevenDayCouples(eq(1), eq(10), any(), eq("B1"))).thenReturn(page);

        CommonResult<PageResult<SevenDayCouple>> result = controller.couples(1, 10, "B1", null);

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
        assertEquals("b1", result.getData().getList().get(0).getBoyUserId());
        assertEquals("g1", result.getData().getList().get(0).getGirlUserId());
    }

    @Test
    @DisplayName("配对名单-参数透传: schoolId/batchNum 可为空")
    void testCouples_nullFilters() {
        loginAsSuperAdmin();
        Page<SevenDayCouple> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(socialFeatureService.pageSevenDayCouples(anyInt(), anyInt(), any(), any())).thenReturn(page);

        controller.couples(1, 10, null, null);

        verify(socialFeatureService).pageSevenDayCouples(eq(1), eq(10), isNull(), isNull());
    }
}
