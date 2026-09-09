package com.feige.web.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;

/**
 * 课程表创建 DTO — 白名单字段，防止 Mass Assignment 攻击
 *
 * BUG-P1-15修复: OperationController.addCourse 不再直接接收 CourseTable 实体，
 * 改为接收 CourseTableCreateDTO，仅暴露允许客户端设置的字段。
 *
 * 安全原则:
 *   - userId 由服务端从 JWT 中提取，客户端无法伪造
 *   - createTime / updateTime / deleted 均由服务端设置
 *   - 客户端仅能指定课程名称、编码、教师、学分、类型、颜色、时间安排等业务字段
 */
@Data
public class CourseTableCreateDTO implements Serializable {

    /**
     * 课程名称（必填）
     * C表#15修复: 限长防打爆列
     */
    @NotBlank(message = "课程名称不能为空")
    @Size(max = 100, message = "课程名称不能超过100字")
    private String courseName;

    /**
     * 课程编码
     */
    @Size(max = 50, message = "课程编码不能超过50字")
    private String courseCode;

    /**
     * 教师姓名
     */
    @Size(max = 50, message = "教师姓名不能超过50字")
    private String teacherName;

    /**
     * 学分
     * C表#15修复: 学分必须≥0且精度受控
     */
    @DecimalMin(value = "0.0", message = "学分不能为负")
    @Digits(integer = 2, fraction = 1, message = "学分格式不合法(整数最多2位,小数最多1位)")
    private Double credits;

    /**
     * 课程类型
     */
    @Size(max = 20, message = "课程类型不能超过20字")
    private String courseType;

    /**
     * 课程颜色（用于课表显示）
     */
    @Size(max = 20, message = "课程颜色不能超过20字")
    private String courseColor;

    /**
     * 备注
     */
    @Size(max = 500, message = "备注不能超过500字")
    private String remark;

    /**
     * 星期几（1-7）
     * C表#7修复: 周几白名单，防脏数据（周几=999）污染课表查询/渲染
     */
    @Min(value = 1, message = "星期几必须在1-7之间")
    @Max(value = 7, message = "星期几必须在1-7之间")
    private Integer weekDay;

    /**
     * 开始节次
     */
    @Min(value = 1, message = "节次不能小于1")
    @Max(value = 30, message = "节次不能大于30")
    private Integer sectionStart;

    /**
     * 结束节次
     */
    @Min(value = 1, message = "节次不能小于1")
    @Max(value = 30, message = "节次不能大于30")
    private Integer sectionEnd;

    /**
     * 开始周
     */
    @Min(value = 1, message = "周次不能小于1")
    @Max(value = 30, message = "周次不能大于30")
    private Integer startWeek;

    /**
     * 结束周
     */
    @Min(value = 1, message = "周次不能小于1")
    @Max(value = 30, message = "周次不能大于30")
    private Integer endWeek;

    /**
     * 上课地点
     */
    @Size(max = 200, message = "上课地点不能超过200字")
    private String location;
}
