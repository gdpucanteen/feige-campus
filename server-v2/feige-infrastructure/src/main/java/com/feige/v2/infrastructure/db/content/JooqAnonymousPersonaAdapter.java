package com.feige.v2.infrastructure.db.content;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.feige.v2.content.port.AnonymousPersonaPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.anon.AnonymousPersona;
import com.feige.v2.kernel.anon.AnonymousPersonaCatalog;
import com.feige.v2.kernel.anon.AnonymousPersonaGenerator;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * 匿名 persona 存取（V138）：{@code content} 行的 {@code anon_alias}/{@code anon_avatar_key}
 * 读写 + 存量行读侧确定性派生兜底（执行文档 D10）。只读存量列与幂等 assign 写列；
 * persona 的派生算法在 kernel（纯静态函数、无状态），本类不做任何密码学决策。
 *
 * <p><b>读取口径（三段，按序兜底）</b>：
 * <ul>
 *   <li>非匿名行（{@code anonymous=0/NULL}）或行不存在 → absent——persona 只对匿名行有语义；</li>
 *   <li>{@code anon_alias} 已固化且头像 key 可识别 → 直接构造（V138 后写路径 assign 的产物）；</li>
 *   <li>列未分配但 {@code author_pseudonym_id} 在 → {@link AnonymousPersonaGenerator#legacyDerive}
 *       以存量别名 16 字节为种子现算——同一种子恒同一身份，读侧不落库、天然幂等。</li>
 * </ul>
 *
 * <p>注意 kernel 生成器是纯静态工具（构造器私有），因此本适配器不需要生成器实例，
 * 构造器只有 {@link DSLContext}——与任务书里 "(dsl, generator)" 的差别源于 kernel 实际 API。
 */
public final class JooqAnonymousPersonaAdapter implements AnonymousPersonaPort {

    private static final Table<?> CONTENT = table(name("content"));

    private static final Field<byte[]> ID = field(name("content", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("content", "tenant_id"), Long.class);
    private static final Field<Boolean> ANONYMOUS = field(name("content", "anonymous"), Boolean.class);
    private static final Field<String> ANON_ALIAS = field(name("content", "anon_alias"), String.class);
    private static final Field<String> ANON_AVATAR_KEY =
            field(name("content", "anon_avatar_key"), String.class);
    private static final Field<byte[]> AUTHOR_PSEUDONYM_ID =
            field(name("content", "author_pseudonym_id"), byte[].class);

    private final DSLContext dsl;

    public JooqAnonymousPersonaAdapter(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<AnonymousPersona> personaOfContent(PublicId contentId) {
        Objects.requireNonNull(contentId, "contentId");
        // tenant_id 随行取回仅作诊断（排障时确认行归属）；persona 判定只依赖匿名位与两个 persona 列。
        Record row = dsl.select(ANONYMOUS, ANON_ALIAS, ANON_AVATAR_KEY, AUTHOR_PSEUDONYM_ID, TENANT_ID)
                .from(CONTENT)
                .where(ID.eq(UuidBytes.toBytes(contentId.uuid())))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(personaOfRow(row.get(ANONYMOUS), row.get(ANON_ALIAS),
                row.get(ANON_AVATAR_KEY), row.get(AUTHOR_PSEUDONYM_ID)));
    }

    /**
     * feed 列表批量：单条 IN 查询 + 内存分组，语句数与内容数无关；
     * 匿名且 persona 可得才入 map，缺失/非匿名行缺席（与逐条 {@link #personaOfContent} 同口径）。
     */
    @Override
    public Map<PublicId, AnonymousPersona> personasOfContents(List<PublicId> contentIds) {
        if (contentIds == null || contentIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, PublicId> byUuid = new LinkedHashMap<>();
        for (PublicId contentId : contentIds) {
            Objects.requireNonNull(contentId, "contentId");
            byUuid.putIfAbsent(contentId.uuid(), contentId);
        }
        List<byte[]> idBytes = byUuid.keySet().stream().map(UuidBytes::toBytes).toList();
        var rows = dsl.select(ID, ANONYMOUS, ANON_ALIAS, ANON_AVATAR_KEY, AUTHOR_PSEUDONYM_ID)
                .from(CONTENT)
                .where(ID.in(idBytes))
                .fetch();
        Map<PublicId, AnonymousPersona> result = new LinkedHashMap<>();
        for (Record row : rows) {
            PublicId contentId = byUuid.get(UuidBytes.fromBytes(row.get(ID)));
            AnonymousPersona persona = personaOfRow(row.get(ANONYMOUS), row.get(ANON_ALIAS),
                    row.get(ANON_AVATAR_KEY), row.get(AUTHOR_PSEUDONYM_ID));
            if (persona != null) {
                result.put(contentId, persona);
            }
        }
        return result;
    }

    /**
     * 帖主 persona 分配：幂等写——{@code anon_alias IS NULL} 才落笔（V138 列 NULL=未分配）。
     * 二次 assign / 重发布 / 匿名开关切换后复用原 persona，绝不覆盖已固化身份；
     * 影响 0 行（已被占）是正常幂等结局，不是错误。
     */
    @Override
    public void assign(PublicId contentId, AnonymousPersona persona) {
        Objects.requireNonNull(contentId, "contentId");
        Objects.requireNonNull(persona, "persona");
        dsl.update(CONTENT)
                .set(ANON_ALIAS, persona.alias())
                .set(ANON_AVATAR_KEY, persona.avatarKey())
                .where(ID.eq(UuidBytes.toBytes(contentId.uuid())))
                .and(ANON_ALIAS.isNull())
                .execute();
    }

    /**
     * 行级三段兜底判定（见类注释）。固化列残缺（别名在而头像 key 未知/缺席）按未分配处理，
     * 落到存量派生或 absent——读路径绝不因脏数据抛错中断内容渲染。
     */
    private static AnonymousPersona personaOfRow(Boolean anonymous, String alias, String avatarKey,
                                                 byte[] pseudonymId) {
        if (!Boolean.TRUE.equals(anonymous)) {
            return null;
        }
        if (alias != null && !alias.isBlank() && AnonymousPersonaCatalog.isKnownAvatar(avatarKey)) {
            return new AnonymousPersona(alias, avatarKey);
        }
        if (pseudonymId == null) {
            return null;
        }
        return AnonymousPersonaGenerator.legacyDerive(pseudonymId);
    }
}
