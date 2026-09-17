package com.feige.service.domain.operation.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 用户反馈工单。contact 仅对管理员可见，reply/status 面向提交者返回。 */
@Data
@Accessors(chain = true)
@TableName("bbs_feedback")
public class Feedback implements Serializable {
    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;
    @TableField("user_id")
    private String userId;
    @TableField("school_id")
    private Integer schoolId;
    private String type;
    private String content;
    private String contact;
    private String status;
    private String reply;
    @TableField("created_at")
    private LocalDateTime createdAt;
    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
