package com.feige.service.domain.trade.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 二手商品收藏关系实体 — 对齐 V34 迁移 bbs_secondhand_favorite 表
 * <p>
 * P0-6: 收藏从 Redis-only(30天TTL静默丢失) 迁移为 DB 事实源，Redis 仅保留 favcount 计数缓存。
 * <p>
 * 唯一键 uk_secondhand_favorite_user_item(user_id, item_id):
 * 取消收藏为物理 DELETE（非逻辑删除），保证"删后重藏"不触发唯一键冲突，
 * 收藏状态以本表行存在性为唯一事实。
 */
@Data
@Accessors(chain = true)
@TableName("bbs_secondhand_favorite")
public class SecondhandFavorite implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private String id;

    /** 收藏用户ID */
    @TableField("user_id")
    private String userId;

    /** 商品ID（bbs_second_hand_order.id） */
    @TableField("item_id")
    private String itemId;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
