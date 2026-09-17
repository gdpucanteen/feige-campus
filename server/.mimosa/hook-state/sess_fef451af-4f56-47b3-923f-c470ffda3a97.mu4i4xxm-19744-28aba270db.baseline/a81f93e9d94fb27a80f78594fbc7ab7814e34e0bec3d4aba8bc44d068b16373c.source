package com.feige.web.dto.content;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.ConstraintViolation;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * V12-2: ContentPublishDTO.contentType 边界守卫 —
 * 失物招领语义 3=丢失/4=捡到 必须放行（原 @Max(3) 把"捡到"全量 400 拒绝，功能半边 DOA）；
 * 越界值（5 / -1）必须仍被拒绝，防止后续再收窄或放宽。
 */
class ContentPublishDTOTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    private static ContentPublishDTO dtoWithContentType(Integer contentType) {
        ContentPublishDTO dto = new ContentPublishDTO();
        dto.setTitle("标题");
        dto.setContentText("正文");
        dto.setContentType(contentType);
        return dto;
    }

    private static Set<ConstraintViolation<ContentPublishDTO>> violationsOn(Integer contentType) {
        Set<ConstraintViolation<ContentPublishDTO>> all = validator.validate(dtoWithContentType(contentType));
        return all.stream()
                .filter(v -> "contentType".equals(v.getPropertyPath().toString()))
                .collect(java.util.stream.Collectors.toSet());
    }

    @Test
    @DisplayName("contentType null 放行（Controller 缺省为 0=普通）")
    void contentTypeNullAllowed() {
        assertTrue(violationsOn(null).isEmpty());
    }

    @Test
    @DisplayName("contentType 0~4 全部放行 — 含失物招领 3=丢失/4=捡到")
    void contentType0to4Allowed() {
        for (int v = 0; v <= 4; v++) {
            assertTrue(violationsOn(v).isEmpty(), "contentType=" + v + " 应放行");
        }
    }

    @Test
    @DisplayName("contentType=5 越界拒绝")
    void contentType5Rejected() {
        Set<ConstraintViolation<ContentPublishDTO>> violations = violationsOn(5);
        assertEquals(1, violations.size());
        assertEquals("内容类型不合法", violations.iterator().next().getMessage());
    }

    @Test
    @DisplayName("contentType=-1 越界拒绝")
    void contentTypeNegativeRejected() {
        Set<ConstraintViolation<ContentPublishDTO>> violations = violationsOn(-1);
        assertEquals(1, violations.size());
        assertEquals("内容类型不合法", violations.iterator().next().getMessage());
    }
}
