package com.feige.web.vo;

import com.feige.service.domain.user.entity.UserSchool;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 管理后台 — 认证审核 VO
 * <p>
 * 收尾修复: UserSchool.idCardUrl 标注了 @JsonIgnore（用户侧接口脱敏，防证件照泄露），
 * 但 AdminCertificationController 直接序列化实体导致管理端审核时看不到证件照。
 * 审核场景需要查验证件照，故为管理端提供专用 VO 显式携带该字段；
 * 用户侧接口（UserController submitVerification/getMyVerification/offlineVerification）
 * 仍直接返回实体，@JsonIgnore 生效，继续保持不返回 idCardUrl。
 * <p>
 * 仅限 @PreAuthorize("hasRole('ADMIN')") 的 AdminCertificationController 使用。
 */
@Data
@Accessors(chain = true)
@Schema(description = "管理后台-认证审核详情")
public class AdminCertificationVO implements Serializable {

    @Schema(description = "认证记录ID")
    private String id;

    @Schema(description = "用户ID")
    private String userId;

    @Schema(description = "学校ID")
    private Integer schoolId;

    @Schema(description = "学号")
    private String stuNum;

    @Schema(description = "真实姓名")
    private String realName;

    @Schema(description = "证件照URL(仅管理端可见)")
    private String idCardUrl;

    @Schema(description = "审核状态: 0=待审核 1=已通过 2=已拒绝")
    private Integer state;

    @Schema(description = "驳回原因")
    private String rejectReason;

    @Schema(description = "申请时间")
    private LocalDateTime createTime;

    @Schema(description = "更新时间")
    private LocalDateTime updateTime;

    public static AdminCertificationVO from(UserSchool record) {
        if (record == null) {
            return null;
        }
        return new AdminCertificationVO()
                .setId(record.getId())
                .setUserId(record.getUserId())
                .setSchoolId(record.getSchoolId())
                .setStuNum(record.getStuNum())
                .setRealName(record.getRealName())
                .setIdCardUrl(record.getIdCardUrl())
                .setState(record.getState())
                .setRejectReason(record.getRejectReason())
                .setCreateTime(record.getCreateTime())
                .setUpdateTime(record.getUpdateTime());
    }
}
