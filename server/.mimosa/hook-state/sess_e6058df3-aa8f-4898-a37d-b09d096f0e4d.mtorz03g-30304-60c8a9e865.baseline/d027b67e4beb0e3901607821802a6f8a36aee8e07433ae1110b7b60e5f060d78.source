package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.course.service.CourseImportService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("课表导入控制器测试")
class CourseImportControllerTest {

    @InjectMocks
    private CourseImportController courseImportController;

    @Mock
    private CourseImportService courseImportService;

    @Mock
    private HttpServletRequest request;

    @Test
    @DisplayName("正常场景 - Excel导入课表成功")
    void testImportExcel_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1L);
        MockMultipartFile file = new MockMultipartFile("file", "课表.xlsx", "application/vnd.ms-excel", "data".getBytes());
        when(courseImportService.importFromExcel(any(), eq("user001"), eq(1)))
                .thenReturn(List.of(Map.of("course", "数学")));

        CommonResult<List<Map<String, Object>>> result = courseImportController.importExcel(file, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 非Excel文件抛出异常")
    void testImportExcel_wrongFormat_throwsException() {
        when(request.getAttribute("userId")).thenReturn("user001");
        MockMultipartFile file = new MockMultipartFile("file", "课表.txt", "text/plain", "data".getBytes());

        assertThrows(com.feige.common.exception.BusinessException.class, () ->
                courseImportController.importExcel(file, request));
    }

    @Test
    @DisplayName("参数校验 - 空文件抛出异常")
    void testImportExcel_emptyFile_throwsException() {
        when(request.getAttribute("userId")).thenReturn("user001");
        MockMultipartFile file = new MockMultipartFile("file", "课表.xlsx", "application/vnd.ms-excel", "".getBytes());

        assertThrows(com.feige.common.exception.BusinessException.class, () ->
                courseImportController.importExcel(file, request));
    }

    @Test
    @DisplayName("正常场景 - JSON导入课表成功")
    void testImportJson_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1L);
        when(courseImportService.importFromJson(any(), eq("user001"), eq(1)))
                .thenReturn(List.of(Map.of("course", "数学")));

        CommonResult<List<Map<String, Object>>> result = courseImportController.importJson("[{\"course\":\"数学\"}]", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 空JSON抛出异常")
    void testImportJson_empty_throwsException() {
        when(request.getAttribute("userId")).thenReturn("user001");

        assertThrows(com.feige.common.exception.BusinessException.class, () ->
                courseImportController.importJson("  ", request));
    }

    @Test
    @DisplayName("参数校验 - JSON过大抛出异常")
    void testImportJson_tooLarge_throwsException() {
        when(request.getAttribute("userId")).thenReturn("user001");
        String largeJson = "a".repeat(500 * 1024 + 1);

        assertThrows(com.feige.common.exception.BusinessException.class, () ->
                courseImportController.importJson(largeJson, request));
    }

    @Test
    @DisplayName("正常场景 - 获取用户课表")
    void testGetMyCourses_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(courseImportService.getUserCourses("user001"))
                .thenReturn(List.of(Map.of("course", "数学")));

        CommonResult<List<Map<String, Object>>> result = courseImportController.getMyCourses(request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - schoolId为null时Excel导入")
    void testImportExcel_schoolIdNull() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        MockMultipartFile file = new MockMultipartFile("file", "课表.xlsx", "application/vnd.ms-excel", "data".getBytes());
        when(courseImportService.importFromExcel(any(), eq("user001"), isNull()))
                .thenReturn(List.of());

        CommonResult<List<Map<String, Object>>> result = courseImportController.importExcel(file, request);

        assertEquals(200, result.getCode());
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("参数校验 - .xls格式文件可正常导入")
    void testImportExcel_xlsFormat_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1L);
        MockMultipartFile file = new MockMultipartFile("file", "课表.xls", "application/vnd.ms-excel", "data".getBytes());
        when(courseImportService.importFromExcel(any(), eq("user001"), eq(1)))
                .thenReturn(List.of());

        CommonResult<List<Map<String, Object>>> result = courseImportController.importExcel(file, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - filename为null时抛出异常")
    void testImportExcel_nullFilename_throwsException() {
        when(request.getAttribute("userId")).thenReturn("user001");
        // 创建一个 filename 为 null 的 MockMultipartFile
        org.springframework.web.multipart.MultipartFile file = mock(org.springframework.web.multipart.MultipartFile.class);
        when(file.getOriginalFilename()).thenReturn(null);

        assertThrows(com.feige.common.exception.BusinessException.class, () ->
                courseImportController.importExcel(file, request));
    }

    @Test
    @DisplayName("边界条件 - JSON导入schoolId为null")
    void testImportJson_schoolIdNull() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(courseImportService.importFromJson(any(), eq("user001"), isNull()))
                .thenReturn(List.of());

        CommonResult<List<Map<String, Object>>> result = courseImportController.importJson("[{\"course\":\"数学\"}]", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("兼容不同认证过滤器写入的 Integer schoolId")
    void testImportExcel_integerSchoolId() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        MockMultipartFile file = new MockMultipartFile("file", "课程.xlsx", "application/vnd.ms-excel", "data".getBytes());
        when(courseImportService.importFromExcel(any(), eq("user001"), eq(1)))
                .thenReturn(List.of());

        CommonResult<List<Map<String, Object>>> result = courseImportController.importExcel(file, request);

        assertEquals(200, result.getCode());
    }
}
