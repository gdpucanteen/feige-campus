package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 组局参与实体 — 对齐原始 bbs_party_join 表
 */
@Data
@Accessors(chain = true)
@TableName("bbs_party_join")
public class PartyJoin implements Serializable {
    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;
    @TableField("party_id")
    private String partyId;
    @TableField("user_id")
    private String userId;
    @TableField("school_id")
    private Integer schoolId;
    @TableField("join_time")
    private LocalDateTime joinTime;
    @TableField("state")
    private Integer state;
}
