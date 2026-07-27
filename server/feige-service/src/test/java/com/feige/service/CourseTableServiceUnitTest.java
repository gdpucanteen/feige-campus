package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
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
}
