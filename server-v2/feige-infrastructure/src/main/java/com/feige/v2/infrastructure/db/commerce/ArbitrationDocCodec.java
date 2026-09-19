package com.feige.v2.infrastructure.db.commerce;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * {@code secondhand_order_arbitration.arbitrations_ciphertext} 的载荷编解码。
 *
 * <p>仲裁案是二手订单聚合<b>内部</b>的值列表（构造期就校验裁决与案号的一致性），
 * 不是独立生命周期的事实，因此随聚合 CAS 整列读写，而不是映射成 {@code arbitration_case}
 * 那张独立建表的行（V1 的表按独立仲裁流程建模，状态/裁决枚举与聚合对不上，见适配器报告）。
 * 序列化走手工拼装的 {@code Map/JsonNode}，不靠 Jackson 反射域记录——
 * 域记录将来怎么改构造器都不至于悄悄改变存储格式。
 */
final class ArbitrationDocCodec {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ArbitrationDocCodec() {
    }

    static byte[] toJson(List<ArbitrationCase> arbitrations, PublicId orderId) {
        try {
            ArrayNode array = MAPPER.createArrayNode();
            for (ArbitrationCase arbitration : arbitrations) {
                array.add(toNode(arbitration));
            }
            ObjectNode root = MAPPER.createObjectNode();
            root.set("arbitrations", array);
            return MAPPER.writeValueAsBytes(root);
        } catch (Exception ex) {
            throw ErrorCode.INTERNAL_ERROR.of("订单 " + orderId + " 的仲裁案列表序列化失败: " + ex.getMessage());
        }
    }

    static List<ArbitrationCase> fromJson(byte[] payload, PublicId orderId) {
        if (payload == null || payload.length == 0) {
            return List.of();
        }
        try {
            JsonNode root = MAPPER.readTree(payload);
            JsonNode array = root.get("arbitrations");
            if (array == null || !array.isArray()) {
                throw ErrorCode.INTERNAL_ERROR.of("订单 " + orderId + " 的仲裁案密文缺少 arbitrations 数组");
            }
            List<ArbitrationCase> parsed = new ArrayList<>(array.size());
            for (JsonNode node : array) {
                parsed.add(toCase(node, orderId));
            }
            return List.copyOf(parsed);
        } catch (V2Exception ex) {
            throw ex;
        } catch (Exception ex) {
            throw ErrorCode.INTERNAL_ERROR.of("订单 " + orderId + " 的仲裁案密文解析失败: " + ex.getMessage());
        }
    }

    private static ObjectNode toNode(ArbitrationCase arbitration) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("caseId", arbitration.caseId().value());
        node.put("applicantId", arbitration.applicantId().value());
        node.put("respondentId", arbitration.respondentId().value());
        node.put("claim", arbitration.claim());
        node.put("state", arbitration.state().name());
        node.put("filedAt", arbitration.filedAt().toEpochMilli());
        node.put("evidenceDeadline", arbitration.evidenceDeadline().toEpochMilli());
        node.put("version", arbitration.version());
        if (arbitration.ruling() != null) {
            node.put("ruling", arbitration.ruling().name());
        }
        if (arbitration.refundAmount() != null) {
            node.put("refundMinor", arbitration.refundAmount().minor());
            node.put("refundCurrency", arbitration.refundAmount().currency());
        }
        node.put("ruledAt", millis(arbitration.ruledAt()));
        node.put("arbitratorId", id(arbitration.arbitratorId()));
        node.put("approvalRef", arbitration.approvalRef());
        ArrayNode evidences = node.putArray("evidences");
        for (ArbitrationCase.Evidence evidence : arbitration.evidences()) {
            ObjectNode item = evidences.addObject();
            item.put("evidenceId", evidence.evidenceId().value());
            item.put("submittedBy", evidence.submittedBy().value());
            item.put("fileReference", evidence.fileReference());
            item.put("description", evidence.description());
            item.put("at", evidence.at().toEpochMilli());
            item.put("lateSubmission", evidence.lateSubmission());
        }
        return node;
    }

    private static ArbitrationCase toCase(JsonNode node, PublicId orderId) {
        List<ArbitrationCase.Evidence> evidences = new ArrayList<>();
        JsonNode evidenceNodes = node.get("evidences");
        if (evidenceNodes != null) {
            for (JsonNode item : evidenceNodes) {
                evidences.add(new ArbitrationCase.Evidence(
                        PublicId.parse(require(item, "evidenceId", orderId)),
                        PublicId.parse(require(item, "submittedBy", orderId)),
                        require(item, "fileReference", orderId),
                        text(item, "description"),
                        instant(item, "at"),
                        item.path("lateSubmission").asBoolean(false)));
            }
        }
        JsonNode refundMinor = node.get("refundMinor");
        return new ArbitrationCase(
                PublicId.parse(require(node, "caseId", orderId)),
                PublicId.parse(require(node, "applicantId", orderId)),
                PublicId.parse(require(node, "respondentId", orderId)),
                require(node, "claim", orderId),
                ArbitrationCase.State.valueOf(require(node, "state", orderId)),
                node.hasNonNull("ruling") ? ArbitrationCase.Ruling.valueOf(node.get("ruling").asText()) : null,
                refundMinor == null ? null : Money.ofMinor(refundMinor.asLong(), textOr(node, "refundCurrency",
                        Money.CNY)),
                instant(node, "filedAt"),
                instant(node, "evidenceDeadline"),
                node.hasNonNull("ruledAt") ? instant(node, "ruledAt") : null,
                node.hasNonNull("arbitratorId") ? PublicId.parse(node.get("arbitratorId").asText()) : null,
                text(node, "approvalRef"),
                evidences,
                node.path("version").asLong(0));
    }

    private static String require(JsonNode node, String field, PublicId orderId) {
        String value = text(node, field);
        if (value == null || value.isBlank()) {
            throw ErrorCode.INTERNAL_ERROR.of("订单 " + orderId + " 的仲裁案密文缺少字段 " + field);
        }
        return value;
    }

    private static String text(JsonNode node, String field) {
        return node.hasNonNull(field) ? node.get(field).asText() : null;
    }

    private static String textOr(JsonNode node, String field, String fallback) {
        String value = text(node, field);
        return value == null ? fallback : value;
    }

    private static Instant instant(JsonNode node, String field) {
        JsonNode value = node.get(field);
        Objects.requireNonNull(value, field);
        return Instant.ofEpochMilli(value.asLong());
    }

    private static Long millis(Instant instant) {
        return instant == null ? null : instant.toEpochMilli();
    }

    private static String id(PublicId value) {
        return value == null ? null : value.value();
    }
}
