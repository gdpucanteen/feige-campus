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
    // V10-3(P2)修复: 与 bbs_party.address VARCHAR(200) 对齐（原 255 超出列宽，
    // 201~255 字符会穿过校验落库时被 MySQL strict 模式 1406 拒绝 → 兜底 500 而非 400）
    @Size(max = 200, message = "地址不能超过200字")
    private String address;
    // 同 DTO 其余字符串字段与列宽一并对齐（V10-3 检查项）: lat/lng/sexType/payType 均 VARCHAR(20)
    @Size(max = 20, message = "纬度不能超过20字")
    private String lat;
    @Size(max = 20, message = "经度不能超过20字")
    private String lng;
    private Integer sexId;
    @Size(max = 20, message = "性别限制类型不能超过20字")
    private String sexType;
    /**
     * C表#5修复: 价格≥0且精度受控（0=免费/AA线下结算仍允许；支付服务端取价 + 上限双保险）
     */
    @DecimalMin(value = "0.00", message = "价格不能为负")
    @Digits(integer = 8, fraction = 2, message = "价格格式不合法(整数最多8位,小数最多2位)")
    private BigDecimal price;
    @Size(max = 20, message = "支付类型不能超过20字")
    private String payType;
    private String images; // images 映射 bbs_party.images TEXT，无需限长注解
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
