package com.feige.v2.infrastructure.db.content;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;

import com.feige.v2.content.port.SensitiveWordPort;
import com.feige.v2.content.port.SensitiveWordRepository;
import com.feige.v2.infrastructure.db.DuplicateKeys;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@code sensitive_word} 的 jOOQ 适配器（V82 本地敏感词库）：同一实现承载三个端口——
 * {@link SensitiveWordRepository}（管理面写路径 + 行视图）、{@link SensitiveWordPort}
 * （内容发布链路的缓存读）与 {@link com.feige.v2.social.port.SensitiveWordScanPort}
 * （私信发送链路的缓存读，R-82）。写路径（插入/启停/删除）顺手失效本租户的读取缓存，
 * 保证"本副本上"加词立即生效；其他副本等 TTL（默认 60s）自然收敛——词表低频变更，
 * 短暂陈旧只延迟一个新词生效，不改变"命中必留人工"的判定方向。
 *
 * <p>匹配语义（{@link #firstHit}）刻意是<b>逐词 contains（忽略大小写）</b>：
 * 词表量级小（校级自维护，单校通常几十词）、发布频次低，线性扫描远低于一次微信 RTT，
 * <b>不做 AC 自动机</b>。升级路径：词表涨到千级以上时在缓存条目里预编译自动机，
 * 端口与应用服务零感知。
 */
public final class JooqSensitiveWordRepository implements SensitiveWordRepository, SensitiveWordPort,
        com.feige.v2.social.port.SensitiveWordScanPort {

    private static final Table<?> SENSITIVE_WORD = DSL.table(name("sensitive_word"));

    private static final Field<byte[]> ID = field(name("sensitive_word", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("sensitive_word", "tenant_id"), Long.class);
    private static final Field<String> WORD = field(name("sensitive_word", "word"), String.class);
    private static final Field<Boolean> ENABLED = field(name("sensitive_word", "enabled"), Boolean.class);
    private static final Field<Long> REVISION = field(name("sensitive_word", "revision"), Long.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("sensitive_word", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("sensitive_word", "updated_at"), LocalDateTime.class);

    /** 读取缓存 TTL：跨副本失效靠它收敛；本副本写路径即时失效。 */
    private final long cacheTtlMillis;
    private final DSLContext dsl;
    /** tenantId → 缓存条目（词表快照 + 到期时刻）；写路径 remove 该键即失效。 */
    private final Map<Long, CachedWords> cache = new ConcurrentHashMap<>();

    private record CachedWords(List<String> words, long expiresAtMillis) {
    }

    public JooqSensitiveWordRepository(DSLContext dsl, java.time.Duration cacheTtl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cacheTtlMillis = cacheTtl.toMillis();
    }

    public JooqSensitiveWordRepository(DSLContext dsl) {
        this(dsl, java.time.Duration.ofSeconds(60));
    }

    // ---------------------------------------------------------------- 管理面（SensitiveWordRepository）

    @Override
    public List<WordRow> list(long tenantId, Boolean enabled, int limit) {
        var condition = TENANT_ID.eq(tenantId);
        if (enabled != null) {
            condition = condition.and(ENABLED.eq(enabled));
        }
        return dsl.selectFrom(SENSITIVE_WORD)
                .where(condition)
                .orderBy(CREATED_AT.desc(), ID.desc())
                .limit(Math.max(1, limit))
                .fetch(this::toRow);
    }

    @Override
    public Optional<WordRow> find(long tenantId, PublicId id) {
        return dsl.selectFrom(SENSITIVE_WORD)
                .where(TENANT_ID.eq(tenantId).and(ID.eq(UuidBytes.toBytes(id.uuid()))))
                .fetchOptional(this::toRow);
    }

    @Override
    public Optional<WordRow> insert(long tenantId, String word) {
        PublicId id = PublicId.random();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        try {
            dsl.insertInto(SENSITIVE_WORD)
                    .set(ID, UuidBytes.toBytes(id.uuid()))
                    .set(TENANT_ID, tenantId)
                    .set(WORD, word)
                    .set(ENABLED, true)
                    .set(REVISION, 0L)
                    .set(CREATED_AT, now)
                    .set(UPDATED_AT, now)
                    .execute();
        } catch (RuntimeException ex) {
            // 撞 uk_sensitive_word = 词已存在（并发窗口或重复提交）：幂等空操作。
            if (DuplicateKeys.isDuplicateKey(ex)) {
                return Optional.empty();
            }
            throw ex;
        }
        invalidate(tenantId);
        return find(tenantId, id);
    }

    @Override
    public Optional<Long> setEnabled(long tenantId, PublicId id, boolean enabled, long expectedRevision) {
        // 版本 CAS：revision 一致才更新并自增；后到者更新 0 行 → 空回执由应用服务翻成 409。
        int updated = dsl.update(SENSITIVE_WORD)
                .set(ENABLED, enabled)
                .set(REVISION, REVISION.plus(1))
                .set(UPDATED_AT, LocalDateTime.now(ZoneOffset.UTC))
                .where(TENANT_ID.eq(tenantId)
                        .and(ID.eq(UuidBytes.toBytes(id.uuid())))
                        .and(REVISION.eq(expectedRevision)))
                .execute();
        if (updated == 0) {
            return Optional.empty();
        }
        invalidate(tenantId);
        return dsl.select(REVISION).from(SENSITIVE_WORD)
                .where(TENANT_ID.eq(tenantId).and(ID.eq(UuidBytes.toBytes(id.uuid()))))
                .fetchOptional(REVISION);
    }

    @Override
    public boolean delete(long tenantId, PublicId id) {
        int deleted = dsl.deleteFrom(SENSITIVE_WORD)
                .where(TENANT_ID.eq(tenantId).and(ID.eq(UuidBytes.toBytes(id.uuid()))))
                .execute();
        if (deleted == 0) {
            return false;
        }
        invalidate(tenantId);
        return true;
    }

    // ---------------------------------------------------------------- 发布链路（SensitiveWordPort）

    @Override
    public List<String> activeWords(long tenantId) {
        long now = System.currentTimeMillis();
        CachedWords cached = cache.get(tenantId);
        if (cached != null && now < cached.expiresAtMillis()) {
            return cached.words();
        }
        List<String> words = dsl.select(WORD).from(SENSITIVE_WORD)
                .where(TENANT_ID.eq(tenantId).and(ENABLED.eq(true)))
                .fetch(WORD);
        cache.put(tenantId, new CachedWords(List.copyOf(words), now + cacheTtlMillis));
        return words;
    }

    @Override
    public Optional<String> firstHit(long tenantId, String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        // 忽略大小写的 contains：ASCII 折小写，中文等无大小写文字天然不受影响。
        String haystack = text.toLowerCase(Locale.ROOT);
        for (String word : activeWords(tenantId)) {
            if (word != null && !word.isBlank()
                    && haystack.contains(word.toLowerCase(Locale.ROOT))) {
                return Optional.of(word);
            }
        }
        return Optional.empty();
    }

    @Override
    public void invalidate(long tenantId) {
        cache.remove(tenantId);
    }

    private WordRow toRow(Record record) {
        byte[] id = Objects.requireNonNull(record.get(ID), "sensitive_word.id");
        LocalDateTime createdAt = Objects.requireNonNull(record.get(CREATED_AT), "sensitive_word.created_at");
        LocalDateTime updatedAt = Objects.requireNonNull(record.get(UPDATED_AT), "sensitive_word.updated_at");
        return new WordRow(PublicId.parse(UuidBytes.toString(id)),
                Objects.requireNonNull(record.get(TENANT_ID), "sensitive_word.tenant_id"),
                Objects.requireNonNull(record.get(WORD), "sensitive_word.word"),
                Boolean.TRUE.equals(record.get(ENABLED)),
                Objects.requireNonNull(record.get(REVISION), "sensitive_word.revision"),
                createdAt.toInstant(ZoneOffset.UTC), updatedAt.toInstant(ZoneOffset.UTC));
    }
}
