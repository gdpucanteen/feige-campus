package com.feige.common.config;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.SerializerProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * ImageUrlSerializer 图片URL序列化器单元测试
 *
 * 覆盖:
 *  - null/空字符串处理
 *  - 单URL转换（OSS→CDN）
 *  - 多URL逗号分隔转换
 *  - 无匹配CDN映射时原样返回
 *  - init方法设置CDN映射
 */
@Tag("unit")
class ImageUrlSerializerTest {

    private ImageUrlSerializer serializer;

    @BeforeEach
    void setUp() {
        serializer = new ImageUrlSerializer();
        // 通过反射设置 @Value 字段
        ReflectionTestUtils.setField(serializer, "ossEndpoint", "oss-cn-hangzhou.aliyuncs.com");
        ReflectionTestUtils.setField(serializer, "ossCdnDomain", "cdn.feige-campus.com");
        // 调用 init 方法初始化静态映射
        serializer.init();
    }

    @Test
    @DisplayName("serialize-null值直接写入null")
    void serialize_null_writesNull() throws IOException {
        JsonGenerator gen = mock(JsonGenerator.class);
        SerializerProvider provider = mock(SerializerProvider.class);
        serializer.serialize(null, gen, provider);
        verify(gen).writeString((String) null);
    }

    @Test
    @DisplayName("serialize-空字符串直接写入空字符串")
    void serialize_emptyString_writesEmpty() throws IOException {
        JsonGenerator gen = mock(JsonGenerator.class);
        SerializerProvider provider = mock(SerializerProvider.class);
        serializer.serialize("", gen, provider);
        verify(gen).writeString("");
    }

    @Test
    @DisplayName("serialize-单个URL包含OSS源站时替换为CDN")
    void serialize_singleUrl_replacesOssWithCdn() throws IOException {
        JsonGenerator gen = mock(JsonGenerator.class);
        SerializerProvider provider = mock(SerializerProvider.class);
        String url = "https://bucket.oss-cn-hangzhou.aliyuncs.com/image.jpg";
        serializer.serialize(url, gen, provider);
        verify(gen).writeString("https://bucket.cdn.feige-campus.com/image.jpg");
    }

    @Test
    @DisplayName("serialize-单个URL不包含OSS源站时原样返回")
    void serialize_singleUrl_noMatch_returnsOriginal() throws IOException {
        JsonGenerator gen = mock(JsonGenerator.class);
        SerializerProvider provider = mock(SerializerProvider.class);
        String url = "https://example.com/image.jpg";
        serializer.serialize(url, gen, provider);
        verify(gen).writeString(url);
    }

    @Test
    @DisplayName("serialize-多个URL逗号分隔全部替换")
    void serialize_multipleUrls_allReplaced() throws IOException {
        JsonGenerator gen = mock(JsonGenerator.class);
        SerializerProvider provider = mock(SerializerProvider.class);
        String urls = "https://bucket.oss-cn-hangzhou.aliyuncs.com/img1.jpg,https://bucket.oss-cn-hangzhou.aliyuncs.com/img2.jpg";
        serializer.serialize(urls, gen, provider);
        verify(gen).writeString("https://bucket.cdn.feige-campus.com/img1.jpg,https://bucket.cdn.feige-campus.com/img2.jpg");
    }

    @Test
    @DisplayName("serialize-多个URL部分匹配部分不匹配")
    void serialize_multipleUrls_partialMatch() throws IOException {
        JsonGenerator gen = mock(JsonGenerator.class);
        SerializerProvider provider = mock(SerializerProvider.class);
        String urls = "https://bucket.oss-cn-hangzhou.aliyuncs.com/img1.jpg,https://example.com/img2.jpg";
        serializer.serialize(urls, gen, provider);
        verify(gen).writeString("https://bucket.cdn.feige-campus.com/img1.jpg,https://example.com/img2.jpg");
    }

    @Test
    @DisplayName("init-ossEndpoint和cdnDomain均为空时不添加映射")
    void init_bothEmpty_noMappingAdded() throws Exception {
        // 使用新的Serializer实例避免干扰共享静态字段
        ImageUrlSerializer emptySerializer = new ImageUrlSerializer();
        ReflectionTestUtils.setField(emptySerializer, "ossEndpoint", "");
        ReflectionTestUtils.setField(emptySerializer, "ossCdnDomain", "");
        assertDoesNotThrow(() -> emptySerializer.init());
    }

    @Test
    @DisplayName("init-ossEndpoint为null时不添加映射")
    void init_ossEndpointNull_noException() {
        ImageUrlSerializer nullSerializer = new ImageUrlSerializer();
        ReflectionTestUtils.setField(nullSerializer, "ossEndpoint", null);
        ReflectionTestUtils.setField(nullSerializer, "ossCdnDomain", "cdn.example.com");
        assertDoesNotThrow(() -> nullSerializer.init());
    }
}
