package com.feige.v2.web.config;

import java.util.List;

import com.feige.v2.web.rest.MigrationStatusSource;
import org.flywaydb.core.api.MigrationState;
import org.springframework.boot.actuate.flyway.FlywayEndpoint;
import org.springframework.boot.actuate.flyway.FlywayEndpoint.FlywayDescriptor;
import org.springframework.boot.actuate.flyway.FlywayEndpoint.FlywayMigrationDescriptor;

/**
 * 迁移事实来源：把 actuator 的 {@link FlywayEndpoint} 描述符翻译成切换判据要的三个字段。
 *
 * <p>为什么不直接注入 {@code Flyway} 自己查：{@code V2ModuleArchitectureTest#webLayerIsAdapterOnly}
 * 的口径是交付层不碰数据访问实现。Flyway 虽不是业务库句柄，但一旦开了这个头，
 * 下一个控制器就会拿它去查业务表。这里只读 actuator 已经算好的清单，
 * 与 {@code /api/v2/health/ready} 走 {@code HealthEndpoint} 是同一条路。
 *
 * <p>只认"已应用且没失败"（{@link MigrationState#isApplied()} 且非 {@link MigrationState#isFailed()}）：
 * 切换脚本比的就是"线上到没到这个版本"，把 PENDING 算进去会让一次漏跑迁移的部署看起来版本正确，
 * 把 FAILED 算进去会让一支没跑成的迁移把 head 抬上去。
 *
 * <p>本类没有任何"读不到就算通过"的分支：拿不到可信事实时一律 {@code available=false} 并给出
 * 可区分的原因码（端点缺席 / 读历史表抛异常 / 无 Flyway bean / 多 Flyway bean / 无可信 head），
 * 由控制器译成 503。
 */
public final class FlywayEndpointMigrationStatusSource implements MigrationStatusSource {

    private final FlywayEndpoint endpoint;

    /**
     * @param endpoint 可以为 {@code null}：{@code FlywayEndpointAutoConfiguration} 带
     *                 {@code @ConditionalOnAvailableEndpoint}，把 flyway 端点收起来是一个只改配置的
     *                 合法操作，不该让整个后端起不来。缺席在这里是一个可上报的判据失效原因，
     *                 而不是启动期崩溃。
     */
    public FlywayEndpointMigrationStatusSource(FlywayEndpoint endpoint) {
        this.endpoint = endpoint;
    }

    @Override
    public MigrationStatus snapshot() {
        if (endpoint == null) {
            // 与"有端点但端点里没有 Flyway bean"分开报：前者要改 management.endpoint.flyway.enabled，
            // 后者要查 Flyway 自动配置为什么没生效。合并成一个原因，值班就得两条都试。
            return MigrationStatus.unavailable("NO_FLYWAY_ENDPOINT");
        }
        List<FlywayDescriptor> beans;
        try {
            beans = endpoint.flywayBeans().getContexts().values().stream()
                    .flatMap(context -> context.getFlywayBeans().values().stream())
                    .toList();
        } catch (RuntimeException unreadable) {
            // 库连不上时会从这里抛（info() 要读 flyway_schema_history）。此刻"版本未知"是真的，
            // "版本为 null 且可用"是假的：后者会让脚本往下走第一步的版本比对。
            // 刻意不带异常原文：这是免鉴权路径，Flyway 的消息里带 jdbc 地址。
            return MigrationStatus.unavailable("MIGRATION_INFO_FAILED");
        }
        if (beans.isEmpty()) {
            // 报"不可用"而不是"版本为空"：空上下文与真的没跑迁移，在切换窗口里是不同的处置。
            return MigrationStatus.unavailable("NO_FLYWAY_BEAN");
        }
        if (beans.size() > 1) {
            // 多数据源下"哪个库到 head 了"没有单一答案，猜一个就是假绿。
            return MigrationStatus.unavailable("AMBIGUOUS_FLYWAY_BEANS=" + beans.size());
        }

        int applied = 0;
        boolean failed = false;
        String currentVersion = null;
        Integer currentRank = null;
        for (FlywayMigrationDescriptor migration : beans.get(0).getMigrations()) {
            MigrationState state = migration.getState();
            if (state.isFailed()) {
                // 失败行在 Flyway 里 applied 也是 true（它确实写进了历史表，还占了一个 installedRank）。
                // 不 continue 就会有第二个假绿：条数被失败行抬高，且 head 变成那支失败的版本 ——
                // 脚本随后比"线上是否已到目标版本"就会在没跑成的库上通过。
                failed = true;
                continue;
            }
            if (!state.isApplied()) {
                continue;
            }
            applied++;
            Integer rank = migration.getInstalledRank();
            // 按 installedRank 而不是版本字符串取 head：V10 在字典序上排在 V2 之前，
            // 用字符串比较会在迁移数超过 9 支之后静默取到错误的 head。
            if (rank != null && (currentRank == null || rank > currentRank)) {
                currentRank = rank;
                currentVersion = migration.getVersion();
            }
        }
        if (applied == 0) {
            // 一条都没成功应用 vs. 唯一的应用还失败了：处置不同（前者可能是漏跑，后者要 repair），
            // 合并成一个原因就要靠人猜。
            return MigrationStatus.unavailable(failed ? "ONLY_FAILED_MIGRATION" : "NO_APPLIED_MIGRATION");
        }
        return MigrationStatus.available(currentVersion, applied, failed);
    }
}
