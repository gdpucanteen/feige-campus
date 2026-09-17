package com.feige.service.domain.trade.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 二手商品浏览历史实体 — 对齐 V34 迁移 bbs_secondhand_view_history 表
 * <p>
 * 唯一键 uk_secondhand_view_user_item(user_id, item_id) + UPSERT 覆盖 view_time:
 * 每用户对每商品只保留最近一次浏览时间（倒序去重的浏览历史）。
 */
@Data
@Accessors(chain = true)
@TableName("bbs_secondhand_view_history")
public class SecondhandViewHistory implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private String id;

    /** 浏览用户ID */
    @TableField("user_id")
    private String userId;

    /** 商品ID（bbs_second_hand_order.id） */
    @TableField("item_id")
    private String itemId;

    /** 最近浏览时间（UPSERT 覆盖更新） */
    @TableField("view_time")
    private LocalDateTime viewTime;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
