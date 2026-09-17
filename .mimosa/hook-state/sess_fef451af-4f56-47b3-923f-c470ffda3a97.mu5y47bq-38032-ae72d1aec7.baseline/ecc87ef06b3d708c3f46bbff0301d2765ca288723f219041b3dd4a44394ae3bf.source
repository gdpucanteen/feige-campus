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
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.apache.poi.xssf.usermodel.XSSFComment;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.io.ByteArrayOutputStream;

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
    @DisplayName("importFromJson: 数据库存储异常转换为校验错误")
    void importJson_insertFailure_throwsValidationError() {
        when(courseTableMapper.selectList(any())).thenReturn(List.of());
        when(courseTableMapper.insert(any(CourseTable.class))).thenThrow(new IllegalStateException("db down"));

        var ex = assertThrows(com.feige.common.exception.BusinessException.class,
                () -> courseImportService.importFromJson("[{\"courseName\":\"数学\"}]", "user001", 1));

        assertEquals(com.feige.common.result.ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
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

    @Test
    @DisplayName("CourseSheetHandler: SAX单元格解析、去重和格式错误")
    @SuppressWarnings("unchecked")
    void courseSheetHandler_parsesRowsDeduplicatesAndSkipsMalformedData() throws Exception {
        Class<?> type = Class.forName(CourseImportServiceImpl.class.getName() + "$CourseSheetHandler");
        Constructor<?> constructor = type.getDeclaredConstructor(CourseImportServiceImpl.class, java.util.Set.class,
                String.class, Integer.class);
        constructor.setAccessible(true);
        Object handler = constructor.newInstance(courseImportService, new HashSet<String>(), "user001", 1);
        Method startRow = type.getDeclaredMethod("startRow", int.class);
        Method cell = type.getDeclaredMethod("cell", String.class, String.class, XSSFComment.class);
        Method endRow = type.getDeclaredMethod("endRow", int.class);
        Method getResults = type.getDeclaredMethod("getResults");
        Method getCourses = type.getDeclaredMethod("getCoursesToInsert");
        startRow.setAccessible(true);
        cell.setAccessible(true);
        endRow.setAccessible(true);
        getResults.setAccessible(true);
        getCourses.setAccessible(true);

        startRow.invoke(handler, 0);
        endRow.invoke(handler, 0);
        String[] values = {"数据结构", "CS101", "李老师", "3", "必修", "1-16", "2", "3-4", "A101"};
        startRow.invoke(handler, 1);
        for (int i = 0; i < values.length; i++) cell.invoke(handler, "" + (char) ('A' + i) + "2", values[i], null);
        endRow.invoke(handler, 1);
        startRow.invoke(handler, 2);
        for (int i = 0; i < values.length; i++) cell.invoke(handler, "" + (char) ('A' + i) + "3", values[i], null);
        endRow.invoke(handler, 2);
        startRow.invoke(handler, 3);
        cell.invoke(handler, "A4", "坏数据", null);
        // R07修复: 不规则离散周次 "1,2,5"（既非连续也非单双周）→ NumberFormatException → skipped
        // （旧的 "x,1" 清洗后为 "1"，新解析容错为单值，不再抛错）
        cell.invoke(handler, "F4", "1,2,5", null);
        cell.invoke(handler, "H4", "x-y", null);
        endRow.invoke(handler, 3);

        List<Map<String, Object>> results = (List<Map<String, Object>>) getResults.invoke(handler);
        List<CourseTable> courses = (List<CourseTable>) getCourses.invoke(handler);
        assertEquals(3, results.size());
        assertEquals("success", results.get(0).get("status"));
        assertEquals("duplicate", results.get(1).get("status"));
        assertEquals("skipped", results.get(2).get("status"));
        assertEquals(1, courses.size());
        assertEquals(1, courses.get(0).getStartWeek());
        assertEquals(16, courses.get(0).getEndWeek());
        assertEquals(3, courses.get(0).getSectionStart());
        assertEquals(4, courses.get(0).getSectionEnd());
    }

    @Test
    @DisplayName("importFromExcel: 使用真实XLSX流式解析并批量写入")
    void importExcel_validWorkbookParsesAndInsertsCourses() throws Exception {
        when(courseTableMapper.selectList(any())).thenReturn(List.of());
        when(courseTableMapper.insert(any(CourseTable.class))).thenReturn(1);
        byte[] workbook;
        try (XSSFWorkbook book = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = book.createSheet("课程");
            String[] header = {"课程名称", "课程代码", "教师", "学分", "类型", "周次", "星期", "节次", "地点"};
            var headerRow = sheet.createRow(0);
            for (int i = 0; i < header.length; i++) headerRow.createCell(i).setCellValue(header[i]);
            var row = sheet.createRow(1);
            String[] values = {"数据库", "CS201", "王老师", "3", "必修", "1-16", "2", "3-4", "B202"};
            for (int i = 0; i < values.length; i++) row.createCell(i).setCellValue(values[i]);
            book.write(output);
            workbook = output.toByteArray();
        }

        MockMultipartFile file = new MockMultipartFile("file", "courses.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", workbook);
        List<Map<String, Object>> result = courseImportService.importFromExcel(file, "user001", 1);

        assertEquals(1, result.size());
        assertEquals("success", result.get(0).get("status"));
        ArgumentCaptor<CourseTable> inserted = ArgumentCaptor.forClass(CourseTable.class);
        verify(courseTableMapper).insert(inserted.capture());
        assertEquals("数据库", inserted.getValue().getCourseName());
        assertEquals(1, inserted.getValue().getStartWeek());
        assertEquals(16, inserted.getValue().getEndWeek());
        assertEquals(3, inserted.getValue().getSectionStart());
        assertEquals(4, inserted.getValue().getSectionEnd());
    }

    @Test
    @DisplayName("importFromExcel/解析辅助方法-拒绝超大文件并处理空值与范围格式")
    void excelValidationAndParsingHelpersCoverBoundaryBranches() {
        MultipartFile oversized = mock(MultipartFile.class);
        when(oversized.getSize()).thenReturn(10L * 1024 * 1024 + 1);
        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> courseImportService.importFromExcel(oversized, "u1", 1));

        CourseTable course = new CourseTable();
        assertDoesNotThrow(() -> invoke("parseWeekRange", "1,3,5周", course));
        assertEquals(1, course.getStartWeek());
        assertEquals(5, course.getEndWeek());
        // R07-BUG-6: 单双周离散列表保留首尾并把标识写入 remark，不再静默拉平
        assertNotNull(course.getRemark());
        assertTrue(course.getRemark().contains("单周"));
        invoke("parseWeekRange", "9周", course);
        assertEquals(9, course.getStartWeek());
        assertEquals(9, course.getEndWeek());
        invoke("parseWeekRange", "bad", course);
        invoke("parseWeekRange", "1-", course);
        // R07-BUG-6: 双周列表
        CourseTable even = new CourseTable();
        assertDoesNotThrow(() -> invoke("parseWeekRange", "2,4,6,8周(双周)", even));
        assertEquals(2, even.getStartWeek());
        assertEquals(8, even.getEndWeek());
        assertTrue(even.getRemark().contains("双周"));
        // R07-BUG-6: "1-16周(单周)" 括号标识先提取，展开后过滤为奇数周
        CourseTable oddRange = new CourseTable();
        assertDoesNotThrow(() -> invoke("parseWeekRange", "1-16周(单周)", oddRange));
        assertEquals(1, oddRange.getStartWeek());
        assertEquals(15, oddRange.getEndWeek());
        assertTrue(oddRange.getRemark().contains("单周"));
        invoke("parseSectionRange", "6", course);
        assertEquals(6, course.getSectionStart());
        assertEquals(6, course.getSectionEnd());
        // R07-BUG-6: 逗号节次不再拼接 — "5,6节" → 5..6；不规则离散 "1,3,5节" 显式失败标记 skipped
        CourseTable comma = new CourseTable();
        assertDoesNotThrow(() -> invoke("parseSectionRange", "5,6节", comma));
        assertEquals(5, comma.getSectionStart());
        assertEquals(6, comma.getSectionEnd());
        CourseTable irregular = new CourseTable();
        assertThrows(NumberFormatException.class, () -> invoke("parseSectionRange", "1,3,5节", irregular));
        CourseTable irregularWeeks = new CourseTable();
        assertThrows(NumberFormatException.class, () -> invoke("parseWeekRange", "1,2,5周", irregularWeeks));

        assertNull(invoke("getColDouble", List.of("not-a-number"), 0));
        assertNull(invoke("getColDouble", List.of(), 0));
        assertNull(invoke("getColInt", List.of("letters"), 0));
        assertNull(invoke("getColInt", List.of(), 0));
        assertEquals("#4f46e5", invoke("generateColor", (Object) null));
    }

    @SuppressWarnings("unchecked")
    private <T> T invoke(String method, Object... args) {
        return (T) org.springframework.test.util.ReflectionTestUtils.invokeMethod(courseImportService, method, args);
    }
}
