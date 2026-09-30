package com.feige.v2.commerce.port;

import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手通知模板覆盖端口（执行文档阶段 5.10）：发送侧按 (租户, 模板键) 取后台配置的
 * 标题/正文覆盖；未配置返回 empty，发送侧走内置文案。
 *
 * <p>覆盖只改文案，不改触发规则与收件人——触发语义是代码事实；正文里的占位符
 * （{orderId}/{quota} 等）由发送侧以既有参数替换。
 */
public interface SecondhandNotificationTemplatePort {

    /** @param tenantId 模板按租户隔离；未配置/读不到行返回 empty（内置文案兜底） */
    Optional<Override> find(long tenantId, PublicId recipientId, String templateKey);

    record Override(String title, String body) {

        public Override {
            if (title == null || title.isBlank()) {
                throw new IllegalArgumentException("模板覆盖标题必填");
            }
        }

        public static Override of(SecondhandGlobalSettings.TemplateOverride override) {
            return new Override(override.title(), override.body());
        }
    }
}
