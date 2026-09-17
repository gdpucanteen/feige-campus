package com.feige.service.domain.trade.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;

import java.math.BigDecimal;

/**
 * 出价消息编解码 — V3-R2-1 议价端到端修复
 *
 * messageType=2（出价）消息的 messageContent 固定为
 * {"type":"offer","price":12.5,"itemId":"..."} 结构 JSON：
 *  - 构造（build）仅在服务端进行：价格/商品ID由后端写入，客户端无法注入展示文本；
 *  - 落库前（SecondHandChatServiceImpl.sendMessage）经 parse 结构校验，
 *    防止任意调用方以 messageType=2 夹带自由文本。
 */
public final class OfferMessageCodec {

    /** 消息类型：1=文本 2=出价 3=图片（P2-9.4 新增图片，内容为图片 URL） */
    public static final int MESSAGE_TYPE_TEXT = 1;
    public static final int MESSAGE_TYPE_OFFER = 2;
    public static final int MESSAGE_TYPE_IMAGE = 3;

    private static final String TYPE_OFFER = "offer";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private OfferMessageCodec() {
    }

    /** 解析结果：price 已保证 >0 且最多两位小数；itemId 可空 */
    public record OfferPayload(BigDecimal price, String itemId) {
    }

    /**
     * 构造出价消息 content（Jackson 写入，保证 itemId 等字段正确转义）
     */
    public static String build(BigDecimal price, String itemId) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("type", TYPE_OFFER);
        node.put("price", price);
        node.put("itemId", itemId == null ? "" : itemId);
        try {
            return MAPPER.writeValueAsString(node);
        } catch (Exception e) {
            // ObjectMapper 内存构造不产生 IO 异常，此处仅为受检异常兜底
            throw new IllegalStateException("构造出价消息失败", e);
        }
    }

    /**
     * 解析并校验出价 JSON；非法结构/金额抛 BusinessException(VALIDATION_ERROR)
     */
    public static OfferPayload parse(String content) {
        if (content == null || content.isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "出价内容不能为空");
        }
        JsonNode node;
        try {
            node = MAPPER.readTree(content);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "出价消息格式非法");
        }
        if (node == null || !node.isObject() || !TYPE_OFFER.equals(node.path("type").asText())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "出价消息格式非法");
        }
        JsonNode priceNode = node.get("price");
        BigDecimal price = priceNode != null && priceNode.isNumber() ? priceNode.decimalValue() : null;
        if (price == null || price.signum() <= 0 || price.scale() > 2) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "出价金额必须大于0且最多两位小数");
        }
        JsonNode itemNode = node.get("itemId");
        String itemId = itemNode != null && itemNode.isTextual() ? itemNode.asText() : null;
        return new OfferPayload(price, itemId == null || itemId.isBlank() ? null : itemId);
    }
}
