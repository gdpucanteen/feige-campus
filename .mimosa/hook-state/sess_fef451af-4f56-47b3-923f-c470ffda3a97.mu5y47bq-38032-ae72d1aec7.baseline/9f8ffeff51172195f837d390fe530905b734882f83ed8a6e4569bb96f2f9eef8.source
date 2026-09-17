package com.feige.web.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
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
    @Size(max = 100, message = "活动标题不能超过100字")
    private String title;

    /**
     * 活动内容
     * C表#11修复: 限长防打爆列
     */
    @Size(max = 2000, message = "活动内容不能超过2000字")
    private String content;

    /**
     * 活动图片
     */
    @Size(max = 500, message = "图片地址不能超过500字")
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
    @Size(max = 500, message = "活动链接不能超过500字")
    private String link;

    /**
     * 押金金额
     * C表#3修复: 押金必须≥0且精度受控（此前可为负/超高精度，影响报名支付口径）
     */
    @DecimalMin(value = "0.00", message = "押金不能为负")
    @Digits(integer = 8, fraction = 2, message = "押金金额格式不合法(整数最多8位,小数最多2位)")
    private BigDecimal deposit;

    /**
     * 名额限制（0=不限）
     * C表#11修复: 名额不可为负
     */
    @Min(value = 0, message = "名额不能为负")
    @Max(value = 100000, message = "名额超出上限")
    private int quota;

    /**
     * 报名截止时间
     * C表#11修复: 截止时间必须是未来时间（@Future 对 null 放行，允许不限截止）
     */
    @Future(message = "报名截止时间必须是未来时间")
    private LocalDateTime deadline;
}
