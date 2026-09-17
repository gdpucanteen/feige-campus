package com.feige.web.dto;

import jakarta.validation.constraints.NotBlank;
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
     */
    @NotBlank(message = "课程名称不能为空")
    private String courseName;

    /**
     * 课程编码
     */
    private String courseCode;

    /**
     * 教师姓名
     */
    private String teacherName;

    /**
     * 学分
     */
    private Double credits;

    /**
     * 课程类型
     */
    private String courseType;

    /**
     * 课程颜色（用于课表显示）
     */
    private String courseColor;

    /**
     * 备注
     */
    private String remark;

    /**
     * 星期几（1-7）
     */
    private Integer weekDay;

    /**
     * 开始节次
     */
    private Integer sectionStart;

    /**
     * 结束节次
     */
    private Integer sectionEnd;

    /**
     * 开始周
     */
    private Integer startWeek;

    /**
     * 结束周
     */
    private Integer endWeek;

    /**
     * 上课地点
     */
    private String location;
}
