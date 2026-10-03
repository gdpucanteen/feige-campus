package com.feige.v2.web.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import com.feige.v2.web.rest.MigrationStatusSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.flyway.actuate.endpoint.FlywayEndpoint;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/**
 * 迁移判据适配器的判定力（附录B Task 13 / Task 16 开写门禁的第 4 步）。
 *
 * <p>用真 Flyway + 真 H2 历史表，而不是把 actuator 的描述符 mock 掉：这个类全部的价值在于
 * "从历史表读出线上到没到 head"。mock 掉 {@link FlywayEndpoint} 就只是在断言我自己喂进去的数字 ——
 * 而 B-1 原本的形状正是"清单引用了一个没人服务的判据，门禁只看引用不看服务方"。
 *
 * <p>{@code flyway_schema_history.installed_rank} 由真实迁移执行产生，所以下面关于
 * "第 10 支迁移才是 head""失败行不占 head"的断言不是约定，是这份历史表算出来的事实。
 */
class FlywayEndpointMigrationStatusSourceTest {

    @Test
    @DisplayName("真历史表上按 installedRank 取 head：第 10 支迁移不会被字典序判成 head")
    void headFollowsInstalledRankNotLexicographicOrder(@TempDir Path workspace) {
        // 铺 V1..V10：字典序最大的是 "V9"，按真实应用顺序 head 才是 10。
        // 哪天有人把它换回字符串比较，这里会红；手写夹具不会。
        MigrationStatusSource.MigrationStatus status = snapshotOf(migratedFlyway(workspace, 10, "rank"));

        assertThat(status.available()).isTrue();
        assertThat(status.currentVersion())
                .as("切换脚本拿这个值和镜像里烧进去的目标版本比")
                .isEqualTo("10");
        assertThat(status.migrationsApplied()).isEqualTo(10);
        assertThat(status.failed()).isFalse();
    }

    @Test
    @DisplayName("类路径上有但没跑的迁移不算已应用，也不能成为 head")
    void pendingMigrationsAreNotCountedAsApplied(@TempDir Path workspace) {
        // 铺 3 支、target=2 只跑前 2 支：漏跑迁移最常见的样子就是"代码里有、库里没有"。
        Path migrations = writeMigrations(workspace, 3);
        Flyway flyway = configure(migrations, "pending").target("2").load();
        flyway.migrate();

        MigrationStatusSource.MigrationStatus status = sourceFor(flyway).snapshot();
        assertThat(flyway.info().all())
                .as("前置：类路径上确实铺到了第 3 支，否则下面的 2 是在测\"没读到文件\"")
                .hasSize(3);
        assertThat(status.migrationsApplied())
                .as("历史表里只有 2 行，类路径上有 3 支：把 PENDING 算进来会让漏跑迁移的部署看起来已到 head")
                .isEqualTo(2);
        assertThat(status.currentVersion()).isEqualTo("2");
    }

    @Test
    @DisplayName("失败的迁移既不计入条数也不占 head，并且单独上报 failed")
    void failedMigrationIsNeitherCountedNorHead(@TempDir Path workspace) {
        // V1 建表成功，V2 再建同名表 → 真失败，migrate 抛错、V3 从未执行。
        Path migrations = workspace.resolve("db");
        write(migrations.resolve("V1__one.sql"), "CREATE TABLE t_one (id INT PRIMARY KEY);");
        write(migrations.resolve("V2__boom.sql"), "CREATE TABLE t_one (id INT PRIMARY KEY);");
        Flyway flyway = configure(migrations, "failed").load();

        assertThatThrownBy(flyway::migrate)
                .as("前置：夹具必须真的失败，否则下面的断言在测的是另一条分支")
                .isInstanceOf(FlywayException.class);

        MigrationStatusSource.MigrationStatus status = sourceFor(flyway).snapshot();
        assertThat(status.failed()).isTrue();
        assertThat(status.currentVersion())
                .as("失败行也写进了历史表并占一个 installedRank；不剔掉它，head 会变成没跑成的那支")
                .isEqualTo("1");
        assertThat(status.migrationsApplied()).isEqualTo(1);
    }

