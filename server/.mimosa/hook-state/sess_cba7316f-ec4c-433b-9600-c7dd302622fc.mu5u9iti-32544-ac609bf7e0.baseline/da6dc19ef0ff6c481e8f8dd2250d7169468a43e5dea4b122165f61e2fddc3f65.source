package com.feige.web.config;

import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/**
 * 阿里云OSS配置 — 迁移自原始 OssConfig
 * 支持图片/视频上传到OSS
 */
@Data
@Component
@ConfigurationProperties(prefix = "aliyun.oss")
public class OssConfig {

    private String endpoint;
    private String bucketName;
    private String accessKeyId;
    private String accessKeySecret;
    // P1修复: 字段名从 baseUrl 改为 cdnDomain，与 application.yml 中 aliyun.oss.cdn-domain 正确映射
    private String cdnDomain;
    private int maxImageSize = 20;   // MB
    // SEC-RISK-004: 文件上传限制从 500MB 降为 50MB
    private int maxVideoSize = 50;   // MB

    private OSS ossClient;

    // SEC-OSS-CFG-02修复: 添加 @PostConstruct 校验，配置缺失时 fail-fast
    @PostConstruct
    public void validateConfig() {
        if (endpoint == null || endpoint.isBlank()) {
            throw new IllegalStateException("OSS endpoint 未配置，请检查 aliyun.oss.endpoint 环境变量");
        }
        if (accessKeyId == null || accessKeyId.isBlank()) {
            throw new IllegalStateException("OSS accessKeyId 未配置，请检查 aliyun.oss.access-key-id 环境变量");
        }
        if (accessKeySecret == null || accessKeySecret.isBlank()) {
            throw new IllegalStateException("OSS accessKeySecret 未配置，请检查 aliyun.oss.access-key-secret 环境变量");
        }
        if (bucketName == null || bucketName.isBlank()) {
            throw new IllegalStateException("OSS bucketName 未配置，请检查 aliyun.oss.bucket-name 环境变量");
        }
    }

    @Bean
    public OSS ossClient() {
        this.ossClient = new OSSClientBuilder().build(endpoint, accessKeyId, accessKeySecret);
        return this.ossClient;
    }

    @PreDestroy
    public void destroy() {
        if (ossClient != null) {
            ossClient.shutdown();
        }
    }

    public String getPublicUrl(String objectKey) {
        // P1修复: 使用 cdnDomain 而非 baseUrl（之前字段名不匹配导致所有图片URL变"null"）
        return cdnDomain + objectKey;
    }
}
