package com.feige.web.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;

/**
 * AI 会话创建 DTO — 白名单字段，防止 Mass Assignment
 * <p>
 * P0-2: POST /v1/ai/chat/sessions 请求体。
 * 仅允许客户端指定可选 title；userId/schoolId/createTime 等均由服务端从 JWT/服务端时钟设置。
 * title 空白时服务端默认"新对话"（首条消息后自动截取前20字替换）。
 */
@Data
public class AIChatSessionCreateDTO implements Serializable {

    /**
     * 可选会话标题（列宽 VARCHAR(64)，限制60字防截断失败）
     */
    @Size(max = 60, message = "会话标题不能超过60字")
    private String title;
}
