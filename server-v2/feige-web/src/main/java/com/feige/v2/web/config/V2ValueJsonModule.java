package com.feige.v2.web.config;

import java.io.IOException;

import com.feige.v2.kernel.id.PublicId;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.module.SimpleModule;

/**
 * 领域值类型与 HTTP JSON 的唯一映射：{@link PublicId} 在线上一律是 UUID 字符串。
 *
 * <p>为什么必须在这里集中登记，而不是让每个 DTO 自己声明：
 * <ul>
 *   <li>{@code PublicId} 是 record，默认 Jackson 绑定会把它当成
 *       {@code {"uuid":"..."}} 对象——请求体回 "字符串" 直接 400，响应体则泄漏内部组件名，
 *       两处都和契约（{@code format: uuid} 字符串）不符；</li>
 *   <li> kernel/contracts 刻意不依赖 Jackson（ArchUnit 与 pom 都拦着），注解只能加在交付层；</li>
 *   <li>散在每个 DTO 里的 {@code String + parse} 会漂：72 条路由各写一遍，就必然出现
 *       "某条路由忘了校验、把非法 ID 透传进领域层"的那一条。</li>
 * </ul>
 *
 * <p>拒绝非法值走 {@link DeserializationContext#handleWeirdStringValue}：抛
 * {@code MismatchedInputException} → {@code HttpMessageNotReadableException} → 由
 * {@code RestErrorHandler} 统一翻成 {@code VALIDATION_FAILED} 信封，错误体不带原始值。
 * 不在这里发明第二套错误码，也不放松成"解析失败给 null"——那会让 {@code @NotNull} 之外的
 * 语义（例如游标 ID）静默变成"第一页"。
 *
 * <p>Spring Boot 会把容器里所有 {@code Module} Bean 注入自动配置的
 * {@code ObjectMapper}，因此真机与 MockMvc 台架共用本模块；测试台架直接
 * {@code registerModule(new V2ValueJsonModule())}，不另建一套"测试专用"映射。
 */
public final class V2ValueJsonModule extends SimpleModule {

    public V2ValueJsonModule() {
        super("feige-v2-value-types");
        addSerializer(PublicId.class, new PublicIdSerializer());
        addDeserializer(PublicId.class, new PublicIdDeserializer());
    }

    private static final class PublicIdSerializer extends JsonSerializer<PublicId> {
        @Override
        public void serialize(PublicId value, JsonGenerator generator, SerializerProvider provider)
                throws IOException {
            generator.writeString(value.value());
        }
    }

    private static final class PublicIdDeserializer extends JsonDeserializer<PublicId> {
        @Override
        public PublicId deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            String raw = parser.getValueAsString();
            if (!PublicId.isValid(raw)) {
                context.handleWeirdStringValue(PublicId.class, raw, "不是合法的 UUIDv7 标识");
            }
            return PublicId.parse(raw);
        }
    }
}
