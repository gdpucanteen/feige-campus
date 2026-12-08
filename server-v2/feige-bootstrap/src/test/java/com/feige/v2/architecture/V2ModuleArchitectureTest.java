package com.feige.v2.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

import java.util.List;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * V2 依赖方向硬门禁（主执行文档 附录A §3.3、附录B Task 1）。
 *
 * <p>本测试首次执行必须通过；任何工程师引入违规依赖时必须失败。
 * {@link #rulesActuallyFailOnViolations()} 用一份故意违规的 fixture 证明这些规则不是空转。
 */
class V2ModuleArchitectureTest {

    private static final List<String> CONTEXTS = List.of(
            "identity", "content", "social", "commerce", "money", "platform");

    /** 领域层禁止出现的框架与第三方 SDK 包前缀。 */
    private static final String[] FORBIDDEN_INFRASTRUCTURE = {
            "org.springframework..", "org.apache.ibatis..", "com.baomidou..", "org.jooq..",
            "org.springframework.data.redis..", "redis..", "com.rabbitmq..", "org.springframework.amqp..",
            "co.elastic..", "org.elasticsearch..", "org.apache.http..", "java.net.http..",
            "com.aliyun..", "com.auth0..", "com.fasterxml.jackson..", "tools.jackson..", "jakarta.validation..",
            "jakarta.servlet..", "io.github.resilience4j..", "javax.crypto..", "java.sql..",
    };

    /** 旧应用（V1）包前缀：V2 任何一层都不得依赖。 */
    private static final String[] FORBIDDEN_LEGACY = {
            "com.feige.common..", "com.feige.service..", "com.feige.web..", "com.feige.api..",
    };

    private static JavaClasses productionClasses;

    @BeforeAll
    static void importProductionClasses() {
        productionClasses = new ClassFileImporter()
                .withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages("com.feige.v2");
    }

    @Test
    @DisplayName("domain/application/port 不得依赖 Spring、MyBatis、Redis、RabbitMQ、ES 与第三方 SDK")
    void domainStaysFreeOfInfrastructure() {
        noClasses().that().resideInAnyPackage(domainPackages())
                .should().dependOnClassesThat().resideInAnyPackage(FORBIDDEN_INFRASTRUCTURE)
                .because("领域与应用层只表达业务规则；外部世界通过 port 进入")
                .check(productionClasses);
    }

    @Test
    @DisplayName("V2 不得依赖旧应用（V1）的任何包，也不得出现 V1 兼容控制器")
    void noLegacyDependency() {
        noClasses().should().dependOnClassesThat().resideInAnyPackage(FORBIDDEN_LEGACY)
                .because("V2 一次性切换，旧实现只允许作为离线 ETL 输入")
                .check(productionClasses);
        noClasses().should().haveSimpleNameEndingWith("V1CompatibilityController")
                .check(productionClasses);
        noClasses().should().haveSimpleNameEndingWith("LegacyAdapter")
                .check(productionClasses);
    }

    @Test
    @DisplayName("跨上下文只能通过 contracts / kernel，不得直接依赖另一个上下文的实现")
    void contextsStayIsolated() {
        for (String context : CONTEXTS) {
            String[] others = CONTEXTS.stream()
                    .filter(other -> !other.equals(context))
                    .map(other -> "com.feige.v2." + other + "..")
                    .toArray(String[]::new);
            noClasses().that().resideInAPackage("com.feige.v2." + context + "..")
                    .should().dependOnClassesThat().resideInAnyPackage(others)
                    .because(context + " 只能通过领域事件或应用端口与 " + String.join("/", others) + " 协作")
                    .check(productionClasses);
        }
    }

    @Test
    @DisplayName("领域与应用层不得依赖适配器与交付层（依赖方向只能向内）")
    void domainDoesNotDependOnAdapters() {
        noClasses().that().resideInAnyPackage(domainPackages())
                .should().dependOnClassesThat().resideInAnyPackage("com.feige.v2.infrastructure..", "com.feige.v2.web..")
                .check(productionClasses);
        noClasses().that().resideInAPackage("com.feige.v2.contracts..")
                .should().dependOnClassesThat().resideOutsideOfPackages("com.feige.v2.kernel..", "java..", "com.feige.v2.contracts..")
                .check(productionClasses);
        noClasses().that().resideInAPackage("com.feige.v2.kernel..")
                .should().dependOnClassesThat().resideOutsideOfPackages(
                        "java..", "javax.crypto..", "javax.security..", "com.feige.v2.kernel..")
                .because("Kernel 只保留纯 Java 值对象；JDK 自带的加密 API 属于语言运行时，不算框架依赖")
                .check(productionClasses);
    }

    @Test
    @DisplayName("Controller 不得直连数据库、缓存或仓储实现")
    void webLayerIsAdapterOnly() {
        noClasses().that().haveSimpleNameEndingWith("Controller")
                .and().resideInAnyPackage("com.feige.v2.web.rest..", "com.feige.v2.web.ws..", "com.feige.v2.web.sse..")
                .should().dependOnClassesThat().resideInAnyPackage("org.jooq..", "com.feige.v2.infrastructure..")
                .orShould().dependOnClassesThat().haveSimpleNameEndingWith("Repository")
                .orShould().dependOnClassesThat().haveSimpleNameEndingWith("Mapper")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("org.springframework.data.redis.core.RedisTemplate")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("tools.jackson.databind.json.JsonMapper")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("tools.jackson.databind.JsonMapper")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("tools.jackson.databind.json.JsonMapper")
                .because("Controller 只做认证上下文、参数校验、调用 application、映射响应")
                .check(productionClasses);
    }

    @Test
    @DisplayName("禁止字段注入与 @Lazy 跨领域依赖")
    void noFieldInjectionAndNoLazy() {
        noFields().that().areDeclaredInClassesThat().resideInAPackage("com.feige.v2..")
                .should().beAnnotatedWith("org.springframework.beans.factory.annotation.Autowired")
                .because("V2 一律构造器注入，@Lazy 只会延迟暴露循环依赖")
                .check(productionClasses);
        noFields().that().areDeclaredInClassesThat().resideInAPackage("com.feige.v2..")
                .should().beAnnotatedWith("org.springframework.context.annotation.Lazy")
                .check(productionClasses);
        noClasses().that().areAnnotatedWith("org.springframework.stereotype.Service")
                .should().beAnnotatedWith("org.springframework.context.annotation.Lazy")
                .check(productionClasses);
    }

    @Test
    @DisplayName("禁止 afterCommit 作为资金/事件履约的唯一触发器")
    void noAfterCommitMoneyTriggers() {
        noClasses().that().resideInAPackage("com.feige.v2.money..")
                .should().dependOnClassesThat().haveFullyQualifiedName(
                        "org.springframework.transaction.support.TransactionSynchronization")
                .because("资金履约必须由 Outbox + durable command worker 驱动")
                .check(productionClasses);
        noClasses().should().beAnnotatedWith("org.springframework.transaction.event.TransactionalEventListener")
                .because("V2 不用事务后事件替代 Outbox")
                .check(productionClasses);
    }

    @Test
    @DisplayName("Redis 不得成为余额、永久幂等或审计事实的存储")
    void redisIsNotFactStore() {
        noClasses().that().resideInAnyPackage(domainPackages())
                .should().dependOnClassesThat().haveSimpleNameEndingWith("RedisTemplate")
                .check(productionClasses);
        noClasses().that().resideInAPackage("com.feige.v2.money..")
                .should().dependOnClassesThat().haveSimpleNameEndingWith("RedisTemplate")
                .because("余额与幂等事实只能落 MySQL")
                .check(productionClasses);
    }

    @Test
    @DisplayName("规则本身可执行：故意违规的 fixture 必须被拦下")
    void rulesActuallyFailOnViolations() {
        JavaClasses fixtures = new ClassFileImporter().importPackages("com.feige.v2.architecture.illegalfixture");
        ArchRule rule = noClasses().that().resideInAnyPackage("..illegalfixture.domain..")
                .should().dependOnClassesThat().resideInAnyPackage("org.jooq..");
        AssertionError failure = org.assertj.core.api.Assertions
                .catchThrowableOfType(() -> rule.check(fixtures), AssertionError.class);
        org.assertj.core.api.Assertions.assertThat(failure)
                .as("fixture 中的 domain -> jOOQ 依赖必须被规则捕获")
                .isNotNull()
                .hasMessageContaining("FakeAggregate");
    }

    private static String[] domainPackages() {
        return CONTEXTS.stream()
                .flatMap(context -> List.of(
                        "com.feige.v2." + context + ".domain..",
                        "com.feige.v2." + context + ".application..",
                        "com.feige.v2." + context + ".port..").stream())
                .toArray(String[]::new);
    }
}
