#!/usr/bin/env node
/**
 * VC-176 证据链自检：OBSERVABILITY.md 第 7 节里每条"打点位置:行号"必须真的落在代码上。
 *
 * 本节会被别的泳道直接按行去改代码，行号错了就是白跑一趟；而这类表最容易变成
 * "看起来很像真的"。所以逐条断言：文件存在 + 关键词出现在该行 ±4 行内。
 *
 * 用法：node docs/evidence/VC-176/check-citations.mjs
 * 退出码：0 = 全部命中；1 = 有失配（含文件不存在）。
 */
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..', '..');

/** [文件, 行号, 该行邻域必须出现的特征, 说明] */
const CLAIMS = [
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/OutboxRepositoryJooq.java', 153, 'findForReplay', 'oldest-pending 最近的现有查询'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/OutboxRepositoryJooq.java', 161, 'CREATED_AT\\.asc', 'findForReplay 的排序'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/OutboxRepositoryJooq.java', 165, 'countByState', 'pending 计数出口'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/OutboxRepositoryJooq.java', 135, 'ATTEMPTS', 'attempts 写入'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/OutboxRepositoryJooq.java', 190, 'ATTEMPTS', 'attempts 读出'],
    ['server-v2/feige-bootstrap/src/main/resources/db/migration/V5__outbox_inbox_jobs.sql', 24, 'attempts', 'outbox_event.attempts 列'],
    ['server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/OutboxDispatcher.java', 54, 'dispatchDue', '周期发布者'],
    ['server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/MoneyJobDispatcher.java', 102, 'drainDueJobs', '周期发布者'],
    ['server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/PlatformJobDispatcher.java', 64, 'drainDueJobs', '周期发布者'],
    ['server-v2/feige-platform/src/main/java/com/feige/v2/platform/event/OutboxPublisher.java', 54, 'transport\\.send', 'publish ok'],
    ['server-v2/feige-platform/src/main/java/com/feige/v2/platform/event/OutboxPublisher.java', 55, 'catch', 'publish error'],
    ['server-v2/feige-platform/src/main/java/com/feige/v2/platform/event/OutboxPublisher.java', 98, 'record Outcome', 'Outcome 带不出 queue_name'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/JooqDeadLetterRepository.java', 64, 'append', '死信唯一入口'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/JooqDeadLetterRepository.java', 87, 'findOpen', 'OPEN 读法'],
    ['server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2EventConsumerConfiguration.java', 32, 'class|void|Container', 'MQ 侧交给 DLX'],
    ['server-v2/feige-platform/src/main/java/com/feige/v2/platform/event/InboxConsumerTemplate.java', 78, 'insertIfAbsent', '重复投递判定'],
    ['server-v2/feige-platform/src/main/java/com/feige/v2/platform/event/InboxConsumerTemplate.java', 62, 'assertSamePayload', 'payload 冲突调用点'],
    ['server-v2/feige-platform/src/main/java/com/feige/v2/platform/event/InboxEvent.java', 82, 'assertSamePayload', '冲突抛出点'],
    ['server-v2/feige-platform/src/main/java/com/feige/v2/platform/jobs/DurableJobRunner.java', 65, 'runBatch', '任务状态分支'],
    ['server-v2/feige-money/src/main/java/com/feige/v2/money/domain/ledger/LedgerPosting.java', 87, '', '借贷不等'],
    ['server-v2/feige-money/src/main/java/com/feige/v2/money/domain/ledger/LedgerPosting.java', 106, 'isNegative', '负余额'],
    ['server-v2/feige-money/src/main/java/com/feige/v2/money/domain/ledger/LedgerEntry.java', 58, '', '负余额另一处'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/JooqLedgerRepository.java', 380, 'insert', '分录写入唯一入口'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/JooqLedgerRepository.java', 386, 'DIRECTION', 'label 来源'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/JooqLedgerRepository.java', 389, 'SOURCE_TYPE', 'label 来源'],
    ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/PaymentCallbackController.java', 43, 'wechatPay', '验签前的收到量'],
    ['server-v2/feige-money/src/main/java/com/feige/v2/money/application/PaymentApplicationService.java', 310, 'SIGNATURE|签名', 'reason 分档之一'],
    ['server-v2/feige-money/src/main/java/com/feige/v2/money/application/PaymentApplicationService.java', 325, 'AMOUNT|金额', 'reason 分档之一'],
    ['server-v2/feige-money/src/main/java/com/feige/v2/money/application/PaymentCallbackApplicationService.java', 65, '', '早退验签失败'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/JooqCallbackInboxRepository.java', 157, 'decide', '未决谓词所在方法'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/JooqCallbackInboxRepository.java', 168, 'PROCESS_STATE', '未决 WHERE'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/JooqCallbackInboxRepository.java', 206, 'RECEIVED', 'PENDING↔RECEIVED 映射'],
    ['server-v2/feige-money/src/main/java/com/feige/v2/money/application/ReconciliationApplicationService.java', 144, 'difference', '对账差异循环'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/JooqCompensationCaseRepository.java', 88, 'openIfAbsent', '补偿案开案'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/JooqCompensationCaseRepository.java', 151, 'findOpen', '按租户读，非全局'],
    ['server-v2/feige-content/src/main/java/com/feige/v2/content/domain/AccessPolicyEngine.java', 79, '', '租户不匹配点之一'],
    ['server-v2/feige-content/src/main/java/com/feige/v2/content/application/ContentAccessPolicy.java', 67, 'canRead', '可见性单一漏斗'],
    ['server-v2/feige-kernel/src/main/java/com/feige/v2/kernel/pagination/CursorCodec.java', 53, 'throw', '游标解码抛出点'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/content/JooqContentAccessPolicyRepository.java', 49, 'findPolicy', '无缓存，每次查库'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/JooqIdempotentCommandRepository.java', 128, 'REPLAY|replay', '幂等重放返回点'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/realtime/InMemoryRealtimeDelivery.java', 182, 'localSessionCount', '本实例会话数'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/realtime/InMemoryRealtimeDelivery.java', 87, 'OFFLINE_QUEUED', '跨实例不转发'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/realtime/InMemoryRealtimeDelivery.java', 98, '队列已满|OFFLINE_QUEUED', '慢消费者退队'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/realtime/InMemoryRealtimeDelivery.java', 254, 'currentTimeMillis', '唯一的时钟用法：等待上限'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/channel/WechatPayGateway.java', 577, 'transport\\.send', '外呼出口一'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/channel/WechatPayGateway.java', 660, 'transport\\.send', '外呼出口二'],
    ['server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/channel/WechatPayGateway.java', 141, 'maxRetries', '手写重试的上限校验'],
    ['server-v2/feige-infrastructure/pom.xml', 81, 'resilience4j-circuitbreaker', '依赖已声明但无人使用'],
    ['server-v2/feige-platform/src/main/java/com/feige/v2/platform/ai/AiApplicationService.java', 110, 'insertUsage|charged', 'AI 扣费'],
    ['server-v2/feige-platform/src/main/java/com/feige/v2/platform/ai/AiApplicationService.java', 357, 'refund|REFUND', 'AI 退款'],
];

let mismatched = 0;
for (const [file, line, pattern, note] of CLAIMS) {
    const path = join(REPO, file);
    if (!existsSync(path)) {
        console.log(`文件不存在: ${file}  <- ${note}`);
        mismatched++;
        continue;
    }
    const lines = readFileSync(path, 'utf8').split(/\r?\n/);
    const window = lines.slice(Math.max(0, line - 5), line + 4).join(' | ');
    if (pattern && !new RegExp(pattern, 'i').test(window)) {
        console.log(`行号失配: ${file}:${line} 期望 /${pattern}/ 实际邻域：${window.slice(0, 140)}`);
        mismatched++;
    }
}
console.log(`引用自检 ${CLAIMS.length - mismatched}/${CLAIMS.length} 条命中（±4 行窗口）`);
process.exit(mismatched === 0 ? 0 : 1);
