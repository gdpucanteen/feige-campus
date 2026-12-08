package com.feige.v2.infrastructure.db.commerce;

import com.feige.v2.commerce.domain.trade.SecondhandListing.CategoryDisclosure;
import com.feige.v2.commerce.domain.trade.SecondhandListing.DisclosureAnswer;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

final class ListingDisclosureCodec {
    private static final JsonMapper MAPPER = new JsonMapper();

    private ListingDisclosureCodec() { }

    static byte[] encrypt(CategoryDisclosure disclosure, AesGcmCipher cipher, String aad) {
        if (disclosure.templateVersion() == 0) return null;
        var fields = disclosure.answers().stream().map(answer -> new StoredField(answer.code(),
                answer.value(), answer.photoPositions(), answer.label(), answer.displayValue())).toList();
        try {
            return cipher.encrypt(MAPPER.writeValueAsBytes(
                    new StoredDisclosure(disclosure.templateCode(), disclosure.templateVersion(), fields)), aad);
        } catch (JacksonException failure) {
            throw ErrorCode.INTERNAL_ERROR.of("商品披露数据序列化失败", failure);
        }
    }

    static CategoryDisclosure decrypt(byte[] ciphertext, AesGcmCipher cipher, String aad) {
        if (ciphertext == null) return CategoryDisclosure.empty();
        try {
            var stored = MAPPER.readValue(cipher.decryptToText(ciphertext, aad), StoredDisclosure.class);
            var answers = stored.fields().stream().map(field -> new DisclosureAnswer(field.code(), field.value(),
                    field.photoPositions(), field.label(), field.displayValue())).toList();
            return new CategoryDisclosure(stored.templateCode(), stored.templateVersion(), answers);
        } catch (JacksonException failure) {
            throw ErrorCode.INTERNAL_ERROR.of("商品披露数据解析失败", failure);
        }
    }

    private record StoredDisclosure(String templateCode, int templateVersion, List<StoredField> fields) { }

    private record StoredField(String code, String value, List<Integer> photoPositions,
                               String label, String displayValue) { }
}
