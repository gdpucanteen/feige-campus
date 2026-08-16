package com.feige;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * 肥哥校园论坛系统 — 启动类
 * Spring Boot 3.5.16 + Java 21 + MyBatis-Plus 3.5.12
 */
@SpringBootApplication
@EnableAsync
@EnableTransactionManagement
@EnableAspectJAutoProxy(exposeProxy = true)
@MapperScan("com.feige.service.domain.*.mapper")
public class FeigeApplication {

    public static void main(String[] args) {
        SpringApplication.run(FeigeApplication.class, args);
    }
}