    @Test
    @DisplayName("只有失败记录时不报\"没跑迁移\"：两者处置不同（repair vs. 补跑）")
    void onlyFailedMigrationHasItsOwnReason(@TempDir Path workspace) {
        Path migrations = workspace.resolve("db");
        write(migrations.resolve("V1__boom.sql"), "CREATE TABLE t_two (id INT) NOT A VALID DDL;");
        Flyway flyway = configure(migrations, "only-failed").load();

        assertThatThrownBy(flyway::migrate).isInstanceOf(FlywayException.class);

        MigrationStatusSource.MigrationStatus status = sourceFor(flyway).snapshot();
        assertThat(status.available()).isFalse();
        assertThat(status.reason()).isEqualTo("ONLY_FAILED_MIGRATION");
    }

    @Test
    @DisplayName("空历史表（刚部署、还没跑迁移）：不可用，而不是 200 + 空版本")
    void emptyHistoryIsNotGreen(@TempDir Path workspace) {
        MigrationStatusSource.MigrationStatus status =
                sourceFor(configure(writeMigrations(workspace, 2), "empty").load()).snapshot();

        assertThat(status.available())
                .as("available=true + currentVersion=null 会被只判 HTTP 200 的下一步当成通过")
                .isFalse();
        assertThat(status.reason()).isEqualTo("NO_APPLIED_MIGRATION");
    }

    @Test
    @DisplayName("上下文里没有 Flyway bean 时报 NO_FLYWAY_BEAN，与\"库是空的\"是两个原因码")
    void missingFlywayBeanHasItsOwnReason() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.refresh();   // 不 refresh 时查 bean 会抛异常，那会走到 MIGRATION_INFO_FAILED 而不是这里的分支
            MigrationStatusSource.MigrationStatus status =
                    new FlywayEndpointMigrationStatusSource(new FlywayEndpoint(context)).snapshot();

