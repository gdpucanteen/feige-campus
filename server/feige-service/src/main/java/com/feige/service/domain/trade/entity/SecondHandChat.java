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

    /** Offer processing state: 0=pending, 1=accepted. Kept separate from read state. */
    public static final int OFFER_STATE_PENDING = 0;
    public static final int OFFER_STATE_ACCEPTED = 1;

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

    @TableField("offerState")
    private int offerState;

    @TableField(value = "createTime", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
