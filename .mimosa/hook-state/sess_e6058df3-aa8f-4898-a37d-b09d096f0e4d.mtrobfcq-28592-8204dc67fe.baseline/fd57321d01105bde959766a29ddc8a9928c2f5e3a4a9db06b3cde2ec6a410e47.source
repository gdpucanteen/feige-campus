package com.feige.service.ai;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 内容审核任务 (通过 RabbitMQ 传递)
 *
 * P0-2修复: contentId/userId 改为 String 类型，与 Content 实体保持一致
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ContentModerationTask implements Serializable {
    private String contentId;
    private String userId;
    private String content;      // 帖子/评论内容
    private String contentType;  // post=帖子, comment=评论
}
