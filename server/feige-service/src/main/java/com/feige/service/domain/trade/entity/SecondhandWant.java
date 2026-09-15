package com.feige.service.domain.trade.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 二手商品“我想要”关系。
 *
 * 与收藏关系分表，避免用户收藏商品时被错误计入购买意向；唯一键保证
 * 重试和并发点击不会重复增加人数。
 */
@Data
@Accessors(chain = true)
@TableName("bbs_secondhand_want")
public class SecondhandWant implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private String id;

    @TableField("user_id")
    private String userId;

    @TableField("item_id")
    private String itemId;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
