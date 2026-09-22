package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.user.entity.School;
import com.feige.service.domain.user.service.SchoolService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.mockito.Answers.RETURNS_DEEP_STUBS;

/**
 * AdminSchoolController 单元测试
 * 覆盖: 学校列表(分页/关键字) + 全部学校 + 创建/更新/删除(含参数校验/不存在检查)
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("管理后台-学校管理控制器测试")
class AdminSchoolControllerTest extends AdminTestBase {

    @Mock
    private SchoolService schoolService;

    @InjectMocks
    private AdminSchoolController controller;

    /**
     * 建/改/删学校现在是**平台管理员专属**（见下面的权限档用例）。默认以平台管理员身份登录，
     * 让上面这批既有用例继续测它们本来的分支（白名单拷贝/参数校验/不存在），
     * 而不是被新门禁一律挡在 FORBIDDEN 上变成假绿。
     */
    @BeforeEach
    void loginAsPlatformAdmin() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "root", "n/a", List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))));
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    // ==================== 权限档：学校注册表 ====================

    /** 校级管理员同样是 ROLE_ADMIN（登录只签发这一个角色），但没有 schoolId=0 那一格。 */
    private void loginAsSchoolAdmin() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "sch-admin", "n/a", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    private School forgedBody() {
        School input = new School();
        input.setSchoolName("冒牌校名");
        input.setAppId("wx-hijacked");
        input.setAppSecret("hijacked-app-secret");
        return input;
    }

    @Test
    @DisplayName("校级管理员不得创建学校")
    void schoolAdminCannotCreate() {
        loginAsSchoolAdmin();
        CommonResult<School> result = controller.create(forgedBody());
        assertEquals(ErrorCode.FORBIDDEN.getCode(), result.getCode());
        verify(schoolService, never()).save(any(School.class));
    }

    @Test
    @DisplayName("校级管理员不得改他校——appSecret 是白名单里的客户端可写字段")
    void schoolAdminCannotUpdateOtherSchool() {
        loginAsSchoolAdmin();
        CommonResult<Void> result = controller.update(9, forgedBody());
        assertEquals(ErrorCode.FORBIDDEN.getCode(), result.getCode());
        // 门禁必须在读库之前：连"这所学校存不存在"都不该回答给越权调用者
        verify(schoolService, never()).getById(anyInt());
        verify(schoolService, never()).updateById(any(School.class));
    }


    @Test
    @DisplayName("校级管理员不得删校（删一所＝整校不可用）")
    void schoolAdminCannotDelete() {
        loginAsSchoolAdmin();
        CommonResult<Void> result = controller.delete(9);
        assertEquals(ErrorCode.FORBIDDEN.getCode(), result.getCode());
        verify(schoolService, never()).removeById(anyInt());
    }

    // ==================== list ====================

    @Test
    @DisplayName("学校列表-无关键字应分页查询")
    void testList_withoutKeyword() {
        Page<School> page = new Page<>(1, 20);
        page.setRecords(List.of(new School()));
        page.setTotal(1);
        doReturn(page).when(schoolService).page(any(Page.class));

        CommonResult<PageResult<School>> result = controller.list(1, 20, null);

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
    }

    @Test
    @DisplayName("学校列表-带关键字应模糊搜索")
    void testList_withKeyword() {
        Page<School> page = new Page<>(1, 20);
        page.setRecords(List.of(new School(), new School()));
        page.setTotal(2);

        // Mock lambdaQuery chain
        var lambdaQuery = mock(com.baomidou.mybatisplus.extension.conditions.query.LambdaQueryChainWrapper.class, RETURNS_DEEP_STUBS);
        when(schoolService.lambdaQuery()).thenReturn(lambdaQuery);
        when(lambdaQuery.like(any(), anyString())).thenReturn(lambdaQuery);
        when(lambdaQuery.or()).thenReturn(lambdaQuery);
        when(lambdaQuery.like(any(), anyString())).thenReturn(lambdaQuery);
        when(lambdaQuery.page(any(Page.class))).thenReturn(page);

        CommonResult<PageResult<School>> result = controller.list(1, 20, "清华");

        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().getTotal());
    }

    @Test
    @DisplayName("学校列表-空白关键字应查询全部")
    void testList_blankKeyword() {
        Page<School> page = new Page<>(1, 20);
        page.setRecords(List.of());
        page.setTotal(0);
        doReturn(page).when(schoolService).page(any(Page.class));

        CommonResult<PageResult<School>> result = controller.list(1, 20, "   ");

        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getTotal());
    }

    // ==================== all ====================

    @Test
    @DisplayName("全部学校-应返回列表")
    void testAll_success() {
        List<School> schools = List.of(new School(), new School(), new School());
        when(schoolService.list()).thenReturn(schools);

        CommonResult<?> result = controller.all();

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
List<School> data = (List<School>) result.getData();
assertEquals(3, data.size());
    }

    @Test
    @DisplayName("全部学校-空列表应返回空")
    void testAll_empty() {
        when(schoolService.list()).thenReturn(List.of());

        CommonResult<?> result = controller.all();

        assertEquals(200, result.getCode());
List<School> data = (List<School>) result.getData();
assertTrue(data.isEmpty());
    }

    // ==================== create ====================

    @Test
    @DisplayName("创建学校-正常应成功(白名单拷贝)")
    void testCreate_success() {
        School school = new School();
        school.setSchoolName("测试大学");
        school.setAppId("wx123");
        when(schoolService.save(any(School.class))).thenReturn(true);

        CommonResult<School> result = controller.create(school);

        assertEquals(200, result.getCode());
        assertEquals("创建成功", result.getMessage());
        // C表#20修复: 落库对象为字段白名单拷贝（非原始入参引用）
        org.mockito.ArgumentCaptor<School> captor = org.mockito.ArgumentCaptor.forClass(School.class);
        verify(schoolService).save(captor.capture());
        assertEquals("测试大学", captor.getValue().getSchoolName());
        assertEquals("wx123", captor.getValue().getAppId());
    }

    @Test
    void testCreate_ignoresClientControlledFields() {
        School school = new School();
        school.setSchoolId(999);
        school.setSchoolName("test school");
        school.setCreateTime(java.time.LocalDateTime.of(2000, 1, 1, 0, 0));
        when(schoolService.save(any(School.class))).thenReturn(true);

        controller.create(school);

        // C表#20修复: 白名单拷贝 — 客户端不可设定主键/审计时间，原入参对象不再被原地修改
        org.mockito.ArgumentCaptor<School> captor = org.mockito.ArgumentCaptor.forClass(School.class);
        verify(schoolService).save(captor.capture());
        School saved = captor.getValue();
        assertNull(saved.getSchoolId());
        assertNull(saved.getCreateTime());
        assertEquals("test school", saved.getSchoolName());
    }

    @Test
    @DisplayName("创建学校-名称为空应返回校验失败")
    void testCreate_nameNull_fail() {
        School school = new School();
        school.setSchoolName(null);

        CommonResult<School> result = controller.create(school);

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), result.getCode());
        assertTrue(result.getMessage().contains("学校名称不能为空"));
        verify(schoolService, never()).save(any());
    }

    @Test
    @DisplayName("创建学校-名称为空白应返回校验失败")
    void testCreate_nameBlank_fail() {
        School school = new School();
        school.setSchoolName("   ");

        CommonResult<School> result = controller.create(school);

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), result.getCode());
        verify(schoolService, never()).save(any());
    }

    // ==================== update ====================

    @Test
    @DisplayName("更新学校-正常应成功(白名单拷贝，路径拥有主键)")
    void testUpdate_success() {
        School existing = new School();
        existing.setSchoolId(1);
        existing.setSchoolName("旧名称");
        when(schoolService.getById(1)).thenReturn(existing);
        when(schoolService.updateById(any(School.class))).thenReturn(true);

        School update = new School();
        update.setSchoolName("新名称");
        CommonResult<Void> result = controller.update(1, update);

        assertEquals(200, result.getCode());
        assertEquals("更新成功", result.getMessage());
        // C表#20修复: 更新对象为白名单拷贝，主键来自路径而非客户端请求体
        org.mockito.ArgumentCaptor<School> captor = org.mockito.ArgumentCaptor.forClass(School.class);
        verify(schoolService).updateById(captor.capture());
        assertEquals(1, captor.getValue().getSchoolId());
        assertEquals("新名称", captor.getValue().getSchoolName());
    }

    @Test
    void testUpdate_ignoresClientControlledFields() {
        School existing = new School();
        existing.setSchoolId(1);
        when(schoolService.getById(1)).thenReturn(existing);
        when(schoolService.updateById(any(School.class))).thenReturn(true);

        School update = new School();
        update.setSchoolName("new name");
        update.setCreateTime(java.time.LocalDateTime.of(2000, 1, 1, 0, 0));
        update.setSchoolId(999);

        controller.update(1, update);

        // C表#20修复: 白名单拷贝 — 客户端请求体中的主键/审计时间不落库
        org.mockito.ArgumentCaptor<School> captor = org.mockito.ArgumentCaptor.forClass(School.class);
        verify(schoolService).updateById(captor.capture());
        School saved = captor.getValue();
        assertEquals(1, saved.getSchoolId());
        assertNull(saved.getCreateTime());
        assertEquals("new name", saved.getSchoolName());
    }

    @Test
    @DisplayName("更新学校-不存在应返回404")
    void testUpdate_notFound() {
        when(schoolService.getById(999)).thenReturn(null);

        School update = new School();
        update.setSchoolName("新名称");
        CommonResult<Void> result = controller.update(999, update);

        assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
        assertTrue(result.getMessage().contains("学校不存在"));
        verify(schoolService, never()).updateById(any());
    }

    // ==================== delete ====================

    @Test
    @DisplayName("删除学校-正常应成功")
    void testDelete_success() {
        School existing = new School();
        existing.setSchoolId(1);
        existing.setSchoolName("测试大学");
        when(schoolService.getById(1)).thenReturn(existing);
        when(schoolService.removeById(1)).thenReturn(true);

        CommonResult<Void> result = controller.delete(1);

        assertEquals(200, result.getCode());
        assertEquals("删除成功", result.getMessage());
    }

    @Test
    @DisplayName("删除学校-不存在应返回404")
    void testDelete_notFound() {
        when(schoolService.getById(999)).thenReturn(null);

        CommonResult<Void> result = controller.delete(999);

        assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
        assertTrue(result.getMessage().contains("学校不存在"));
        verify(schoolService, never()).removeById(anyInt());
    }
}
