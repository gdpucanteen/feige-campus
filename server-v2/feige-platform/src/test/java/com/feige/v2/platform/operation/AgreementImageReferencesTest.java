package com.feige.v2.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class AgreementImageReferencesTest {
    private static final String ID = "018d359e-7825-7000-8000-000000000001";

    @Test
    void acceptsOnlyHostedImageReferencesAndRequiresAlternativeText() {
        String url = "/api/v2/agreements/images/" + ID + "/preview";
        assertThat(AgreementImageReferences.fromHtml("<img src='" + url + "' alt='商品交接示意'>"))
                .singleElement().satisfies(id -> assertThat(id.value()).isEqualTo(ID));
        assertThatThrownBy(() -> AgreementImageReferences.fromHtml("<img src='" + url + "'>"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
    }

    @Test
    void replacesUnhostedImagesWithTheirAlternativeTextAtReadTime() {
        assertThat(new AgreementContentSanitizer().sanitize("<p><img src='https://images.example.test/a.png' alt='交接示意'></p>"))
                .isEqualTo("<p>交接示意</p>");
    }
}
