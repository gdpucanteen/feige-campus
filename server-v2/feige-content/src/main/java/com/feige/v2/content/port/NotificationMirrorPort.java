package com.feige.v2.content.port;

import java.time.Instant;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 通知镜像端口（平台上下文）。
 *
 * <p>内容侧只镜像"存在一条新内容"这件事，<b>永远不把正文写进通知存储</b>：
 * 通知收件人各不相同，正文必须在投递/展示时按收件人策略重新解析
 * （见 {@code ContentOutletService#notificationBody}）。
 *
 * @param safePreview 允许入库的预览：闸门生效时必须就是占位文案
 */
public interface NotificationMirrorPort {

    void mirror(MirroredContent mirrored);

    /** 内容删除或策略版本变更后失效镜像；实现方按 (contentId, policyVersion) 精确定位。 */
    void evict(PublicId contentId, long policyVersion);

    record MirroredContent(PublicId contentId, long tenantId, long policyVersion, PublicId exposedAuthorId,
                           String status, String safePreview, Instant mirroredAt) {

        public MirroredContent {
            if (contentId == null || exposedAuthorId == null) {
                throw ErrorCode.VALIDATION_FAILED.of("通知镜像必须包含内容与公开作者标识");
            }
            if (safePreview == null || safePreview.isBlank()) {
                throw ErrorCode.VALIDATION_FAILED.of("通知镜像预览不能为空（无权时写占位文案）");
            }
        }

        /** 闸门生效内容只允许占位文案入库。 */
        public static MirroredContent gated(PublicId contentId, long tenantId, long policyVersion,
                                            PublicId exposedAuthorId, String status, String placeholder,
                                            Instant mirroredAt) {
            return new MirroredContent(contentId, tenantId, policyVersion, exposedAuthorId, status,
                    placeholder, mirroredAt);
        }
    }
}
