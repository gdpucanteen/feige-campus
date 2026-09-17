package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.course.entity.CourseTable;
import com.feige.service.domain.course.mapper.CourseTableMapper;
import com.feige.service.domain.course.service.impl.CourseTableServiceImpl;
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

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 课程表服务单元测试
 *
 * 覆盖核心业务逻辑:
 *  - getCoursesByUserId: 按用户+学校查询课程
 *  - addCourse: 生成ID+时间戳+保存
 *  - deleteCourse: 不存在校验/IDOR权限校验/正常删除
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
@SuppressWarnings("unchecked")
class CourseTableServiceUnitTest extends MybatisPlusTestBase {

    @Mock private CourseTableMapper courseTableMapper;

    private CourseTableServiceImpl courseTableService;

    @BeforeEach
    void setUp() {
        courseTableService = spy(new CourseTableServiceImpl());
        ReflectionTestUtils.setField(courseTableService, "baseMapper", courseTableMapper);
        lenient().when(courseTableMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());
    }

    // ==================== getCoursesByUserId ====================

    @Test
    @DisplayName("getCoursesByUserId: 查询用户课程列表")
    void getCoursesByUserId_success() {
        CourseTable c1 = new CourseTable();
        c1.setId("c1");
        c1.setUserId("user001");
        c1.setWeekDay(1);
        c1.setSectionStart(1);

        when(courseTableMapper.selectList(any(Wrapper.class))).thenReturn(List.of(c1));

        List<CourseTable> result = courseTableService.getCoursesByUserId("user001", 1);

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals("c1", result.get(0).getId());
    }

    @Test
    @DisplayName("getCoursesByUserId: 无课程返回空列表")
    void getCoursesByUserId_empty() {
        when(courseTableMapper.selectList(any(Wrapper.class))).thenReturn(java.util.Collections.emptyList());

        List<CourseTable> result = courseTableService.getCoursesByUserId("user001", 1);
        assertTrue(result.isEmpty());
    }

    // ==================== addCourse ====================

    @Test
    @DisplayName("addCourse: 生成ID+时间戳+保存")
    void addCourse_success() {
        CourseTable course = new CourseTable();
        course.setUserId("user001");
        course.setSchoolId(1);
        course.setWeekDay(1);
        course.setSectionStart(1);
        course.setCourseName("高等数学");

        when(courseTableMapper.insert(any(CourseTable.class))).thenReturn(1);

        CourseTable result = courseTableService.addCourse(course);

        assertNotNull(result.getId());
        assertNotNull(result.getCreateTime());
        assertNotNull(result.getUpdateTime());
        verify(courseTableMapper).insert(any(CourseTable.class));
    }

    @Test
    @DisplayName("T3.2 addCourse: schoolId 为 null 时补默认值（无请求上下文时设为0）")
    void addCourse_nullSchoolId_setsDefault() {
        CourseTable course = new CourseTable();
        course.setUserId("user001");
        course.setCourseName("线性代数");
        // schoolId 不设置（null）

        when(courseTableMapper.insert(any(CourseTable.class))).thenReturn(1);

        CourseTable result = courseTableService.addCourse(course);

        assertNotNull(result.getId());
        // 无 HTTP 请求上下文时 SecurityUtils.getCurrentSchoolId() 返回 null，应设为 0
        assertNotNull(result.getSchoolId());
        assertEquals(0, result.getSchoolId());
        verify(courseTableMapper).insert(any(CourseTable.class));
    }

    @Test
    @DisplayName("T3.2 addCourse: schoolId 已设置时保留不覆盖")
    void addCourse_schoolIdPreserved() {
        CourseTable course = new CourseTable();
        course.setUserId("user001");
        course.setSchoolId(3); // 已设置
        course.setCourseName("离散数学");

        when(courseTableMapper.insert(any(CourseTable.class))).thenReturn(1);

        CourseTable result = courseTableService.addCourse(course);

        assertEquals(3, result.getSchoolId()); // 保留原值
        verify(courseTableMapper).insert(any(CourseTable.class));
    }

    // ==================== deleteCourse ====================

    @Nested
    @DisplayName("deleteCourse 删除课程")
    class DeleteCourseTests {

