package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.LocalTime;
import java.time.ZoneId;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.NotificationPreferenceGateway.Preference;
import com.feige.v2.platform.port.NotificationPreferenceGateway.UserNotificationSettings;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqNotificationPreferenceGateway} 的语句形状断言：缺失行 = 全部开启（缺配置不等于禁言）、
 * 免打扰时区随行读取、推送 token/手机号密文按 AAD 解回。
 */
class JooqNotificationPreferenceGatewayTest {

    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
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
    private static final Field<byte[]> PHONE = field(name("account", "phone_ciphertext"), byte[].class);

    private RecordingDatabase db;
    private AesGcmCipher cipher;
    private JooqNotificationPreferenceGateway gateway;
    private PublicId accountId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        cipher = new AesGcmCipher(key);
        gateway = new JooqNotificationPreferenceGateway(db.dsl(), cipher, java.time.Clock.systemUTC());
        accountId = PublicId.random();
    }

    private Object[] preferenceRow() {
        return new Object[] {
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(accountId.uuid()),
                7L, "COMMENT,LIKE",
                Boolean.TRUE, Boolean.TRUE, Boolean.TRUE, Boolean.TRUE, Boolean.TRUE,
                LocalTime.of(22, 0), LocalTime.of(7, 0), "Asia/Shanghai",
                Boolean.TRUE, Boolean.FALSE,
                cipher.encrypt("device-token-1",
                        "notification_preference:" + accountId.value() + ":push_token")};
    }

    @Test
    @DisplayName("of：缺失行 = Preference.allOn（缺配置绝不解释成禁言）")
    void missingRowMeansAllOn() {
        Preference preference = gateway.of(accountId);

        assertThat(db.wherePart()).contains("`account_id` = ?");
        assertThat(preference.muted("LIKE")).isFalse();
        assertThat(preference.smsAllowed()).isTrue();
        assertThat(preference.pushAllowed()).isTrue();
        assertThat(preference.inQuietHours(java.time.Instant.now())).isFalse();
    }

    @Test
    @DisplayName("upsertMutedKinds：单条 upsert，重复键只更新退订集合与时间戳（邻居列不动）")
    void upsertReplacesMutedKindsOnly() {
        // 故意反序传入：存储序必须字典序规范化（Set 迭代顺序随 JVM 随机，不得渗入 CSV）
        gateway.upsertMutedKinds(accountId,
                new java.util.LinkedHashSet<>(java.util.List.of("MENTION", "LIKE")));

        var executed = db.last();
        assertThat(executed.normalised()).contains("insert into");
        assertThat(executed.normalised()).contains("on duplicate key update");
        assertThat(executed.normalised()).contains("muted_kinds");
        // 绑定序：insert 三列（account_id/muted_kinds/updated_at）+ update 两列（muted_kinds/updated_at）
        assertThat(executed.bindings()).hasSize(5);
        assertThat(executed.bindings()[1]).isEqualTo("LIKE,MENTION");
        assertThat(executed.bindings()[3]).isEqualTo("LIKE,MENTION");
        assertThat(String.valueOf(executed.bindings()[0]))
                .as("主键绑定账号字节，不是 PublicId 字符串")
                .isNotEqualTo(accountId.value());
    }

    @Test
    @DisplayName("upsertMutedKinds：空集合写 NULL（表语义：NULL = 全部接收）")
    void upsertEmptyWritesNull() {
        gateway.upsertMutedKinds(accountId, java.util.Set.of());

        assertThat(db.last().bindings()[1]).isNull();
        assertThat(db.last().bindings()[3]).isNull();
    }

    @Test
    @DisplayName("of：CSV 退订清单 + 免打扰窗口 + 随行时区（跨零点窗口可判定）")
    void preferenceRoundTrip() {
        db.enqueueRows(new Field<?>[] {ACCOUNT_ID, TENANT_ID, MUTED_KINDS,
                COMMENT_ENABLED, LIKE_ENABLED, MESSAGE_ENABLED, FOLLOW_ENABLED, ANNOUNCEMENT_ENABLED,
                QUIET_START, QUIET_END, QUIET_ZONE, SMS_DISABLED, PUSH_DISABLED, PUSH_TOKEN}, preferenceRow());

        Preference preference = gateway.of(accountId);

        assertThat(preference.muted("LIKE")).isTrue();
        assertThat(preference.muted("FOLLOW")).isFalse();
        assertThat(preference.smsAllowed()).isFalse();
        assertThat(preference.pushAllowed()).isTrue();
        assertThat(preference.quietZone()).isEqualTo(ZoneId.of("Asia/Shanghai"));
        assertThat(preference.inQuietHours(java.time.Instant.parse("2026-09-19T23:30:00Z")))
                .as("UTC 23:30 = 上海 07:30，落在 22:00~次日 07:00 的窗口外")
                .isFalse();
        assertThat(preference.inQuietHours(java.time.Instant.parse("2026-09-19T15:00:00Z")))
                .as("UTC 15:00 = 上海 23:00，落在窗口内")
                .isTrue();
    }

    @Test
    @DisplayName("of：5 个总开关折叠进退订集合（评论关=COMMENT+REPLY，公告关=SYSTEM_ANNOUNCEMENT）")
    void userSwitchesFoldIntoEffectiveMutedKinds() {
        Object[] row = preferenceRow();
        row[3] = Boolean.FALSE; // comment_enabled
        row[4] = Boolean.FALSE; // like_enabled
        row[5] = Boolean.FALSE; // message_enabled
        row[6] = Boolean.FALSE; // follow_enabled
        row[7] = Boolean.FALSE; // announcement_enabled
        db.enqueueRows(new Field<?>[] {ACCOUNT_ID, TENANT_ID, MUTED_KINDS,
                COMMENT_ENABLED, LIKE_ENABLED, MESSAGE_ENABLED, FOLLOW_ENABLED, ANNOUNCEMENT_ENABLED,
                QUIET_START, QUIET_END, QUIET_ZONE, SMS_DISABLED, PUSH_DISABLED, PUSH_TOKEN}, row);

        Preference preference = gateway.of(accountId);

        assertThat(preference.muted("COMMENT")).isTrue();
        assertThat(preference.muted("REPLY")).isTrue();
        assertThat(preference.muted("LIKE")).isTrue();
        assertThat(preference.muted("DIRECT_MESSAGE")).isTrue();
        assertThat(preference.muted("FOLLOW")).isTrue();
        assertThat(preference.muted("SYSTEM_ANNOUNCEMENT")).isTrue();
        assertThat(preference.muted("COLLECT")).isFalse();
    }

    @Test
    @DisplayName("upsertUserSettings：免打扰写入校园市场时区，避免 UTC 偏移 8 小时")
    void userSettingsWriteQuietZone() {
        gateway.upsertUserSettings(accountId, new UserNotificationSettings(
                true, true, true, true, true, LocalTime.of(22, 0), LocalTime.of(7, 0)));

        assertThat(db.last().normalised()).contains("quiet_zone");
        assertThat(db.last().bindings()).contains("Asia/Shanghai");
    }

    @Test
    @DisplayName("pushToken：密文按 AAD 解回；缺失行/缺失列返回空（渠道不可用应降级）")
    void pushTokenDecryption() {
        // pushToken 只投影 1 列，行值必须同形：token 密文按实现的 AAD 构造。
        db.enqueueRows(new Field<?>[] {PUSH_TOKEN},
                new Object[] {cipher.encrypt("device-token-1",
                        "notification_preference:" + accountId.value() + ":push_token")});
        assertThat(gateway.pushToken(accountId)).contains("device-token-1");

        assertThat(gateway.pushToken(PublicId.random())).isEmpty();
    }

    @Test
    @DisplayName("phoneNumberForSms：读 account 的字段级加密手机号（AAD 绑账号）")
    void phoneNumberFromAccount() {
        db.enqueueRows(new Field<?>[] {PHONE},
                new Object[] {cipher.encrypt("+8613800000000",
                        "account:" + accountId.value() + ":phone")});

        assertThat(gateway.phoneNumberForSms(accountId)).contains("+8613800000000");
        assertThat(db.lastSql()).contains("account");

        assertThat(gateway.phoneNumberForSms(PublicId.random())).isEmpty();
    }
}
