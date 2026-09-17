package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 私信实体 — 对齐原始 bbs_chat 表结构
 * messageType: 1普通消息 2系统消息
 * state: 1未读 2已读
 */
@Data
@Accessors(chain = true)
@TableName("bbs_chat")
public class Chat implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("senderId")
    private String senderId;

    @TableField("receiverId")
    @NotBlank(message = "接收者不能为空")
    private String receiverId;

    @TableField("userId")
    private String userId;

    @TableField("chaterId")
    private String chatterId;

    @TableField("messageType")
    private int messageType;

    @TableField("messageContent")
    @NotBlank(message = "消息内容不能为空")
    @Size(max = 2000, message = "消息内容不能超过2000字")
    private String messageContent;

    @TableField("state")
    private int state;

    @TableField(value = "createTime", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    // SVC-029修复: 新增schoolId字段用于学校隔离
    @TableField("schoolId")
    private Integer schoolId;
}
