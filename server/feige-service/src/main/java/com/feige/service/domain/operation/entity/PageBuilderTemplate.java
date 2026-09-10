package com.feige.service.domain.operation.entity;

import com.baomidou.mybatisplus.annotation.*;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * 页面装修云端模板实体（pm-editor P1-6）
 *
 * 注意与 {@link PageTemplate}（表 bbs_page_template，存储页面本体：草稿/发布/版本）区分：
 * 本表只存可复用的模板资产，schema 为服务端 canonicalSchema 校验后的规范形态。
 */
@Data
@Accessors(chain = true)
@TableName("bbs_page_builder_template")
public class PageBuilderTemplate {

    @TableId(type = IdType.AUTO)
    @Schema(description = "模板ID")
    private Long id;

    @Schema(description = "模板名称")
    private String name;

    @Schema(description = "模板描述")
    private String description;

    /**
     * 页面 schema JSON（规范形态）。
     * 列名 schema_json: SCHEMA 是 MySQL 保留字，MP 不做关键字转义，
     * 裸 `schema` 列在生成 SQL 中报 1064（V41 迁移同名列，v7-r1 V7-R1-2）。
     * Java 属性名保持 schema，API/Service 契约不变。
     */
    @TableField("schema_json")
    @Schema(description = "页面 schema JSON（规范形态，≤500KB / ≤100 块）")
    private String schema;

    @Schema(description = "缩略图 URL")
    private String thumbUrl;

    @Schema(description = "创建人（管理员账号标识，对齐 actorId 约定）")
    private String creatorId;

    /** 所属学校，0 表示平台全局。 */
    private Integer schoolId;

    @Schema(description = "1=官方模板（跨校可见）")
    private Integer isOfficial;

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
}
