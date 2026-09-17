package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.course.entity.CourseTable;
import com.feige.service.domain.course.mapper.CourseTableMapper;
import com.feige.service.domain.course.service.impl.CourseTableServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * CourseTableServiceImpl：pageCoursesForAdmin(权限/校区过滤)/addCourse(schoolId 兜底)
 */
class CourseTableServiceCoverage2Test extends MybatisPlusTestBase {

    @Mock private CourseTableMapper courseTableMapper;

    private CourseTableServiceImpl service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = spy(new CourseTableServiceImpl());
        ReflectionTestUtils.setField(service, "baseMapper", courseTableMapper);
        doReturn(true).when(service).save(any(CourseTable.class));
    }

    @Test
    void pageCoursesForAdmin_branches() {
        Page<CourseTable> page = new Page<>(1, 10);
        doReturn(page).when(service).page(any(Page.class), any());
        assertSame(page, service.pageCoursesForAdmin(1, 10, 3, "数学"));
        assertSame(page, service.pageCoursesForAdmin(1, 10, null, null));
        assertSame(page, service.pageCoursesForAdmin(1, 10, 0, ""));
        verify(service, times(3)).page(any(Page.class), any());
    }

    @Test
    void addCourse_branches() {
        CourseTable withSchool = new CourseTable().setSchoolId(5);
        service.addCourse(withSchool);
        assertEquals(5, withSchool.getSchoolId());
        // schoolId 为空 → 无当前学校 → 0
        CourseTable noSchool = new CourseTable();
        service.addCourse(noSchool);
        assertEquals(0, noSchool.getSchoolId());
        verify(service, times(2)).save(any(CourseTable.class));
    }
}
