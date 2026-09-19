package com.feige.v2.bootstrap.config;

import javax.sql.DataSource;

import org.jooq.TransactionProvider;
import org.jooq.impl.DataSourceConnectionProvider;
import org.jooq.impl.ThreadLocalTransactionProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * jOOQ 事务提供者的装配（覆盖 Boot 自动配置的默认值）。
 *
 * <p>为什么必须是 {@link ThreadLocalTransactionProvider}：{@code kernel.tx.UnitOfWork}
 * （{@code JooqUnitOfWork}）只调用 {@code dsl.transactionResult(...)}，而注册三步写
 * （account → credential → membership）与资金多步写（订单 → 任务 → 幂等占有 → 审计）都经
 * <b>各个仓储自己持有的同一个 DSLContext</b> 执行。Boot 默认给的 {@code SpringTransactionProvider} 只驱动 Spring 的
 * {@code PlatformTransactionManager}，jOOQ 的 {@code DataSourceConnectionProvider} 每次
 * {@code acquire()} 仍从数据源拿新连接——多步写各自自动提交，UnitOfWork 的"整体回滚"
 * 是空话（RegisterAtomicityVerticalSliceIT 用提交前崩溃 + 并发注册抓到的缺陷）。
 *
 * <p>{@code ThreadLocalTransactionProvider} 把事务连接放进 ThreadLocal，让<b>同线程、
 * 同一 DSLContext</b> 上的所有语句进入同一事务：中间失败真正回滚，嵌套语义（savepoint）
 * 由其默认委托 {@code DefaultTransactionProvider} 保留。声明本 Bean 后，Boot 自动配置的
 * {@code SpringTransactionProvider} 按 {@code @ConditionalOnMissingBean(TransactionProvider.class)}
 * 自动退位。
 */
@Configuration(proxyBeanMethods = false)
public class V2JooqTransactionConfiguration {

    @Bean
    TransactionProvider jooqTransactionProvider(DataSource dataSource) {
        return new ThreadLocalTransactionProvider(new DataSourceConnectionProvider(dataSource));
    }
}
