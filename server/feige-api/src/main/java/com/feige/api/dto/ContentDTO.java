package com.feige.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 内容帖子 DTO — 跨服务共享
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ContentDTO implements Serializable {
    private String id;
    private String userId;
    private String title;
    private String content;
    private String plateId;
    private Integer schoolId;
    private Integer status;       // 0=待审核, 1=已发布, 2=已删除, 3=被拒绝
    private Integer viewCount;
    private Integer likeCount;
    private Integer commentCount;
    private LocalDateTime createdAt;
}
