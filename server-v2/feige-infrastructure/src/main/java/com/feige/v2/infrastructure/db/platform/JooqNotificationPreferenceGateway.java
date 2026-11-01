package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.NotificationPreferenceGateway;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code notification_preference}（V17）+ {@code account.phone_ciphertext}（V1）的 jOOQ 网关。
 *
 * <p>用户级通知事实的读取入口与唯一写入口（退订集合全量替换，论坛 B9 设置页）：
 * <ul>
 *   <li><b>缺失行 = 全部开启</b>：表注释即语义"缺失行 = 未配置"，没有行的账号返回
 *       {@link Preference#allOn}——缺配置绝不能解释成"全站禁言"；</li>
 *   <li><b>免打扰时区随行</b>：{@code quiet_zone} 列是判定时区的唯一事实，
 *       绝不允许退回服务器默认时区（列上 NOT NULL DEFAULT 'UTC' 只是兜底）；</li>
 *   <li><b>推送 token 是密文</b>（{@code push_token_ciphertext}，AAD 绑
 *       {@code notification_preference:&lt;account&gt;:push_token}），
 *       缺失 = 该渠道不可用，调用方应降级而不是报错；短信手机号读
 *       {@code account.phone_ciphertext}（字段级加密的同一密钥体系）；</li>
 *   <li><b>退订写入不动邻居列</b>：upsert 只替换 {@code muted_kinds} 与 {@code updated_at}，
 *       首次插入的行按表默认值补齐免打扰/渠道开关列（tenant_id 仅注册归属审计，保持 NULL）。</li>
 * </ul>
 */
public final class JooqNotificationPreferenceGateway implements NotificationPreferenceGateway {

    private static final Table<?> PREFERENCE = table(name("notification_preference"));
    private static final Table<?> ACCOUNT = table(name("account"));

    private static final Field<byte[]> P_ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<Long> P_TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> MUTED_KINDS = field(name("muted_kinds"), String.class);
    private static final Field<Boolean> COMMENT_ENABLED = field(name("comment_enabled"), Boolean.class);
    private static final Field<Boolean> LIKE_ENABLED = field(name("like_enabled"), Boolean.class);
    private static final Field<Boolean> MESSAGE_ENABLED = field(name("message_enabled"), Boolean.class);
    private static final Field<Boolean> FOLLOW_ENABLED = field(name("follow_enabled"), Boolean.class);
    private static final Field<Boolean> ANNOUNCEMENT_ENABLED = field(name("announcement_enabled"), Boolean.class);
    private static final Field<LocalTime> QUIET_START = field(name("quiet_start"), LocalTime.class);
    private static final Field<LocalTime> QUIET_END = field(name("quiet_end"), LocalTime.class);
    private static final Field<String> QUIET_ZONE = field(name("quiet_zone"), String.class);
    private static final Field<Boolean> SMS_DISABLED = field(name("sms_disabled"), Boolean.class);
    private static final Field<Boolean> PUSH_DISABLED = field(name("push_disabled"), Boolean.class);
    private static final Field<byte[]> PUSH_TOKEN = field(name("push_token_ciphertext"), byte[].class);
    private static final Field<java.time.OffsetDateTime> UPDATED_AT =
            field(name("updated_at"), java.time.OffsetDateTime.class);

    private static final Field<byte[]> A_ID = field(name("account", "id"), byte[].class);
    private static final Field<byte[]> A_PHONE = field(name("account", "phone_ciphertext"), byte[].class);

    private static final Field<?>[] PREFERENCE_COLUMNS = {P_ACCOUNT_ID, P_TENANT_ID, MUTED_KINDS,
            COMMENT_ENABLED, LIKE_ENABLED, MESSAGE_ENABLED, FOLLOW_ENABLED, ANNOUNCEMENT_ENABLED,
            QUIET_START, QUIET_END, QUIET_ZONE, SMS_DISABLED, PUSH_DISABLED, PUSH_TOKEN};

    private static final String TOKEN_AAD_SUFFIX = ":push_token";

    /**
     * 免打扰时段的判定时区：当前产品面向中国校园，用户设置页只提交 HH:mm，没有时区输入。
     * 不显式写这一列时 {@code parseZone(null)} 会落到 UTC，东八区用户的 22:00 实际在 06:00 生效。
     * 多地区运营时应改为随请求/学校配置传入，而不是继续硬编码。
     */
    private static final String DEFAULT_QUIET_ZONE = "Asia/Shanghai";

    private final DSLContext dsl;
    private final AesGcmCipher cipher;
    private final java.time.Clock clock;

    public JooqNotificationPreferenceGateway(DSLContext dsl, AesGcmCipher cipher, java.time.Clock clock) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public Preference of(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        Record row = dsl.select(PREFERENCE_COLUMNS)
                .from(PREFERENCE)
                .where(P_ACCOUNT_ID.eq(bytes(accountId)))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Preference.allOn(accountId);
        }
        return new Preference(accountId,
                NotificationPreferenceGateway.withUserSwitches(parseKinds(row.get(MUTED_KINDS)),
                        Boolean.TRUE.equals(row.get(COMMENT_ENABLED)),
                        Boolean.TRUE.equals(row.get(LIKE_ENABLED)),
                        Boolean.TRUE.equals(row.get(MESSAGE_ENABLED)),
                        Boolean.TRUE.equals(row.get(FOLLOW_ENABLED)),
                        Boolean.TRUE.equals(row.get(ANNOUNCEMENT_ENABLED))),
                row.get(QUIET_START),
                row.get(QUIET_END),
                parseZone(row.get(QUIET_ZONE), accountId),
                Boolean.TRUE.equals(row.get(SMS_DISABLED)),
                Boolean.TRUE.equals(row.get(PUSH_DISABLED)));
    }

    @Override
    public void upsertMutedKinds(PublicId accountId, Set<String> mutedKinds) {
        Objects.requireNonNull(accountId, "accountId");
        Set<String> kinds = mutedKinds == null ? Set.of() : Set.copyOf(mutedKinds);
        // CSV 必须字典序规范化：Set 迭代顺序随 JVM 启动随机，同一集合两次写入若顺序不同，
        // muted_kinds 上的字符串等值判断（变更检测/幂等重放）会把"没变更"误判成"变更"。
        String csv = kinds.isEmpty() ? null : String.join(",", new TreeSet<>(kinds));
        java.time.OffsetDateTime now = java.time.OffsetDateTime.now(clock);
        // 首插只落主键+退订集合+时间戳：免打扰/渠道开关列吃表默认值，读侧「缺失列 = 默认开启」口径不变
        dsl.insertInto(PREFERENCE)
                .set(P_ACCOUNT_ID, bytes(accountId))
                .set(MUTED_KINDS, csv)
                .set(UPDATED_AT, now)
                .onDuplicateKeyUpdate()
                .set(MUTED_KINDS, csv)
                .set(UPDATED_AT, now)
                .execute();
    }

    @Override
    public UserNotificationSettings userSettingsOf(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        Record row = dsl.select(COMMENT_ENABLED, LIKE_ENABLED, MESSAGE_ENABLED, FOLLOW_ENABLED,
                ANNOUNCEMENT_ENABLED, QUIET_START, QUIET_END)
                .from(PREFERENCE)
                .where(P_ACCOUNT_ID.eq(bytes(accountId)))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return UserNotificationSettings.allOn();
        }
        return new UserNotificationSettings(
                Boolean.TRUE.equals(row.get(COMMENT_ENABLED)),
                Boolean.TRUE.equals(row.get(LIKE_ENABLED)),
                Boolean.TRUE.equals(row.get(MESSAGE_ENABLED)),
                Boolean.TRUE.equals(row.get(FOLLOW_ENABLED)),
                Boolean.TRUE.equals(row.get(ANNOUNCEMENT_ENABLED)),
                row.get(QUIET_START),
                row.get(QUIET_END));
    }

    @Override
    public void upsertUserSettings(PublicId accountId, UserNotificationSettings settings) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(settings, "settings");
        java.time.OffsetDateTime now = java.time.OffsetDateTime.now(clock);
        // 5 个总开关列 + 免打扰时段 + 判定时区；muted_kinds / 渠道开关 / push token 一律不动。
        dsl.insertInto(PREFERENCE)
                .set(P_ACCOUNT_ID, bytes(accountId))
                .set(COMMENT_ENABLED, settings.commentEnabled())
                .set(LIKE_ENABLED, settings.likeEnabled())
                .set(MESSAGE_ENABLED, settings.messageEnabled())
                .set(FOLLOW_ENABLED, settings.followEnabled())
                .set(ANNOUNCEMENT_ENABLED, settings.announcementEnabled())
                .set(QUIET_START, settings.quietStart())
                .set(QUIET_END, settings.quietEnd())
                .set(QUIET_ZONE, DEFAULT_QUIET_ZONE)
                .set(UPDATED_AT, now)
                .onDuplicateKeyUpdate()
                .set(COMMENT_ENABLED, settings.commentEnabled())
                .set(LIKE_ENABLED, settings.likeEnabled())
                .set(MESSAGE_ENABLED, settings.messageEnabled())
                .set(FOLLOW_ENABLED, settings.followEnabled())
                .set(ANNOUNCEMENT_ENABLED, settings.announcementEnabled())
                .set(QUIET_START, settings.quietStart())
                .set(QUIET_END, settings.quietEnd())
                .set(QUIET_ZONE, DEFAULT_QUIET_ZONE)
                .set(UPDATED_AT, now)
                .execute();
    }

    @Override
    public Optional<String> pushToken(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        Record row = dsl.select(PUSH_TOKEN)
                .from(PREFERENCE)
                .where(P_ACCOUNT_ID.eq(bytes(accountId)))
                .limit(1)
                .fetchOne();
        if (row == null || row.get(PUSH_TOKEN) == null) {
            // 缺失 = 推送渠道不可用：按端口契约返回空而不是报错
            return Optional.empty();
        }
        return Optional.of(new String(cipher.decrypt(row.get(PUSH_TOKEN),
                tokenAad(accountId)), StandardCharsets.UTF_8));
    }

    @Override
    public Optional<String> phoneNumberForSms(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        Record row = dsl.select(A_PHONE)
                .from(ACCOUNT)
                .where(A_ID.eq(bytes(accountId)))
                .limit(1)
                .fetchOne();
        if (row == null || row.get(A_PHONE) == null) {
            return Optional.empty();
        }
        return Optional.of(new String(cipher.decrypt(row.get(A_PHONE),
                "account:" + accountId.value() + ":phone"), StandardCharsets.UTF_8));
    }

    private static Set<String> parseKinds(String csv) {
        if (csv == null || csv.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(kind -> !kind.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    private static ZoneId parseZone(String raw, PublicId accountId) {
        try {
            // ZoneId.of 区分大小写：region 形如 "Asia/Shanghai"，不能整体转大写。
            return ZoneId.of(requireColumn(raw, "quiet_zone", "NotificationPreference", accountId).trim());
        } catch (java.time.DateTimeException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("账号 " + accountId.value() + " 的免打扰时区非法");
        }
    }

    private static String tokenAad(PublicId accountId) {
        return "notification_preference:" + accountId.value() + TOKEN_AAD_SUFFIX;
    }
}
