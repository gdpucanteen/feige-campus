package com.feige.v2.bootstrap;

import com.feige.v2.bootstrap.config.V2Secrets;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * V2 唯一可启动入口。扫描 {@code com.feige.v2} 下所有上下文模块的适配器与应用服务；
 * 旧 {@code com.feige.*} 包不在扫描范围内，V2 进程不得加载任何旧应用类。
 *
 * <p>绑定 {@link V2Secrets} 是故意的：记录构造器即校验器，密钥缺失/过弱或 access TTL 超上限会让
 * Spring 在刷新上下文时直接抛错，进程起不来——比第一个登录请求才 500 更早、也更可归因。
 *
 * <p>{@code @EnableScheduling} 驱动 Outbox 分发循环（{@code OutboxDispatcher}）与后续的
 * 定时对账任务；任务自身必须可重入且带租约，调度器只是时钟。
 */
@SpringBootApplication(scanBasePackages = "com.feige.v2")
@EnableConfigurationProperties(V2Secrets.class)
@EnableScheduling
public class FeigeV2Application {

    public static void main(String[] args) {
        SpringApplication.run(FeigeV2Application.class, args);
    }
}
