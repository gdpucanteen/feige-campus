package com.feige.v2.bootstrap.event;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.platform.port.PageTemplateRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 页面修订保留策略回收循环（P2-3）。
 *
 * <p>口径：每模板保留最新 {@code keep-latest} 版 <b>或</b> 最近 {@code keep-days} 天内创建的，
 * 两者取并集；并且**跳过被任何 {@code page_release} 引用的修订**——回滚与审计按
 * {@code (template_id, revision)} 找行，删掉引用版本等于毁掉可回滚历史。
 *
 * <p>为什么不是单纯的"删 180 天前"：一个页面可能半年只改两次，删时间窗外的会把它
 * 只剩 1 版；反过来只按版本数删，会把一次周末活动里改的 200 版全留下、却删掉三年前
 * 还有上线记录的版本。交集条件由仓储实现一条 DELETE 完成（SQL 里同时判时间与版本边界）。
 *
 * <p>调度遵循 {@code ContentIdempotencyPurgeWorker} 的薄壳纪律：删除逻辑在端口实现里，
 * 这里只做参数装配与日志；失败下一轮重试，静默空轮不打日志。
 */
public final class PageRevisionPurgeWorker {

    private static final Logger log = LoggerFactory.getLogger(PageRevisionPurgeWorker.class);

    private final PageTemplateRepository pages;
    private final int keepLatest;
    private final Duration keepWindow;

    public PageRevisionPurgeWorker(PageTemplateRepository pages, int keepLatest, Duration keepWindow) {
        this.pages = Objects.requireNonNull(pages, "pages");
        if (keepLatest < 1) throw new IllegalArgumentException("keepLatest 必须 ≥ 1");
        this.keepLatest = keepLatest;
        this.keepWindow = Objects.requireNonNull(keepWindow, "keepWindow");
    }

    /** 固定延迟轮询（默认 24 小时一轮，启动后 10 分钟首跑），上一轮完成才开始下一轮。 */
    @Scheduled(fixedDelayString = "${feige.v2.lowcode.revision-purge.interval-ms:86400000}",
            initialDelayString = "${feige.v2.lowcode.revision-purge.initial-delay-ms:600000}")
    public void purgeOldRevisions() {
        try {
            int purged = pages.purgeRevisions(keepLatest, Instant.now().minus(keepWindow));
            if (purged > 0) {
                log.info("页面修订回收：保留最近 {} 版 / {} 天，清理 {} 行（被 release 引用的版本已跳过）",
                        keepLatest, keepWindow.toDays(), purged);
            }
        } catch (RuntimeException failure) {
            log.error("页面修订回收失败，下一轮重试", failure);
        }
    }
}
