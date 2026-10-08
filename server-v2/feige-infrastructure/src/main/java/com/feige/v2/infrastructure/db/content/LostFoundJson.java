package com.feige.v2.infrastructure.db.content;

import java.io.IOException;
import java.time.Instant;
import java.util.Objects;

import tools.jackson.databind.JsonNode;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import com.feige.v2.content.domain.LostAndFoundInfo;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@link LostAndFoundInfo} ↔ JSON 的唯一映射点，随正文一起进 AES-GCM 密文列。
 *
 * <p>刻意只用 JDK 可序列化的标量（枚举名/字符串/epoch 毫秒）：不注册 JavaTimeModule，
 * 密文格式就与 Jackson 版本无关；时间走毫秒数，读取端 {@code ofEpochMilli} 回 Instant。
 * JSON 损坏视为数据事故（INTERNAL_ERROR 带内容 ID），绝不静默吞掉丢字段。
 */
final class LostFoundJson {

    private static final JsonMapper MAPPER = new JsonMapper();

    private LostFoundJson() {
    }

    static String write(LostAndFoundInfo info) {
        Objects.requireNonNull(info, "info");
        ObjectNode node = MAPPER.createObjectNode();
        node.put("orientation", info.orientation().name());
        node.put("itemCategory", info.itemCategory());
        node.put("description", info.description());
        node.put("locationBoardId", info.locationBoardId() == null ? null : info.locationBoardId().value());
        node.put("occurredAt", info.occurredAt().toEpochMilli());
        node.put("resolved", info.resolved());
        node.put("resolvedBy", info.resolvedBy() == null ? null : info.resolvedBy().value());
        node.put("resolvedAt", info.resolvedAt() == null ? null : info.resolvedAt().toEpochMilli());
        return node.toString();
    }

    static LostAndFoundInfo read(String json, PublicId contentId) {
        JsonNode node;
        try {
            node = MAPPER.readTree(json);
        } catch (JacksonException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("内容 " + contentId + " 的失物招领事实 JSON 损坏，拒绝半解读",
                    ex);
        }
        try {
            return new LostAndFoundInfo(
                    LostAndFoundInfo.Orientation.valueOf(node.required("orientation").asText()),
                    node.required("itemCategory").asText(),
                    node.required("description").asText(),
                    node.hasNonNull("locationBoardId")
                            ? PublicId.parse(node.get("locationBoardId").asText()) : null,
                    Instant.ofEpochMilli(node.required("occurredAt").asLong()),
                    node.path("resolved").asBoolean(false),
                    node.hasNonNull("resolvedBy")
                            ? PublicId.parse(node.get("resolvedBy").asText()) : null,
                    node.hasNonNull("resolvedAt")
                            ? Instant.ofEpochMilli(node.get("resolvedAt").asLong()) : null);
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("内容 " + contentId + " 的失物招领事实字段非法，拒绝半解读", ex);
        }
    }
}
