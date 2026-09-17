package com.feige.web.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 二手交易发布DTO
 */
@Data
public class SecondhandPublishDTO {
    @NotBlank(message = "商品名称不能为空")
    @Size(max = 100, message = "商品名称不能超过100字")
    private String title;

    @NotBlank(message = "商品描述不能为空")
    @Size(max = 2000, message = "描述不能超过2000字")
    private String content;

    private String img;
    @NotNull(message = "价格不能为空")
    @DecimalMin(value = "0.01", message = "价格必须大于0")
    private Double price;
    private Integer cateId;
    private String contact;
    private String location;
}
