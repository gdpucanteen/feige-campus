package com.feige.common.config;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * 图片URL自动转换序列化器
 * 迁移自旧系统 ImageUrlSerializer
 *
 * 功能: 在JSON序列化时自动将OSS源站域名替换为对应CDN域名
 * 支持: 单个URL和逗号分隔的多个URL
 *
 * 使用方式: 在实体字段上添加注解
 * @JsonSerialize(using = ImageUrlSerializer.class)
 */
@Slf4j
@Component
public class ImageUrlSerializer extends JsonSerializer<String> {

    @Value("${oss.endpoint:}")
    private String ossEndpoint;

    @Value("${oss.cdn-domain:}")
    private String ossCdnDomain;

    private static String staticOssEndpoint;
    private static String staticOssCdnDomain;
    private static Map<String, String> CDN_MAPPING = new HashMap<>();

    @PostConstruct
    public void init() {
        staticOssEndpoint = ossEndpoint;
        staticOssCdnDomain = ossCdnDomain;

        if (ossEndpoint != null && !ossEndpoint.isEmpty()
                && ossCdnDomain != null && !ossCdnDomain.isEmpty()) {
            CDN_MAPPING.put(ossEndpoint, ossCdnDomain);
        }

        log.info("ImageUrlSerializer initialized, ossEndpoint={}, cdnDomain={}",
                ossEndpoint, ossCdnDomain);
    }

    @Override
    public void serialize(String value, JsonGenerator gen, SerializerProvider serializers)
            throws IOException {
        if (value == null || value.isEmpty()) {
            gen.writeString(value);
            return;
        }

        String transformedUrl;
        if (value.contains(",")) {
            transformedUrl = transformMultipleUrls(value);
        } else {
            transformedUrl = transformSingleUrl(value);
        }

        gen.writeString(transformedUrl);
    }

    private String transformMultipleUrls(String urls) {
        String[] urlArray = urls.split(",");
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < urlArray.length; i++) {
            if (i > 0) result.append(",");
            result.append(transformSingleUrl(urlArray[i].trim()));
        }
        return result.toString();
    }

    /**
     * 转换单个URL
     * 将OSS源站URL替换为CDN URL
     */
    private String transformSingleUrl(String url) {
        if (url == null || url.isEmpty()) return url;

        // 如果已经是完整URL（以http开头且不是OSS源站），直接返回
        for (Map.Entry<String, String> entry : CDN_MAPPING.entrySet()) {
            if (url.contains(entry.getKey())) {
                return url.replace(entry.getKey(), entry.getValue());
            }
        }

        return url;
    }
}
