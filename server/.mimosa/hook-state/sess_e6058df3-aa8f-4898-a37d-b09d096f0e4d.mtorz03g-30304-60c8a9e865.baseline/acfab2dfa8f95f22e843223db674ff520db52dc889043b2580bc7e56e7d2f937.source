package com.feige.service.domain.trade.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 二手交易聊天实体 — 对齐原始 bbs_second_hand_chat 表
 */
@Data
@Accessors(chain = true)
@TableName("bbs_second_hand_chat")
public class SecondHandChat implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("senderId")
    private String senderId;

    @TableField("receiverId")
    private String receiverId;

    @TableField("userId")
    private String userId;

    @TableField("chaterId")
    private String chatterId;

    @TableField("messageType")
    private int messageType;

    @TableField("messageContent")
    private String messageContent;

    @TableField("state")
    private int state;

    @TableField("readState")
    private int readState;

    @TableField(value = "createTime", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
