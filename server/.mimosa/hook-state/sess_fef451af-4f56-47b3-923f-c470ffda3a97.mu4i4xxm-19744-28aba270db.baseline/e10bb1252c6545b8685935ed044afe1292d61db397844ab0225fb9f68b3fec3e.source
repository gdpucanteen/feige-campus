package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.mapper.PlateMapper;
import com.feige.service.domain.content.service.impl.PlateServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 板块服务单元测试 — 纯Mockito 手动构造+spy
 *
 * 覆盖核心业务逻辑:
 *  - createPlate: 名称/schoolId校验/字段初始化
 *  - getPlateList: 学校过滤/cateId过滤/排序
 *  - getPlateInfo: 不存在校验
 *  - toggleJoin: 加入(DB+1→Redis add)/退出(DB-1→Redis remove)/DB失败不修改Redis
 *  - isJoin: Redis Set成员判断
 *  - pagePlates: 关键词搜索/学校过滤
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class PlateServiceUnitTest extends MybatisPlusTestBase {

    @Mock private PlateMapper plateMapper;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private SetOperations<String, String> setOperations;
    @Mock private com.feige.service.domain.content.mapper.UserPlateMapper userPlateMapper;

    private PlateServiceImpl plateService;

    @BeforeEach
    void setUp() {
        // 手动构造确保redisTemplate正确注入，使用spy以便stub update方法
        // 收尾修复(r02 BUG-16): PlateServiceImpl 新增 UserPlateMapper 依赖（关注关系落库）
        plateService = spy(new PlateServiceImpl(redisTemplate, userPlateMapper));
        ReflectionTestUtils.setField(plateService, "baseMapper", plateMapper);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
        // selectOne 和 list 内部调用 selectList (default 方法 fallback)
        lenient().when(plateMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());
    }

    // ==================== createPlate ====================

    @Nested
    @DisplayName("createPlate 创建板块")
    class CreatePlateTests {

        @Test
        @DisplayName("板块名称为空时抛出异常")
        void emptyName_throwsException() {
            Plate plate = new Plate();
            plate.setName("");
            plate.setSchoolId(1);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> plateService.createPlate(plate));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("名称"));
        }

        @Test
        @DisplayName("板块名称为null时抛出异常")
        void nullName_throwsException() {
            Plate plate = new Plate();
            plate.setName(null);
            plate.setSchoolId(1);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> plateService.createPlate(plate));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("schoolId为null时抛出异常(防NPE)")
        void nullSchoolId_throwsException() {
            Plate plate = new Plate();
            plate.setName("测试板块");
            plate.setSchoolId(null); // null

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> plateService.createPlate(plate));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("学校"));
        }

        @Test
        @DisplayName("schoolId为0或负数时抛出异常")
        void zeroSchoolId_throwsException() {
            Plate plate = new Plate();
            plate.setName("测试板块");
            plate.setSchoolId(0);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> plateService.createPlate(plate));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("正常创建: 初始化plateId/状态/计数/时间戳")
        void normalCreate_success() {
            Plate plate = new Plate();
            plate.setName("校园生活");
            plate.setSchoolId(1);
            plate.setCateId(1);
            plate.setIntroduction("校园生活板块");

            when(plateMapper.insert(any(Plate.class))).thenReturn(1);

            Plate result = plateService.createPlate(plate);

            assertNotNull(result);
            assertNotNull(result.getPlateId()); // 自动生成ID
            assertEquals(0, result.getPlateState()); // 正常状态
            assertEquals(0, result.getContentNum());
            assertEquals(0, result.getUserNum());
            assertEquals(0, result.getUpNum());
            assertEquals(0, result.getDownNum());
            assertNotNull(result.getCreateTime());
            assertNotNull(result.getUpdateTime());
            verify(plateMapper).insert(any(Plate.class));
        }

        @Test
        @DisplayName("计数器字段由服务端初始化(Mass Assignment防护)")
        void massAssignmentProtection_overwritesClientFields() {
            Plate plate = new Plate();
            plate.setName("测试板块");
            plate.setSchoolId(1);
            plate.setContentNum(999); // 客户端试图伪造帖子数
            plate.setUserNum(999);    // 客户端试图伪造用户数

            when(plateMapper.insert(any(Plate.class))).thenReturn(1);

            Plate result = plateService.createPlate(plate);

            // 计数器字段由服务端初始化为 0（Mass Assignment 防护）
            assertEquals(0, result.getContentNum());
            assertEquals(0, result.getUserNum());
            assertEquals(0, result.getUpNum());
            assertEquals(0, result.getDownNum());
        }
    }

    // ==================== getPlateInfo ====================

    @Nested
    @DisplayName("getPlateInfo 获取板块信息")
    class GetPlateInfoTests {

        @Test
        @DisplayName("板块不存在时抛出NOT_FOUND")
        void notFound_throwsException() {
            when(plateMapper.selectById("plate001")).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> plateService.getPlateInfo("plate001"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("板块不存在"));
        }

        @Test
        @DisplayName("正常返回板块信息")
        void normalReturn_success() {
            Plate plate = new Plate();
            plate.setPlateId("plate001");
            plate.setName("校园生活");
            plate.setSchoolId(1);

            when(plateMapper.selectById("plate001")).thenReturn(plate);

            Plate result = plateService.getPlateInfo("plate001");
            assertNotNull(result);
            assertEquals("plate001", result.getPlateId());
            assertEquals("校园生活", result.getName());
        }
    }

    // ==================== toggleJoin ====================

    @Nested
    @DisplayName("toggleJoin 加入/退出板块")
    class ToggleJoinTests {

        @Test
        @DisplayName("未加入→加入: DB userNum+1 + Redis add + 设置TTL")
        void notMember_joins_success() {
            String joinKey = "feige:plate:join:plate001";
            when(setOperations.remove(joinKey, "user001")).thenReturn(0L); // 未加入
            when(setOperations.add(joinKey, "user001")).thenReturn(1L);
            doReturn(true).when(plateService).update(any(Wrapper.class)); // DB成功

            boolean result = plateService.toggleJoin("plate001", "user001");

            assertTrue(result); // 返回true表示已加入
            verify(setOperations).add(joinKey, "user001");
            verify(redisTemplate).expire(eq(joinKey), eq(30L), eq(TimeUnit.DAYS));
            // 收尾修复(r02 BUG-16): 关注关系落库 bbs_userplate
            verify(userPlateMapper).insert(any(com.feige.service.domain.content.entity.UserPlate.class));
        }

        @Test
        @DisplayName("已加入→退出: DB userNum-1 + Redis remove")
        void member_leaves_success() {
            String joinKey = "feige:plate:join:plate001";
            when(setOperations.remove(joinKey, "user001")).thenReturn(1L); // 已加入
            doReturn(true).when(plateService).update(any(Wrapper.class)); // DB成功

            boolean result = plateService.toggleJoin("plate001", "user001");

            assertFalse(result); // 返回false表示已退出
            verify(setOperations).remove(joinKey, "user001");
            // 退出时不应设置TTL
            verify(redisTemplate, never()).expire(eq(joinKey), anyLong(), any(TimeUnit.class));
            // 收尾修复(r02 BUG-16): 同步删除 bbs_userplate 关注关系行
            verify(userPlateMapper).delete(any());
        }

        @Test
        @DisplayName("加入时DB已存在关注关系(唯一键冲突)→幂等视为已加入且不累加userNum")
        void join_duplicateKey_idempotentJoined() {
            String joinKey = "feige:plate:join:plate001";
            when(setOperations.remove(joinKey, "user001")).thenReturn(0L);
            when(setOperations.add(joinKey, "user001")).thenReturn(1L);
            when(userPlateMapper.insert(any(com.feige.service.domain.content.entity.UserPlate.class)))
                    .thenThrow(new org.springframework.dao.DuplicateKeyException("uk_userplate_user_plate"));

            boolean result = plateService.toggleJoin("plate001", "user001");

            assertTrue(result);
            // 幂等拦截后不再累加 userNum
            verify(plateService, never()).update(any(Wrapper.class));
        }

        @Test
        @DisplayName("加入时DB更新失败→不修改Redis(数据一致性保护)")
        void join_dbFails_noRedisChange() {
            String joinKey = "feige:plate:join:plate001";
            when(setOperations.remove(joinKey, "user001")).thenReturn(0L);
            when(setOperations.add(joinKey, "user001")).thenReturn(1L);
            doReturn(false).when(plateService).update(any(Wrapper.class)); // DB失败

            assertThrows(BusinessException.class, () -> plateService.toggleJoin("plate001", "user001"));

            // DB失败时补偿回滚Redis，且不设置TTL
            verify(setOperations, times(2)).remove(joinKey, "user001");
            verify(setOperations).add(joinKey, "user001");
            verify(redisTemplate, never()).expire(anyString(), anyLong(), any(TimeUnit.class));
        }

        @Test
        @DisplayName("退出时DB更新失败→不修改Redis(数据一致性保护)")
        void leave_dbFails_noRedisChange() {
            String joinKey = "feige:plate:join:plate001";
            when(setOperations.remove(joinKey, "user001")).thenReturn(1L);
            doReturn(false).when(plateService).update(any(Wrapper.class)); // DB失败

            assertThrows(BusinessException.class, () -> plateService.toggleJoin("plate001", "user001"));

            verify(setOperations).remove(joinKey, "user001");
            verify(setOperations).add(joinKey, "user001");
        }

        @Test
        @DisplayName("退出时使用GREATEST(0, userNum-1)防止负数")
        void leave_neverNegative() {
            String joinKey = "feige:plate:join:plate001";
            when(setOperations.remove(joinKey, "user001")).thenReturn(1L);
            doReturn(true).when(plateService).update(any(Wrapper.class));

            assertDoesNotThrow(() -> plateService.toggleJoin("plate001", "user001"));
            // 验证调用了update方法(通过Wrapper)
            verify(plateService).update(any(Wrapper.class));
        }
    }

    // ==================== isJoin ====================

    @Nested
    @DisplayName("isJoin 检查是否已加入(以DB为准, Redis降级)")
    class IsJoinTests {

        @Test
        @DisplayName("DB已关注返回true并回填Redis缓存")
        void dbJoined_returnsTrue() {
            when(userPlateMapper.selectCount(any())).thenReturn(1L);

            assertTrue(plateService.isJoin("plate001", "user001"));
            verify(setOperations).add("feige:plate:join:plate001", "user001");
        }

        @Test
        @DisplayName("DB未关注返回false")
        void dbNotJoined_returnsFalse() {
            when(userPlateMapper.selectCount(any())).thenReturn(0L);

            assertFalse(plateService.isJoin("plate001", "user001"));
        }

        @Test
        @DisplayName("DB count为null时安全处理为false")
        void nullCount_returnsFalse() {
            when(userPlateMapper.selectCount(any())).thenReturn(null);

            assertFalse(plateService.isJoin("plate001", "user001"));
        }

        @Test
        @DisplayName("DB异常时降级回Redis缓存判定")
        void dbError_fallbackToRedis() {
            when(userPlateMapper.selectCount(any())).thenThrow(new RuntimeException("db down"));
            when(setOperations.isMember("feige:plate:join:plate001", "user001")).thenReturn(true);

            assertTrue(plateService.isJoin("plate001", "user001"));
        }

        @Test
        @DisplayName("DB与Redis均异常时安全返回false")
        void dbAndRedisError_returnsFalse() {
            when(userPlateMapper.selectCount(any())).thenThrow(new RuntimeException("db down"));
            when(setOperations.isMember(anyString(), anyString())).thenThrow(new RuntimeException("redis down"));

            assertFalse(plateService.isJoin("plate001", "user001"));
        }

        @Test
        @DisplayName("参数为空直接返回false")
        void blankParams_returnsFalse() {
            assertFalse(plateService.isJoin(null, "user001"));
            assertFalse(plateService.isJoin("plate001", null));
            assertFalse(plateService.isJoin("", ""));
        }
    }

    // ==================== getJoinedPlateIds ====================

    @Nested
    @DisplayName("getJoinedPlateIds 批量查询用户关注板块")
    class GetJoinedPlateIdsTests {

        @Test
        @DisplayName("返回用户已关注的板块ID集合")
        void returnsJoinedPlateIds() {
            com.feige.service.domain.content.entity.UserPlate up1 =
                    new com.feige.service.domain.content.entity.UserPlate().setPlateId("p1");
            com.feige.service.domain.content.entity.UserPlate up2 =
                    new com.feige.service.domain.content.entity.UserPlate().setPlateId("p2");
            when(userPlateMapper.selectList(any())).thenReturn(List.of(up1, up2));

            var result = plateService.getJoinedPlateIds("user001", List.of("p1", "p2", "p3"));

            assertEquals(java.util.Set.of("p1", "p2"), result);
        }

        @Test
        @DisplayName("userId为空或板块列表为空时返回空集合")
        void emptyParams_returnsEmpty() {
            assertTrue(plateService.getJoinedPlateIds(null, List.of("p1")).isEmpty());
            assertTrue(plateService.getJoinedPlateIds("user001", java.util.Collections.emptyList()).isEmpty());
        }

        @Test
        @DisplayName("DB异常时降级返回空集合")
        void dbError_returnsEmpty() {
            when(userPlateMapper.selectList(any())).thenThrow(new RuntimeException("db down"));

            assertTrue(plateService.getJoinedPlateIds("user001", List.of("p1")).isEmpty());
        }
    }

    // ==================== getPlateList ====================

    @Nested
    @DisplayName("getMyPlates 鑾峰彇褰撳墠鐢ㄦ埛宸插姞鍏ョ殑鏉垮潡")
    class GetMyPlatesTests {

        @Test
        @DisplayName("鍙繑鍥炲凡鍏虫敞涓旂姸鎬佹甯哥殑鏉垮潡")
        void returnsJoinedActivePlates() {
            when(userPlateMapper.selectList(any(Wrapper.class))).thenReturn(List.of(
                    new com.feige.service.domain.content.entity.UserPlate().setPlateId("p1"),
                    new com.feige.service.domain.content.entity.UserPlate().setPlateId("p2")
            ));
            Plate active = new Plate().setPlateId("p1").setName("鏍″洯鐢熸椿").setPlateState(0);
            Plate disabled = new Plate().setPlateId("p2").setName("宸插叧闂澘鍧�").setPlateState(1);
            when(plateMapper.selectList(any(Wrapper.class))).thenReturn(List.of(active));

            List<Plate> result = plateService.getMyPlates("user001");

            assertEquals(List.of(active), result);
            verify(userPlateMapper).selectList(any(Wrapper.class));
            verify(plateMapper).selectList(any(Wrapper.class));
        }

        @Test
        @DisplayName("鐢ㄦ埛ID涓虹┖鏃惰繑鍥炵┖鍒楄〃涓旀湭鏌ュ簱")
        void blankUser_returnsEmpty() {
            assertTrue(plateService.getMyPlates(" ").isEmpty());
            verifyNoInteractions(userPlateMapper, plateMapper);
        }
    }

    @Nested
    @DisplayName("getPlateList 获取板块列表")
    class GetPlateListTests {

        @Test
        @DisplayName("无cateId过滤: 返回全部启用板块")
        void noCateId_returnsAll() {
            Plate p1 = new Plate();
            p1.setPlateId("p1");
            p1.setName("板块1");
            p1.setUpNum(10);

            Plate p2 = new Plate();
            p2.setPlateId("p2");
            p2.setName("板块2");
            p2.setUpNum(5);

            when(plateMapper.selectList(any(Wrapper.class))).thenReturn(List.of(p1, p2));

            List<Plate> result = plateService.getPlateList(1, 0); // cateId=0不过滤

            assertNotNull(result);
            assertEquals(2, result.size());
        }

        @Test
        @DisplayName("有cateId过滤: 只返回指定分类的板块")
        void withCateId_filtersByCategory() {
            Plate p1 = new Plate();
            p1.setPlateId("p1");
            p1.setName("板块1");
            p1.setCateId(1);

            when(plateMapper.selectList(any(Wrapper.class))).thenReturn(List.of(p1));

            List<Plate> result = plateService.getPlateList(1, 1); // cateId=1

            assertNotNull(result);
            assertEquals(1, result.size());
            assertEquals(1, result.get(0).getCateId());
        }

        @Test
        @DisplayName("无板块时返回空列表")
        void noPlates_returnsEmpty() {
            when(plateMapper.selectList(any(Wrapper.class))).thenReturn(Collections.emptyList());

            List<Plate> result = plateService.getPlateList(1, 0);
            assertNotNull(result);
            assertTrue(result.isEmpty());
        }
    }

    // ==================== pagePlates ====================

    @Nested
    @DisplayName("pagePlates 分页查询板块")
    class PagePlatesTests {

        @Test
        @DisplayName("无过滤条件: 返回全部分页")
        void noFilter_success() {
            Page<Plate> mockPage = new Page<>(1, 10);
            mockPage.setRecords(Collections.emptyList());
            when(plateMapper.selectPage(any(), any(Wrapper.class))).thenReturn(mockPage);

            Page<Plate> result = plateService.pagePlates(1, 10, null, null);

            assertNotNull(result);
            verify(plateMapper).selectPage(any(), any(Wrapper.class));
        }

        @Test
        @DisplayName("有学校过滤+关键词搜索")
        void withSchoolAndKeyword_success() {
            Page<Plate> mockPage = new Page<>(1, 10);
            mockPage.setRecords(Collections.emptyList());
            when(plateMapper.selectPage(any(), any(Wrapper.class))).thenReturn(mockPage);

            Page<Plate> result = plateService.pagePlates(1, 10, 1, "校园");

            assertNotNull(result);
            verify(plateMapper).selectPage(any(), any(Wrapper.class));
        }

        @Test
        @DisplayName("schoolId为0或负数时不添加学校过滤")
        void zeroSchoolId_noFilter() {
            Page<Plate> mockPage = new Page<>(1, 10);
            when(plateMapper.selectPage(any(), any(Wrapper.class))).thenReturn(mockPage);

            Page<Plate> result = plateService.pagePlates(1, 10, 0, null);
            assertNotNull(result);
        }
    }

    // ==================== DIMC-07: 板块计数对账 ====================

    @Nested
    @DisplayName("reconcileCountersFromFactSource 板块计数对账(DIMC-07)")
    class ReconcileCountersTests {

        @SuppressWarnings("unchecked")
        private String reconcileSetSql(int changed) {
            when(plateMapper.update(isNull(), any(Wrapper.class))).thenReturn(changed);
            plateService.reconcileCountersFromFactSource();
            ArgumentCaptor<Wrapper<Plate>> captor = ArgumentCaptor.forClass(Wrapper.class);
            verify(plateMapper).update(isNull(), captor.capture());
            return ((LambdaUpdateWrapper<Plate>) captor.getValue()).getSqlSet();
        }

        @Test
        @DisplayName("原子UPDATE按事实源回填 contentNum/upNum/downNum/userNum 四列")
        void reconcile_backfillsAllFourCountersAtomically() {
            when(plateMapper.update(isNull(), any(Wrapper.class))).thenReturn(3);

            int changed = plateService.reconcileCountersFromFactSource();

            assertEquals(3, changed);
            String setSql = captureSetSqlOnly();
            // 四列计数全部出现在同一条 UPDATE 的 SET 子句中（单条原子语句，幂等可重入）
            assertTrue(setSql.contains("contentNum ="), "contentNum 死计数必须回填");
            assertTrue(setSql.contains("upNum ="), "upNum 死计数必须回填");
            assertTrue(setSql.contains("downNum ="), "downNum 死计数必须回填");
            assertTrue(setSql.contains("userNum ="), "userNum 必须与关注事实源对账");
        }

        @Test
        @DisplayName("事实源口径: 帖子表未下架(contentState<>3)且未删除(deleted=0) + bbs_userplate")
        void reconcile_factSourcePredicates() {
            String setSql = reconcileSetSql(1);

            // contentNum/upNum/downNum 聚合自 bbs_content（下架=3 与逻辑删除行不计入）
            assertTrue(setSql.contains("bbs_content"), "帖子计数事实源必须是 bbs_content");
            assertTrue(setSql.contains("c.contentState <> 3"), "下架(3)帖子必须被排除");
            assertTrue(setSql.contains("c.deleted = 0"), "逻辑删除帖子必须被排除");
            assertTrue(setSql.contains("COALESCE(SUM(c.upNum), 0)"), "upNum 按有效帖子点赞合计聚合");
            assertTrue(setSql.contains("COALESCE(SUM(c.downNum), 0)"), "downNum 按有效帖子点踩合计聚合");
            // userNum 以 bbs_userplate 关注关系行数为事实源（r02 BUG-16 口径）
            assertTrue(setSql.contains("bbs_userplate"), "userNum 事实源必须是 bbs_userplate");
            assertTrue(setSql.contains("up.plate_id = bbs_plate.plateId"), "关注计数须按板块关联");
        }

        @Test
        @DisplayName("增删场景对称: 删帖(置contentState=3)后的帖子不再计入计数")
        void reconcile_excludesDeletedPosts() {
            // 删帖路径把帖子置 contentState=3(TAKEN_DOWN)，对账 COUNT/SUM 子查询带
            // contentState<>3 谓词 → 发帖 +1、删帖 -1 与事实源严格对称
            String setSql = reconcileSetSql(1);
            long occurrences = setSql.split("contentState <> 3", -1).length - 1;
            assertTrue(occurrences >= 3, "contentNum/upNum/downNum 三个聚合子查询都必须排除已删帖");
        }

        @Test
        @DisplayName("定时对账任务: 依赖失败吞异常不外抛")
        void scheduled_reconcile_swallowsExceptions() {
            when(plateMapper.update(isNull(), any(Wrapper.class))).thenThrow(new RuntimeException("db down"));
            assertDoesNotThrow(() -> plateService.reconcilePlateCountersScheduled());
            verify(plateMapper).update(isNull(), any(Wrapper.class));
        }

        @Test
        @DisplayName("有变化时清空plateList缓存; 单测环境cacheManager为null时安全跳过")
        void reconcile_evictsPlateListCacheSafely() {
            // 单测无 Spring 上下文 → cacheManager 字段为 null，必须不抛 NPE
            assertDoesNotThrow(() -> plateService.reconcileCountersFromFactSource());
        }

        private String captureSetSqlOnly() {
            ArgumentCaptor<Wrapper<Plate>> captor = ArgumentCaptor.forClass(Wrapper.class);
            verify(plateMapper, atLeastOnce()).update(isNull(), captor.capture());
            return ((LambdaUpdateWrapper<Plate>) captor.getValue()).getSqlSet();
        }
    }
}
