package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.user.entity.UserSchool;
import com.feige.service.domain.user.mapper.UserSchoolMapper;
import com.feige.service.domain.user.service.PiiEncryptionService;
import com.feige.service.domain.user.service.impl.UserSchoolServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * UserSchoolServiceImpl：提交认证(全分支)/我的认证/审核(CAS)/分页脱敏/isVerified 全分支
 */
class UserSchoolServiceCoverage2Test extends MybatisPlusTestBase {

    @Mock private PiiEncryptionService piiEncryptionService;
    @Mock private UserSchoolMapper userSchoolMapper;

    private UserSchoolServiceImpl service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = spy(new UserSchoolServiceImpl(piiEncryptionService));
        ReflectionTestUtils.setField(service, "baseMapper", userSchoolMapper);
        doReturn(true).when(service).save(any(UserSchool.class));
    }

    private UserSchool rec(String id, Integer state) {
        return new UserSchool().setId(id).setState(state).setUserId("u1")
                .setSchoolId(1).setRealName("张三");
    }

    @Test
    void submitVerification_branches() {
        assertThrows(BusinessException.class, () -> service.submitVerification("", 1, "s", "n", "u"));
        assertThrows(BusinessException.class, () -> service.submitVerification("u1", null, "s", "n", "u"));
        // 已有待审核
        doReturn(rec("1", 0)).when(service).getOne(any(), eq(false));
        assertThrows(BusinessException.class, () -> service.submitVerification("u1", 1, "s", "n", "u"));
        // 已通过
        doReturn(rec("1", 1)).when(service).getOne(any(), eq(false));
        assertThrows(BusinessException.class, () -> service.submitVerification("u1", 1, "s", "n", "u"));
        // 无记录 → 新建
        doReturn(null).when(service).getOne(any(), eq(false));
        when(piiEncryptionService.encrypt("n")).thenReturn("enc-n");
        when(piiEncryptionService.encrypt("u")).thenReturn("enc-u");
        UserSchool result = service.submitVerification("u1", 1, "s", "n", "u");
        assertEquals("enc-n", result.getRealName());
        assertEquals("enc-u", result.getIdCardUrl());
        assertEquals(0, result.getState());
        verify(service).save(result);
    }

    @Test
    void getMyVerification_branches() {
        doReturn(null).when(service).getOne(any(), eq(false));
        assertNull(service.getMyVerification("u1"));
        UserSchool r = rec("1", 1);
        doReturn(r).when(service).getOne(any(), eq(false));
        when(piiEncryptionService.decrypt("张三")).thenReturn("李四");
        assertEquals("李四", service.getMyVerification("u1").getRealName());
        // realName null 不解密
        UserSchool r2 = rec("2", 1).setRealName(null);
        doReturn(r2).when(service).getOne(any(), eq(false));
        assertNull(service.getMyVerification("u1").getRealName());
    }

    @Test
    void reviewVerification_branches() {
        doReturn(null).when(service).getById("1");
        assertThrows(BusinessException.class, () -> service.reviewVerification("1", true, null));
        doReturn(rec("1", 1)).when(service).getById("1");
        assertThrows(BusinessException.class, () -> service.reviewVerification("1", true, null));
        doReturn(rec("1", 0)).when(service).getById("1");
        when(userSchoolMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.reviewVerification("1", true, null));
        when(userSchoolMapper.update(isNull(), any())).thenReturn(1);
        service.reviewVerification("1", true, null);
        service.reviewVerification("1", false, "资料不全");
        verify(userSchoolMapper, times(3)).update(isNull(), any());
    }

    @Test
    void pageVerifications_masking() {
        Page<UserSchool> page = new Page<>(1, 10, 2);
        UserSchool r1 = rec("1", 0).setRealName("王五");
        UserSchool r2 = rec("2", 1).setRealName(null);
        page.setRecords(Arrays.asList(r1, r2));
        doReturn(page).when(service).page(any(Page.class), any());
        when(piiEncryptionService.decrypt("王五")).thenReturn("王五");
        when(piiEncryptionService.maskName("王五")).thenReturn("王*");
        service.pageVerifications(1, 10, 3, 0);
        service.pageVerifications(1, 10, null, null);
        verify(service, times(2)).page(any(Page.class), any());
        // 检查脱敏结果
        Page<UserSchool> p2 = new Page<>(1, 10, 1);
        UserSchool r3 = rec("3", 0).setRealName("赵六");
        p2.setRecords(Collections.singletonList(r3));
        doReturn(p2).when(service).page(any(Page.class), any());
        when(piiEncryptionService.decrypt("赵六")).thenReturn("赵六");
        when(piiEncryptionService.maskName("赵六")).thenReturn("赵*");
        Page<UserSchool> masked = service.pageVerifications(1, 10, 1, 2);
        assertEquals("赵*", masked.getRecords().get(0).getRealName());
        assertNull(masked.getRecords().get(0).getIdCardUrl());
    }

    @Test
    void isVerified_branches() {
        doReturn(0L).when(service).count(any());
        assertFalse(service.isVerified("u1"));
        doReturn(1L).when(service).count(any());
        assertTrue(service.isVerified("u1"));
    }
}
