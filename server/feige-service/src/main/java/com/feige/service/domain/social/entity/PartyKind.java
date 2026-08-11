package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;

/**
 * 组局类型实体 — 对齐原始 bbs_party_kind 表
 */
@Data
@Accessors(chain = true)
@TableName("bbs_party_kind")
public class PartyKind implements Serializable {
    @TableId(value = "kind_id", type = IdType.AUTO)
    private Integer kindId;
    @TableField("kind_name")
    private String kindName;
    @TableField("kind_icon")
    private String kindIcon;
    @TableField("school_id")
    private Integer schoolId;
    @TableField("sort_order")
    private Integer sortOrder;
}
