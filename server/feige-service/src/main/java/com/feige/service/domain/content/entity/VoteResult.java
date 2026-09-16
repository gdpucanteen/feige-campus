package com.feige.service.domain.content.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 投票明细记录实体 — DIMC-04 修复（audit-findings/dim-consistency.md A-8/C-2）
 *
 * <p>接线说明: 原实体为死代码（仅 id/create_time/update_time 三个字段，无读写方、
 * 表 bbs_voteresult 从未在任何迁移中创建）。V52 按实际投票模型重建：
 * bbs_vote 每行即一个选项（optionText），因此"投了哪个选项"由 voteId 表达，
 * 每个用户对每个 voteId 最多一条明细（uk_voteresult_vote_user）。
 * contentId 为冗余列，用于单选投票（isMultiple=0）的跨选项 DB 侧防重判定。
 *
 * <p>Redis Set {@code feige:vote:{voteId}} / {@code feige:vote:content:{contentId}}
 * 降级为可丢失的加速层，键过期/丢失后由本表回源（读路径）与幂等防重（写路径）。
 */
@Data
@Accessors(chain = true)
@TableName("bbs_voteresult")
public class VoteResult implements Serializable {

    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    /** 投票项ID（bbs_vote.voteId，每行即一个选项） */
    @TableField("vote_id")
    private String voteId;

    /** 投票用户ID */
    @TableField("user_id")
    private String userId;

    /** 关联帖子ID（bbs_vote.contentId，冗余，用于单选跨选项防重） */
    @TableField("content_id")
    private String contentId;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