        @Test
        @DisplayName("课程不存在时抛出异常")
        void notFound_throwsException() {
            when(courseTableMapper.selectById("c1")).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> courseTableService.deleteCourse("c1", "user001"));
            assertTrue(ex.getMessage().contains("不存在"));
        }

        @Test
        @DisplayName("非本人课程(IDOR防护)时抛出FORBIDDEN")
        void notOwner_throwsException() {
            CourseTable course = new CourseTable();
            course.setId("c1");
            course.setUserId("user002"); // 他人课程

            when(courseTableMapper.selectById("c1")).thenReturn(course);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> courseTableService.deleteCourse("c1", "user001"));
            assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("无权"));
        }

        @Test
        @DisplayName("正常删除本人课程")
        void ownerDelete_success() {
            CourseTable course = new CourseTable();
            course.setId("c1");
            course.setUserId("user001");

            when(courseTableMapper.selectById("c1")).thenReturn(course);
            doReturn(true).when(courseTableService).removeById("c1");

            boolean result = courseTableService.deleteCourse("c1", "user001");

            assertTrue(result);
            verify(courseTableService).removeById("c1");
        }
    }

    // ==================== updateCourse (P1-7) ====================

    @Nested
    @DisplayName("updateCourse 编辑课程")
    class UpdateCourseTests {

        @Test
        @DisplayName("课程不存在时抛出异常")
        void notFound_throwsException() {
            when(courseTableMapper.selectById("c1")).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> courseTableService.updateCourse("c1", "user001", new CourseTable()));
            assertTrue(ex.getMessage().contains("不存在"));
        }

        @Test
        @DisplayName("非本人课程(IDOR防护)时抛出FORBIDDEN")
        void notOwner_throwsException() {
            CourseTable course = new CourseTable();
            course.setId("c1");
            course.setUserId("user002");

            when(courseTableMapper.selectById("c1")).thenReturn(course);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> courseTableService.updateCourse("c1", "user001", new CourseTable()));
            assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("无权"));
        }

        @Test
        @DisplayName("正常更新: 白名单字段变更, userId/schoolId 不被覆盖, updateTime 刷新")
        void ownerUpdate_success() {
            CourseTable course = new CourseTable();
            course.setId("c1");
            course.setUserId("user001");
            course.setSchoolId(3);
            course.setCourseName("旧课名");

            CourseTable updates = new CourseTable();
            updates.setCourseName("新课名");
            updates.setWeekDay(2);
            updates.setSectionStart(3);
            updates.setSectionEnd(4);
            updates.setLocation("新教室");

            when(courseTableMapper.selectById("c1")).thenReturn(course);
            doReturn(true).when(courseTableService).updateById(any(CourseTable.class));

            CourseTable result = courseTableService.updateCourse("c1", "user001", updates);

            assertEquals("新课名", result.getCourseName());
            assertEquals(2, result.getWeekDay());
            assertEquals("新教室", result.getLocation());
            // 归属与校区维度不可被编辑请求篡改
            assertEquals("user001", result.getUserId());
            assertEquals(3, result.getSchoolId());
            assertNotNull(result.getUpdateTime());
            verify(courseTableService).updateById(any(CourseTable.class));
        }

        @Test
        @DisplayName("V7-R1-8 并发删除守卫: updateById 影响 0 行且重查不存在 → NOT_FOUND")
        void concurrentDeleted_notFound() {
            CourseTable course = new CourseTable();
            course.setId("c1");
            course.setUserId("user001");

            // 第一次=归属校验命中；第二次=updateById 影响 0 行后的重查已被并发删除
            when(courseTableMapper.selectById("c1")).thenReturn(course).thenReturn(null);
            doReturn(false).when(courseTableService).updateById(any(CourseTable.class));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> courseTableService.updateCourse("c1", "user001", new CourseTable()));

            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("删除") || ex.getMessage().contains("不存在"),
                    "并发删除场景应返回不存在语义");
        }

        @Test
        @DisplayName("V7-R1-8 并发变更守卫: updateById 影响 0 行但仍可见 → CONFLICT 提示重试，不假成功")
        void concurrentModified_conflictRetryHint() {
            CourseTable course = new CourseTable();
            course.setId("c1");
            course.setUserId("user001");

            // 归属校验与重查均命中（课程仍存在，只是更新未生效的极端竞态）
            when(courseTableMapper.selectById("c1")).thenReturn(course);
            doReturn(false).when(courseTableService).updateById(any(CourseTable.class));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> courseTableService.updateCourse("c1", "user001", new CourseTable()));

            assertEquals(ErrorCode.CONFLICT.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("重试"));
        }
    }

    // ==================== getCoursesByUserId 边界场景 ====================

    @Test
    @DisplayName("getCoursesByUserId: null userId 返回空列表")
    void getCoursesByUserId_nullUserId_returnsEmpty() {
        when(courseTableMapper.selectList(any(Wrapper.class))).thenReturn(java.util.Collections.emptyList());
        List<CourseTable> result = courseTableService.getCoursesByUserId(null, 1);
        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("getCoursesByUserId: 多课程返回完整列表")
    void getCoursesByUserId_multipleCourses() {
        CourseTable c1 = new CourseTable();
        c1.setId("c1");
        c1.setCourseName("高等数学");
        CourseTable c2 = new CourseTable();
        c2.setId("c2");
        c2.setCourseName("线性代数");
        when(courseTableMapper.selectList(any(Wrapper.class))).thenReturn(List.of(c1, c2));

        List<CourseTable> result = courseTableService.getCoursesByUserId("user001", 1);
        assertEquals(2, result.size());
    }

    // ==================== addCourse 边界场景 ====================

    @Test
    @DisplayName("addCourse: null userId 时仍可添加")
    void addCourse_nullUserId_success() {
        CourseTable course = new CourseTable();
        course.setSchoolId(1);
        course.setWeekDay(1);
        course.setSectionStart(1);
        course.setCourseName("物理");

        when(courseTableMapper.insert(any(CourseTable.class))).thenReturn(1);

        CourseTable result = courseTableService.addCourse(course);
        assertNotNull(result.getId());
        verify(courseTableMapper).insert(any(CourseTable.class));
    }

    @Test
    @DisplayName("addCourse: 课程名为空时仍可添加(无校验)")
    void addCourse_emptyName_success() {
        CourseTable course = new CourseTable();
        course.setUserId("user001");
        course.setSchoolId(1);

        when(courseTableMapper.insert(any(CourseTable.class))).thenReturn(1);

        CourseTable result = courseTableService.addCourse(course);
        assertNotNull(result.getId());
        assertNotNull(result.getCreateTime());
    }

    @Test
    void schoolContextFillsMissingSchoolForReadAndWrite() {
        try (org.mockito.MockedStatic<com.feige.common.security.SecurityUtils> security =
                     org.mockito.Mockito.mockStatic(com.feige.common.security.SecurityUtils.class)) {
            security.when(com.feige.common.security.SecurityUtils::getCurrentSchoolId).thenReturn(6L);
            when(courseTableMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
            assertTrue(courseTableService.getCoursesByUserId("user001", 0).isEmpty());

            CourseTable course = new CourseTable().setUserId("user001").setSchoolId(0);
            when(courseTableMapper.insert(any(CourseTable.class))).thenReturn(1);
            assertEquals(6, courseTableService.addCourse(course).getSchoolId());
        }
    }

    @Test
    void adminCoursePagingSupportsSchoolKeywordAndUnscopedAdmin() {
        Page<CourseTable> page = new Page<>(1, 20);
        page.setTotal(1);
        when(courseTableMapper.selectPage(any(), any())).thenReturn(page);
        assertSame(page, courseTableService.pageCoursesForAdmin(1, 20, 3, "math"));

        try (org.mockito.MockedStatic<com.feige.common.security.SecurityUtils> security =
                     org.mockito.Mockito.mockStatic(com.feige.common.security.SecurityUtils.class)) {
            security.when(com.feige.common.security.SecurityUtils::isAdmin).thenReturn(true);
            assertSame(page, courseTableService.pageCoursesForAdmin(2, 10, null, null));
        }
        verify(courseTableMapper, times(2)).selectPage(any(), any());
    }
}
