package com.feige.service.domain.operation.entity;

import com.baomidou.mybatisplus.annotation.*;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * 公告实体 — ARCH-008: 独立公告表，不再复用 SignUpActivity 表
 * 
 * 支持:
 * - 按学校/全局发布公告
 * - 草稿/已发布状态管理
 * - 按类型分类（1=系统公告 2=活动公告 3=维护通知）
 */
@Data
@Accessors(chain = true)
@TableName("bbs_announcement")
public class Announcement {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    @Schema(description = "主键ID")
    private String id;

    @Schema(description = "标题")
    private String title;

    @Schema(description = "内容")
    private String content;

    @Schema(description = "公告类型: 1=系统公告 2=活动公告 3=维护通知")
    private Integer type;

    @Schema(description = "学校ID，0=全局公告")
    private Integer schoolId;

    @Schema(description = "状态: 0=草稿 1=已发布 2=已下架")
    private Integer state;

    @Schema(description = "排序权重，越大越靠前")
    private Integer sortWeight;

    @Schema(description = "公告配图URL")
    private String imageUrl;

    @Schema(description = "创建人ID")
    private String createBy;

    @TableField(fill = FieldFill.INSERT)
    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    @Schema(description = "更新时间")
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(fill = FieldFill.INSERT)
    @Schema(description = "逻辑删除: 0-未删除, 1-已删除")
    private Integer deleted;
}
