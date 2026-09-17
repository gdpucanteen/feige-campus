package com.feige.web.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.Components;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * P1新增: OpenAPI 文档配置
 * P3-14增强: 添加 GroupedOpenApi 分组，按业务模块组织 API 文档
 *
 * 开发环境访问:
 *   - Swagger UI: http://localhost:8082/swagger-ui.html
 *   - Knife4j UI: http://localhost:8082/doc.html
 *   - API JSON:   http://localhost:8082/v3/api-docs
 *   - 分组文档:   http://localhost:8082/v3/api-docs/{groupName}
 *
 * API 分组:
 *   - auth:      认证与用户体系
 *   - content:   内容（帖子）体系
 *   - social:    社交功能（组局/七日/投票/黑名单）
 *   - errand:    跑腿系统
 *   - trade:     二手交易
 *   - payment:   支付与钱包
 *   - admin:     管理后台端点
 *   - ai:        AI 与 RAG
 *   - misc:      其他功能（搜索/评分/悬赏/签到/抽奖等）
 */
@Configuration
public class OpenAPIConfig {

    private static final String SECURITY_SCHEME_NAME = "Bearer JWT";

    @Bean
    public OpenAPI customOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("肥哥校园 API 文档")
                        .description("校园社区系统 — 全栈 API 文档\n\n" +
                                "## 认证方式\n" +
                                "1. 调用 `/v1/auth/wx-login` 或 `/v1/auth/admin/login` 获取 accessToken\n" +
                                "2. 后续请求在 Header 中携带 `Authorization: Bearer {accessToken}`\n" +
                                "3. accessToken 过期后用 refreshToken 调用 `/v1/auth/refresh` 刷新\n\n" +
                                "## 响应格式\n" +
                                "所有接口统一返回 `CommonResult<T>`:\n" +
                                "```json\n" +
                                "{ \"code\": 200, \"message\": \"success\", \"data\": T, \"timestamp\": 0 }\n" +
                                "```\n" +
                                "code=200 表示成功，其他值表示业务错误\n\n" +
                                "## API 分组\n" +
                                "文档按业务模块分组，可在 Knife4j UI 左侧下拉切换:\n" +
                                "- auth: 认证/用户/签到/成就\n" +
                                "- content: 帖子/评论/板块/举报\n" +
                                "- social: 组局/七日/投票/黑名单\n" +
                                "- errand: 跑腿/骑手\n" +
                                "- trade: 二手交易/二手聊天\n" +
                                "- payment: 支付/钱包/财务\n" +
                                "- admin: 管理后台\n" +
                                "- ai: AI聊天/RAG\n" +
                                "- misc: 搜索/评分/悬赏/抽奖/签到活动等")
                        .version("2.0.0")
                        .contact(new Contact()
                                .name("肥哥校园开发团队")
                                .url("https://github.com/feige-campus")
                                .email("dev@feige-campus.com"))
                        .license(new License()
                                .name("MIT License")
                                .url("https://opensource.org/licenses/MIT")))
                .addSecurityItem(new SecurityRequirement().addList(SECURITY_SCHEME_NAME))
                .components(new Components()
                        .addSecuritySchemes(SECURITY_SCHEME_NAME,
                                new SecurityScheme()
                                        .type(SecurityScheme.Type.HTTP)
                                        .scheme("bearer")
                                        .bearerFormat("JWT")
                                        .in(SecurityScheme.In.HEADER)
                                        .name("Authorization")
                                        .description("JWT Bearer Token 认证")));
    }

    // ============ P3-14: API 分组配置 ============

    @Bean
    public GroupedOpenApi authGroup() {
        return GroupedOpenApi.builder()
                .group("auth")
                .displayName("认证与用户")
                .pathsToMatch("/v1/auth/**", "/v1/user/**", "/v1/sign/**")
                .build();
    }

    @Bean
    public GroupedOpenApi contentGroup() {
        return GroupedOpenApi.builder()
                .group("content")
                .displayName("内容（帖子）")
                .pathsToMatch("/v1/content/**", "/v1/comment/**", "/v1/plate/**", "/v1/inform/**")
                .build();
    }

    @Bean
    public GroupedOpenApi socialGroup() {
        return GroupedOpenApi.builder()
                .group("social")
                .displayName("社交功能")
                .pathsToMatch("/v1/party/**", "/v1/social/**", "/v1/auxiliary/**")
                .build();
    }

    @Bean
    public GroupedOpenApi errandGroup() {
        return GroupedOpenApi.builder()
                .group("errand")
                .displayName("跑腿系统")
                .pathsToMatch("/v1/errand/**", "/v1/rider/**")
                .build();
    }

    @Bean
    public GroupedOpenApi tradeGroup() {
        return GroupedOpenApi.builder()
                .group("trade")
                .displayName("二手交易")
                .pathsToMatch("/v1/secondhand/**", "/v1/secondhand-chat/**")
                .build();
    }

    @Bean
    public GroupedOpenApi paymentGroup() {
        return GroupedOpenApi.builder()
                .group("payment")
                .displayName("支付与钱包")
                .pathsToMatch("/v1/payment/**", "/v1/wallet/**", "/v1/admin/pay-config/**")
                .build();
    }

    @Bean
    public GroupedOpenApi adminGroup() {
        return GroupedOpenApi.builder()
                .group("admin")
                .displayName("管理后台")
                .pathsToMatch("/v1/admin/**", "/v1/operation/**")
                .build();
    }

    @Bean
    public GroupedOpenApi aiGroup() {
        return GroupedOpenApi.builder()
                .group("ai")
                .displayName("AI 与 RAG")
                .pathsToMatch("/v1/ai/**", "/v1/rag/**")
                .build();
    }

    @Bean
    public GroupedOpenApi miscGroup() {
        return GroupedOpenApi.builder()
                .group("misc")
                .displayName("其他功能")
                .pathsToMatch("/v1/search/**", "/v1/rating/**", "/v1/reward/**",
                        "/v1/lottery/**", "/v1/clock-in/**", "/v1/exchange/**",
                        "/v1/activity/**", "/v1/edu/**", "/v1/examine/**",
                        "/v1/upload/**", "/v1/wechat/**", "/v1/page-builder/**",
                        "/v1/announcement/**", "/v1/mini-app/**")
                .build();
    }
}
