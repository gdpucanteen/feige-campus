package com.feige.web.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.Components;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * P1新增: OpenAPI 文档配置
 *
 * 开发环境访问:
 *   - Swagger UI: http://localhost:8082/swagger-ui.html
 *   - Knife4j UI: http://localhost:8082/doc.html
 *   - API JSON:   http://localhost:8082/v3/api-docs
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
                                "code=200 表示成功，其他值表示业务错误")
                        .version("1.0.0")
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
}
