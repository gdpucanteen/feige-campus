package com.feige.v2.bootstrap.e2e;

import com.feige.v2.testutil.V2TestSchemas;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 全栈 E2E 共享的中间件容器（单例跨测试类复用，一次启动跑完整套）。
 *
 * <p>为什么不用每类一份 {@code @Container}：每个 E2E 类都要真应用上下文 + Flyway 22 个迁移，
 * 容器再起一遍只会让门禁时间翻倍，不会多证明任何性质。这里走 Testcontainers 官方推荐的
 * "static singleton" 形态——容器由静态初始化块启动且<b>不注册 shutdown hook</b>，
 * 由 Ryuk（随 Testcontainers 自动拉起）在整轮 JVM 退出后回收。
 *
 * <p>RabbitMQ 是懒启动的：只有真的要把事件链路打到 broker 上的用例才会付这份启动成本，
 * 其余用例走 {@code events.transport=memory}。
 */
public final class V2E2EContainers {

    /** 镜像版本与 docker-v2/docker-compose.yml 保持一致，否则"测试过的中间件"不是部署的那一个。 */
    public static final String REDIS_IMAGE = "redis:7.4-alpine";
    public static final String RABBIT_IMAGE = System.getProperty(
            "v2.e2e.rabbit.image", "rabbitmq:4.4-management-alpine");

    public static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    public static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse(REDIS_IMAGE)).withExposedPorts(6379);

    public static final RabbitMQContainer RABBIT =
            new RabbitMQContainer(DockerImageName.parse(RABBIT_IMAGE));

    static {
        MYSQL.start();
        REDIS.start();
    }

    /** 连接串补齐生产同款的会话参数（含 application.yml 指定的 Asia/Shanghai）；容器无 TLS，故 useSSL=false。 */
    public static String mysqlJdbcUrl() {
        return MYSQL.getJdbcUrl()
                + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai"
                + "&characterEncoding=utf8&rewriteBatchedStatements=true";
    }

    public static RabbitMQContainer rabbit() {
        if (!RABBIT.isRunning()) {
            RABBIT.start();
        }
        return RABBIT;
    }

    private V2E2EContainers() {
    }
}
