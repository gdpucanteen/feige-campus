package com.feige.v2.web.rest;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.operation.AgreementStore;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class V2PublicAgreementImageController {
    private final MediaApplicationService media;
    private final AgreementStore agreements;

    public V2PublicAgreementImageController(MediaApplicationService media, AgreementStore agreements) {
        this.media = media;
        this.agreements = agreements;
    }

    @GetMapping("/api/v2/agreements/images/{imageId}/preview")
    public ResponseEntity<InputStreamResource> getPublicAgreementImage(@PathVariable String imageId) {
        if (!PublicId.isValid(imageId)) throw ErrorCode.RESOURCE_NOT_FOUND.of("规则图片不存在");
        var image = media.readPublicAgreementImage(PublicId.parse(imageId), agreements);
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(image.mimeType())).contentLength(image.size())
                .body(new InputStreamResource(image.body()));
    }
}
