package com.feige.service.domain.user.entity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

/**
 * {@code User} 的机密字段永不进 JSON。
 *
 * <p>起因：实体里 10 个机密字段都带 {@code @JsonIgnore}，V61 新加的 {@code secAnswer1/secAnswer2}
 * 注释写着"永不回传前端"却没带这道注解 —— 而公开的 {@code /user/following/{id}} 会把整个实体
 * （含 BCrypt 后的密保答案）序列化出去。少一个注解就是一条泄密路径，所以这里按**名单**逐条断言：
 * 名单里的字段必须存在、必须带注解、序列化后必须不出现。新增机密字段时先把名字加进名单。
 */
class UserSecretSerializationTest {

    private static final List<String> SECRET_FIELDS = List.of(
            "password", "phone", "phoneHash", "stuNum", "email", "idCardUrl", "openId", "unionId",
            "lastIp", "inviter", "secAnswer1", "secAnswer2");

    private static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules().build();

    @Test
    @DisplayName("名单里的机密字段确实存在，且每一个都带 @JsonIgnore")
    void everySecretFieldIsAnnotated() throws Exception {
        for (String name : SECRET_FIELDS) {
            Field field = find(name);
            assertNotNull(field, "机密字段名单里写了 " + name + "，但实体上没有这个字段（名单过时或字段改名）");
            assertTrue(field.isAnnotationPresent(JsonIgnore.class),
                    "机密字段 " + name + " 缺少 @JsonIgnore —— 它会随实体一起被序列化出去");
        }
    }

    @Test
    @DisplayName("全字段填充后序列化，没有任何机密字段出现在 JSON 里；公开字段仍在")
    void serializedUserCarriesNoSecrets() throws Exception {
        User user = new User();
        int populated = 0;
        for (Field field : User.class.getDeclaredFields()) {
            if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Class<?> type = field.getType();
            try {
                if (type == String.class) {
                    field.set(user, "SET-" + field.getName());
                    populated++;
                } else if (type == Integer.class) {
                    field.set(user, Integer.valueOf(7));
                    populated++;
                } else if (type == Long.class) {
                    field.set(user, Long.valueOf(7L));
                    populated++;
                } else if (type == java.time.LocalDateTime.class) {
                    field.set(user, java.time.LocalDateTime.of(2026, 9, 21, 12, 0));
                    populated++;
                } else if (type == java.time.LocalDate.class) {
                    field.set(user, java.time.LocalDate.of(2026, 9, 21));
                    populated++;
                } else if (type == Boolean.class) {
                    field.set(user, Boolean.TRUE);
                    populated++;
                }
            } catch (RuntimeException | IllegalAccessException ignored) {
                // 个别字段有只读派生 getter，填不进去不影响本用例的结论
            }
        }
        // 分母：确实往实体上写了值，否则"JSON 里没有机密字段"是空转出来的绿
        assertTrue(populated >= 15, "只填充了 " + populated + " 个字段，实体结构变了？本用例会失去判别力");

        String json = MAPPER.writeValueAsString(user);
        for (String name : SECRET_FIELDS) {
            assertFalse(json.contains("\"" + name + "\""), "机密字段泄漏进 JSON: " + name + " | " + json);
        }
        // 反向对照：公开字段必须还在，证明不是"整个对象没序列化"造成的假绿
        assertTrue(json.contains("\"userId\""), "序列化结果为空/异常，用例失去判别力: " + json);
        assertTrue(json.contains("\"nickName\"") || json.contains("\"username\"") || json.contains("\"avatar\""),
                "公开字段一个都没出现，说明序列化根本没跑: " + json);
    }

    private static Field find(String name) {
        for (Field field : User.class.getDeclaredFields()) {
            if (field.getName().equals(name)) {
                return field;
            }
        }
        return null;
    }
}
