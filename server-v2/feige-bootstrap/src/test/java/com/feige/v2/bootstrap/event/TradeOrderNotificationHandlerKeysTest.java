package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys;
import org.junit.jupiter.api.Test;

/**
 * 发送侧查询键 ↔ 管理端可覆盖清单对账（2026-11-15 补）。
 *
 * <p>{@code JooqCommerceNotifierKeysTest} 只对账"文案表 ↔ ALL"；本类补另一半：
 * {@code TradeOrderNotificationHandler} 的覆盖查询键此前用裸字符串——键名写错一个字符
 * （{@code secondhand.order.refund-final} ≠ {@code secondhand.refund.final}）不报错、保存也成功，
 * 只是覆盖永远匹配不到（2026-11-15 修复的真实缺陷）。本测试扫描 Handler 源码里的
 * {@code secondhand.*} 字符串字面量，全部必须落在领域清单里；用常量的地方天然安全，扫描不到。
 */
class TradeOrderNotificationHandlerKeysTest {

    private static final Pattern SECONDHAND_LITERAL = Pattern.compile("\"(secondhand\\.[A-Za-z0-9._-]+)\"");

    @Test
    void handlerQueryKeysAllBelongToTheAdminOverridableCatalog() throws IOException {
        String source = Files.readString(locateHandlerSource());
        Matcher matcher = SECONDHAND_LITERAL.matcher(source);
        while (matcher.find()) {
            String key = matcher.group(1);
            assertThat(SecondhandNotificationKeys.ALL)
                    .as("Handler 覆盖查询键 %s 不在管理端可覆盖清单里：配置保存成功但覆盖永远不生效"
                            + "（键名 typo 的静默失效，须改用 SecondhandNotificationKeys 常量）", key)
                    .contains(key);
        }
    }

    private static Path locateHandlerSource() {
        Path cursor = Path.of("").toAbsolutePath();
        while (cursor != null) {
            Path candidate = cursor.resolve(
                    "feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/TradeOrderNotificationHandler.java");
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            Path alternative = cursor.resolve(
                    "server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/TradeOrderNotificationHandler.java");
            if (Files.isRegularFile(alternative)) {
                return alternative;
            }
            cursor = cursor.getParent();
        }
        throw new UncheckedIOException(new IOException("未找到 TradeOrderNotificationHandler 源文件"));
    }
}
