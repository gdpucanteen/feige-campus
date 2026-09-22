package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisMapperBuilderAssistant;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.extension.conditions.query.LambdaQueryChainWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.user.entity.School;
import com.feige.service.domain.user.service.SchoolService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AdminSchoolController：列表/创建/更新/删除 + appSecret 脱敏 全分支
 */
class AdminSchoolControllerCoverage2Test {

    @Mock private SchoolService schoolService;

    private AdminSchoolController controller;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        TableInfoHelper.initTableInfo(new MybatisMapperBuilderAssistant(new MybatisConfiguration(), ""), School.class);
        controller = new AdminSchoolController(schoolService);
        // 学校注册表是平台级资源（AdminSchoolController 上的 isSuperAdmin 门禁），
        // 这里以平台管理员身份进入，好让本类的用例继续测它们各自的分支（脱敏/校验/落库）。
        // "校级管理员必须被挡下"由 AdminSchoolControllerTest 的三条拒绝用例专门守。
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "root", "n/a", List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))));
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void list_withAndWithoutKeyword() {
        School s = new School();
        s.setAppSecret("secret123456");
        Page<School> p = new Page<>(1, 20, 1);
        p.setRecords(List.of(s));
        doAnswer(inv -> {
            Page<School> page = inv.getArgument(0);
            page.setRecords(List.of(s));
            page.setTotal(1);
            return page;
        }).when(schoolService).page(any(Page.class));

        CommonResult<PageResult<School>> r = controller.list(1, 20, null);
        assertEquals(1, r.getData().getTotal());
        assertEquals("secr****3456", r.getData().getList().get(0).getAppSecret());

        // keyword 分支（链式查询 mock）
        @SuppressWarnings("unchecked")
        LambdaQueryChainWrapper<School> chain = mock(LambdaQueryChainWrapper.class);
        when(schoolService.lambdaQuery()).thenReturn(chain);
        doReturn(chain).when(chain).like(any(SFunction.class), any());
        doReturn(chain).when(chain).or();
        doReturn(p).when(chain).page(any(Page.class));
        CommonResult<PageResult<School>> r2 = controller.list(1, 20, "广工");
        assertEquals(1, r2.getData().getTotal());
    }

    @Test
    void all_and_maskBranches() {
        School s = new School();
        s.setAppSecret("secret123456");
        School s8 = new School();
        s8.setAppSecret("12345678");
        School sNull = new School();
        sNull.setAppSecret(null);
        School sEmpty = new School();
        sEmpty.setAppSecret("");
        when(schoolService.list()).thenReturn(List.of(s, s8, sNull, sEmpty));
        List<School> schools = (List<School>) controller.all().getData();
        assertEquals("secr****3456", schools.get(0).getAppSecret());
        assertEquals("****", schools.get(1).getAppSecret());
        assertNull(schools.get(2).getAppSecret());
        assertEquals("", schools.get(3).getAppSecret());
    }

    @Test
    void create_update_delete() {
        School s = new School();
        s.setSchoolName("新校");
        s.setAppSecret("abcd1234efgh5678");
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(),
                controller.create(new School()).getCode());
        CommonResult<School> created = controller.create(s);
        assertEquals("abcd****5678", created.getData().getAppSecret());
        verify(schoolService).save(any(School.class));

        // update
        School existing = new School();
        doReturn(existing).when(schoolService).getById(1);
        assertEquals(ErrorCode.NOT_FOUND.getCode(), controller.update(9, s).getCode());
        controller.update(1, s);
        verify(schoolService).updateById(any(School.class));

        // delete
        assertEquals(ErrorCode.NOT_FOUND.getCode(), controller.delete(9).getCode());
        controller.delete(1);
        verify(schoolService).removeById(1);
    }
}
