package com.feige.service;

import com.feige.service.domain.course.entity.CourseTable;
import com.feige.service.domain.course.mapper.CourseTableMapper;
import com.feige.service.domain.course.service.impl.CourseImportServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 课表导入服务单元测试 — 重点覆盖导入去重逻辑。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class CourseImportServiceUnitTest {

    @Mock
    private CourseTableMapper courseTableMapper;

    private CourseImportServiceImpl courseImportService;

    @BeforeEach
    void setUp() {
        courseImportService = new CourseImportServiceImpl(courseTableMapper);
    }

    @Test
    @DisplayName("importFromJson: 新课程正常插入")
    void importJson_newCourse_inserts() {
        String json = "[{\"courseName\":\"高等数学\",\"teacherName\":\"张老师\",\"weekDay\":1,"
                + "\"sectionStart\":1,\"sectionEnd\":2,\"startWeek\":1,\"endWeek\":16,\"location\":\"A101\"}]";
        when(courseTableMapper.selectCount(any())).thenReturn(0L);
        when(courseTableMapper.insert(any(CourseTable.class))).thenReturn(1);

        List<Map<String, Object>> result = courseImportService.importFromJson(json, "user001", 1);

        assertEquals(1, result.size());
        assertEquals("success", result.get(0).get("status"));
        verify(courseTableMapper).insert(any(CourseTable.class));
    }

    @Test
    @DisplayName("importFromJson: 重复课程跳过插入(去重生效)")
    void importJson_duplicateCourse_skips() {
        String json = "[{\"courseName\":\"高等数学\",\"weekDay\":1,\"sectionStart\":1,"
                + "\"sectionEnd\":2,\"startWeek\":1,\"endWeek\":16}]";
        when(courseTableMapper.selectCount(any())).thenReturn(1L); // 已存在

        List<Map<String, Object>> result = courseImportService.importFromJson(json, "user001", 1);

        assertEquals(1, result.size());
        assertEquals("duplicate", result.get(0).get("status"));
        verify(courseTableMapper, never()).insert(any(CourseTable.class));
    }

    @Test
    @DisplayName("importFromJson: 混合新课程与重复课程")
    void importJson_mixedCourses() {
        String json = "[{\"courseName\":\"高数\",\"weekDay\":1,\"sectionStart\":1,\"sectionEnd\":2},"
                + "{\"courseName\":\"英语\",\"weekDay\":2,\"sectionStart\":3,\"sectionEnd\":4}]";
        when(courseTableMapper.selectCount(any())).thenReturn(0L).thenReturn(1L);
        when(courseTableMapper.insert(any(CourseTable.class))).thenReturn(1);

        List<Map<String, Object>> result = courseImportService.importFromJson(json, "user001", 1);

        assertEquals(2, result.size());
        assertEquals("success", result.get(0).get("status"));
        assertEquals("duplicate", result.get(1).get("status"));
        verify(courseTableMapper, times(1)).insert(any(CourseTable.class));
    }

    @Test
    @DisplayName("importFromJson: 空JSON数组返回空结果")
    void importJson_emptyArray() {
        List<Map<String, Object>> result = courseImportService.importFromJson("[]", "user001", 1);
        assertTrue(result.isEmpty());
        verify(courseTableMapper, never()).insert(any(CourseTable.class));
    }
}
