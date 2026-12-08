package com.feige.v2.web.rest.admin;

import tools.jackson.databind.json.JsonMapper;

final class AgreementCreateReceiptCodec {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private AgreementCreateReceiptCodec() {
    }

    static String encode(V2AdminAgreementController.AgreementDocumentView receipt) {
        return JSON.writeValueAsString(receipt);
    }

    static V2AdminAgreementController.AgreementDocumentView decode(String stored) {
        return JSON.readValue(stored, V2AdminAgreementController.AgreementDocumentView.class);
    }
}
