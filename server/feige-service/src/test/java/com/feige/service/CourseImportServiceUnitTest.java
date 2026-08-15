package com.feige.service;

import com.feige.service.domain.course.entity.CourseTable;
import com.feige.service.domain.course.mapper.CourseTableMapper;
import com.feige.service.domain.course.service.impl.CourseImportServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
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

    private final ObjectMapper objectMapper = new ObjectMapper();

    private CourseImportServiceImpl courseImportService;

    @BeforeEach
    void setUp() {
        courseImportService = new CourseImportServiceImpl(courseTableMapper, objectMapper);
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
        // INFRA-036: 去重使用 selectList 批量预加载，不是 selectCount
        CourseTable existing = new CourseTable();
        existing.setCourseName("高等数学");
        existing.setWeekDay(1);
        existing.setSectionStart(1);
        existing.setSectionEnd(2);
        existing.setStartWeek(1);
        existing.setEndWeek(16);
        when(courseTableMapper.selectList(any())).thenReturn(List.of(existing));

        String json = "[{\"courseName\":\"高等数学\",\"weekDay\":1,\"sectionStart\":1,"
                + "\"sectionEnd\":2,\"startWeek\":1,\"endWeek\":16}]";

        List<Map<String, Object>> result = courseImportService.importFromJson(json, "user001", 1);

        assertEquals(1, result.size());
        assertEquals("duplicate", result.get(0).get("status"));
        verify(courseTableMapper, never()).insert(any(CourseTable.class));
    }

    @Test
    @DisplayName("importFromJson: 混合新课程与重复课程")
    void importJson_mixedCourses() {
        // INFRA-036: 第二门课“英语”在已有列表中，应被去重
        CourseTable existing = new CourseTable();
        existing.setCourseName("英语");
        existing.setWeekDay(2);
        existing.setSectionStart(3);
        existing.setSectionEnd(4);
        existing.setStartWeek(null);
        existing.setEndWeek(null);
        when(courseTableMapper.selectList(any())).thenReturn(List.of(existing));
        when(courseTableMapper.insert(any(CourseTable.class))).thenReturn(1);

        String json = "[{\"courseName\":\"高数\",\"weekDay\":1,\"sectionStart\":1,\"sectionEnd\":2},"
                + "{\"courseName\":\"英语\",\"weekDay\":2,\"sectionStart\":3,\"sectionEnd\":4}]";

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

    @Test
    @DisplayName("importFromJson: 无效JSON抛出异常")
    void importJson_invalidJson_throwsException() {
        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> courseImportService.importFromJson("invalid json", "user001", 1));
    }

    @Test
    @DisplayName("importFromJson: 多门新课程全部插入")
    void importJson_multipleNewCourses_allInserted() {
        when(courseTableMapper.selectList(any())).thenReturn(List.of());
        when(courseTableMapper.insert(any(CourseTable.class))).thenReturn(1);
        String json = "[{\"courseName\":\"数学\"},{\"courseName\":\"英语\"},{\"courseName\":\"物理\"}]";
        List<Map<String, Object>> result = courseImportService.importFromJson(json, "user001", 1);
        assertEquals(3, result.size());
        assertEquals("success", result.get(0).get("status"));
        assertEquals("success", result.get(1).get("status"));
        assertEquals("success", result.get(2).get("status"));
    }

    @Test
    @DisplayName("importFromJson: 同批次内重复课程去重")
    void importJson_sameBatchDuplicate_deduplicated() {
        when(courseTableMapper.selectList(any())).thenReturn(List.of());
        when(courseTableMapper.insert(any(CourseTable.class))).thenReturn(1);
        String json = "[{\"courseName\":\"数学\",\"weekDay\":1,\"sectionStart\":1,\"sectionEnd\":2},"
                + "{\"courseName\":\"数学\",\"weekDay\":1,\"sectionStart\":1,\"sectionEnd\":2}]";
        List<Map<String, Object>> result = courseImportService.importFromJson(json, "user001", 1);
        assertEquals(2, result.size());
        assertEquals("success", result.get(0).get("status"));
        assertEquals("duplicate", result.get(1).get("status"));
    }

    @Test
    @DisplayName("importFromJson: courseName为null的条目被跳过")
    void importJson_nullCourseName_skipped() {
        when(courseTableMapper.selectList(any())).thenReturn(List.of());
        String json = "[{\"weekDay\":1}]";
        List<Map<String, Object>> result = courseImportService.importFromJson(json, "user001", 1);
        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("getUserCourses: 正常返回用户课程列表")
    void getUserCourses_normal_returnsList() {
        CourseTable course = new CourseTable();
        course.setId("ct001");
        course.setCourseName("高等数学");
        course.setWeekDay(1);
        course.setSectionStart(1);
        course.setSectionEnd(2);
        when(courseTableMapper.selectList(any())).thenReturn(List.of(course));
        List<Map<String, Object>> result = courseImportService.getUserCourses("user001");
        assertEquals(1, result.size());
        assertEquals("高等数学", result.get(0).get("courseName"));
    }

    @Test
    @DisplayName("getUserCourses: 无课程返回空列表")
    void getUserCourses_empty_returnsEmptyList() {
        when(courseTableMapper.selectList(any())).thenReturn(List.of());
        List<Map<String, Object>> result = courseImportService.getUserCourses("user001");
        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("importFromJson: 包含teacherName和location字段")
    void importJson_withTeacherAndLocation_success() {
        when(courseTableMapper.selectList(any())).thenReturn(List.of());
        when(courseTableMapper.insert(any(CourseTable.class))).thenReturn(1);
        String json = "[{\"courseName\":\"化学\",\"teacherName\":\"李老师\",\"location\":\"B202\"}]";
        List<Map<String, Object>> result = courseImportService.importFromJson(json, "user001", 1);
        assertEquals(1, result.size());
        assertEquals("success", result.get(0).get("status"));
    }
}
