package com.feige.web.config;

import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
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
