package com.feige.service.domain.operation.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/** Durable release event used to refresh published revision caches. */
@Data
@Accessors(chain = true)
@TableName("bbs_page_template_release_outbox")
public class PageTemplateReleaseOutbox {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("release_id")
    private String releaseId;

    @TableField("template_id")
    private Long templateId;

    @TableField("revision_id")
    private Long revisionId;

    @TableField("school_id")
    private Integer schoolId;

    /** PENDING, PROCESSING, SUCCEEDED or FAILED. */
    private String state;

    private Integer attempts;

    @TableField("next_attempt_at")
    private LocalDateTime nextAttemptAt;

    @TableField("last_error")
    private String lastError;

    @TableField(value = "created_at", fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableField("processed_at")
    private LocalDateTime processedAt;
}
