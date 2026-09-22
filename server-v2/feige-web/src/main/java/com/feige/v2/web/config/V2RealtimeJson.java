package com.feige.v2.web.config;

import java.io.IOException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

/**
 * 实时通道（ws/sse 交付面）的 JSON 出入口：Jackson 只在这一处被装配，rest/ws/sse 包内
 * 不直接持有 {@code ObjectMapper}（架构门禁 webLayerIsAdapterOnly 的约束）。
 *
 * <p>帧载荷是"已过访问判定的原文 + 去重锚"的包装，不含租户/资金等需要值类型模块的形状；
 * MVC 响应的序列化仍走容器统一的 message converters，不经此处。
 */
@Component
public class V2RealtimeJson {

    private final ObjectMapper mapper;

    public V2RealtimeJson(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /** 解析一帧客户端报文；非法 JSON 抛 {@link IllegalArgumentException}（调用方回错误帧，不断连）。 */
    public JsonNode parse(String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("帧不是合法 JSON", ex);
        }
    }

    /** 序列化服务端帧；任何帧形状都是本层自建的 Map/节点，序列化失败属编程错误。 */
    public String write(Object frame) {
        try {
            return mapper.writeValueAsString(frame);
        } catch (IOException ex) {
            throw new IllegalStateException("服务端帧序列化失败", ex);
        }
    }

    /**
     * 服务端推送帧：{@code chat.message} 包装 eventId（客户端去重锚）+
     * 已判定的载荷原文（{@code chat.messageRouted} payload，原样嵌入不重排）。
     */
    public String chatPush(String payloadText, String eventId) {
        ObjectNode frame = mapper.createObjectNode();
        frame.put("type", "chat.message");
        frame.put("eventId", eventId);
        try {
            frame.set("message", mapper.readTree(payloadText));
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("推送载荷不是合法 JSON", ex);
        }
        return write(frame);
    }
}
