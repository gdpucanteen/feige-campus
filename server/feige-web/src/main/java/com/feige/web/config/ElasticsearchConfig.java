package com.feige.web.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.elasticsearch.client.ClientConfiguration;
import org.springframework.data.elasticsearch.client.elc.ElasticsearchConfiguration;

import javax.net.ssl.SSLContext;
import java.net.URI;

/**
 * Elasticsearch配置
 * 支持HTTP/HTTPS + 用户名密码认证
 * DEPLOY-007: 启用 HTTPS SSL 加密连接
 */
@Slf4j
@Configuration
@ConditionalOnProperty(name = "elasticsearch.enabled", havingValue = "true")
public class ElasticsearchConfig extends ElasticsearchConfiguration {

    @Value("${elasticsearch.scheme:https}")
    private String scheme;

    @Value("${elasticsearch.host:localhost}")
    private String host;

    @Value("${elasticsearch.port:9200}")
    private int port;

    @Value("${elasticsearch.username:elastic}")
    private String username;

    @Value("${elasticsearch.password:}")
    private String password;

    @Override
    public ClientConfiguration clientConfiguration() {
        String hostAndPort = host + ":" + port;
        boolean useSsl = "https".equalsIgnoreCase(scheme);

        ClientConfiguration.MaybeSecureClientConfigurationBuilder builder =
                ClientConfiguration.builder()
                        .connectedTo(hostAndPort);

        // DEPLOY-007: 当 scheme=https 时启用 SSL
        if (useSsl) {
            builder.usingSsl();
            log.info("Elasticsearch SSL 已启用: {}://{}", scheme, hostAndPort);
        }

        if (username != null && !username.isEmpty() && password != null && !password.isEmpty()) {
            builder.withBasicAuth(username, password);
        }

        return builder.build();
    }
}
