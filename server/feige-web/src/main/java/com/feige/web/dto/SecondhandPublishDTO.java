package com.feige.web.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 二手交易发布DTO
 * C表#13修复: 价格补 @Digits 精度约束、字符串字段补 @Size（金额 Double 类型保留以兼容存量客户端，
 * 服务端落库前已有 BigDecimal 转换与 scale 校验兜底）
 */
@Data
public class SecondhandPublishDTO {
    @NotBlank(message = "商品名称不能为空")
    @Size(max = 100, message = "商品名称不能超过100字")
    private String title;

    @NotBlank(message = "商品描述不能为空")
    @Size(max = 2000, message = "描述不能超过2000字")
    private String content;

    @Size(max = 500, message = "图片地址不能超过500字")
    private String img;
    @NotNull(message = "价格不能为空")
    @DecimalMin(value = "0.01", message = "价格必须大于0")
    @Digits(integer = 8, fraction = 2, message = "价格格式不合法(整数最多8位,小数最多2位)")
    private Double price;
    private Integer cateId;
    @Size(max = 50, message = "联系方式不能超过50字")
    private String contact;
    @Size(max = 100, message = "交易地点不能超过100字")
    private String location;
}
