package com.feige.v2.bootstrap.event;

import java.util.Objects;

import com.feige.v2.platform.media.MediaApplicationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 媒体回收循环（P2-35）：物理删除已过回收期的对象（字节 + 行）。
 *
 * <p>{@link MediaApplicationService#reclaimExpired} 与仓储谓词 {@code findReclaimable}
 * （{@code deleted_at IS NOT NULL AND retention_until <= now}）早已写好、且单测覆盖，
 * 但一直没有生产调用方——后果是**回收站永不真正清空**：{@code retire()} 把媒体标成
 * {@code deleted_at} 并写下 {@code retention_until}（承诺保留期），到期后没有任何东西来删，
 * 行与对象存储里的字节永久留存。这是"承诺保留期却不执行"的第二例（第一例是定位轨迹）。
 *
 * <p>本类与 {@link ContentIdempotencyPurgeWorker} / {@link ErrandLocationSweepWorker} 同款薄壳：
 * 谓词、回收期判定（{@code reclaimableAt}）与 CAS 全在服务与仓储里，这里只按节拍调用。
 *
 * <p><b>一轮内续批而不是只处理一批</b>：回收没有"每轮只做一点"的必要（不像审核要给人看），
 * 积压越久占用越多。续批判据是 <b>本批回收数是否满额</b>——{@code reclaimExpired} 返回的是
 * 实际物理删除数（不是候选数），满额意味着候选被取尽的可能性很高，继续取下一批。
 *
 * <p>反过来"候选有 200 条但全被别人删了"（回收数 0）与"根本没有候选"在这一个返回值上无法区分，
 * 两者都收工：**这不是漏删**——剩余候选仍在库里，下一轮（30 分钟后）按同一谓词会再扫到。
 * 代价只是同一轮内不重复空扫。批数上限 {@code maxBatches} 防单轮失控；配合 {@code fixedDelay}
 * 上一轮跑完才开始下一轮。
 *
 * <p>多副本并发由 {@code purge} 的行级删除裁决：{@code execute()} 返回 0 的副本不会重复
 * {@code storage.delete} 同一 key（同一行只会被物理删除一次）。
 *
 * <p><b>单个对象失败不拖累整轮</b>：{@code purge} 成功而 {@code storage.delete} 失败会留下
 * 孤儿对象（行已删、字节还在），这不是本轮能修的——记 ERROR 后继续下一批，
 * 由对象存储的生命周期策略或对账任务兜住。让一个坏对象卡死整个回收队列更糟。
 */
public final class MediaReclaimWorker {

    private static final Logger log = LoggerFactory.getLogger(MediaReclaimWorker.class);

    /** 单批大小：与 IM 回收同量级，避免一次持有过多行。 */
    private static final int BATCH_SIZE = 200;

    /** 单轮批数上限：一轮最多处理 {@code BATCH_SIZE * MAX_BATCHES} 个对象。 */
    private static final int MAX_BATCHES = 25;

    private final MediaApplicationService media;

    public MediaReclaimWorker(MediaApplicationService media) {
        this.media = Objects.requireNonNull(media, "media");
    }

    /** 固定延迟轮询（默认 30 分钟一轮，启动后 5 分钟首跑），上一轮完成才开始下一轮。 */
    @Scheduled(fixedDelayString = "${feige.v2.platform.media-reclaim.interval-ms:1800000}",
            initialDelayString = "${feige.v2.platform.media-reclaim.initial-delay-ms:300000}")
    public void reclaim() {
        int reclaimed = 0;
        try {
            for (int batch = 0; batch < MAX_BATCHES; batch++) {
                int round = media.reclaimExpired(BATCH_SIZE);
                reclaimed += round;
                // 不满额（含 0）= 候选很可能已取尽，收工。0 也可能是"候选全被别人删了"，
                // 那种情况剩余候选仍在库里，下一轮重扫——因此这里收工不会漏删。
                if (round < BATCH_SIZE) {
                    break;
                }
            }
        } catch (RuntimeException failure) {
            // 本轮已删的条数不为零时一并报出：日志要反映"删到一半被打断"，而不是假装整轮没发生。
            log.error("媒体回收中断：本轮已物理删除 {} 个对象，下一轮按同一谓词续扫", reclaimed, failure);
            return;
        }
        // 静默空轮不打日志：正常部署下绝大多数轮次无事可做，刷屏会让真正的回收记录淹没。
        if (reclaimed > 0) {
            log.info("媒体回收：物理删除过期对象 {} 个（回收期已过，字节与行同时清除）", reclaimed);
        }
        // 孤儿清扫（论坛审查 P2）：回收站之后的第二段——悬空 PENDING_UPLOAD（登记后从未
        // complete、超过 24h 宽限）的行与字节同轮清理。失败不拖垮主回收循环（下轮重扫）。
        int swept = 0;
        try {
            for (int batch = 0; batch < MAX_BATCHES; batch++) {
                int round = media.sweepOrphaned(BATCH_SIZE);
                swept += round;
                if (round < BATCH_SIZE) {
                    break;
                }
            }
        } catch (RuntimeException failure) {
            log.warn("孤儿媒体清扫中断：本轮已清 {} 个，下一轮按同一谓词续扫", swept, failure);
            return;
        }
        if (swept > 0) {
            log.info("孤儿媒体清扫：清除悬空上传 {} 个（PENDING_UPLOAD 超过 24h 宽限）", swept);
        }
    }
}
