package com.feige.web.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 跑腿订单发布DTO
 */
@Data
public class ErrandPublishDTO {
    @NotBlank(message = "订单标题不能为空")
    @Size(max = 100, message = "标题不能超过100字")
    private String orderTitle;

    @NotBlank(message = "订单内容不能为空")
    @Size(max = 1000, message = "内容不能超过1000字")
    private String orderContent;

    private String orderKind;
    private String orderStartPlace;
    private String orderEndPlace;
    private String orderImg;
    private String orderRemark;
    @NotNull(message = "跑腿费用不能为空")
    @DecimalMin(value = "0.0", message = "跑腿费用不能为负")
    private BigDecimal orderCost;
    private String orderContact;
    private String orderPayNumber;
    private Integer isPublic;
}
