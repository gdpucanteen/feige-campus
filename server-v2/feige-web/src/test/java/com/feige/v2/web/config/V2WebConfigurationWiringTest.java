package com.feige.v2.web.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.feige.v2.web.rest.MigrationStatusSource;
import com.feige.v2.web.security.WriteGate;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.flyway.actuate.endpoint.FlywayEndpoint;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/**
 * 迁移判据的装配形状（台账 B-1 的另一半）。
 *
 * <p><b>这一版是对一次真进程实测的更正。</b>原来这里两条用例断言的是"端点缺席时报
 * {@code NO_FLYWAY_ENDPOINT} 且后端照样起得来"——听起来很 fail-closed，实际等于把
 * "exposure 里没有 flyway" 这个交付事实钉成"判据永远 503"：单测全绿，而真起的后端进程里
 * {@code /api/v2/health/migrations} 从来没给过 200（见 docs/evidence/VC-175/b3-real-process.md）。
 * 装配端点 bean 是自动配置的事，它带 {@code @ConditionalOnAvailableEndpoint}，
 * 所以正确形状是自己用上下文构造端点（{@code V2WebConfiguration#migrationStatusSource}）。
 *
 * <p>因此本类现在断言的是**不依赖 exposure**：只要上下文里有 Flyway bean，判据就能读到事实；
 * 没有 Flyway bean 时给 NO_FLYWAY_BEAN（依旧 503，不是"版本为空但可用"）。
 */
class V2WebConfigurationWiringTest {

    @Test
    @DisplayName("上下文里没有 Flyway bean：报 NO_FLYWAY_BEAN，且不再有 NO_FLYWAY_ENDPOINT 这个码")
    void emptyContextReportsMissingFlywayBean() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.refresh();

            MigrationStatusSource.MigrationStatus status =
                    new V2WebConfiguration().migrationStatusSource(context).snapshot();

            assertThat(status.available())
                    .as("没有 Flyway bean ≠ 迁移已到 head")
                    .isFalse();
            assertThat(status.reason())
                    .as("端点缺席曾经是这个码；它由 exposure 决定，真进程里恒成立 ⇒ 判据恒 503")
                    .isEqualTo("NO_FLYWAY_BEAN");
        }
    }

    @Test
    @DisplayName("上下文里只有 Flyway bean（没有 FlywayEndpoint bean）就够：装配不吃 exposure")
    void flywayBeanAloneIsEnoughWithoutExposedEndpoint(@TempDir Path workspace) throws IOException {
        Flyway flyway = Flyway.configure()
                .dataSource("jdbc:h2:mem:wiring-no-endpoint;DB_CLOSE_DELAY=-1", "sa", "")
                .locations("filesystem:" + writeMigrations(workspace, 1))
                .load();
        assertThat(flyway.info().all())
                .as("前置：类路径上确实铺到 1 支迁移（但没执行），否则下面的码是白来的")
                .hasSize(1);

        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(Flyway.class, () -> flyway);
            context.refresh();
            assertThat(context.getBeanNamesForType(FlywayEndpoint.class))
                    .as("前置：容器里必须真的没有端点 bean —— 这正是交付清单 exposure 的样子")
                    .isEmpty();

            MigrationStatusSource.MigrationStatus status =
                    new V2WebConfiguration().migrationStatusSource(context).snapshot();

            assertThat(status.reason())
                    .as("读到了 Flyway bean、但历史表是空的：处置是补跑迁移，与 NO_FLYWAY_BEAN 不同")
                    .isEqualTo("NO_APPLIED_MIGRATION");
        }
    }

    private Path writeMigrations(Path workspace, int count) throws IOException {
        Path dir = workspace.resolve("db");
        Files.createDirectories(dir);
        for (int i = 1; i <= count; i++) {
            Files.writeString(dir.resolve("V" + i + "__one.sql"), "CREATE TABLE t_wiring_" + i + " (id INT PRIMARY KEY);");
        }
        return dir;
    }

    @Test
    @DisplayName("闸门 bean 把配置里的闸门文件路径带进去：漏这一步时 kubectl patch 全程静默")
    void writeGateBeanCarriesTheGateFile(@TempDir Path workspace) throws IOException {
        Path gate = workspace.resolve("enabled");
        Files.writeString(gate, "false");

        WriteGate wired = new V2WebConfiguration()
                .writeGate(new V2GatewayProperties(null, false, null, null, gate.toString()));
        assertThat(wired.frozen())
                .as("装配若把 writeGateFile 丢了，闸门就退回只看启动参数：patch ConfigMap 不再生效")
                .isTrue();

        Files.writeString(gate, "true");
        assertThat(wired.frozen())
                .as("同一个实例必须每次重读：热开写不重启 Pod")
                .isFalse();
    }

    @Test
    @DisplayName("feige_v2_write_frozen 由真导出器落地：告警规则那一行匹配的是暴露名，不是注册名")
    void writeFrozenIsScrapedUnderTheContractName(@TempDir Path workspace) throws IOException {
        Path gate = workspace.resolve("enabled");
        Files.writeString(gate, "false");
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        new V2WebConfiguration().writeFrozenGauge(registry, WriteGate.fileBacked(false, gate.toString()));

        assertThat(scrapedValue(registry, "feige_v2_write_frozen"))
                .as("切换窗口四块门禁看板之一：「现在到底停没停写」只能有一个读数来源")
                .isOne();

        Files.writeString(gate, "true");
        assertThat(scrapedValue(registry, "feige_v2_write_frozen")).isZero();

        Files.writeString(gate, "false");
        assertThat(scrapedValue(registry, "feige_v2_write_frozen"))
                .as("gauge 绑的是 frozen() 而不是「变更时 set 一下」：重启后从没打过点也不会显示成开写")
                .isOne();
    }

    private static double scrapedValue(PrometheusMeterRegistry registry, String expositionName) {
        for (String line : registry.scrape().split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith(expositionName + " ") || trimmed.startsWith(expositionName + "{")) {
                return Double.parseDouble(trimmed.substring(trimmed.lastIndexOf(' ') + 1));
            }
        }
        throw new AssertionError("暴露文本里没有 " + expositionName
                + " 这条序列 —— 注册名与告警规则用的名字不一致。实际输出：\n" + registry.scrape());
    }
}
