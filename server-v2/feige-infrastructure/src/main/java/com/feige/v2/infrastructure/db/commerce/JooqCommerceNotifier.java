package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@link NotificationPort} 的落地：写 {@code notification} 行，模板渲染留给 platform 上下文的
 * 投递 worker——交易域只落模板键（{@code kind}）与参数（body 密文里的 JSON）。
 *
 * <p>列映射：{@code dedupe_key = <templateKey>:<relatedOrderId>}，配合
 * {@code uk_notification_dedupe (recipient_id, dedupe_key)}，同一订单同一模板的重放只会留下一条；
 * {@code target_type='order'}、{@code target_id=relatedOrderId} 使触达能回链到订单。
 * 参数含 orderNo 等用户可见值，按 PII 口径 AES-GCM 加密后入 body（AAD 绑定通知 ID），
 * 与 schema_catalog 对 notification 的 pii 登记一致。
 *
 * <p>唯一键冲突 = 重复通知被抑制（尽力而为旁路的重放语义）；其余错误原样上抛——
 * "尽力而为"指的是通知不得阻塞状态迁移（调用方事务编排问题），不是把真 bug 静默吞掉。
 */
public final class JooqCommerceNotifier implements NotificationPort {

    private static final Table<?> NOTIFICATIONS = table(name("notification"));

    private static final Field<byte[]> ID = field(name("notification", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("notification", "tenant_id"), Long.class);
    private static final Field<byte[]> RECIPIENT_ID = field(name("notification", "recipient_id"), byte[].class);
    private static final Field<String> DEDUPE_KEY = field(name("notification", "dedupe_key"), String.class);
    private static final Field<String> KIND = field(name("notification", "kind"), String.class);
    private static final Field<byte[]> BODY_CIPHERTEXT =
            field(name("notification", "body_ciphertext"), byte[].class);
    private static final Field<Integer> MASKED = field(name("notification", "masked"), Integer.class);
    private static final Field<String> TARGET_TYPE = field(name("notification", "target_type"), String.class);
    private static final Field<byte[]> TARGET_ID = field(name("notification", "target_id"), byte[].class);
    private static final Field<java.time.LocalDateTime> CREATED_AT =
            field(name("notification", "created_at"), java.time.LocalDateTime.class);

    private static final int KIND_WIDTH = 32;
    private static final int DEDUPE_WIDTH = 160;
    private static final String TARGET_TYPE_ORDER = "order";

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqCommerceNotifier(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public void notify(Notice notice) {
        Objects.requireNonNull(notice, "notice");
        if (notice.templateKey().length() > KIND_WIDTH) {
            throw ErrorCode.VALIDATION_FAILED.of("模板键超过 " + KIND_WIDTH + " 字符列宽: " + notice.templateKey());
        }
        String dedupeKey = notice.templateKey() + ":" + notice.relatedOrderId().value();
        if (dedupeKey.length() > DEDUPE_WIDTH) {
            throw ErrorCode.VALIDATION_FAILED.of("通知去重键超过 " + DEDUPE_WIDTH + " 字符列宽: " + dedupeKey);
        }
        String noticeId = PublicId.random().value();
        try {
            dsl.insertInto(NOTIFICATIONS)
                    .set(ID, UuidBytes.toBytes(noticeId))
                    .set(TENANT_ID, notice.tenantId())
                    .set(RECIPIENT_ID, UuidBytes.toBytes(notice.recipientId().uuid()))
                    .set(DEDUPE_KEY, dedupeKey)
                    .set(KIND, notice.templateKey())
                    .set(BODY_CIPHERTEXT, cipher.encrypt(Json.params(notice.params()), aad(noticeId)))
                    .set(MASKED, 0)
                    .set(TARGET_TYPE, TARGET_TYPE_ORDER)
                    .set(TARGET_ID, UuidBytes.toBytes(notice.relatedOrderId().uuid()))
                    .set(CREATED_AT, CommerceValues.utc(notice.at()))
                    .execute();
        } catch (RuntimeException ex) {
            // uk_notification_dedupe 命中 = 同一订单同一模板已通知过，重放静默收敛；其余失败照抛。
            if (!CommerceValues.isDuplicateKey(ex)) {
                throw ex;
            }
        }
    }

    static String aad(String noticeId) {
        return "notification:" + noticeId + ":params";
    }

    /** 参数表的 JSON 序列化（排序键保证同参数同字节，便于排查与测试断言）。 */
    private static final class Json {

        private Json() {
        }

        static byte[] params(java.util.Map<String, String> params) {
            StringBuilder json = new StringBuilder("{");
            boolean first = true;
            for (java.util.Map.Entry<String, String> entry : new java.util.TreeMap<>(params).entrySet()) {
                if (!first) {
                    json.append(',');
                }
                first = false;
                json.append(quote(entry.getKey())).append(':').append(quote(entry.getValue()));
            }
            return json.append('}').toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }

        private static String quote(String value) {
            String escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
                    .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
            return "\"" + escaped + "\"";
        }
    }
}
