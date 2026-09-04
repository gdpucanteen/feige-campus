package com.feige.service.domain.operation.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/** Immutable page schema snapshot. A revision is never updated after creation. */
@Data
@Accessors(chain = true)
@TableName("bbs_page_template_revision")
public class PageTemplateRevision {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("template_id")
    private Long templateId;

    @TableField("revision_no")
    private Integer revisionNo;

    private String schema;

    @TableField("schema_hash")
    private String schemaHash;

    /** SAVE, ROLLBACK or MIGRATION. */
    private String source;

    /** VALID, UNVERIFIED or INVALID. */
    @TableField("validation_state")
    private String validationState;

    @TableField("created_by")
    private String createdBy;

    @TableField(value = "created_at", fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableLogic
    @TableField(fill = FieldFill.INSERT)
    private Integer deleted;
}
