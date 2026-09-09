package com.feige.web.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 组局创建DTO
 * S5修复: 防止Mass Assignment，敏感字段(id/schoolId/userId/numJoin/status)由服务端赋值
 */
@Data
public class PartyCreateDTO {
    @NotBlank(message = "标题不能为空")
    @Size(max = 100, message = "标题不能超过100字")
    private String title;

    private Integer kindId;
    @Size(max = 2000, message = "详情不能超过2000字")
    private String detail;
    private LocalDateTime time;
    @Size(max = 255, message = "地址不能超过255字")
    private String address;
    private String lat;
    private String lng;
    private Integer sexId;
    private String sexType;
    /**
     * C表#5修复: 价格≥0且精度受控（0=免费/AA线下结算仍允许；支付服务端取价 + 上限双保险）
     */
    @DecimalMin(value = "0.00", message = "价格不能为负")
    @Digits(integer = 8, fraction = 2, message = "价格格式不合法(整数最多8位,小数最多2位)")
    private BigDecimal price;
    private String payType;
    private String images;
    /** C表#6修复: 名额组合不可为负/超大（防超卖/占位逻辑绕过；一致性校验由服务端负责） */
    @Min(value = 0, message = "名额不能为负")
    @Max(value = 999, message = "名额超出上限")
    private Integer manNum;
    @Min(value = 0, message = "名额不能为负")
    @Max(value = 999, message = "名额超出上限")
    private Integer womanNum;
    @Min(value = 0, message = "名额不能为负")
    @Max(value = 999, message = "名额超出上限")
    private Integer num;
}
