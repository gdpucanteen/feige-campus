package com.feige.web.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 跑腿订单发布DTO
 * C表#10修复: 联系方式/地址/备注等自由文本补齐 @Size/@Digits — PII 质量与 DB 列保护
 */
@Data
public class ErrandPublishDTO {
    @NotBlank(message = "订单标题不能为空")
    @Size(max = 100, message = "标题不能超过100字")
    private String orderTitle;

    @NotBlank(message = "订单内容不能为空")
    @Size(max = 1000, message = "内容不能超过1000字")
    private String orderContent;

    @Size(max = 20, message = "订单类型不能超过20字")
    private String orderKind;
    @Size(max = 100, message = "起点地址不能超过100字")
    private String orderStartPlace;
    @Size(max = 100, message = "终点地址不能超过100字")
    private String orderEndPlace;
    @Size(max = 500, message = "图片地址不能超过500字")
    private String orderImg;
    @Size(max = 500, message = "备注不能超过500字")
    private String orderRemark;
    @NotNull(message = "跑腿费用不能为空")
    @DecimalMin(value = "0.01", message = "跑腿费用必须大于0")
    @Digits(integer = 8, fraction = 2, message = "跑腿费用格式不合法(整数最多8位,小数最多2位)")
    private BigDecimal orderCost;
    /** PII: 联系方式限长；读取侧由 ErrandController.maskSensitiveFields 按归属脱敏 */
    @Size(max = 50, message = "联系方式不能超过50字")
    private String orderContact;
    /** 支付凭证号由服务端支付链路回写，客户端传值不参与拷贝，仅限长防滥用 */
    @Size(max = 64, message = "支付凭证号不能超过64字")
    private String orderPayNumber;
    @Min(value = 0, message = "公开状态不合法")
    @Max(value = 1, message = "公开状态不合法")
    private Integer isPublic;
}
