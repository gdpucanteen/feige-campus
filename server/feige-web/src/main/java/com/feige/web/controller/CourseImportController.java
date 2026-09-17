package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.course.service.CourseImportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import com.feige.web.util.RequestAttributes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * 课表导入控制器
 * 路径: /v1/course/import
 */
@Slf4j
@RestController
@RequestMapping("/v1/course/import")
@RequiredArgsConstructor
@Tag(name = "课表导入", description = "Excel/JSON导入课表")
public class CourseImportController {

    private final CourseImportService courseImportService;

    @Operation(summary = "Excel导入课表")
    @PostMapping("/excel")
    @com.feige.web.security.RateLimit(key = "user", limit = 3, window = 300, name = "course-import-excel")
    public CommonResult<List<Map<String, Object>>> importExcel(
            @RequestParam("file") MultipartFile file,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Long schoolId = RequestAttributes.schoolId(request.getAttribute("schoolId"));
        // Bug#20修复: 校验文件类型，防止上传非Excel文件导致解析异常
        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null || (!originalFilename.endsWith(".xlsx") && !originalFilename.endsWith(".xls"))) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "仅支持 .xlsx 和 .xls 格式的Excel文件");
        }
        if (file.isEmpty()) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "文件不能为空");
        }
        return CommonResult.ok(courseImportService.importFromExcel(file, userId, schoolId != null ? schoolId.intValue() : null), "导入成功");
    }

    @Operation(summary = "JSON导入课表")
    @PostMapping("/json")
    @com.feige.web.security.RateLimit(key = "user", limit = 3, window = 300, name = "course-import-json")
    public CommonResult<List<Map<String, Object>>> importJson(
            @RequestBody String json,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Long schoolId = RequestAttributes.schoolId(request.getAttribute("schoolId"));
        // Bug#20修复: 限制JSON体大小，防止超大请求导致OOM
        if (json == null || json.trim().isEmpty()) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "JSON数据不能为空");
        }
        if (json.length() > 500 * 1024) { // 500KB限制
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "JSON数据过大，请减少课程数量后分批导入");
        }
        return CommonResult.ok(courseImportService.importFromJson(json, userId, schoolId != null ? schoolId.intValue() : null), "导入成功");
    }

    @Operation(summary = "获取用户课表")
    @GetMapping("/list")
    public CommonResult<List<Map<String, Object>>> getMyCourses(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(courseImportService.getUserCourses(userId));
    }
}