            assertThat(status.available()).isFalse();
            assertThat(status.reason()).isEqualTo("NO_FLYWAY_BEAN");
        }
    }

    @Test
    @DisplayName("交付清单没把 flyway 挂到 web 上时判据仍可用（真进程实测过：这条恒 503 NO_FLYWAY_ENDPOINT）")
    void judgeSurvivesShippedExposureList(@TempDir Path workspace) throws IOException {
        // 两件事必须在同一个用例里，否则任一侧单独改动都会把这条耦合放回去：
        //  1) 交付清单的 management.endpoints.web.exposure.include 里**没有** flyway
        //     （/actuator/ 是免鉴权公开路径，把迁移历史挂上去是扩大公开面）；
        //  2) 判据不依赖自动配置的那个端点 bean —— 上下文里没有 FlywayEndpoint bean，
        //     只有 Flyway bean，接线方法就得自己把事实读出来。
        String shipped = Files.readString(Path.of("..", "feige-bootstrap", "src", "main", "resources", "application.yml"));
        String include = java.util.regex.Pattern.compile("exposure:\\s*\\R\\s*include:\\s*([^\\n#]+)")
                .matcher(shipped.replace("\r\n", "\n"))
                .results()
                .findFirst()
                .orElseThrow(() -> new AssertionError("交付清单里找不到 management.endpoints.web.exposure.include 这一行"))
                .group(1);
        assertThat(include).as("实际读到：" + include).doesNotContain("flyway");

        Flyway flyway = migratedFlyway(workspace, 2, "exposure-independent");
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(Flyway.class, () -> flyway);
            context.refresh();
            assertThat(context.getBeanNamesForType(FlywayEndpoint.class))
                    .as("前置：这里必须真的没有端点 bean，否则用例测的是自动配置已经给出的东西")
                    .isEmpty();

            MigrationStatusSource.MigrationStatus status =
                    new V2WebConfiguration().migrationStatusSource(context).snapshot();
            assertThat(status.available()).isTrue();
            assertThat(status.currentVersion()).isEqualTo("2");
            assertThat(status.migrationsApplied()).isEqualTo(2);
        }
    }

    @Test
    @DisplayName("构造时不给端点是编程错误，直接拒（缺席不再是一个可配置的运行时状态）")
    void nullEndpointIsProgrammerError() {
        // 历史上这里是一条 fail-closed 判据（NO_FLYWAY_ENDPOINT）：自动配置的端点带
        // @ConditionalOnAvailableEndpoint，而交付清单的 exposure 不含 flyway ⇒ 真进程里判据恒 503。
        // 现在端点由 V2WebConfiguration 现场构造（见 judgeSurvivesShippedExposureList），
        // "没有端点"只可能是接线写错，所以按编程错误立刻炸，而不是等切换脚本读到一个 503。
        assertThatThrownBy(() -> new FlywayEndpointMigrationStatusSource(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("历史表读不出来时返回不可用，且不把连接信息带进原因码")
    void unreadableHistoryFailsClosedWithoutLeakingDsn() {
        // 用一个 H2 认不出的连接参数造出"连不上"：库名与参数都会出现在 Flyway 的异常原文里，
        // 正好用来证明原因码不是异常原文。真库断网在单测里排不出来，这条分支的判据是"抛异常"。
        Flyway unreachable = Flyway.configure()
                .dataSource("jdbc:h2:mem:prod-v2-primary-nope;NO_SUCH_SETTING=1", "sa", "")
                .load();

        MigrationStatusSource.MigrationStatus status = sourceFor(unreachable).snapshot();

        assertThat(status.available()).isFalse();
        assertThat(status.reason()).isEqualTo("MIGRATION_INFO_FAILED");
        assertThat(status.reason()).doesNotContain("jdbc").doesNotContain("prod-v2-primary");
    }

    @Test
    @DisplayName("多个 Flyway bean（多数据源）时不猜一个库当 head")
    void multipleFlywayBeansAreAmbiguous(@TempDir Path workspace) {
        Path migrations = writeMigrations(workspace, 2);
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean("primary", Flyway.class, () -> configure(migrations, "multi-a").load());
            context.registerBean("reporting", Flyway.class, () -> configure(migrations, "multi-b").load());
            context.refresh();

            MigrationStatusSource.MigrationStatus status =
                    new FlywayEndpointMigrationStatusSource(new FlywayEndpoint(context)).snapshot();

            assertThat(status.available())
                    .as("两个库到没到 head 没有单一答案，挑一个就是假绿")
                    .isFalse();
            assertThat(status.reason()).isEqualTo("AMBIGUOUS_FLYWAY_BEANS=2");
        }
    }

    // ------------------------------------------------------------------ 夹具

    private MigrationStatusSource.MigrationStatus snapshotOf(Flyway flyway) {
        return sourceFor(flyway).snapshot();
    }

    private Flyway migratedFlyway(Path workspace, int migrations, String databaseName) {
        Flyway flyway = configure(writeMigrations(workspace, migrations), databaseName).load();
        flyway.migrate();
        return flyway;
    }

    /** 真端点 + 真上下文：适配器读的就是 {@code flywayBeans()} 这棵树，不能由测试自己拼。 */
    private FlywayEndpointMigrationStatusSource sourceFor(Flyway flyway) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.registerBean(Flyway.class, () -> flyway);
        context.refresh();
        return new FlywayEndpointMigrationStatusSource(new FlywayEndpoint(context));
    }

    private FluentConfiguration configure(Path locations, String name) {
        return Flyway.configure()
                .dataSource(url(name), "sa", "")
                .locations("filesystem:" + locations);
    }

    /** 每个用例独立库名：H2 内存库在同一 JVM 内按名字共享，复用名字会让上一个用例的历史表漏进来。 */
    private String url(String databaseName) {
        return "jdbc:h2:mem:" + databaseName + "-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
    }

    private Path writeMigrations(Path workspace, int count) {
        Path migrations = workspace.resolve("db");
        for (int version = 1; version <= count; version++) {
            write(migrations.resolve("V" + version + "__step.sql"),
                    "CREATE TABLE t_step_" + version + " (id INT PRIMARY KEY);");
        }
        return migrations;
    }

    private void write(Path file, String sql) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, sql);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
