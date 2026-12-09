package com.feige.v2.platform.notification;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.jobs.DurableJob;
import com.feige.v2.platform.jobs.DurableJobRunner;
import com.feige.v2.platform.port.ContentAccessGateway;
import com.feige.v2.platform.port.DurableJobRepository;
import com.feige.v2.platform.port.NotificationChannelGateway;
import com.feige.v2.platform.port.NotificationFactGateway;
import com.feige.v2.platform.port.NotificationPreferenceGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 通知应用服务：只做**渠道编排**，通知事实归 social 上下文（通过 {@link NotificationFactGateway}）。
 *
 * <p>四条规则（附录B Task 10）：
 * <ol>
 *   <li><b>稳定幂等键</b>：事实的唯一键是 {@code recipient_id + dedupe_key}，
 *       {@code dedupe_key = actor:action:targetType:targetId}（命令携带 {@code dedupeToken} 时
 *       键尾再拼令牌段，DM 逐消息口径）。所以重复事件只落 1 条事实、不同 actor 不合并；
 *       键由 {@link NotificationFact#dedupeKeyOf} 单点构造。</li>
 *   <li><b>正文必须先过策略</b>：带 {@code contentId} 的通知，正文/标题一律以
 *       {@link ContentAccessGateway#decide} 对**收件人**的结论为准；被拒即写成占位（{@code masked=1}），
 *       本类不出现"收件人是否认证"的判断。</li>
 *   <li><b>免打扰时段只推迟不打断</b>：站内事实照常落库，外部渠道（WS/SMS/PUSH）延后到窗口结束，
 *       延后由 durable job 承担（进程重启不丢）。</li>
 *   <li><b>渠道失败不得阻塞</b>：本方法**从不**因渠道异常抛出 —— 站内事实已是可恢复出口，
 *       外部渠道失败转重试任务或降级；资金类事件走的是独立队列（{@code EventKind.Category.MONEY}），
 *       不会被通知链路拖住。</li>
 * </ol>
 *
 * <p>站内信不是一个"渠道网关"：它就是 {@code notification} 事实行本身，读者在应用内拉取。
 */
public final class NotificationApplicationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationApplicationService.class);

    public static final String JOB_NOTIFY_RETRY = "notification.channelRetry";
    public static final String JOB_NOTIFY_QUIET = "notification.quietHoursRelease";
    private static final Duration RETRY_BACKOFF = Duration.ofMinutes(1);

    private final NotificationFactGateway facts;
    private final NotificationPreferenceGateway preferences;
    private final ContentAccessGateway access;
    private final DurableJobRepository jobs;
    private final TimeProvider time;
    private final BiFunction<Long, Instant, Optional<Instant>> secondhandQuietUntil;
    private final Map<NotificationDelivery.Channel, NotificationChannelGateway> channels =
            new EnumMap<>(NotificationDelivery.Channel.class);
    private java.util.function.UnaryOperator<NotificationFact> referenceProjection = java.util.function.UnaryOperator.identity();

    public void setReferenceProjection(java.util.function.UnaryOperator<NotificationFact> projection) {
        this.referenceProjection = Objects.requireNonNull(projection);
    }

    public NotificationFact currentFact(PublicId id, long tenantId, PublicId recipient) {
        var fact = facts.findById(id).filter(row -> row.tenantId() == tenantId && row.recipientId().equals(recipient))
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("通知不存在"));
        return referenceProjection.apply(fact);
    }

    private NotificationDelivery currentDelivery(NotificationDelivery delivery) {
        var fact = currentFact(delivery.notificationId(), delivery.tenantId(), delivery.recipientId());
        return new NotificationDelivery(fact.id(), fact.tenantId(), fact.recipientId(), delivery.channel(),
                fact.kind(), fact.title(), fact.body(), fact.route(), fact.masked(), delivery.payloadToken(),
                delivery.phoneE164(), delivery.traceId(), delivery.createdAt());
    }

    public NotificationApplicationService(NotificationFactGateway facts,
                                          NotificationPreferenceGateway preferences,
                                          ContentAccessGateway access,
                                          DurableJobRepository jobs,
                                          TimeProvider time,
                                          List<NotificationChannelGateway> channelGateways) {
        this(facts, preferences, access, jobs, time, channelGateways, (tenantId, now) -> Optional.empty());
    }

    public NotificationApplicationService(NotificationFactGateway facts,
                                          NotificationPreferenceGateway preferences,
                                          ContentAccessGateway access,
                                          DurableJobRepository jobs,
                                          TimeProvider time,
                                          List<NotificationChannelGateway> channelGateways,
                                          BiFunction<Long, Instant, Optional<Instant>> secondhandQuietUntil) {
        this.facts = Objects.requireNonNull(facts, "facts");
        this.preferences = Objects.requireNonNull(preferences, "preferences");
        this.access = Objects.requireNonNull(access, "access");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.time = Objects.requireNonNull(time, "time");
        this.secondhandQuietUntil = Objects.requireNonNull(secondhandQuietUntil, "secondhandQuietUntil");
        for (NotificationChannelGateway gateway : channelGateways == null ? List.<NotificationChannelGateway>of()
                : channelGateways) {
            if (this.channels.putIfAbsent(gateway.channel(), gateway) != null) {
                throw new IllegalArgumentException("渠道网关重复注册: " + gateway.channel());
            }
        }
    }

    /** 发出一次通知。 */
    public NotificationOutcome notifyRecipient(NotificationCommand command) {
        Objects.requireNonNull(command, "command");
        validate(command);
        Instant now = time.now();
        NotificationPreferenceGateway.Preference preference = preferences.of(command.recipientId());

        // V-03：退订判定按「动作 + 类型」双键命中。5 个总开关折叠产物（COMMENT/REPLY/LIKE/
        // DIRECT_MESSAGE/FOLLOW，见 NotificationPreferenceGateway#withUserSwitches）与 B9 细粒度
        // 退订（MUTEABLE_KINDS）都是 NotificationAction 词表；投递 kind（SOCIAL_COMMENT/
        // TRADE_ORDER/…）是渠道配置词表，与开关词表不相交——只看 kind 时除公告外全部落空
        // （开关即假控件）。公告开关对应运营推送 kind=SYSTEM_ANNOUNCEMENT（AdminPushTaskWorker.KIND），
        // 仍按 kind 命中。值域一致性由 NotificationMuteValueDomainConsistencyTest 钉死。
        // 二手交易通知承载付款、履约和退款状态事实，不能被可选通知退订偏好隐藏。
        // 即使偏好存储中残留了非法的 TRADE_ORDER/action 值，仍要保留事实并继续渠道编排。
        if (!"TRADE_ORDER".equals(command.kind())
                && (preference.muted(command.action()) || preference.muted(command.kind()))) {
            return NotificationOutcome.suppressed(command.recipientId(),
                    "已退订类型 " + command.kind() + "/" + command.action(), now);
        }

        // 1) 正文授权：一律以策略结论为准
        Rendered rendered = render(command, now);
        PublicId notificationId = Optional.ofNullable(command.notificationId()).orElseGet(PublicId::random);
        NotificationFact fact = new NotificationFact(notificationId, command.tenantId(), command.recipientId(),
                NotificationFact.dedupeKeyOf(command.actorId(), command.action(), command.targetType(),
                        command.targetId(), command.dedupeToken()),
                command.kind(), rendered.title(), rendered.body(), command.route(), rendered.masked(),
                command.targetType(), command.targetId(), command.sourceEventId(), null, now);

        // 2) 站内事实（幂等落点，先于任何外部渠道）
        boolean created = facts.appendIfAbsent(fact);
        if (!created) {
            List<NotificationFact> existing = facts.findBySourceEvent(command.sourceEventId());
            return NotificationOutcome.duplicate(existing.size() > 0 ? existing.get(0).id() : notificationId,
                    command.recipientId());
        }

        // 3) 外部渠道
        Set<NotificationDelivery.Channel> selected = selectChannels(command, preference);
        if (selected.isEmpty()) {
            return NotificationOutcome.inAppOnly(fact.id(), command.recipientId(), rendered.masked());
        }
        Duration quietDelay = quietDelay(fact, preference, now);
        if (command.deferExternalDelivery()) {
            return deferExternalDelivery(fact, selected, quietDelay, now, rendered.masked());
        }
        Map<NotificationDelivery.Channel, String> delivered = new EnumMap<>(NotificationDelivery.Channel.class);
        List<NotificationDelivery.Channel> deferred = new ArrayList<>();
        List<NotificationDelivery.Channel> retrying = new ArrayList<>();
        List<NotificationDelivery.Channel> dropped = new ArrayList<>();
        for (NotificationDelivery.Channel channel : selected) {
            if (!quietDelay.isZero() && channel != NotificationDelivery.Channel.WEBSOCKET) {
                // 免打扰：WS 只做在线静默推送不打扰（无声音、不弹通知），其余延后
                deferred.add(channel);
                continue;
            }
            NotificationChannelGateway gateway = channels.get(channel);
            if (gateway == null) {
                dropped.add(channel);
                continue;
            }
            NotificationDelivery delivery = new NotificationDelivery(fact.id(), fact.tenantId(),
                    command.recipientId(), channel, command.kind(), rendered.title(), rendered.body(),
                    fact.route(), rendered.masked(), tokenFor(channel, command.recipientId(), preference),
                    phoneFor(channel, command.recipientId(), preference), command.traceId(), now);
            try {
                gateway.deliver(currentDelivery(delivery));
                delivered.put(channel, "OK");
                facts.markDelivered(fact.id(), channel.name());
            } catch (NotificationChannelGateway.ChannelException ex) {
                if (ex.retryable()) {
                    scheduleForRetry(delivery, channel, retrying, dropped);
                } else {
                    dropped.add(channel);
                }
            } catch (RuntimeException ex) {
                // 渠道实现抛非受检异常也必须被吞掉：通知链路不得阻断业务主流程
                scheduleForRetry(delivery, channel, retrying, dropped);
            }
        }
        if (!deferred.isEmpty()) {
            // 免打扰释放任务随键携带被延后的渠道清单（{@link #quietBusinessKey}），到点按它重投（V-02）。
            String quietKey = quietBusinessKey(fact.id(), deferred);
            if (!schedule(JOB_NOTIFY_QUIET, quietKey, quietDelay)) {
                accountStuckSchedule(JOB_NOTIFY_QUIET, quietKey, deferred, dropped);
            }
        }
        return new NotificationOutcome(fact.id(), command.recipientId(), OutcomeStatus.SENT,
                List.copyOf(delivered.keySet()), List.copyOf(retrying), List.copyOf(dropped),
                List.copyOf(deferred), rendered.masked(), now);
    }

    private NotificationOutcome deferExternalDelivery(NotificationFact fact,
            Set<NotificationDelivery.Channel> selected, Duration quietDelay, Instant now, boolean masked) {
        List<NotificationDelivery.Channel> queued = new ArrayList<>();
        List<NotificationDelivery.Channel> dropped = new ArrayList<>();
        List<NotificationDelivery.Channel> deferred = new ArrayList<>();
        for (NotificationDelivery.Channel channel : selected) {
            if (!quietDelay.isZero() && channel != NotificationDelivery.Channel.WEBSOCKET) {
                deferred.add(channel);
            } else {
                scheduleForRetry(fact.id().value() + ":" + channel.name(), Duration.ZERO, channel, queued, dropped);
            }
        }
        if (!deferred.isEmpty()) {
            String quietKey = quietBusinessKey(fact.id(), deferred);
            if (!schedule(JOB_NOTIFY_QUIET, quietKey, quietDelay)) {
                accountStuckSchedule(JOB_NOTIFY_QUIET, quietKey, deferred, dropped);
            }
        }
        return new NotificationOutcome(fact.id(), fact.recipientId(), OutcomeStatus.SENT,
                List.of(), List.copyOf(queued), List.copyOf(dropped), List.copyOf(deferred), masked, now);
    }

    /**
     * 免打扰窗口结束后的释放入口（durable job worker 调用，V-02）：把窗口内被延后的外呼
     * <b>真正投出去</b>。业务键由 {@link #quietBusinessKey} 生成，形状
     * {@code <notificationId>:<CHANNEL[,CHANNEL...]>}，被延后的渠道清单随键落库。
     *
     * <p>三种出口，全部如实：
     * <ul>
     *   <li>事实已被清理 → 返回 0 结单：没有事实的投递无从谈起（与 {@link #retryFromJob} 同口径）。</li>
     *   <li>到点仍在免打扰窗口（用户中途改长了窗口）→ 按渠道拆进重试任务、推迟到新窗口结束，
     *       不在用户要求静默的时段硬闯渠道。</li>
     *   <li>已出窗口 → 逐渠道重建投递事实并外呼：成功 {@code markDelivered}；可重试失败转
     *       {@link #JOB_NOTIFY_RETRY}；不可重试失败如实 WARN 后放弃（不假装送达）。</li>
     * </ul>
     *
     * @return 本次实际外呼或转重试的渠道数；事实缺失返回 0。
     */
    public int releaseQuietHoursFromJob(String businessKey) {
        if (businessKey == null || businessKey.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("免打扰释放任务缺少 businessKey");
        }
        int separator = businessKey.indexOf(':');
        if (separator <= 0 || separator == businessKey.length() - 1) {
            throw ErrorCode.VALIDATION_FAILED.of("免打扰释放任务 businessKey 形状非法: " + businessKey);
        }
        PublicId notificationId = PublicId.parse(businessKey.substring(0, separator));
        EnumSet<NotificationDelivery.Channel> channelsToFlush = parseChannels(businessKey.substring(separator + 1));
        NotificationFact fact = facts.findById(notificationId).orElse(null);
        if (fact == null) {
            return 0;
        }
        NotificationPreferenceGateway.Preference preference = preferences.of(fact.recipientId());
        Instant now = time.now();
        if (isSecondhandOptional(fact)) {
            if (preference.muted(fact.kind())) return 0;
            Duration schoolOrPersonalDelay = quietDelay(fact, preference, now);
            if (!schoolOrPersonalDelay.isZero()) {
                throw new DurableJobRunner.DeferUntil(now.plus(schoolOrPersonalDelay));
            }
        }
        if (preference.inQuietHours(now)) {
            // 窗口被延长：外呼再推迟到新窗口结束——按渠道拆重试任务，到点重投，不在静默时段硬闯。
            Duration postpone = durationUntilQuietEnd(preference, now);
            List<NotificationDelivery.Channel> postponed = new ArrayList<>();
            List<NotificationDelivery.Channel> stuck = new ArrayList<>();
            for (NotificationDelivery.Channel channel : channelsToFlush) {
                scheduleForRetry(fact.id().value() + ":" + channel.name(), postpone, channel, postponed, stuck);
            }
            log.info("免打扰释放到点仍在窗口内 notificationId={} 转下次重投={} 未排入={}",
                    notificationId.value(), postponed, stuck);
            return postponed.size();
        }
        int flushed = 0;
        for (NotificationDelivery.Channel channel : channelsToFlush) {
            NotificationChannelGateway gateway = channels.get(channel);
            if (gateway == null) {
                log.warn("免打扰释放：渠道 {} 未装配网关，本次外呼放弃（notificationId={}）",
                        channel, notificationId.value());
                continue;
            }
            NotificationDelivery delivery = new NotificationDelivery(fact.id(), fact.tenantId(),
                    fact.recipientId(), channel, fact.kind(), fact.title(), fact.body(), fact.route(),
                    fact.masked(), tokenFor(channel, fact.recipientId(), preference),
                    phoneFor(channel, fact.recipientId(), preference), null, now);
            try {
                gateway.deliver(currentDelivery(delivery));
                facts.markDelivered(fact.id(), channel.name());
                flushed++;
            } catch (NotificationChannelGateway.ChannelException ex) {
                if (ex.retryable()) {
                    flushed += scheduleForRetry(delivery, channel);
                } else {
                    log.warn("免打扰释放：渠道 {} 不可重试失败，如实放弃（notificationId={}）: {}",
                            channel, notificationId.value(), ex.getMessage());
                }
            } catch (RuntimeException ex) {
                flushed += scheduleForRetry(delivery, channel);
            }
        }
        return flushed;
    }

    /**
     * 渠道重试入口（durable job worker 调用）。成败如实返回：{@code false} = 渠道仍失败，
     * 由任务执行器把<b>同一行</b>按退避转 RETRY、预算耗尽落 FAILED——这里绝不自排同键新任务：
     * 本行还在 RUNNING 时新 INSERT 必撞主键/唯一键，返回值再被丢弃，重试就无声蒸发（O-03）。
     */
    public boolean retryChannel(NotificationDelivery delivery) {
        NotificationChannelGateway gateway = channels.get(delivery.channel());
        if (gateway == null) {
            return false;
        }
        try {
            gateway.deliver(currentDelivery(delivery));
            facts.markDelivered(delivery.notificationId(), delivery.channel().name());
            return true;
        } catch (NotificationChannelGateway.ChannelException | RuntimeException ex) {
            return false;
        }
    }

    /**
     * durable job worker 入口：按重试任务的 businessKey（{@code notificationId:CHANNEL}）
     * 重建投递事实并重试。重建必须走服务内部——token/phone 只能从偏好端口现取，
     * 任务里从不存渠道凭据。事实已被清理时返回 true 结单：没有事实的投递无从谈起，
     * 让任务永远重投只会把队列填满噪音。{@code false} = 渠道仍失败：调用方（装配处的
     * handler）必须把失败抛回给 {@link com.feige.v2.platform.jobs.DurableJobRunner}，
     * 让它把同一行转 RETRY/FAILED——退避与重试预算由执行器统一管，见 {@link #retryChannel}。
     */
    public boolean retryFromJob(String businessKey) {
        if (businessKey == null || businessKey.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("通知重试任务缺少 businessKey");
        }
        int separator = businessKey.lastIndexOf(':');
        if (separator <= 0 || separator == businessKey.length() - 1) {
            throw ErrorCode.VALIDATION_FAILED.of("通知重试任务 businessKey 形状非法: " + businessKey);
        }
        PublicId notificationId = PublicId.parse(businessKey.substring(0, separator));
        NotificationDelivery.Channel channel;
        try {
            channel = NotificationDelivery.Channel.valueOf(businessKey.substring(separator + 1));
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("通知重试任务携带未知渠道: " + businessKey);
        }
        NotificationFact fact = facts.findById(notificationId).orElse(null);
        if (fact == null) {
            return true;
        }
        NotificationPreferenceGateway.Preference preference = preferences.of(fact.recipientId());
        Instant now = time.now();
        if (isSecondhandOptional(fact) && preference.muted(fact.kind())) {
            return true;
        }
        if (channel != NotificationDelivery.Channel.WEBSOCKET) {
            Duration postpone = quietDelay(fact, preference, now);
            if (!postpone.isZero()) throw new DurableJobRunner.DeferUntil(now.plus(postpone));
        }
        NotificationDelivery delivery = new NotificationDelivery(fact.id(), fact.tenantId(), fact.recipientId(),
                channel, fact.kind(), fact.title(), fact.body(), fact.route(), fact.masked(),
                tokenFor(channel, fact.recipientId(), preference),
                phoneFor(channel, fact.recipientId(), preference), null, now);
        return retryChannel(delivery);
    }

    public Optional<NotificationFact> factOf(PublicId recipientId, PublicId actorId, String action,
                                             String targetType, PublicId targetId) {
        return facts.findByDedupeKey(recipientId,
                NotificationFact.dedupeKeyOf(actorId, action, targetType, targetId));
    }

    /** 幂等重放计数：验收"同事件重复只落 1 条事实"。 */
    public int factCountOfEvent(String sourceEventId) {
        return facts.findBySourceEvent(sourceEventId).size();
    }

    // ------------------------------------------------------------------ 退订偏好（论坛 B9）

    /**
     * 可退订类型：论坛互动事件与二手商品降价/恢复在售等可选提醒。
     * REPORT（滥用通道）、DIRECT_MESSAGE（已有私信四档策略管辖）、SYSTEM（账号安全事实）
     * 不可退订——退订了安全与合规通道等于关闭告警，必须拒绝而不是过滤。
     */
    public static final List<String> MUTEABLE_KIND_ORDER =
            List.of("COMMENT", "REPLY", "LIKE", "COLLECT", "REPOST", "FOLLOW", "MENTION",
                    "secondhand.price.drop.subscribed", "secondhand.sale.restock", "secondhand.campaign.started");

    /** 与 {@link #MUTEABLE_KIND_ORDER} 同值的集合判定域。 */
    public static final Set<String> MUTEABLE_KINDS = Set.copyOf(MUTEABLE_KIND_ORDER);

    /** 收件人当前退订集合（缺失行 = 空集 = 全部接收，与投递读侧同一份事实）；按固定顺序投影。 */
    public List<String> mutedKindsOf(PublicId accountId) {
        Set<String> kinds = preferences.of(accountId).kinds();
        return MUTEABLE_KIND_ORDER.stream().filter(kinds::contains).toList();
    }

    /**
     * 全量替换退订集合：未登记的 kind 直接 400（显式拒绝，不做静默过滤——
     * 客户端提交了服务端不认识的值说明两端值域已经分叉，必须响亮失败）。
     */
    public void updateMutedKinds(PublicId accountId, java.util.Collection<String> mutedKinds) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(mutedKinds, "mutedKinds");
        List<String> unknown = mutedKinds.stream()
                .filter(kind -> !MUTEABLE_KINDS.contains(kind))
                .toList();
        if (!unknown.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("不可退订的通知类型: " + String.join(",", unknown));
        }
        preferences.upsertMutedKinds(accountId, Set.copyOf(mutedKinds));
    }

    // ------------------------------------------------------------------ 用户侧通知设置页

    /** 读取本人通知设置（缺失行 = 全开 + 无免打扰）。 */
    public NotificationPreferenceGateway.UserNotificationSettings userSettingsOf(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        return preferences.userSettingsOf(accountId);
    }

    /**
     * 全量保存用户侧通知设置：5 个总开关 + 免打扰时段。
     *
     * <p>免打扰时段入参为 {@code "HH:mm"} 字符串：二者相同或未设置 = 关闭免打扰
     * （写 null）；单边 {@code "00:00"} 是合法午夜边界。其余值必须是 00:00–23:59 的合法时刻，否则 400。跨零点由列语义自解释
     * （start > end），不在此做额外校验。
     */
    public NotificationPreferenceGateway.UserNotificationSettings updateUserSettings(PublicId accountId,
            boolean commentEnabled, boolean likeEnabled, boolean messageEnabled, boolean followEnabled,
            boolean announcementEnabled, String quietStartRaw, String quietEndRaw) {
        Objects.requireNonNull(accountId, "accountId");
        LocalTime start = parseQuietTime(quietStartRaw, "quietStart");
        LocalTime end = parseQuietTime(quietEndRaw, "quietEnd");
        // 未设置或起止相同 = 关闭免打扰：与列上 NULL（未设置）同口径，避免写一个永远
        // 命中的空窗口。
        if (start == null || end == null || start.equals(end)) {
            start = null;
            end = null;
        }
        var settings = new NotificationPreferenceGateway.UserNotificationSettings(
                commentEnabled, likeEnabled, messageEnabled, followEnabled, announcementEnabled, start, end);
        preferences.upsertUserSettings(accountId, settings);
        return settings;
    }

    private static LocalTime parseQuietTime(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            if (!raw.trim().matches("([01]\\d|2[0-3]):[0-5]\\d")) {
                throw new java.time.DateTimeException("时刻格式必须为 HH:mm");
            }
            return LocalTime.parse(raw.trim());
        } catch (java.time.DateTimeException ex) {
            throw ErrorCode.VALIDATION_FAILED.of(field + " 必须是 HH:mm 格式: " + raw);
        }
    }

    // ------------------------------------------------------------------ 内部

    private Set<NotificationDelivery.Channel> selectChannels(NotificationCommand command,
                                                            NotificationPreferenceGateway.Preference preference) {
        EnumSet<NotificationDelivery.Channel> selected = EnumSet.noneOf(NotificationDelivery.Channel.class);
        for (NotificationDelivery.Channel channel : command.requestedChannels()) {
            switch (channel) {
                case SMS -> {
                    if (preference.smsAllowed() && phoneFor(channel, command.recipientId(), preference) != null) {
                        selected.add(channel);
                    }
                }
                case PUSH -> {
                    if (preference.pushAllowed()
                            && tokenFor(channel, command.recipientId(), preference) != null) {
                        selected.add(channel);
                    }
                }
                // WebSocket 不需要凭据：按连接是否存在决定，离线时由渠道实现静默跳过
                case WEBSOCKET -> selected.add(channel);
                // 微信订阅消息：收件人是否已绑 openid、是否已订阅模板，由渠道实现查
                // WechatBindingRepository 与模板配置判定；查不到绑定时渠道抛非重试异常降级，
                // 这里不预筛（预筛需要回查绑定表，等于把端口依赖倒灌进编排层）。
                case WECHAT_SUBSCRIBE, WECHAT_OFFICIAL -> selected.add(channel);
            }
        }
        return selected;
    }

    /** 关键正文必须由策略结论决定，被拒时只保留占位。 */
    private Rendered render(NotificationCommand command, Instant now) {
        if (command.contentId() == null) {
            return new Rendered(command.title(), command.body(), false);
        }
        ContentVisibilitySnapshot snapshot = access.visibilitySnapshot(command.contentId())
                .orElseThrow(() -> ErrorCode.CONTENT_VISIBILITY_DENIED.of(
                        "通知引用的内容缺少可见性快照，按不可读处理: " + command.contentId()));
        AccessDecision decision = access.decide(command.recipientViewer(), snapshot);
        if (!decision.allowed()) {
            return new Rendered(AccessDecision.MASKED_EXCERPT,
                    decision.excerpt() == null ? AccessDecision.MASKED_EXCERPT : decision.excerpt(), true);
        }
        if (decision.maskAuthor()) {
            // 允许读但作者需掩码：正文保留、标题里的作者信息换成别名占位
            return new Rendered(command.title() + "（匿名）", command.body(), false);
        }
        return new Rendered(command.title(), command.body(), false);
    }

    private String tokenFor(NotificationDelivery.Channel channel, PublicId recipientId,
                            NotificationPreferenceGateway.Preference preference) {
        if (channel == NotificationDelivery.Channel.PUSH) {
            return preference.pushAllowed() ? preferences.pushToken(recipientId).orElse(null) : null;
        }
        return null;
    }

    private String phoneFor(NotificationDelivery.Channel channel, PublicId recipientId,
                            NotificationPreferenceGateway.Preference preference) {
        if (channel == NotificationDelivery.Channel.SMS) {
            return preference.smsAllowed() ? preferences.phoneNumberForSms(recipientId).orElse(null) : null;
        }
        return null;
    }

    private static boolean isSecondhandOptional(NotificationFact fact) {
        return "secondhand.price.drop.subscribed".equals(fact.kind())
                || "secondhand.sale.restock".equals(fact.kind())
                || "secondhand.campaign.started".equals(fact.kind());
    }

    private Duration quietDelay(NotificationFact fact, NotificationPreferenceGateway.Preference preference, Instant now) {
        Duration personal = preference.inQuietHours(now) ? durationUntilQuietEnd(preference, now) : Duration.ZERO;
        if (!isSecondhandOptional(fact)) return personal;
        return secondhandQuietUntil.apply(fact.tenantId(), now)
                .map(end -> Duration.between(now, end))
                .filter(school -> school.compareTo(personal) > 0)
                .orElse(personal);
    }

    private Duration durationUntilQuietEnd(NotificationPreferenceGateway.Preference preference, Instant now) {
        if (preference.quietEnd() == null) {
            return Duration.ofHours(1);
        }
        ZoneId zone = preference.quietZone() == null ? ZoneId.of("UTC") : preference.quietZone();
        var local = now.atZone(zone);
        var end = local.toLocalDate().atTime(preference.quietEnd()).atZone(zone);
        if (!end.isAfter(local)) {
            end = local.toLocalDate().plusDays(1).atTime(preference.quietEnd()).atZone(zone);
        }
        return Duration.ofSeconds(Math.max(60L, Duration.between(now, end.toInstant()).getSeconds()));
    }

    /**
     * 排期一条 durable job，如实返回是否真的入了队（O-03）：{@code appendIfAbsent} 撞
     * {@code (job_type, business_key)} 唯一键返回 false 时，调用方必须消费返回值——
     * 否则"终态行永久占键、同类任务静默消失"。
     */
    private boolean schedule(String jobType, String businessKey, Duration delay) {
        return jobs.appendIfAbsent(DurableJob.schedule(jobType + "#" + businessKey, jobType, businessKey,
                time.now().plus(delay)));
    }

    /** 重试任务键 {@code notificationId:CHANNEL} 的排期 + 记账：入不了队时渠道从 queued 挪进 dropped。 */
    private void scheduleForRetry(NotificationDelivery delivery, NotificationDelivery.Channel channel,
                                  List<NotificationDelivery.Channel> queued,
                                  List<NotificationDelivery.Channel> droppedOut) {
        scheduleForRetry(delivery.retryBusinessKey(), RETRY_BACKOFF, channel, queued, droppedOut);
    }

    private void scheduleForRetry(String businessKey, Duration delay, NotificationDelivery.Channel channel,
                                  List<NotificationDelivery.Channel> queued,
                                  List<NotificationDelivery.Channel> droppedOut) {
        if (schedule(JOB_NOTIFY_RETRY, businessKey, delay) || isLiveRetryRow(businessKey)) {
            queued.add(channel);
            return;
        }
        log.warn("通知重试任务占键未排入 businessKey={} —— 本次外呼不会发生，渠道如实记 dropped", businessKey);
        droppedOut.add(channel);
    }

    /** 单渠道重试排期；@return 1 = 已入队/已在队列（外呼仍会发生），0 = 占键且无活行（不会发生）。 */
    private int scheduleForRetry(NotificationDelivery delivery, NotificationDelivery.Channel channel) {
        List<NotificationDelivery.Channel> queued = new ArrayList<>(1);
        List<NotificationDelivery.Channel> stuck = new ArrayList<>(1);
        scheduleForRetry(delivery, channel, queued, stuck);
        return queued.size();
    }

    /**
     * 撞键后既有行是否仍在可推进态（READY/RUNNING/RETRY）：是则重投已在队列，投递仍会发生；
     * 终态（SUCCEEDED/FAILED/BLOCKED——FAILED 由仓储的复活分支负责，没复活成功才会走到这里）
     * 时这次排期没有发生，必须让调用方按 dropped 记账而不是假装"已在重试"。
     */
    private boolean isLiveRetryRow(String businessKey) {
        DurableJob.State existing = jobs.findByBusinessKey(JOB_NOTIFY_RETRY, businessKey)
                .map(DurableJob::state)
                .orElse(null);
        return existing == DurableJob.State.READY || existing == DurableJob.State.RUNNING
                || existing == DurableJob.State.RETRY;
    }

    /** 免打扰释放任务占键时的记账：延后渠道里真会发生的外呼留在 deferred，其余如实挪进 dropped。 */
    private void accountStuckSchedule(String jobType, String businessKey,
                                      List<NotificationDelivery.Channel> deferredChannels,
                                      List<NotificationDelivery.Channel> droppedOut) {
        DurableJob.State existing = jobs.findByBusinessKey(jobType, businessKey)
                .map(DurableJob::state)
                .orElse(null);
        boolean live = existing == DurableJob.State.READY || existing == DurableJob.State.RUNNING
                || existing == DurableJob.State.RETRY;
        if (live) {
            return;
        }
        log.warn("免打扰释放任务占键未排入 jobType={} businessKey={} existingState={} —— 延后渠道本次外呼不会发生: {}",
                jobType, businessKey, existing, deferredChannels);
        droppedOut.addAll(deferredChannels);
        deferredChannels.clear();
    }

    /** 免打扰释放任务键：{@code notificationId:CH1,CH2}（EnumSet 迭代序稳定），渠道清单随键落库。 */
    static String quietBusinessKey(PublicId notificationId,
                                   java.util.Collection<NotificationDelivery.Channel> channels) {
        return notificationId.value() + ":" + channels.stream().map(Enum::name)
                .collect(Collectors.joining(","));
    }

    private static EnumSet<NotificationDelivery.Channel> parseChannels(String csv) {
        EnumSet<NotificationDelivery.Channel> parsed = EnumSet.noneOf(NotificationDelivery.Channel.class);
        for (String name : csv.split(",")) {
            String trimmed = name.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                parsed.add(NotificationDelivery.Channel.valueOf(trimmed));
            } catch (IllegalArgumentException ex) {
                throw ErrorCode.VALIDATION_FAILED.of("免打扰释放任务携带未知渠道: " + trimmed);
            }
        }
        if (parsed.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("免打扰释放任务渠道清单为空: " + csv);
        }
        return parsed;
    }

    private static void validate(NotificationCommand command) {
        require(command.tenantId() > 0, ErrorCode.VALIDATION_FAILED, "租户缺失");
        require(command.recipientId != null, ErrorCode.VALIDATION_FAILED, "收件人缺失");
        require(command.kind != null && !command.kind.isBlank(), ErrorCode.VALIDATION_FAILED, "通知类型缺失");
        require(command.action != null && !command.action.isBlank(), ErrorCode.VALIDATION_FAILED,
                "通知动作缺失（幂等键组成部分）");
        require(command.sourceEventId != null && !command.sourceEventId.isBlank(),
                ErrorCode.VALIDATION_FAILED, "通知必须携带稳定 eventId 以支持幂等");
        require(command.title != null && command.title.length() <= 120, ErrorCode.VALIDATION_FAILED,
                "标题缺失或超长");
        // 带内容引用时必须提供收件人策略快照，否则无法判定正文是否可写
        require(command.contentId == null || command.recipientViewer != null, ErrorCode.VALIDATION_FAILED,
                "引用内容的通知必须提供收件人访问快照以执行策略判定");
    }

    private static void require(boolean condition, ErrorCode code, String detail) {
        if (!condition) {
            throw code.of(detail);
        }
    }

    private record Rendered(String title, String body, boolean masked) {
    }

    /**
     * 通知命令。
     *
     * @param sourceEventId  触发本次通知的领域事件 ID（稳定、可重放）
     * @param actorId        动作发起者；系统动作为 null（键退化为 {@code system:...}，仍按动作+目标去重）
     * @param recipientViewer 收件人的服务端访问快照，仅用于正文策略判定
     */
    public static final class NotificationCommand {

        private final long tenantId;
        private final PublicId recipientId;
        private final PublicId actorId;
        private final String action;
        private final String kind;
        private final String targetType;
        private final PublicId targetId;
        private final PublicId contentId;
        private final String sourceEventId;
        private final String title;
        private final String body;
        private final String route;
        private final PublicId notificationId;
        private final ViewerAccess recipientViewer;
        private final Set<NotificationDelivery.Channel> requestedChannels;
        private final String traceId;
        private final String dedupeToken;
        private final boolean deferExternalDelivery;

        public NotificationCommand(long tenantId, PublicId recipientId, PublicId actorId, String action,
                                   String kind, String targetType, PublicId targetId, PublicId contentId,
                                   String sourceEventId, String title, String body, PublicId notificationId,
                                   ViewerAccess recipientViewer, Set<NotificationDelivery.Channel> requestedChannels,
                                   String traceId) {
            this(tenantId, recipientId, actorId, action, kind, targetType, targetId, contentId, sourceEventId,
                    title, body, null, notificationId, recipientViewer, requestedChannels, traceId, null);
        }

        /**
         * @param dedupeToken 可选去重令牌（论坛 P1-3 逐消息口径）：非空时事实键尾追加该段，
         *                    使同一 (收件人, 操作者, 动作, 目标) 的每条事实各自成键；其余动作传 null。
         */
        public NotificationCommand(long tenantId, PublicId recipientId, PublicId actorId, String action,
                                   String kind, String targetType, PublicId targetId, PublicId contentId,
                                   String sourceEventId, String title, String body, PublicId notificationId,
                                   ViewerAccess recipientViewer, Set<NotificationDelivery.Channel> requestedChannels,
                                   String traceId, String dedupeToken) {
            this(tenantId, recipientId, actorId, action, kind, targetType, targetId, contentId, sourceEventId,
                    title, body, null, notificationId, recipientViewer, requestedChannels, traceId, dedupeToken,
                    false);
        }

        /**
         * @param route 小程序跳转路由（含查询串）：事件处理器按目标类型拼好，落到通知事实并
         *              透传给微信渠道作为跳转页面、给 WS 负载供前端点击跳转。null = 前端按
         *              targetType/targetId 自行推导。
         */
        public NotificationCommand(long tenantId, PublicId recipientId, PublicId actorId, String action,
                                   String kind, String targetType, PublicId targetId, PublicId contentId,
                                   String sourceEventId, String title, String body, String route,
                                   PublicId notificationId, ViewerAccess recipientViewer,
                                   Set<NotificationDelivery.Channel> requestedChannels,
                                   String traceId, String dedupeToken) {
            this(tenantId, recipientId, actorId, action, kind, targetType, targetId, contentId, sourceEventId,
                    title, body, route, notificationId, recipientViewer, requestedChannels, traceId, dedupeToken,
                    false);
        }

        private NotificationCommand(long tenantId, PublicId recipientId, PublicId actorId, String action,
                                   String kind, String targetType, PublicId targetId, PublicId contentId,
                                   String sourceEventId, String title, String body, String route,
                                   PublicId notificationId, ViewerAccess recipientViewer,
                                   Set<NotificationDelivery.Channel> requestedChannels,
                                   String traceId, String dedupeToken, boolean deferExternalDelivery) {
            this.tenantId = tenantId;
            this.recipientId = recipientId;
            this.actorId = actorId;
            this.action = action;
            this.kind = kind;
            this.targetType = targetType;
            this.targetId = targetId;
            this.contentId = contentId;
            this.sourceEventId = sourceEventId;
            this.title = title;
            this.body = body;
            this.route = route;
            this.notificationId = notificationId;
            this.recipientViewer = recipientViewer;
            this.requestedChannels = requestedChannels == null
                    ? Set.of() : Set.copyOf(requestedChannels);
            this.traceId = traceId;
            this.dedupeToken = dedupeToken;
            this.deferExternalDelivery = deferExternalDelivery;
        }

        public NotificationCommand withDeferredExternalDelivery() {
            return new NotificationCommand(tenantId, recipientId, actorId, action, kind, targetType, targetId,
                    contentId, sourceEventId, title, body, route, notificationId, recipientViewer,
                    requestedChannels, traceId, dedupeToken, true);
        }

        private boolean deferExternalDelivery() {
            return deferExternalDelivery;
        }

        public long tenantId() {
            return tenantId;
        }

        public PublicId recipientId() {
            return recipientId;
        }

        public PublicId actorId() {
            return actorId;
        }

        public String action() {
            return action;
        }

        public String kind() {
            return kind;
        }

        public String targetType() {
            return targetType;
        }

        public PublicId targetId() {
            return targetId;
        }

        public PublicId contentId() {
            return contentId;
        }

        public String sourceEventId() {
            return sourceEventId;
        }

        public String title() {
            return title;
        }

        public String body() {
            return body;
        }

        public String route() {
            return route;
        }

        public PublicId notificationId() {
            return notificationId;
        }

        public ViewerAccess recipientViewer() {
            return recipientViewer;
        }

        public Set<NotificationDelivery.Channel> requestedChannels() {
            return requestedChannels;
        }

        public String traceId() {
            return traceId;
        }

        public String dedupeToken() {
            return dedupeToken;
        }
    }

    /** 投递结果。 */
    public record NotificationOutcome(
            PublicId notificationId,
            PublicId recipientId,
            OutcomeStatus status,
            List<NotificationDelivery.Channel> delivered,
            List<NotificationDelivery.Channel> retrying,
            List<NotificationDelivery.Channel> dropped,
            List<NotificationDelivery.Channel> deferred,
            boolean masked,
            Instant at) {

        public NotificationOutcome {
            // 四个通道清单是"这条通知实际做了什么"的事实快照：交出去必须是不可变副本，
            // 否则调用方排完序、清个空就把审计口径改了。null 按空集处理（没有该状态就是没有）。
            delivered = delivered == null ? List.of() : List.copyOf(delivered);
            retrying = retrying == null ? List.of() : List.copyOf(retrying);
            dropped = dropped == null ? List.of() : List.copyOf(dropped);
            deferred = deferred == null ? List.of() : List.copyOf(deferred);
        }

        public static NotificationOutcome duplicate(PublicId notificationId, PublicId recipientId) {
            return new NotificationOutcome(notificationId, recipientId, OutcomeStatus.DUPLICATE,
                    List.of(), List.of(), List.of(), List.of(), false, null);
        }

        public static NotificationOutcome inAppOnly(PublicId notificationId, PublicId recipientId, boolean masked) {
            return new NotificationOutcome(notificationId, recipientId, OutcomeStatus.IN_APP_ONLY,
                    List.of(), List.of(), List.of(), List.of(), masked, null);
        }

        public static NotificationOutcome suppressed(PublicId recipientId, String reason, Instant at) {
            return new NotificationOutcome(null, recipientId, OutcomeStatus.SUPPRESSED,
                    List.of(), List.of(), List.of(), List.of(), false, at);
        }

        /** 渠道失败但事实已存在：对业务侧仍然是"成功"，绝不向调用方抛出。 */
        public boolean businessSafe() {
            return status != OutcomeStatus.SUPPRESSED;
        }

        public boolean blockedAnyChannel() {
            return !retrying.isEmpty() || !dropped.isEmpty();
        }
    }

    public enum OutcomeStatus {
        /** 事实新增且有渠道成功/排队 */
        SENT,
        /** 幂等命中：未新增事实 */
        DUPLICATE,
        /** 只有站内信事实，无外部渠道 */
        IN_APP_ONLY,
        /** 用户退订，未产生任何副作用 */
        SUPPRESSED
    }
}
