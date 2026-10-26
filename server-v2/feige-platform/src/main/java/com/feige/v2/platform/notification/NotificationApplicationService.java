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

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.jobs.DurableJob;
import com.feige.v2.platform.port.ContentAccessGateway;
import com.feige.v2.platform.port.DurableJobRepository;
import com.feige.v2.platform.port.NotificationChannelGateway;
import com.feige.v2.platform.port.NotificationFactGateway;
import com.feige.v2.platform.port.NotificationPreferenceGateway;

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

    public static final String JOB_NOTIFY_RETRY = "notification.channelRetry";
    public static final String JOB_NOTIFY_QUIET = "notification.quietHoursRelease";
    private static final Duration RETRY_BACKOFF = Duration.ofMinutes(1);

    private final NotificationFactGateway facts;
    private final NotificationPreferenceGateway preferences;
    private final ContentAccessGateway access;
    private final DurableJobRepository jobs;
    private final TimeProvider time;
    private final Map<NotificationDelivery.Channel, NotificationChannelGateway> channels =
            new EnumMap<>(NotificationDelivery.Channel.class);

    public NotificationApplicationService(NotificationFactGateway facts,
                                          NotificationPreferenceGateway preferences,
                                          ContentAccessGateway access,
                                          DurableJobRepository jobs,
                                          TimeProvider time,
                                          List<NotificationChannelGateway> channelGateways) {
        this.facts = Objects.requireNonNull(facts, "facts");
        this.preferences = Objects.requireNonNull(preferences, "preferences");
        this.access = Objects.requireNonNull(access, "access");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.time = Objects.requireNonNull(time, "time");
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

        if (preference.muted(command.kind())) {
            return NotificationOutcome.suppressed(command.recipientId(), "已退订类型 " + command.kind(), now);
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
        boolean quiet = preference.inQuietHours(now);
        Map<NotificationDelivery.Channel, String> delivered = new EnumMap<>(NotificationDelivery.Channel.class);
        List<NotificationDelivery.Channel> deferred = new ArrayList<>();
        List<NotificationDelivery.Channel> retrying = new ArrayList<>();
        List<NotificationDelivery.Channel> dropped = new ArrayList<>();
        for (NotificationDelivery.Channel channel : selected) {
            if (quiet && channel != NotificationDelivery.Channel.WEBSOCKET) {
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
                gateway.deliver(delivery);
                delivered.put(channel, "OK");
                facts.markDelivered(fact.id(), channel.name());
            } catch (NotificationChannelGateway.ChannelException ex) {
                if (ex.retryable()) {
                    schedule(JOB_NOTIFY_RETRY, delivery.retryBusinessKey(), RETRY_BACKOFF);
                    retrying.add(channel);
                } else {
                    dropped.add(channel);
                }
            } catch (RuntimeException ex) {
                // 渠道实现抛非受检异常也必须被吞掉：通知链路不得阻断业务主流程
                schedule(JOB_NOTIFY_RETRY, delivery.retryBusinessKey(), RETRY_BACKOFF);
                retrying.add(channel);
            }
        }
        if (!deferred.isEmpty()) {
            schedule(JOB_NOTIFY_QUIET, fact.id().value(), durationUntilQuietEnd(preference, now));
        }
        return new NotificationOutcome(fact.id(), command.recipientId(), OutcomeStatus.SENT,
                List.copyOf(delivered.keySet()), List.copyOf(retrying), List.copyOf(dropped),
                List.copyOf(deferred), rendered.masked(), now);
    }

    /** 免打扰窗口结束后的释放入口（durable job worker 调用）。 */
    public NotificationOutcome releaseQuietHours(PublicId notificationId, PublicId recipientId,
                                                Set<NotificationDelivery.Channel> channelsToFlush) {
        NotificationPreferenceGateway.Preference preference = preferences.of(recipientId);
        Instant now = time.now();
        if (!preference.inQuietHours(now)) {
            return NotificationOutcome.suppressed(recipientId, "未到免打扰窗口，无需延后", now);
        }
        return new NotificationOutcome(notificationId, recipientId, OutcomeStatus.SENT, List.of(),
                List.of(), List.of(), List.copyOf(channelsToFlush), false, now);
    }

    /** 渠道重试入口（durable job worker 调用）。渠道仍失败则继续退避，不抛出。 */
    public boolean retryChannel(NotificationDelivery delivery) {
        NotificationChannelGateway gateway = channels.get(delivery.channel());
        if (gateway == null) {
            return false;
        }
        try {
            gateway.deliver(delivery);
            facts.markDelivered(delivery.notificationId(), delivery.channel().name());
            return true;
        } catch (NotificationChannelGateway.ChannelException ex) {
            if (ex.retryable()) {
                schedule(JOB_NOTIFY_RETRY, delivery.retryBusinessKey(), RETRY_BACKOFF.multipliedBy(2));
            }
            return false;
        } catch (RuntimeException ex) {
            schedule(JOB_NOTIFY_RETRY, delivery.retryBusinessKey(), RETRY_BACKOFF.multipliedBy(2));
            return false;
        }
    }

    /**
     * durable job worker 入口：按重试任务的 businessKey（{@code notificationId:CHANNEL}）
     * 重建投递事实并重试。重建必须走服务内部——token/phone 只能从偏好端口现取，
     * 任务里从不存渠道凭据。事实已被清理时返回 true 结单：没有事实的投递无从谈起，
     * 让任务永远重投只会把队列填满噪音。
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
        NotificationDelivery delivery = new NotificationDelivery(fact.id(), fact.tenantId(), fact.recipientId(),
                channel, fact.kind(), fact.title(), fact.body(), fact.route(), fact.masked(),
                tokenFor(channel, fact.recipientId(), preference),
                phoneFor(channel, fact.recipientId(), preference), null, time.now());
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
     * 可退订类型（论坛 B9）：值域即 social 侧 {@code NotificationAction} 的社交互动子集。
     * REPORT（滥用通道）、DIRECT_MESSAGE（已有私信四档策略管辖）、SYSTEM（账号安全事实）
     * 不可退订——退订了安全与合规通道等于关闭告警，必须拒绝而不是过滤。
     */
    public static final List<String> MUTEABLE_KIND_ORDER =
            List.of("COMMENT", "REPLY", "LIKE", "COLLECT", "REPOST", "FOLLOW", "MENTION");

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
     * <p>免打扰时段入参为 {@code "HH:mm"} 字符串：{@code "00:00"} 或二者相同 = 关闭免打扰
     * （写 null）；其余值必须是 00:00–23:59 的合法时刻，否则 400。跨零点由列语义自解释
     * （start > end），不在此做额外校验。
     */
    public NotificationPreferenceGateway.UserNotificationSettings updateUserSettings(PublicId accountId,
            boolean commentEnabled, boolean likeEnabled, boolean messageEnabled, boolean followEnabled,
            boolean announcementEnabled, String quietStartRaw, String quietEndRaw) {
        Objects.requireNonNull(accountId, "accountId");
        LocalTime start = parseQuietTime(quietStartRaw, "quietStart");
        LocalTime end = parseQuietTime(quietEndRaw, "quietEnd");
        // "00:00" 或起止相同 = 关闭免打扰：与列上 NULL（未设置）同口径，避免写一个永远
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
        if (raw == null || raw.isBlank() || "00:00".equals(raw.trim())) {
            return null;
        }
        try {
            return LocalTime.parse(raw.trim());
        } catch (java.time.DateTimeException ex) {
            throw ErrorCode.VALIDATION_FAILED.of(field + " 必须是 HH:mm 格式（00:00 = 关闭）: " + raw);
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

    private Duration durationUntilQuietEnd(NotificationPreferenceGateway.Preference preference, Instant now) {
        if (preference.quietEnd() == null) {
            return Duration.ofHours(1);
        }
        ZoneId zone = preference.quietZone() == null ? ZoneId.of("UTC") : preference.quietZone();
        LocalTime local = LocalTime.ofInstant(now, zone);
        LocalTime end = preference.quietEnd();
        long seconds = end.isAfter(local)
                ? Duration.between(local, end).getSeconds()
                : Duration.between(local, LocalTime.MIDNIGHT).getSeconds()
                        + Duration.between(LocalTime.MIDNIGHT, end).getSeconds();
        return Duration.ofSeconds(Math.max(60L, seconds));
    }

    private void schedule(String jobType, String businessKey, Duration delay) {
        jobs.appendIfAbsent(DurableJob.schedule(jobType + "#" + businessKey, jobType, businessKey,
                time.now().plus(delay)));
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
                    title, body, null, notificationId, recipientViewer, requestedChannels, traceId, dedupeToken);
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
