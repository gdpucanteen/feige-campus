package com.feige.service.domain.course.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 课程表实体 — 对齐原始 bbs_course_table 表(snake_case列名)
 * (R07-BUG-9体检: 原注释存在字符损坏的 "?" 占位，已修复)
 */
@Data
@Accessors(chain = true)
@TableName("bbs_course_table")
public class CourseTable implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("user_id")
    private String userId;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("course_name")
    private String courseName;

    @TableField("course_code")
    private String courseCode;

    @TableField("teacher_name")
    private String teacherName;

    @TableField("credits")
    private Double credits;

    @TableField("course_type")
    private String courseType;

    @TableField("course_color")
    private String courseColor;

    @TableField("remark")
    private String remark;

    @TableField("week_day")
    private Integer weekDay;

    @TableField("section_start")
    private Integer sectionStart;

    @TableField("section_end")
    private Integer sectionEnd;

    @TableField("start_week")
    private Integer startWeek;

    @TableField("end_week")
    private Integer endWeek;

    @TableField("location")
    private String location;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
