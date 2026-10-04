package com.feige.v2.bootstrap.social;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.social.JooqFavoriteFolderRepository;
import com.feige.v2.infrastructure.db.social.JooqReactionRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.domain.FavoriteFolder;
import com.feige.v2.social.domain.Reaction;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 真库判据：同一目标先后收藏到两个文件夹（T8）。
 *
 * <p>DB 不变量是"一个用户的一个目标只属于一个收藏夹"（{@code uk_reaction} 不含 folder_id，
 * FAVORITE 事实每人每目标每档只有一条），而 {@code favorite_item} 的 PK 含 folder_id——
 * 换夹时若只在请求夹补登记而不清旧夹的行，就会留下"计数看得见、点进去没有、且再也删不掉"的孤儿条目。
 * 修法取<strong>移动语义</strong>：登记请求夹的同时清掉本人其它夹里的同目标条目。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("social 真库：换夹收藏走移动语义，不留孤儿条目")
class FavoriteFolderMoveIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9521L;

    private static JdbcTemplate jdbc;
    private static org.jooq.DSLContext dsl;
    private static JooqReactionRepository reactions;
    private static JooqFavoriteFolderRepository folders;
    private static final TimeProvider TIME = TimeProvider.fixed(Instant.parse("2026-10-05T02:30:00Z"));

    @BeforeAll
    static void wire() {
        DriverManagerDataSource flywaySource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(flywaySource)).as("Flyway must run").isPositive();
        jdbc = new JdbcTemplate(flywaySource);

        com.zaxxer.hikari.HikariConfig poolConfig = new com.zaxxer.hikari.HikariConfig();
        poolConfig.setJdbcUrl(MYSQL.getJdbcUrl());
        poolConfig.setUsername(MYSQL.getUsername());
        poolConfig.setPassword(MYSQL.getPassword());
        poolConfig.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
        poolConfig.setMaximumPoolSize(4);
        javax.sql.DataSource dataSource = new com.zaxxer.hikari.HikariDataSource(poolConfig);
        org.jooq.impl.DefaultConfiguration jooqConfig = new org.jooq.impl.DefaultConfiguration();
        jooqConfig.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(dataSource));
        // 没有 ThreadLocalTransactionProvider，jOOQ 的 dsl.transaction() 就不成立——池化连接并不等于有事务边界。
        jooqConfig.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                jooqConfig.connectionProvider()));
        jooqConfig.set(SQLDialect.MYSQL);
        dsl = DSL.using(jooqConfig);

        reactions = new JooqReactionRepository(dsl);
        folders = new JooqFavoriteFolderRepository(dsl, reactions, TIME);
    }

    @BeforeEach
    void wipe() {
        jdbc.update("delete from favorite_item where tenant_id = ?", TENANT);
        jdbc.update("delete from favorite_folder where tenant_id = ?", TENANT);
        jdbc.update("delete from content_reaction where tenant_id = ?", TENANT);
    }

    private static ActiveTenant tenant(PublicId actor) {
        return new ActiveTenant(actor, TENANT, TENANT, ActorRole.STUDENT, 1L, java.util.Set.of());
    }

    private PublicId folder(PublicId owner, String name) {
        PublicId id = PublicId.random();
        folders.insert(FavoriteFolder.create(id, tenant(owner), owner, name, TIME.now()));
        return id;
    }

    private static Reaction favorite(PublicId target, PublicId actor, PublicId folderId, String nonce) {
        return Reaction.apply(PublicId.random(), target, ReactionTargetType.CONTENT, tenant(actor), TENANT,
                actor, ReactionKind.FAVORITE, folderId, "favorite:" + nonce, TIME.now());
    }

    private long itemRows(PublicId target) {
        Long count = jdbc.queryForObject("select count(*) from favorite_item where content_id = ?", Long.class,
                UuidBytes.toBytes(target.uuid()));
        return count == null ? 0L : count;
    }

    private List<byte[]> itemFolders(PublicId target) {
        return jdbc.queryForList("select folder_id from favorite_item where content_id = ? order by folder_id",
                byte[].class, UuidBytes.toBytes(target.uuid()));
    }

    @Test
    @DisplayName("换夹收藏 ⇒ favorite_item 只剩一行，且落在请求的新夹")
    void moveLeavesExactlyOneItemRow() {
        PublicId actor = PublicId.random();
        PublicId target = PublicId.random();
        PublicId a = folder(actor, "A");
        PublicId b = folder(actor, "B");

        assertThat(reactions.insertIfNew(favorite(target, actor, a, "first"))).as("首次收藏写入事实").isPresent();
        reactions.insertIfNew(favorite(target, actor, b, "second"));

        assertThat(itemRows(target)).as("换夹后该目标的条目行数（移动语义 ⇒ 只该剩 1 行）").isEqualTo(1L);
        assertThat(itemFolders(target)).extracting(UuidBytes::toString).containsExactly(b.value());
    }

    @Test
    @DisplayName("换夹收藏只动本人的条目行：别人收藏同一内容的一行不许被牵连")
    void moveNeverTouchesOtherAccountsRows() {
        PublicId me = PublicId.random();
        PublicId other = PublicId.random();
        PublicId target = PublicId.random();
        PublicId myA = folder(me, "我的A");
        PublicId myB = folder(me, "我的B");
        PublicId theirFolder = folder(other, "别人的夹");
        // 别人那条条目行走真实写路径建立：favorite_item 没有 account_id 列，归属全靠到
        // favorite_folder.account_id 的 join——join 漏了就是越权删，所以这里必须看得见那一行还在。
        reactions.insertIfNew(favorite(target, other, theirFolder, "他人收藏"));
        assertThat(reactions.existsInFolder(theirFolder, target, ReactionTargetType.CONTENT, other))
                .as("前置：别人确实收藏了同一内容").isTrue();

        reactions.insertIfNew(favorite(target, me, myA, "first"));
        reactions.insertIfNew(favorite(target, me, myB, "second"));

        Long theirs = jdbc.queryForObject("select count(*) from favorite_item where folder_id = ?", Long.class,
                UuidBytes.toBytes(theirFolder.uuid()));
        assertThat(theirs).as("移动语义的删除条件必须按所有者定位，别人的同名条目一行都不许少").isEqualTo(1L);
        assertThat(reactions.existsInFolder(theirFolder, target, ReactionTargetType.CONTENT, other)).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from favorite_item where content_id = ?", Long.class,
                UuidBytes.toBytes(target.uuid()))).as("两人各一行：本人换夹不该把全局条目压成一行").isEqualTo(2L);
    }

    @Test
    @DisplayName("换夹收藏后事实归属必须确定：连读 20 次都指向同一个夹")
    void attributionIsDeterministic() {
        PublicId actor = PublicId.random();
        PublicId target = PublicId.random();
        PublicId a = folder(actor, "A");
        PublicId b = folder(actor, "B");
        reactions.insertIfNew(favorite(target, actor, a, "first"));
        reactions.insertIfNew(favorite(target, actor, b, "second"));

        List<PublicId> read = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            read.add(reactions.findByTargetAndActor(target, ReactionTargetType.CONTENT, actor,
                    ReactionKind.FAVORITE).orElseThrow().folderId());
        }
        assertThat(read).as("归属回读 20 次必须同值（子查询不许靠不确定的 limit 1 猜夹）")
                .containsOnly(b)
                .doesNotContainNull();
    }

    @Test
    @DisplayName("取消收藏 ⇒ 本人所有夹里该目标的条目行全部归零，不留删不掉的孤儿")
    void revokeClearsEveryOrphan() {
        PublicId actor = PublicId.random();
        PublicId target = PublicId.random();
        PublicId a = folder(actor, "A");
        PublicId b = folder(actor, "B");
        reactions.insertIfNew(favorite(target, actor, a, "first"));
        reactions.insertIfNew(favorite(target, actor, b, "second"));

        Reaction active = reactions.findByTargetAndActor(target, ReactionTargetType.CONTENT, actor,
                ReactionKind.FAVORITE).orElseThrow();
        assertThat(reactions.revoke(target, ReactionTargetType.CONTENT, actor, ReactionKind.FAVORITE,
                active.revoked(TIME.now()))).as("取消收藏要有生效事实可撤").isTrue();

        assertThat(itemRows(target)).as("撤完之后该目标不该再有任何条目行").isZero();
        assertThat(reactions.existsInFolder(b, target, ReactionTargetType.CONTENT, actor)).isFalse();
    }

    @Test
    @DisplayName("回归钉 P1-N4②：删夹把条目带走后，重放必须把条目补进新夹")
    void replayStillRegistersIntoNewFolder() {
        PublicId actor = PublicId.random();
        PublicId target = PublicId.random();
        PublicId a = folder(actor, "A");
        reactions.insertIfNew(favorite(target, actor, a, "first"));
        jdbc.update("delete from favorite_item where folder_id = ?", UuidBytes.toBytes(a.uuid()));
        jdbc.update("delete from favorite_folder where id = ?", UuidBytes.toBytes(a.uuid()));
        PublicId rebuilt = folder(actor, "A-重建");

        assertThat(reactions.insertIfNew(favorite(target, actor, rebuilt, "重放")))
                .as("事实仍生效 ⇒ 幂等重放不新增事实").isEmpty();
        assertThat(itemRows(target)).as("重放要补登记条目，否则收藏返回成功却永远不进新夹").isEqualTo(1L);
        assertThat(reactions.existsInFolder(rebuilt, target, ReactionTargetType.CONTENT, actor)).isTrue();
    }

    @Test
    @DisplayName("回归钉 P1-N4①：撤销后再收藏必须回到指定夹")
    void reactivateGoesBackToRequestedFolder() {
        PublicId actor = PublicId.random();
        PublicId target = PublicId.random();
        PublicId a = folder(actor, "A");
        reactions.insertIfNew(favorite(target, actor, a, "first"));
        Reaction active = reactions.findByTargetAndActor(target, ReactionTargetType.CONTENT, actor,
                ReactionKind.FAVORITE).orElseThrow();
        reactions.revoke(target, ReactionTargetType.CONTENT, actor, ReactionKind.FAVORITE, active.revoked(TIME.now()));
        assertThat(itemRows(target)).as("撤销时条目应随之清理").isZero();
        PublicId b = folder(actor, "B");

        assertThat(reactions.insertIfNew(favorite(target, actor, b, "复活"))).as("已撤销 ⇒ CAS 复活").isPresent();
        assertThat(itemRows(target)).isEqualTo(1L);
        assertThat(reactions.existsInFolder(b, target, ReactionTargetType.CONTENT, actor)).isTrue();
    }
}
