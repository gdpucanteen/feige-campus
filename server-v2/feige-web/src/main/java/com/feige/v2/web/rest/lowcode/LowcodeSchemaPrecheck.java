package com.feige.v2.web.rest.lowcode;

/**
 * @deprecated 已迁往 {@code com.feige.v2.platform.lowcode.LowcodeSchemaPrecheck}：
 * web 层架构门禁禁止依赖 Jackson ObjectMapper——schema 预检是平台能力而不是交付面职责。
 * 本壳只为历史全限定名引用的编译兼容保留，随下一轮清理删除；请直接引用 platform 版本。
 */
@Deprecated(since = "V41", forRemoval = true)
public final class LowcodeSchemaPrecheck {

    private LowcodeSchemaPrecheck() {
    }

    /** 转发 platform 版本；本壳自身不持有任何 Jackson 类型。 */
    public static void requireV3Safe(String schema) {
        com.feige.v2.platform.lowcode.LowcodeSchemaPrecheck.requireV3Safe(schema);
    }
}
