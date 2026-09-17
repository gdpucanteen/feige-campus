package com.feige.service.domain.content.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 投票实体 ??对齐原始 bbs_vote ??(camelCase列名)
 */
@Data
@Accessors(chain = true)
@TableName("bbs_vote")
public class Vote implements Serializable {

    @TableId(value = "voteId", type = IdType.ASSIGN_UUID)
    private String voteId;

    @TableField("contentId")
    private String contentId;

    @TableField("isMultiple")
    private int isMultiple;

    @TableField("ticketNum")
    private int ticketNum;

    @TableField("optionText")
    private String optionText;

    @TableField("deadline")
    private LocalDateTime deadline;

    @TableField(value = "createTime", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
