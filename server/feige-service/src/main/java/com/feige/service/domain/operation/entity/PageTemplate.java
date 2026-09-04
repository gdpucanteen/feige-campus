package com.feige.service.domain.operation.entity;

import com.baomidou.mybatisplus.annotation.*;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * 页面模板实体 — 存储DIY编辑器生成的页面JSON Schema
 */
@Data
@Accessors(chain = true)
@TableName("bbs_page_template")
public class PageTemplate {

    @TableId(type = IdType.AUTO)
    @Schema(description = "主键ID")
    private Long id;

    @Schema(description = "页面名称")
    private String pageName;

    @Schema(description = "页面唯一标识 (如 home, activity_001)")
    private String pageKey;

    @Schema(description = "页面类型: 0-首页, 1-自定义页, 2-活动页")
    private Integer pageType;

    /** 所属学校，0 表示全局模板 */
    private Integer schoolId;

    @Schema(description = "页面JSON Schema (组件树)")
    private String schema;

    @Schema(description = "状态: 0-草稿, 1-已发布")
    private Integer status;

    /** Immutable revision referenced by the current draft. */
    @TableField("draft_version_id")
    private Long draftVersionId;

    /** Immutable revision currently served to users. */
    @TableField("published_version_id")
    private Long publishedVersionId;

    @TableField("published_at")
    private LocalDateTime publishedAt;

    @Schema(description = "创建人ID")
    private String createBy;

    @Schema(description = "更新人ID")
    private String updateBy;

    @TableField(fill = FieldFill.INSERT)
    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    @Schema(description = "更新时间")
    private LocalDateTime updateTime;

    @Schema(description = "逻辑删除: 0-未删除, 1-已删除")
    @TableLogic
    @TableField(fill = FieldFill.INSERT)
    private Integer deleted;

    @Version
    @Schema(description = "乐观锁版本号")
    private Integer version;
}
