package com.feige.web.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 活动创建 DTO — 白名单字段，防止 Mass Assignment 攻击
 *
 * BUG-P1-15修复: ActivityController/OperationController 不再直接接收 SignUpActivity 实体，
 * 改为接收 ActivityCreateDTO，仅暴露允许客户端设置的字段。
 *
 * 安全原则:
 *   - ownerId / schoolId 由服务端从 JWT 中提取，客户端无法伪造
 *   - state / currentCount / createTime / updateTime / deleted 均由服务端设置
 *   - 客户端仅能指定活动标题、内容、图片、类型、押金、名额、截止时间等业务字段
 */
@Data
public class ActivityCreateDTO implements Serializable {

    /**
     * 活动标题（必填）
     */
    @NotBlank(message = "活动标题不能为空")
    private String title;

    /**
     * 活动内容
     */
    private String content;

    /**
     * 活动图片
     */
    private String image;

    /**
     * 活动类型
     */
    private int kind;

    /**
     * 是否仅校友可见（0=否, 1=是）
     */
    private int alumniOnly;

    /**
     * 活动链接
     */
    private String link;

    /**
     * 押金金额
     */
    private BigDecimal deposit;

    /**
     * 名额限制（0=不限）
     */
    private int quota;

    /**
     * 报名截止时间
     */
    private LocalDateTime deadline;
}
