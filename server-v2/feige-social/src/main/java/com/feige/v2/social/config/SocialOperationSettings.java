package com.feige.v2.social.config;

import java.time.Duration;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 社交上下文运行参数（纯值对象，由装配层注入）。
 *
 * <p>阈值类的数字集中在这里而不是散落在 Service 里：举报折叠阈值会随治理策略调整，
 * 散落写法会让"为什么这条被折叠"无法回答。
 *
 * <p>刻意不含"评论长度上限"：那是 {@link com.feige.v2.social.domain.Comment} 的构造期不变量
 * （1000 码点），放进这里只会得到一份"看起来可调、实际没人读"的配置——而配置与不变量不一致时，
 * 运维改数字、代码按硬编码走，比没有配置更糟。要改长度上限就改编那条不变量（并同步契约 maxLength）。
 *
 * @param reportFoldThreshold 触发自动折叠所需的去重举报人数
 * @param revokeWindow        私信可撤回窗口；窗口外只允许管理员按治理流程处理
 */
public record SocialOperationSettings(int commentPageSize, int replyPageSize,
                                      int reportFoldThreshold, Duration revokeWindow, Duration notificationTtl,
                                      int undeliveredFlushBatch, int maxFoldersPerUser) {

    public SocialOperationSettings {
        Objects.requireNonNull(revokeWindow, "revokeWindow");
        Objects.requireNonNull(notificationTtl, "notificationTtl");
        if (commentPageSize < 1 || commentPageSize > 100 || replyPageSize < 1 || replyPageSize > 100) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须落在 1~100");
        }
        if (reportFoldThreshold < 3) {
            // 阈值不得低于 3：单人或双人举报就折叠，等于把治理权交给小团伙刷票。
            throw ErrorCode.VALIDATION_FAILED.of("自动折叠阈值不得小于 3");
        }
        if (revokeWindow.isZero() || revokeWindow.isNegative()) {
            throw ErrorCode.VALIDATION_FAILED.of("撤回窗口必须为正");
        }
        if (maxFoldersPerUser < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("收藏夹数量上限非法");
        }
    }

    public static SocialOperationSettings productionDefaults() {
        return new SocialOperationSettings(20, 10, 5, Duration.ofMinutes(2), Duration.ofDays(90), 50, 20);
    }

    public int clamp(int requested, int ceiling) {
        if (requested <= 0) {
            return Math.min(commentPageSize, ceiling);
        }
        return Math.min(requested, ceiling);
    }
}
