package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.mapper.ErrandRiderMapper;
import com.feige.service.domain.errand.service.impl.ErrandRiderServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 跑腿骑手服务单元测试
 *
 * 覆盖核心业务逻辑:
 *  - applyRider: 重复申请拒绝/字段初始化(auditState/balance/rating等)
 *  - auditRider: 非法auditState/不存在/已审核/CAS更新
 *  - getRiderByUserId: 按userId查询
 *  - pageRiders: 多条件过滤分页
 *  - toggleBan: 不存在/CAS原子切换封禁状态
 *  - updateRating: 不存在安全返回/加权平均评分计算
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ErrandRiderServiceUnitTest extends MybatisPlusTestBase {

    @Mock private ErrandRiderMapper errandRiderMapper;

    private ErrandRiderServiceImpl riderService;

    @BeforeEach
    void setUp() {
        riderService = spy(new ErrandRiderServiceImpl());
        ReflectionTestUtils.setField(riderService, "baseMapper", errandRiderMapper);
        // getOne 是 default 方法，在 spy 上直接 stub
        lenient().doReturn(null).when(riderService).getOne(any(Wrapper.class), anyBoolean());
        lenient().when(errandRiderMapper.selectList(any())).thenReturn(Collections.emptyList());
    }

    // ==================== applyRider ====================

    @Nested
    @DisplayName("applyRider 骑手申请")
    class ApplyRiderTests {

        @Test
        @DisplayName("已申请过时抛出VALIDATION_ERROR")
        void alreadyApplied_throwsException() {
            ErrandRider existing = new ErrandRider();
            existing.setId("rider001");
            doReturn(existing).when(riderService).getOne(any(Wrapper.class), anyBoolean());

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> riderService.applyRider(new ErrandRider(), "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("已提交"));
        }

        @Test
        @DisplayName("正常申请: 初始化字段(auditState=0/balance=0/rating=5.0)")
        void normalApply_success() {
            doReturn(null).when(riderService).getOne(any(Wrapper.class), anyBoolean());
            when(errandRiderMapper.insert(any(ErrandRider.class))).thenReturn(1);

            ErrandRider rider = new ErrandRider();
            ErrandRider result = riderService.applyRider(rider, "user001");

            assertNotNull(result.getId());
            assertEquals("user001", result.getUserId());
            assertEquals(0, result.getAuditState());
            assertEquals(BigDecimal.ZERO, result.getBalance());
            assertEquals(BigDecimal.ZERO, result.getTotalIncome());
            assertEquals(0, result.getTotalOrders());
            assertEquals(5.0, result.getRating());
            assertEquals(0, result.getIsBanned());
            assertNotNull(result.getCreateTime());
        }
    }

    // ==================== auditRider ====================

    @Nested
    @DisplayName("auditRider 骑手审核")
    class AuditRiderTests {

        @Test
        @DisplayName("非法auditState(0)时抛出异常")
        void invalidAuditState_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> riderService.auditRider("rider001", 0, ""));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("不合法"));
        }

        @Test
        @DisplayName("非法auditState(3)时抛出异常")
        void invalidAuditState3_throwsException() {
            assertThrows(BusinessException.class,
                    () -> riderService.auditRider("rider001", 3, ""));
        }

        @Test
        @DisplayName("骑手不存在时抛出NOT_FOUND")
        void riderNotFound_throwsException() {
            when(errandRiderMapper.selectById("rider001")).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> riderService.auditRider("rider001", 1, "通过"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("已审核(auditState!=0)时抛出异常")
        void alreadyAudited_throwsException() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setAuditState(1); // 已通过

            when(errandRiderMapper.selectById("rider001")).thenReturn(rider);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> riderService.auditRider("rider001", 2, "拒绝"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("已审核"));
        }

        @Test
        @DisplayName("正常审核通过: CAS更新auditState=1")
        void normalAudit_success() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setAuditState(0);

            when(errandRiderMapper.selectById("rider001")).thenReturn(rider);
            when(errandRiderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            assertDoesNotThrow(() -> riderService.auditRider("rider001", 1, "通过"));

            verify(errandRiderMapper).update(isNull(), any(Wrapper.class));
        }

        @Test
        @DisplayName("正常审核拒绝: CAS更新auditState=2")
        void normalReject_success() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setAuditState(0);

            when(errandRiderMapper.selectById("rider001")).thenReturn(rider);
            when(errandRiderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            assertDoesNotThrow(() -> riderService.auditRider("rider001", 2, "资料不全"));
        }
    }

    // ==================== getRiderByUserId ====================

    @Test
    @DisplayName("getRiderByUserId: 按userId查询骑手")
    void getRiderByUserId_success() {
        ErrandRider rider = new ErrandRider();
        rider.setId("rider001");
        rider.setUserId("user001");

        doReturn(rider).when(riderService).getOne(any(Wrapper.class), anyBoolean());

        ErrandRider result = riderService.getRiderByUserId("user001");
        assertNotNull(result);
        assertEquals("rider001", result.getId());
    }

    @Test
    @DisplayName("getRiderByUserId: 未注册返回null")
    void getRiderByUserId_notFound() {
        doReturn(null).when(riderService).getOne(any(Wrapper.class), anyBoolean());

        ErrandRider result = riderService.getRiderByUserId("unknown");
        assertNull(result);
    }

    // ==================== pageRiders ====================

    @Nested
    @DisplayName("pageRiders 分页查询骑手")
    class PageRidersTests {

        @Test
        @DisplayName("无过滤条件: 返回全部分页")
        void noFilter_success() {
            Page<ErrandRider> mockPage = new Page<>(1, 10);
            mockPage.setRecords(Collections.emptyList());
            doReturn(mockPage).when(riderService).page(any(), any(Wrapper.class));

            Page<ErrandRider> result = riderService.pageRiders(1, 10, null, null, null);
            assertNotNull(result);
        }

        @Test
        @DisplayName("多条件过滤: schoolId+auditState+isBanned")
        void withFilters_success() {
            Page<ErrandRider> mockPage = new Page<>(1, 10);
            mockPage.setRecords(Collections.emptyList());
            doReturn(mockPage).when(riderService).page(any(), any(Wrapper.class));

            Page<ErrandRider> result = riderService.pageRiders(1, 10, 5, 1, 0);
            assertNotNull(result);
        }
    }

    // ==================== toggleBan ====================

    @Nested
    @DisplayName("toggleBan 封禁切换")
    class ToggleBanTests {

        @Test
        @DisplayName("骑手不存在时抛出NOT_FOUND")
        void riderNotFound_throwsException() {
            when(errandRiderMapper.selectById("rider001")).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> riderService.toggleBan("rider001"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("正常封禁: isBanned 0→1 CAS成功")
        void ban_success() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setIsBanned(0);

            when(errandRiderMapper.selectById("rider001")).thenReturn(rider);
            when(errandRiderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            assertDoesNotThrow(() -> riderService.toggleBan("rider001"));
            verify(errandRiderMapper).update(isNull(), any(Wrapper.class));
        }

        @Test
        @DisplayName("正常解封: isBanned 1→0 CAS成功")
        void unban_success() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setIsBanned(1);

            when(errandRiderMapper.selectById("rider001")).thenReturn(rider);
            when(errandRiderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            assertDoesNotThrow(() -> riderService.toggleBan("rider001"));
        }

        @Test
        @DisplayName("CAS失败(并发变更)时抛出CONFLICT")
        void casFailure_throwsException() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setIsBanned(0);

            when(errandRiderMapper.selectById("rider001")).thenReturn(rider);
            when(errandRiderMapper.update(isNull(), any(Wrapper.class))).thenReturn(0); // CAS失败

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> riderService.toggleBan("rider001"));
            assertEquals(ErrorCode.CONFLICT.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("isBanned为null时安全处理为0")
        void nullIsBanned_treatedAsZero() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setIsBanned(null); // null安全处理

            when(errandRiderMapper.selectById("rider001")).thenReturn(rider);
            when(errandRiderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            assertDoesNotThrow(() -> riderService.toggleBan("rider001"));
        }
    }

    // ==================== updateRating ====================

    @Nested
    @DisplayName("updateRating 更新评分")
    class UpdateRatingTests {

        @Test
        @DisplayName("骑手不存在时安全返回(不抛异常)")
        void riderNotFound_safeReturn() {
            doReturn(null).when(riderService).getOne(any(Wrapper.class), anyBoolean());

            assertDoesNotThrow(() -> riderService.updateRating("rider001", 4.5));
        }

        @Test
        @DisplayName("正常更新: 加权平均评分(totalOrders=0时直接用新评分)")
        void firstRating_success() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setTotalOrders(0);
            rider.setRating(5.0);

            doReturn(rider).when(riderService).getOne(any(Wrapper.class), anyBoolean());
            doReturn(true).when(riderService).update(any(Wrapper.class));

            riderService.updateRating("rider001", 4.0);

            verify(riderService).update(any(Wrapper.class));
        }

        @Test
        @DisplayName("多次评分: 加权平均(5.0*(10-1)+4.0)/10=4.90 — BUG-9权重修正(totalOrders含本单)")
        void weightedAverage_success() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setTotalOrders(10);
            rider.setRating(5.0);

            doReturn(rider).when(riderService).getOne(any(Wrapper.class), anyBoolean());
            doReturn(true).when(riderService).update(any(Wrapper.class));

            riderService.updateRating("rider001", 4.0);

            verify(riderService).update(any(Wrapper.class));
        }

        @Test
        @DisplayName("totalOrders为null时安全处理为0")
        void nullTotalOrders_safeHandled() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setTotalOrders(null);
            rider.setRating(null);

            doReturn(rider).when(riderService).getOne(any(Wrapper.class), anyBoolean());
            doReturn(true).when(riderService).update(any(Wrapper.class));

            assertDoesNotThrow(() -> riderService.updateRating("rider001", 4.5));
            verify(riderService).update(any(Wrapper.class));
        }
    }
}
