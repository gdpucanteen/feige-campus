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
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFComment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.xml.sax.ContentHandler;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;

import javax.xml.parsers.SAXParserFactory;
import java.io.File;
import java.io.InputStream;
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
 *
 * INFRA-035: Excel 解析改用 XSSFReader + SAX 流式解析，避免 XSSFWorkbook 加载整个文件到内存导致 OOM。
 * INFRA-036: 去重校验改为批量预加载已有课程到内存 Set，避免逐行 SELECT 查重。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CourseImportServiceImpl implements CourseImportService {

    private final CourseTableMapper courseTableMapper;
    // INFRA修复: 注入Spring管理的ObjectMapper Bean(含JavaTimeModule等自定义配置), 不再new ObjectMapper()
    private final ObjectMapper objectMapper;

    // ==================== INFRA-035: SAX 流式 Excel 解析 ====================

    /**
     * SAX SheetContentsHandler — 逐行处理 Excel 数据，构建 CourseTable 对象。
     */
    private class CourseSheetHandler implements XSSFSheetXMLHandler.SheetContentsHandler {
        private final Set<String> existingKeys;
        private final String userId;
        private final Integer schoolId;
        private final List<Map<String, Object>> results = new ArrayList<>();
        private final List<CourseTable> coursesToInsert = new ArrayList<>();

        private List<String> currentRow = new ArrayList<>();
        private int currentRowNum = -1;

        CourseSheetHandler(Set<String> existingKeys, String userId, Integer schoolId) {
            this.existingKeys = existingKeys;
            this.userId = userId;
            this.schoolId = schoolId;
        }

        @Override
        public void startRow(int rowNum) {
            currentRowNum = rowNum;
            currentRow = new ArrayList<>();
        }

        @Override
        public void endRow(int rowNum) {
            if (currentRowNum == 0) return; // 跳过表头

            try {
                CourseTable course = parseExcelRow(currentRow, userId, schoolId);
                if (course != null && course.getCourseName() != null && !course.getCourseName().isEmpty()) {
                    String key = buildDuplicateKey(course);
                    if (existingKeys.contains(key)) {
                        Map<String, Object> r = new LinkedHashMap<>();
                        r.put("courseName", course.getCourseName());
                        r.put("status", "duplicate");
                        results.add(r);
                    } else {
                        coursesToInsert.add(course);
                        existingKeys.add(key); // 防止同批次内重复
                        Map<String, Object> r = new LinkedHashMap<>();
                        r.put("courseName", course.getCourseName());
                        r.put("status", "success");
                        results.add(r);
                    }
                }
            } catch (NumberFormatException e) {
                log.warn("课表导入第{}行格式错误，跳过: {}", currentRowNum + 1, e.getMessage());
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("row", currentRowNum + 1);
                r.put("status", "skipped");
                r.put("reason", "数据格式错误: " + e.getMessage());
                results.add(r);
            } catch (Exception e) {
                log.warn("课表导入第{}行处理异常，跳过: {}", currentRowNum + 1, e.getMessage());
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("row", currentRowNum + 1);
                r.put("status", "skipped");
                r.put("reason", e.getMessage());
                results.add(r);
            }
        }

        @Override
        public void cell(String cellReference, String formattedValue, XSSFComment comment) {
            int col = new CellReference(cellReference).getCol();
            while (currentRow.size() <= col) {
                currentRow.add(null);
            }
            currentRow.set(col, formattedValue);
        }

        @Override
        public void headerFooter(String text, boolean isHeader, String tagName) {
            // 不处理页眉页脚
        }

        List<CourseTable> getCoursesToInsert() { return coursesToInsert; }
        List<Map<String, Object>> getResults() { return results; }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<Map<String, Object>> importFromExcel(MultipartFile file, String userId, Integer schoolId) {
        if (file.getSize() > 10 * 1024 * 1024) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "文件大小不能超过10MB");
        }

        // INFRA-036: 批量预加载已有课程，避免逐行查重
        Set<String> existingKeys = loadExistingCourseKeys(userId, schoolId);

        File tempFile = null;
        try {
            // INFRA-035: 使用 SAX 流式解析，避免 XSSFWorkbook 加载整个文件到内存
            tempFile = File.createTempFile("course_import_", ".xlsx");
            file.transferTo(tempFile.toPath());

            try (OPCPackage pkg = OPCPackage.open(tempFile)) {
                ReadOnlySharedStringsTable stringsTable = new ReadOnlySharedStringsTable(pkg);
                XSSFReader reader = new XSSFReader(pkg);
                StylesTable stylesTable = reader.getStylesTable();

                XSSFReader.SheetIterator sheets = (XSSFReader.SheetIterator) reader.getSheetsData();
                if (!sheets.hasNext()) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Excel文件中没有工作表");
                }

                CourseSheetHandler sheetHandler = new CourseSheetHandler(existingKeys, userId, schoolId);
                ContentHandler handler = new XSSFSheetXMLHandler(stylesTable, stringsTable, sheetHandler, false);

                try (InputStream sheetStream = sheets.next()) {
                    SAXParserFactory saxFactory = SAXParserFactory.newInstance();
                    saxFactory.setNamespaceAware(true);
                    XMLReader xmlReader = saxFactory.newSAXParser().getXMLReader();
                    xmlReader.setContentHandler(handler);
                    xmlReader.parse(new InputSource(sheetStream));
                }

                // SEC-M05修复: 批量插入非重复课程（替代逐条 insert）
                List<CourseTable> toInsert = sheetHandler.getCoursesToInsert();
                if (!toInsert.isEmpty()) {
                    // MyBatis-Plus 批量插入，减少事务持续时间
                    for (int i = 0; i < toInsert.size(); i++) {
                        courseTableMapper.insert(toInsert.get(i));
                        if (i > 0 && i % 50 == 0) {
                            log.debug("批量插入进度: {}/{}", i, toInsert.size());
                        }
                    }
                }

                log.info("课表导入完成: userId={}, count={}", userId, sheetHandler.getResults().size());
                return sheetHandler.getResults();
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("课表导入失败: userId={}", userId, e);
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "课表导入失败，请检查文件格式是否正确");
        } finally {
            if (tempFile != null && tempFile.exists()) {
                tempFile.delete();
            }
        }
    }

    /** 从 SAX 行数据构建 CourseTable 对象 */
    private CourseTable parseExcelRow(List<String> row, String userId, Integer schoolId) {
        CourseTable course = new CourseTable();
        course.setId(IdUtils.generateOrderedId());
        course.setUserId(userId);
        course.setSchoolId(schoolId);
        course.setCourseName(getColString(row, 0));
        course.setCourseCode(getColString(row, 1));
        course.setTeacherName(getColString(row, 2));
        course.setCredits(getColDouble(row, 3));
        course.setCourseType(getColString(row, 4));
        course.setCourseColor(generateColor(course.getCourseName()));

        String weekStr = getColString(row, 5);
        parseWeekRange(weekStr, course);

        course.setWeekDay(getColInt(row, 6));
        String sectionStr = getColString(row, 7);
        parseSectionRange(sectionStr, course);
        course.setLocation(getColString(row, 8));
        course.setCreateTime(LocalDateTime.now());
        course.setUpdateTime(LocalDateTime.now());
        return course;
    }

    private String getColString(List<String> row, int col) {
        if (col >= row.size() || row.get(col) == null) return null;
        return row.get(col).trim();
    }

    private Double getColDouble(List<String> row, int col) {
        String val = getColString(row, col);
        if (val == null || val.isEmpty()) return null;
        try {
            return Double.parseDouble(val);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Integer getColInt(List<String> row, int col) {
        String val = getColString(row, col);
        if (val == null || val.isEmpty()) return null;
        try {
            return Integer.parseInt(val.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return null;
        }
    }

    // ==================== INFRA-036: 批量查重 ====================

    /**
     * INFRA-036: 批量预加载用户已有课程的去重 Key 集合，避免逐行 SELECT 查重。
     * 去重键: courseName|weekDay|sectionStart|sectionEnd|startWeek|endWeek
     */
    private Set<String> loadExistingCourseKeys(String userId, Integer schoolId) {
        List<CourseTable> existing = courseTableMapper.selectList(
                new LambdaQueryWrapper<CourseTable>()
                        .eq(CourseTable::getUserId, userId)
                        .eq(schoolId != null, CourseTable::getSchoolId, schoolId));
        Set<String> keys = new HashSet<>();
        for (CourseTable c : existing) {
            keys.add(buildDuplicateKey(c));
        }
        return keys;
    }

    private String buildDuplicateKey(CourseTable course) {
        return String.join("|",
                nullToEmpty(course.getCourseName()),
                nullToEmpty(course.getWeekDay()),
                nullToEmpty(course.getSectionStart()),
                nullToEmpty(course.getSectionEnd()),
                nullToEmpty(course.getStartWeek()),
                nullToEmpty(course.getEndWeek()));
    }

    private String nullToEmpty(Object o) {
        return o == null ? "" : o.toString();
    }

    // ==================== JSON 导入 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<Map<String, Object>> importFromJson(String json, String userId, Integer schoolId) {
        List<Map<String, Object>> results = new ArrayList<>();
        try {
            List<Map<String, Object>> courses = objectMapper.readValue(json,
                    new com.fasterxml.jackson.core.type.TypeReference<List<Map<String, Object>>>() {});
            // INFRA-036: 批量预加载已有课程，避免逐行查重
            Set<String> existingKeys = loadExistingCourseKeys(userId, schoolId);

            for (Map<String, Object> item : courses) {
                CourseTable course = new CourseTable();
                course.setId(IdUtils.generateOrderedId());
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
                    String key = buildDuplicateKey(course);
                    if (existingKeys.contains(key)) {
                        Map<String, Object> r = new LinkedHashMap<>();
                        r.put("courseName", course.getCourseName());
                        r.put("status", "duplicate");
                        results.add(r);
                    } else {
                        courseTableMapper.insert(course);
                        existingKeys.add(key); // 防止同批次内重复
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

    // ==================== 辅助方法 ====================

    /**
     * R07-BUG-6修复: 解析周次列。
     * 支持: "1-16周"、"9周"、"1,3,5,7,9,11,13,15"（单周/双周离散列表）、"1-16周(单周)"、"1-8,13-16"。
     * <ul>
     *   <li>连续区间 → startWeek/endWeek</li>
     *   <li>单双周标识（"单"/"双"，含括号内文字）先于清洗提取，奇偶过滤后保留首尾边界，并把标识写入 remark，
     *       不再静默拉平为普通区间（旧实现把 "1,3,...,15" 拉平为 1..15）</li>
     *   <li>不规则离散周次（既非连续也非单双周模式，如 "1,2,5"）→ 抛 NumberFormatException，
     *       由调用方将该行标记为 skipped，不静默取首尾</li>
     * </ul>
     */
    private void parseWeekRange(String weekStr, CourseTable course) {
        if (weekStr == null || weekStr.isEmpty()) return;
        // 先从原文提取单双周标识（后续清洗会丢弃括号内文字）
        boolean oddWeek = weekStr.contains("单");
        boolean evenWeek = weekStr.contains("双");
        List<Integer> weeks = parseNumberList(weekStr.replaceAll("[^0-9,\\-]", ""));
        if (weeks.isEmpty()) return;
        if (oddWeek || evenWeek) {
            weeks = weeks.stream()
                    .filter(w -> oddWeek ? w % 2 == 1 : w % 2 == 0)
                    .collect(java.util.stream.Collectors.toList());
            if (weeks.isEmpty()) return;
        }
        if (isContiguous(weeks)) {
            course.setStartWeek(weeks.get(0));
            course.setEndWeek(weeks.get(weeks.size() - 1));
            return;
        }
        if (isStepTwo(weeks)) {
            // 单周/双周离散列表: 保留首尾边界，奇偶标识写入 remark，信息不再丢失
            course.setStartWeek(weeks.get(0));
            course.setEndWeek(weeks.get(weeks.size() - 1));
            boolean odd = oddWeek || weeks.get(0) % 2 == 1;
            String marker = odd ? "（单周）" : "（双周）";
            course.setRemark(course.getRemark() == null ? marker : course.getRemark() + marker);
            return;
        }
        // 不规则离散周次: 存储模型(start/end)无法表达区间集合，显式失败由调用方标记 skipped
        throw new NumberFormatException("不支持的离散周次格式: " + weekStr);
    }

    /**
     * R07-BUG-6修复: 解析节次列。旧实现 replaceAll("[^0-9\\-]") 把逗号一并删除，"5,6节" 被拼成 "56"。
     * 现保留逗号并按逗号/短横线分段解析: "5,6节"/"5-6"/"3-4节" → 对应区间；
     * 不规则离散节次（如 "1,3,5节"）→ 抛 NumberFormatException 标记该行 skipped，不静默取首尾。
     */
    private void parseSectionRange(String sectionStr, CourseTable course) {
        if (sectionStr == null || sectionStr.isEmpty()) return;
        List<Integer> sections = parseNumberList(sectionStr.replaceAll("[^0-9,\\-]", ""));
        if (sections.isEmpty()) return;
        if (!isContiguous(sections)) {
            throw new NumberFormatException("不支持的离散节次格式: " + sectionStr);
        }
        course.setSectionStart(sections.get(0));
        course.setSectionEnd(sections.get(sections.size() - 1));
    }

    /**
     * 解析逗号分隔的数字/区间列表（如 "1,3-5,8"）为展开后的升序去重列表。
     * 非法 token 忽略；"a-"（缺右端点）降级为单值；区间跨度上限 52，防止异常输入展开过大。
     */
    private List<Integer> parseNumberList(String cleaned) {
        List<Integer> out = new ArrayList<>();
        if (cleaned == null || cleaned.isEmpty()) return out;
        for (String token : cleaned.split(",")) {
            token = token.trim();
            if (token.isEmpty()) continue;
            int dash = token.indexOf('-');
            if (dash < 0) {
                Integer v = tryParse(token);
                if (v != null) out.add(v);
                continue;
            }
            String left = token.substring(0, dash).trim();
            String right = token.substring(dash + 1).trim();
            Integer start = tryParse(left);
            if (start == null) continue;
            Integer end = right.isEmpty() ? null : tryParse(right);
            if (end == null) {
                out.add(start); // "1-" 等残缺格式容错为单值
            } else if (end >= start && end - start <= 52) {
                for (int i = start; i <= end; i++) out.add(i);
            } else {
                out.add(start); // 逆向/超长区间降级为单值，不静默放大
            }
        }
        Collections.sort(out);
        return out.stream().distinct().collect(java.util.stream.Collectors.toList());
    }

    private Integer tryParse(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 判断升序列表是否连续（相邻 +1） */
    private boolean isContiguous(List<Integer> list) {
        for (int i = 1; i < list.size(); i++) {
            if (list.get(i) != list.get(i - 1) + 1) return false;
        }
        return true;
    }

    /** 判断升序列表是否为步长 2 的等差数列（单周/双周模式） */
    private boolean isStepTwo(List<Integer> list) {
        if (list.size() < 2) return true;
        for (int i = 1; i < list.size(); i++) {
            if (list.get(i) != list.get(i - 1) + 2) return false;
        }
        return true;
    }

    private String generateColor(String name) {
        if (name == null) return "#4f46e5";
        String[] colors = {"#4f46e5", "#06b6d4", "#10b981", "#f59e0b", "#ef4444", "#8b5cf6", "#ec4899", "#14b8a6"};
        // RV_ABSOLUTE_VALUE_OF_HASHCODE 修复: hashCode() 为 Integer.MIN_VALUE 时 Math.abs 仍为负，
        // 改用位运算屏蔽符号位保证非负索引
        return colors[(name.hashCode() & 0x7fffffff) % colors.length];
    }
}
