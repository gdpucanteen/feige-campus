package com.feige;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * 肥哥校园论坛系统 — 启动类
 * Spring Boot 3.5.16 + Java 21 + MyBatis-Plus 3.5.12
 *
 * ┌─────────────────────────────────────────────────────────────┐
 * │ 防复发检查清单 (RC-6): 启动类必须注解                           │
 * │                                                             │
 * │ ✅ @SpringBootApplication  — Spring Boot 自动配置              │
 * │ ✅ @EnableAsync            — 异步方法支持 (@Async)             │
 * │ ✅ @EnableScheduling       — 定时任务支持 (@Scheduled)         │
 * │    ↑ Bug: @Scheduled 注解在 Handler 中使用但未生效              │
 * │      根因: 启动类缺少 @EnableScheduling                       │
 * │      防复发: 此注解不可删除，否则 WS 心跳/清理/定时任务全部失效    │
 * │ ✅ @EnableTransactionManagement — 事务管理                    │
 * │ ✅ @EnableAspectJAutoProxy(exposeProxy = true) — AOP 代理     │
 * │ ✅ @MapperScan("com.feige.service.domain.*.mapper") — Mapper  │
 * └─────────────────────────────────────────────────────────────┘
 */
@SpringBootApplication
@EnableAsync
@EnableScheduling
@EnableTransactionManagement
@EnableAspectJAutoProxy(exposeProxy = true)
@MapperScan("com.feige.service.domain.*.mapper")
public class FeigeApplication {

    public static void main(String[] args) {
        SpringApplication.run(FeigeApplication.class, args);
    }
}
