package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.course.entity.CourseTable;
import com.feige.service.domain.course.mapper.CourseTableMapper;
import com.feige.service.domain.course.service.impl.CourseImportServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * CourseImportServiceImpl：Excel(SAX 全流程+真实文件)/JSON 导入/去重/周节次解析 全分支
 */
class CourseImportServiceCoverage2Test extends MybatisPlusTestBase {

    @Mock private CourseTableMapper courseTableMapper;

    private CourseImportServiceImpl service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new CourseImportServiceImpl(courseTableMapper, new ObjectMapper());
        when(courseTableMapper.selectList(any())).thenReturn(new ArrayList<>());
    }

    private byte[] buildWorkbook(List<List<String>> rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            var sheet = wb.createSheet("courses");
            for (int i = 0; i < rows.size(); i++) {
                var row = sheet.createRow(i);
                List<String> cells = rows.get(i);
                for (int c = 0; c < cells.size(); c++) {
                    if (cells.get(c) != null) {
                        row.createCell(c).setCellValue(cells.get(c));
                    }
                }
            }
            try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                wb.write(out);
                return out.toByteArray();
            }
        }
    }

    @Test
    void importFromExcel_fileTooLarge() {
        byte[] big = new byte[10 * 1024 * 1024 + 1];
        MockMultipartFile file = new MockMultipartFile("f", "t.xlsx", "x", big);
        assertThrows(BusinessException.class, () -> service.importFromExcel(file, "u1", 1));
    }

    @Test
    void importFromExcel_endToEnd_duplicateAndSuccess() throws Exception {
        // 已有课程 → 命中重复
        CourseTable existing = new CourseTable().setCourseName("数学")
                .setWeekDay(1).setSectionStart(1).setSectionEnd(2).setStartWeek(1).setEndWeek(16);
        when(courseTableMapper.selectList(any())).thenReturn(Collections.singletonList(existing));
        byte[] xlsx = buildWorkbook(java.util.Arrays.asList(
                java.util.Arrays.asList("课程名称", "课程代码", "教师", "学分", "类型", "周次", "星期", "节次", "地点"),
                java.util.Arrays.asList("数学", "M101", "王老师", "3", "必修", "1-16", "1", "1-2", "A101"),
                java.util.Arrays.asList("英语", "E201", "李老师", "2", "选修", "1,2,3", "2", "3", "B202"),
                java.util.Arrays.asList("物理", null, "张老师", "abc", "必修", "5", "3", "4-5", null)
        ));
        MockMultipartFile file = new MockMultipartFile("f", "t.xlsx", "x", xlsx);
        List<Map<String, Object>> results = service.importFromExcel(file, "u1", 1);
        assertEquals(3, results.size());
        assertEquals("duplicate", results.get(0).get("status"));
        assertEquals("success", results.get(1).get("status"));
        verify(courseTableMapper, times(2)).insert(any(CourseTable.class));
    }

    @Test
    void importFromExcel_noSheet_andInvalidFile() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                wb.write(out);
                MockMultipartFile empty = new MockMultipartFile("f", "e.xlsx", "x", out.toByteArray());
                assertThrows(BusinessException.class, () -> service.importFromExcel(empty, "u1", 1));
            }
        }
        MockMultipartFile garbage = new MockMultipartFile("f", "g.xlsx", "x", "not-an-xlsx".getBytes());
        assertThrows(BusinessException.class, () -> service.importFromExcel(garbage, "u1", 1));
    }

    @Test
    void importFromJson_branches() {
        String json = """
            [{"courseName":"高数","courseCode":"G1","credits":4,"weekDay":1,"sectionStart":1,"sectionEnd":2,"startWeek":1,"endWeek":16,"location":"L1","remark":"r"},
             {"courseName":"高数","courseCode":"G1","credits":4,"weekDay":1,"sectionStart":1,"sectionEnd":2,"startWeek":1,"endWeek":16},
             {"courseCode":"no-name"}]
            """;
        List<Map<String, Object>> results = service.importFromJson(json, "u1", 1);
        assertEquals(2, results.size());
        assertEquals("success", results.get(0).get("status"));
        assertEquals("duplicate", results.get(1).get("status"));
        verify(courseTableMapper, times(1)).insert(any(CourseTable.class));
        // 非法 JSON
        assertThrows(BusinessException.class, () -> service.importFromJson("{bad", "u1", 1));
    }

    @Test
    void getUserCourses() {
        CourseTable c = new CourseTable().setId("c1").setCourseName("英语").setWeekDay(2);
        when(courseTableMapper.selectList(any())).thenReturn(Collections.singletonList(c));
        List<Map<String, Object>> list = service.getUserCourses("u1");
        assertEquals(1, list.size());
        assertEquals("英语", list.get(0).get("courseName"));
    }

    @Test
    void handler_directDrive_skipHeaderAndWeeks() throws Exception {
        // 直接驱动私有内部类 CourseSheetHandler
        Class<?> handlerClass = Class.forName(
                "com.feige.service.domain.course.service.impl.CourseImportServiceImpl$CourseSheetHandler");
        Constructor<?> ctor = handlerClass.getDeclaredConstructor(CourseImportServiceImpl.class, Set.class, String.class, Integer.class);
        ctor.setAccessible(true);
        Set<String> keys = new HashSet<>();
        Object handler = ctor.newInstance(service, keys, "u1", 1);

        Method startRow = handlerClass.getDeclaredMethod("startRow", int.class);
        Method cell = handlerClass.getDeclaredMethod("cell", String.class, String.class, org.apache.poi.xssf.usermodel.XSSFComment.class);
        Method endRow = handlerClass.getDeclaredMethod("endRow", int.class);
        Method headerFooter = handlerClass.getDeclaredMethod("headerFooter", String.class, boolean.class, String.class);
        headerFooter.setAccessible(true); startRow.setAccessible(true); cell.setAccessible(true); endRow.setAccessible(true);

        startRow.invoke(handler, 0);
        cell.invoke(handler, "A1", "课程名称", null);
        endRow.invoke(handler, 0); // 表头行跳过
        headerFooter.invoke(handler, "text", true, "tag");

        // 数据行：周次 "1-16" 节次 "1-2"
        startRow.invoke(handler, 1);
        cell.invoke(handler, "A2", "数据结构", null);
        cell.invoke(handler, "F2", "1-16", null);
        cell.invoke(handler, "G2", "2", null);
        cell.invoke(handler, "H2", "1-2", null);
        endRow.invoke(handler, 1);

        Method getResults = handlerClass.getDeclaredMethod("getResults");
        getResults.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> results = (List<Map<String, Object>>) getResults.invoke(handler);
        assertEquals(1, results.size());
        assertEquals("success", results.get(0).get("status"));

        Method getCourses = handlerClass.getDeclaredMethod("getCoursesToInsert");
        getCourses.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<CourseTable> courses = (List<CourseTable>) getCourses.invoke(handler);
        assertEquals(1, courses.size());
        assertEquals(1, courses.get(0).getStartWeek());
        assertEquals(16, courses.get(0).getEndWeek());
        assertEquals(1, courses.get(0).getSectionStart());
        assertEquals(2, courses.get(0).getSectionEnd());
    }
}
