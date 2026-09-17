package com.feige.service.ai;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 推荐内容评分
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScoredContent implements Serializable {
    private Long contentId;
    private Double score;       // 综合评分 (0~1)
    private Double ctrScore;    // 预估点击率
    private Double likeScore;   // 预估点赞率
    private Double commentScore;// 预估评论率
    private String source;      // 召回通道: cf/content_sim/hot/follow
}
