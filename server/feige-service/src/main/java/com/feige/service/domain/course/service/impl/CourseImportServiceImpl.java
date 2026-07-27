package com.feige.service.domain.course.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.course.entity.CourseTable;
import com.feige.service.domain.course.mapper.CourseTableMapper;
import com.feige.service.domain.course.service.CourseImportService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.time.LocalDateTime;
import java.util.*;
import com.feige.common.utils.IdUtils;

/**
 * 课表导入Service实现
 * 
 * 支持两种导入方式:
 * 1. Excel (.xlsx) — 标准教务系统导出格式
 * 2. JSON — 自定义格式
 * 
 * Excel格式要求:
 * 列: 课程名称 | 课程代码 | 教师姓名 | 学分 | 课程类型 | 周次 | 星期 | 节次 | 地点
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CourseImportServiceImpl implements CourseImportService {

    private final CourseTableMapper courseTableMapper;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<Map<String, Object>> importFromExcel(MultipartFile file, String userId, Integer schoolId) {
        // Bug#79修复: 校验文件大小，防止大文件OOM
        if (file.getSize() > 10 * 1024 * 1024) { // 10MB限制
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "文件大小不能超过10MB");
        }
        List<Map<String, Object>> results = new ArrayList<>();
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(file.getBytes()))) {
            Sheet sheet = workbook.getSheetAt(0);
            // 跳过表头行
            // S4修复: 每行独立try-catch，单行解析失败只跳过该行，不影响整批导入
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) continue;

                try {
                    CourseTable course = new CourseTable();
                    course.setId(IdUtils.generateId());
                    course.setUserId(userId);
                    course.setSchoolId(schoolId);
                    course.setCourseName(getCellString(row.getCell(0)));
                    course.setCourseCode(getCellString(row.getCell(1)));
                    course.setTeacherName(getCellString(row.getCell(2)));
                    course.setCredits(getCellDouble(row.getCell(3)));
                    course.setCourseType(getCellString(row.getCell(4)));
                    course.setCourseColor(generateColor(course.getCourseName()));

                    // 解析周次: "1-16" → startWeek=1, endWeek=16
                    String weekStr = getCellString(row.getCell(5));
                    parseWeekRange(weekStr, course);

                    course.setWeekDay(getCellInt(row.getCell(6)));
                    String sectionStr = getCellString(row.getCell(7));
                    parseSectionRange(sectionStr, course);
                    course.setLocation(getCellString(row.getCell(8)));
                    course.setCreateTime(LocalDateTime.now());
                    course.setUpdateTime(LocalDateTime.now());

                    if (course.getCourseName() != null && !course.getCourseName().isEmpty()) {
                        if (isDuplicate(course)) {
                            Map<String, Object> r = new LinkedHashMap<>();
                            r.put("courseName", course.getCourseName());
                            r.put("status", "duplicate");
                            results.add(r);
                        } else {
                            courseTableMapper.insert(course);
                            Map<String, Object> r = new LinkedHashMap<>();
                            r.put("courseName", course.getCourseName());
                            r.put("status", "success");
                            results.add(r);
                        }
                    }
                } catch (NumberFormatException e) {
                    log.warn("课表导入第{}行格式错误，跳过: {}", i + 1, e.getMessage());
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("row", i + 1);
                    r.put("status", "skipped");
                    r.put("reason", "数据格式错误: " + e.getMessage());
                    results.add(r);
                } catch (Exception e) {
                    log.warn("课表导入第{}行处理异常，跳过: {}", i + 1, e.getMessage());
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("row", i + 1);
                    r.put("status", "skipped");
                    r.put("reason", e.getMessage());
                    results.add(r);
                }
            }
            log.info("课表导入完成: userId={}, count={}", userId, results.size());
        } catch (Exception e) {
            log.error("课表导入失败: userId={}", userId, e);
            // E2修复: 不向用户泄露内部异常信息
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "课表导入失败，请检查文件格式是否正确");
        }
        return results;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> importFromJson(String json, String userId, Integer schoolId) {
        List<Map<String, Object>> results = new ArrayList<>();
        try {
            List<Map<String, Object>> courses = objectMapper.readValue(json, List.class);
            for (Map<String, Object> item : courses) {
                CourseTable course = new CourseTable();
                course.setId(IdUtils.generateId());
                course.setUserId(userId);
                course.setSchoolId(schoolId);
                course.setCourseName((String) item.get("courseName"));
                course.setCourseCode((String) item.get("courseCode"));
                course.setTeacherName((String) item.get("teacherName"));
                course.setCredits(item.get("credits") != null ? ((Number) item.get("credits")).doubleValue() : null);
                course.setCourseType((String) item.get("courseType"));
                course.setCourseColor(generateColor(course.getCourseName()));
                course.setWeekDay(item.get("weekDay") != null ? ((Number) item.get("weekDay")).intValue() : null);
                course.setSectionStart(item.get("sectionStart") != null ? ((Number) item.get("sectionStart")).intValue() : null);
                course.setSectionEnd(item.get("sectionEnd") != null ? ((Number) item.get("sectionEnd")).intValue() : null);
                course.setStartWeek(item.get("startWeek") != null ? ((Number) item.get("startWeek")).intValue() : null);
                course.setEndWeek(item.get("endWeek") != null ? ((Number) item.get("endWeek")).intValue() : null);
                course.setLocation((String) item.get("location"));
                course.setRemark((String) item.get("remark"));
                course.setCreateTime(LocalDateTime.now());
                course.setUpdateTime(LocalDateTime.now());

                if (course.getCourseName() != null) {
                    if (isDuplicate(course)) {
                        Map<String, Object> r = new LinkedHashMap<>();
                        r.put("courseName", course.getCourseName());
                        r.put("status", "duplicate");
                        results.add(r);
                    } else {
                        courseTableMapper.insert(course);
                        Map<String, Object> r = new LinkedHashMap<>();
                        r.put("courseName", course.getCourseName());
                        r.put("status", "success");
                        results.add(r);
                    }
                }
            }
            log.info("JSON课表导入完成: userId={}, count={}", userId, results.size());
        } catch (Exception e) {
            log.error("JSON课表导入失败: userId={}", userId, e);
            // E2修复: 不向用户泄露内部异常信息
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "JSON解析失败，请检查数据格式");
        }
        return results;
    }

    @Override
    public List<Map<String, Object>> getUserCourses(String userId) {
        List<CourseTable> courses = courseTableMapper.selectList(
                new LambdaQueryWrapper<CourseTable>()
                        .eq(CourseTable::getUserId, userId)
                        .orderByAsc(CourseTable::getWeekDay)
                        .orderByAsc(CourseTable::getSectionStart));
        List<Map<String, Object>> result = new ArrayList<>();
        for (CourseTable c : courses) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("courseName", c.getCourseName());
            m.put("courseCode", c.getCourseCode());
            m.put("teacherName", c.getTeacherName());
            m.put("credits", c.getCredits());
            m.put("courseType", c.getCourseType());
            m.put("courseColor", c.getCourseColor());
            m.put("weekDay", c.getWeekDay());
            m.put("sectionStart", c.getSectionStart());
            m.put("sectionEnd", c.getSectionEnd());
            m.put("startWeek", c.getStartWeek());
            m.put("endWeek", c.getEndWeek());
            m.put("location", c.getLocation());
            m.put("remark", c.getRemark());
            result.add(m);
        }
        return result;
    }

    // ===== 辅助方法 =====

    /**
     * 去重校验：按 用户+学校+课程名+星期+节次+周次 唯一键判断是否已存在，
     * 避免重复导入同一学期课程产生重复记录（空值字段不参与精确匹配）。
     */
    private boolean isDuplicate(CourseTable course) {
        LambdaQueryWrapper<CourseTable> wrapper = new LambdaQueryWrapper<CourseTable>()
                .eq(CourseTable::getUserId, course.getUserId())
                .eq(course.getSchoolId() != null, CourseTable::getSchoolId, course.getSchoolId())
                .eq(CourseTable::getCourseName, course.getCourseName())
                .eq(course.getWeekDay() != null, CourseTable::getWeekDay, course.getWeekDay())
                .eq(course.getSectionStart() != null, CourseTable::getSectionStart, course.getSectionStart())
                .eq(course.getSectionEnd() != null, CourseTable::getSectionEnd, course.getSectionEnd())
                .eq(course.getStartWeek() != null, CourseTable::getStartWeek, course.getStartWeek())
                .eq(course.getEndWeek() != null, CourseTable::getEndWeek, course.getEndWeek());
        return courseTableMapper.selectCount(wrapper) > 0;
    }

    private String getCellString(Cell cell) {
        if (cell == null) return null;
        cell.setCellType(CellType.STRING);
        return cell.getStringCellValue().trim();
    }

    private Double getCellDouble(Cell cell) {
        if (cell == null) return null;
        try {
            return cell.getNumericCellValue();
        } catch (Exception e) {
            return null;
        }
    }

    private Integer getCellInt(Cell cell) {
        if (cell == null) return null;
        try {
            return (int) cell.getNumericCellValue();
        } catch (Exception e) {
            return null;
        }
    }

    private void parseWeekRange(String weekStr, CourseTable course) {
        if (weekStr == null || weekStr.isEmpty()) return;
        // Bug#78修复: 支持"1,3,5,7"逗号分隔格式 — 原regex会删除逗号导致"1357"
        // 取第一个数字作为startWeek，最后一个数字作为endWeek
        weekStr = weekStr.replaceAll("[^0-9,]", "");
        if (weekStr.contains(",")) {
            String[] parts = weekStr.split(",");
            try {
                course.setStartWeek(Integer.parseInt(parts[0]));
                course.setEndWeek(Integer.parseInt(parts[parts.length - 1]));
            } catch (NumberFormatException ignored) {}
        } else if (weekStr.contains("-")) {
            String[] parts = weekStr.split("-");
            if (parts.length >= 2) {
                course.setStartWeek(Integer.parseInt(parts[0]));
                course.setEndWeek(Integer.parseInt(parts[1]));
            }
        } else if (!weekStr.isEmpty()) {
            course.setStartWeek(Integer.parseInt(weekStr));
            course.setEndWeek(Integer.parseInt(weekStr));
        }
    }

    private void parseSectionRange(String sectionStr, CourseTable course) {
        if (sectionStr == null || sectionStr.isEmpty()) return;
        // 格式: "1-2" 或 "第1-2节"
        sectionStr = sectionStr.replaceAll("[^0-9\\-]", "");
        if (sectionStr.contains("-")) {
            String[] parts = sectionStr.split("-");
            course.setSectionStart(Integer.parseInt(parts[0]));
            course.setSectionEnd(Integer.parseInt(parts[1]));
        } else if (!sectionStr.isEmpty()) {
            course.setSectionStart(Integer.parseInt(sectionStr));
            course.setSectionEnd(Integer.parseInt(sectionStr));
        }
    }

    private String generateColor(String name) {
        if (name == null) return "#4f46e5";
        String[] colors = {"#4f46e5", "#06b6d4", "#10b981", "#f59e0b", "#ef4444", "#8b5cf6", "#ec4899", "#14b8a6"};
        return colors[Math.abs(name.hashCode()) % colors.length];
    }
}
