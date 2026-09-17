package com.feige.service.domain.course.service;

import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * 课表导入Service接口
 */
public interface CourseImportService {

    /**
     * 从Excel文件导入课表
     */
    List<Map<String, Object>> importFromExcel(MultipartFile file, String userId, Integer schoolId);

    /**
     * 从JSON导入课表
     */
    List<Map<String, Object>> importFromJson(String json, String userId, Integer schoolId);

    /**
     * 获取用户课表
     */
    List<Map<String, Object>> getUserCourses(String userId);
}
