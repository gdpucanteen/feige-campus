package com.feige.v2.infrastructure.db.money;

import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * {@code payment_order.checkout_params} 列的编解码（TEXT JSON，键排序保证同一份参数
 * 每次写出的字节一致）。列语义见 V20 迁移：可空——AUTHORIZED 之前的订单没有参数，
 * 历史行读回空 Map；<b>非空但不是合法 JSON 对象</b>按数据损坏处理，绝不静默吞掉。
 */
public final class CheckoutParamsCodec {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

    private CheckoutParamsCodec() {
    }

    public static String encode(Map<String, String> params) {
        if (params == null || params.isEmpty()) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(params);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("收银台参数序列化失败", ex);
        }
    }

    public static Map<String, String> decode(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, String> parsed = MAPPER.readValue(json,
                    new com.fasterxml.jackson.core.type.TypeReference<Map<String, String>>() {
                    });
            return parsed == null ? Map.of() : Map.copyOf(parsed);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("checkout_params 列不是合法 JSON 对象，疑似数据损坏", ex);
        }
    }

    /** 编解码器只做 Map&lt;String,String&gt;；此处显式约束非空值，防御契约键集漂移。 */
    public static Map<String, String> requireAllStrings(Map<String, String> params) {
        Objects.requireNonNull(params, "params");
        params.forEach((key, value) -> {
            if (key == null || key.isBlank() || value == null) {
                throw new IllegalArgumentException("收银台参数的键值都必须是非空字符串");
            }
        });
        return params;
    }
}
