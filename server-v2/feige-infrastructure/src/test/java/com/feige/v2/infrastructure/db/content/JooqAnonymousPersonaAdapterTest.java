package com.feige.v2.infrastructure.db.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.List;
import java.util.Map;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.anon.AnonymousPersona;
import com.feige.v2.kernel.anon.AnonymousPersonaGenerator;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@link JooqAnonymousPersonaAdapter} 的断言（V138）：assign 幂等谓词落在 WHERE、
 * 固化列直读、存量 pseudonymId 派生兜底与 kernel 同源、非匿名/缺行缺席、批量单条 IN。
 */
class JooqAnonymousPersonaAdapterTest {

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqAnonymousPersonaAdapter adapter = new JooqAnonymousPersonaAdapter(db.dsl());

    private static Field<Boolean> anonymous() {
        return DSL.field(DSL.name("content", "anonymous"), Boolean.class);
    }

    private static Field<String> alias() {
        return DSL.field(DSL.name("content", "anon_alias"), String.class);
    }

    private static Field<String> avatarKey() {
        return DSL.field(DSL.name("content", "anon_avatar_key"), String.class);
    }

    private static Field<byte[]> pseudonymId() {
        return DSL.field(DSL.name("content", "author_pseudonym_id"), byte[].class);
    }

    private static Field<Long> tenantId() {
        return DSL.field(DSL.name("content", "tenant_id"), Long.class);
    }

    private static Field<byte[]> id() {
        return DSL.field(DSL.name("content", "id"), byte[].class);
    }

    @Test
    @DisplayName("assign：SET 只有 persona 两列，WHERE 落 id + anon_alias IS NULL 幂等谓词")
    void assignWritesOnlyPersonaColumnsBehindIdempotentPredicate() {
        PublicId contentId = PublicId.random();

        adapter.assign(contentId, new AnonymousPersona("秋天的邮筒", "fox"));

        assertThat(db.last().setPart()).contains("anon_alias").contains("anon_avatar_key");
        // 幂等谓词必须在 WHERE 里：二次 assign / 重发布只写未分配行，绝不覆盖已固化身份。
        assertThat(db.last().wherePart()).contains("`id` = ?").contains("`anon_alias` is null");
        assertThat(db.lastBindings()[0]).isEqualTo("秋天的邮筒");
        assertThat(db.lastBindings()[1]).isEqualTo("fox");
    }

    @Test
    @DisplayName("assign 影响 0 行（身份已被占）是正常幂等结局，不抛错不重试")
    void assignZeroRowsIsAcceptedAsIdempotentOutcome() {
        db.enqueueUpdateCount(0);

        assertThatCode(() -> adapter.assign(PublicId.random(), new AnonymousPersona("深夜的口琴", "owl")))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("固化列直读：anon_alias/anon_avatar_key 非空 → 原样构造 persona")
    void storedColumnsAreReadBackVerbatim() {
        PublicId contentId = PublicId.random();
        db.enqueueRows(new Field<?>[] {anonymous(), alias(), avatarKey(), pseudonymId(), tenantId()},
                new Object[] {true, "戴墨镜的托尼", "panda", UuidBytes.toBytes(PublicId.random().uuid()), 7L});

        AnonymousPersona persona = adapter.personaOfContent(contentId).orElseThrow();

        assertThat(persona.alias()).isEqualTo("戴墨镜的托尼");
        assertThat(persona.avatarKey()).isEqualTo("panda");
    }

    @Test
    @DisplayName("legacy 派生兜底（D10）：列未分配 + pseudonymId 在 → 与 generator.legacyDerive 完全一致")
    void legacyDerivationMatchesGenerator() {
        byte[] seed = UuidBytes.toBytes(PublicId.random().uuid());
        PublicId contentId = PublicId.random();
        db.enqueueRows(new Field<?>[] {anonymous(), alias(), avatarKey(), pseudonymId(), tenantId()},
                new Object[] {true, null, null, seed, 7L});

        AnonymousPersona persona = adapter.personaOfContent(contentId).orElseThrow();

        assertThat(persona).isEqualTo(AnonymousPersonaGenerator.legacyDerive(seed));
        // 同一种子重读恒同：读侧兜底幂等，不落库也不漂移。
        db.reset();
        db.enqueueRows(new Field<?>[] {anonymous(), alias(), avatarKey(), pseudonymId(), tenantId()},
                new Object[] {true, null, null, seed, 7L});
        assertThat(adapter.personaOfContent(contentId)).contains(persona);
    }

    @Test
    @DisplayName("非匿名行 / 行不存在 / 匿名但无任何种子 → absent")
    void absentCases() {
        PublicId contentId = PublicId.random();
        // 非匿名：persona 无语义。
        db.enqueueRows(new Field<?>[] {anonymous(), alias(), avatarKey(), pseudonymId(), tenantId()},
                new Object[] {false, "秋天的木头", "cat", UuidBytes.toBytes(PublicId.random().uuid()), 7L});
        assertThat(adapter.personaOfContent(contentId)).isEmpty();

        // 行不存在：默认空结果集。
        db.reset();
        assertThat(adapter.personaOfContent(contentId)).isEmpty();

        // 匿名但既无固化列也无存量种子：无从派生，缺席而不是抛错。
        db.reset();
        db.enqueueRows(new Field<?>[] {anonymous(), alias(), avatarKey(), pseudonymId(), tenantId()},
                new Object[] {true, null, null, null, 7L});
        assertThat(adapter.personaOfContent(contentId)).isEmpty();
    }

    @Test
    @DisplayName("批量：单条 IN 查询 + 内存分组；匿名且 persona 可得才入 map")
    void batchUsesSingleInQueryAndFiltersAbsent() {
        PublicId withStored = PublicId.random();
        PublicId withLegacy = PublicId.random();
        byte[] legacySeed = UuidBytes.toBytes(PublicId.random().uuid());
        PublicId notAnonymous = PublicId.random();
        db.enqueueRows(new Field<?>[] {id(), anonymous(), alias(), avatarKey(), pseudonymId()},
                new Object[] {UuidBytes.toBytes(withStored.uuid()), true, "爱喝奶茶的露娜", "duck",
                        UuidBytes.toBytes(PublicId.random().uuid())},
                new Object[] {UuidBytes.toBytes(withLegacy.uuid()), true, null, null, legacySeed},
                new Object[] {UuidBytes.toBytes(notAnonymous.uuid()), false, null, null,
                        UuidBytes.toBytes(PublicId.random().uuid())});

        Map<PublicId, AnonymousPersona> personas =
                adapter.personasOfContents(List.of(withStored, withLegacy, notAnonymous));

        assertThat(db.statementCount()).isEqualTo(1);
        assertThat(db.sqlAt(0)).containsIgnoringCase(" in (");
        assertThat(personas).hasSize(2);
        assertThat(personas.get(withStored).alias()).isEqualTo("爱喝奶茶的露娜");
        assertThat(personas.get(withLegacy)).isEqualTo(AnonymousPersonaGenerator.legacyDerive(legacySeed));
        assertThat(personas).doesNotContainKey(notAnonymous);
    }

    @Test
    @DisplayName("批量空入参不碰数据库")
    void batchEmptyInputIssuesNoQuery() {
        assertThat(adapter.personasOfContents(List.of())).isEmpty();
        assertThat(db.statementCount()).isZero();
    }
}
