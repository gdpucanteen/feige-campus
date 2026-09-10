package com.feige.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 跑腿取送凭证上传DTO — V40: 骑手上传取件/送达凭证照片（服务端只存 OSS URL）
 * 权限与状态前置（仅本单骑手、ACCEPTED/FINISHED 状态）由 ErrandOrderServiceImpl.uploadEvidence 校验
 */
@Data
public class ErrandEvidenceDTO {

    /** 凭证类型: pickup=取件凭证 / deliver=送达凭证 */
    @NotBlank(message = "凭证类型不能为空")
    @Pattern(regexp = "pickup|deliver", message = "凭证类型不合法（仅支持 pickup/deliver）")
    private String type;

    /** OSS 图片 URL（必须 https，≤512 字符，与列宽对齐） */
    @NotBlank(message = "凭证照片地址不能为空")
    @Size(max = 512, message = "凭证照片地址不能超过512字符")
    @Pattern(regexp = "^https://.*", message = "凭证照片地址必须为 https")
    private String photoUrl;
}
