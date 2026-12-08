package com.feige.v2.web.rest.admin;

import tools.jackson.databind.json.JsonMapper;

final class AgreementActionPolicyReceiptCodec {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private AgreementActionPolicyReceiptCodec() { }

    static String encode(V2AdminAgreementController.AgreementActionPolicyView receipt) {
        return JSON.writeValueAsString(receipt);
    }

    static V2AdminAgreementController.AgreementActionPolicyView decode(String stored) {
        return JSON.readValue(stored, V2AdminAgreementController.AgreementActionPolicyView.class);
    }
}
