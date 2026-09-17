package com.feige.web.config;

import com.aliyun.oss.OSS;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * OssConfig：fail-fast 校验/客户端构建/destroy/getPublicUrl 全分支
 */
class OssConfigCoverageTest {

    @Test
    void validateConfig_missingEach() {
        OssConfig cfg = new OssConfig();
        assertThrows(IllegalStateException.class, cfg::validateConfig);
        cfg.setEndpoint("oss-cn.aliyuncs.com");
        assertThrows(IllegalStateException.class, cfg::validateConfig);
        cfg.setAccessKeyId("id");
        assertThrows(IllegalStateException.class, cfg::validateConfig);
        cfg.setAccessKeySecret("sec");
        assertThrows(IllegalStateException.class, cfg::validateConfig);
        cfg.setBucketName("bkt");
        cfg.validateConfig(); // 全配置通过

        // blank 分支
        OssConfig blank = new OssConfig();
        blank.setEndpoint(" ");
        assertThrows(IllegalStateException.class, blank::validateConfig);
    }

    @Test
    void ossClient_and_destroy() {
        OssConfig cfg = new OssConfig();
        cfg.setEndpoint("https://oss-cn-shenzhen.aliyuncs.com");
        cfg.setAccessKeyId("ak");
        cfg.setAccessKeySecret("sk");
        cfg.setBucketName("bkt");
        OSS client = cfg.ossClient();
        assertNotNull(client);
        assertSame(client, cfg.getOssClient());
        cfg.destroy();
        // 无客户端时 destroy 不抛
        new OssConfig().destroy();
    }

    @Test
    void getPublicUrl() {
        OssConfig cfg = new OssConfig();
        cfg.setCdnDomain("https://cdn.example.com/");
        assertEquals("https://cdn.example.com/a/b.png", cfg.getPublicUrl("a/b.png"));
    }
}
