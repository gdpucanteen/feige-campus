package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.social.entity.ScoreRecord;
import com.feige.service.domain.social.service.ScoreRecordService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AdminScoreController 单元测试
 * 覆盖: 管理端跨用户积分流水查询 + 学校租户过滤（超管放行全量）
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("管理后台-积分管理控制器测试")
class AdminScoreControllerTest extends AdminTestBase {

    @Mock
    private ScoreRecordService scoreRecordService;

    @InjectMocks
    private AdminScoreController controller;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void loginAs(String role) {
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                "admin1", "n/a", List.of(new SimpleGrantedAuthority(role)));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    @DisplayName("积分流水列表-普通管理员无JWT schoolId时透传schoolId参数")
    void testRecords_success() {
        Page<ScoreRecord> page = new Page<>(1, 10);
        page.setRecords(List.of(new ScoreRecord()));
        page.setTotal(1);
        when(scoreRecordService.pageAllRecords(anyInt(), anyInt(), any(), any(), any())).thenReturn(page);

        CommonResult<PageResult<ScoreRecord>> result = controller.records(1, 10, "u1", 1, 2);

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
        verify(scoreRecordService).pageAllRecords(eq(1), eq(10), eq("u1"), eq(1), eq(2));
    }

    @Test
    @DisplayName("积分流水列表-非超管强制使用JWT schoolId租户过滤")
    void testRecords_tenantForcedForSchoolAdmin() {
        loginAs("ROLE_ADMIN");
        // 模拟 JwtAuthenticationFilter 写入的 schoolId 属性
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setAttribute("schoolId", 7L);
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(request));

        try {
            Page<ScoreRecord> page = new Page<>(1, 10);
            page.setRecords(List.of());
            page.setTotal(0);
            when(scoreRecordService.pageAllRecords(anyInt(), anyInt(), any(), any(), any())).thenReturn(page);

            // 即使传入其他 schoolId 参数，也会被 JWT 租户覆盖
            controller.records(1, 10, null, null, 99);

            verify(scoreRecordService).pageAllRecords(eq(1), eq(10), isNull(), isNull(), eq(7));
        } finally {
            org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test
    @DisplayName("积分流水列表-超管可查看全量(schoolId=null)")
    void testRecords_superAdminSeesAll() {
        loginAs("ROLE_SUPER_ADMIN");

        Page<ScoreRecord> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(scoreRecordService.pageAllRecords(anyInt(), anyInt(), any(), any(), any())).thenReturn(page);

        controller.records(1, 10, null, null, null);

        verify(scoreRecordService).pageAllRecords(eq(1), eq(10), isNull(), isNull(), isNull());
        assertTrue(SecurityUtils.isSuperAdmin());
    }
}
