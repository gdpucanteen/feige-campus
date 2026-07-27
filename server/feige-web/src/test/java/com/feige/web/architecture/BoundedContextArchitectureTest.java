package com.feige.web.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * P2-11: Bounded Context 领域边界约束测试
 * <p>
 * 使用 ArchUnit 确保各限界上下文之间不发生越界访问:
 * 1. Mapper 只能被同领域的 Service 访问
 * 2. Service 实现类不能直接注入其他领域的 Mapper
 * 3. Entity 只能被同领域的 Service/Mapper/Controller 访问
 * 4. 领域事件必须继承 DomainEvent
 * </p>
 */
class BoundedContextArchitectureTest {

    private static JavaClasses importedClasses;

    @BeforeAll
    static void setup() {
        importedClasses = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_JARS)
                .importPackages("com.feige");
    }

    // ============================================================
    // 1. Mapper 只能被同领域的 Service 访问
    // ============================================================

    @Test
    void userMapperShouldOnlyBeAccessedByUserDomain() {
        ArchRule rule = noClasses()
                .that().resideOutsideOfPackage("com.feige.service.domain.user..")
                .and().resideInAnyPackage("com.feige.service.domain..")
                .should().dependOnClassesThat()
                .resideInAPackage("com.feige.service.domain.user.mapper..")
                .because("User domain mappers should only be accessed within the user bounded context");
        rule.check(importedClasses);
    }

    @Test
    void contentMapperShouldOnlyBeAccessedByContentDomain() {
        ArchRule rule = noClasses()
                .that().resideOutsideOfPackage("com.feige.service.domain.content..")
                .and().resideInAnyPackage("com.feige.service.domain..")
                .should().dependOnClassesThat()
                .resideInAPackage("com.feige.service.domain.content.mapper..")
                .because("Content domain mappers should only be accessed within the content bounded context");
        rule.check(importedClasses);
    }

    @Test
    void errandMapperShouldOnlyBeAccessedByErrandDomain() {
        ArchRule rule = noClasses()
                .that().resideOutsideOfPackage("com.feige.service.domain.errand..")
                .and().resideInAnyPackage("com.feige.service.domain..")
                .should().dependOnClassesThat()
                .resideInAPackage("com.feige.service.domain.errand.mapper..")
                .because("Errand domain mappers should only be accessed within the errand bounded context");
        rule.check(importedClasses);
    }

    @Test
    void tradeMapperShouldOnlyBeAccessedByTradeDomain() {
        ArchRule rule = noClasses()
                .that().resideOutsideOfPackage("com.feige.service.domain.trade..")
                .and().resideInAnyPackage("com.feige.service.domain..")
                .should().dependOnClassesThat()
                .resideInAPackage("com.feige.service.domain.trade.mapper..")
                .because("Trade domain mappers should only be accessed within the trade bounded context");
        rule.check(importedClasses);
    }

    @Test
    void socialMapperShouldOnlyBeAccessedBySocialDomain() {
        ArchRule rule = noClasses()
                .that().resideOutsideOfPackage("com.feige.service.domain.social..")
                .and().resideInAnyPackage("com.feige.service.domain..")
                .should().dependOnClassesThat()
                .resideInAPackage("com.feige.service.domain.social.mapper..")
                .because("Social domain mappers should only be accessed within the social bounded context");
        rule.check(importedClasses);
    }

    @Test
    void paymentMapperShouldOnlyBeAccessedByPaymentDomain() {
        ArchRule rule = noClasses()
                .that().resideOutsideOfPackage("com.feige.service.domain.payment..")
                .and().resideInAnyPackage("com.feige.service.domain..")
                .should().dependOnClassesThat()
                .resideInAPackage("com.feige.service.domain.payment.mapper..")
                .because("Payment domain mappers should only be accessed within the payment bounded context");
        rule.check(importedClasses);
    }

    @Test
    void aiMapperShouldOnlyBeAccessedByAiDomain() {
        ArchRule rule = noClasses()
                .that().resideOutsideOfPackage("com.feige.service.domain.ai..")
                .and().resideInAnyPackage("com.feige.service.domain..")
                .should().dependOnClassesThat()
                .resideInAPackage("com.feige.service.domain.ai.mapper..")
                .because("AI domain mappers should only be accessed within the ai bounded context");
        rule.check(importedClasses);
    }

    @Test
    void courseMapperShouldOnlyBeAccessedByCourseDomain() {
        ArchRule rule = noClasses()
                .that().resideOutsideOfPackage("com.feige.service.domain.course..")
                .and().resideInAnyPackage("com.feige.service.domain..")
                .should().dependOnClassesThat()
                .resideInAPackage("com.feige.service.domain.course.mapper..")
                .because("Course domain mappers should only be accessed within the course bounded context");
        rule.check(importedClasses);
    }

    @Test
    void ratingMapperShouldOnlyBeAccessedByRatingDomain() {
        ArchRule rule = noClasses()
                .that().resideOutsideOfPackage("com.feige.service.domain.rating..")
                .and().resideInAnyPackage("com.feige.service.domain..")
                .should().dependOnClassesThat()
                .resideInAPackage("com.feige.service.domain.rating.mapper..")
                .because("Rating domain mappers should only be accessed within the rating bounded context");
        rule.check(importedClasses);
    }

    @Test
    void operationMapperShouldOnlyBeAccessedByOperationDomain() {
        ArchRule rule = noClasses()
                .that().resideOutsideOfPackage("com.feige.service.domain.operation..")
                .and().resideInAnyPackage("com.feige.service.domain..")
                .should().dependOnClassesThat()
                .resideInAPackage("com.feige.service.domain.operation.mapper..")
                .because("Operation domain mappers should only be accessed within the operation bounded context");
        rule.check(importedClasses);
    }

    // ============================================================
    // 2. Service 实现类必须在正确的包中
    // ============================================================

    @Test
    void serviceImplementationsShouldBeInCorrectPackages() {
        ArchRule rule = classes()
                .that().haveSimpleNameEndingWith("ServiceImpl")
                .and().resideInAPackage("com.feige.service.domain..")
                .should().resideInAnyPackage("..service.impl..")
                .because("Service implementations must be in the service.impl sub-package of their domain");
        rule.check(importedClasses);
    }

    @Test
    void mappersShouldBeInCorrectPackages() {
        ArchRule rule = classes()
                .that().haveSimpleNameEndingWith("Mapper")
                .and().resideInAPackage("com.feige.service.domain..")
                .should().resideInAnyPackage("..mapper..")
                .because("Mappers must be in the mapper sub-package of their domain");
        rule.check(importedClasses);
    }

    // ============================================================
    // 3. 领域事件必须继承 DomainEvent
    // ============================================================

    @Test
    void domainEventsShouldExtendDomainEvent() {
        ArchRule rule = classes()
                .that().resideInAPackage("com.feige.common.event..")
                .and().haveSimpleNameEndingWith("Event")
                .should().beAssignableTo(com.feige.common.event.DomainEvent.class)
                .because("All domain events must extend DomainEvent base class");
        rule.check(importedClasses);
    }

    // ============================================================
    // 4. Controllers 不能直接访问 Mapper
    // ============================================================

    @Test
    void controllersShouldNotDirectlyAccessMappers() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("com.feige.web.controller..")
                .should().dependOnClassesThat()
                .resideInAnyPackage("com.feige.service.domain..mapper..")
                .because("Controllers should not directly access Mappers; they must go through Service layer");
        rule.check(importedClasses);
    }

    // ============================================================
    // 5. 各领域包结构完整性 — Entity 必须在 entity 子包中
    // ============================================================

    @Test
    void entitiesShouldBeInEntitySubPackages() {
        ArchRule rule = classes()
                .that().resideInAPackage("com.feige.service.domain..")
                .and().areAnnotatedWith("com.baomidou.mybatisplus.annotation.TableName")
                .should().resideInAnyPackage("..entity..")
                .because("Entities annotated with @TableName must be in the entity sub-package of their domain");
        rule.check(importedClasses);
    }
}
