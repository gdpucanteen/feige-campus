package com.feige.v2.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * R10（docs/architecture-v2/DEPENDENCY-RULES.md）：覆盖性——每个关键分层位置必须<b>真实存在类</b>。
 *
 * <p>{@code archunit.properties} 里 {@code archRule.failOnEmptyShould=false}：规则选中 0 个类时
 * 静默通过。本意是容忍尚未落地的上下文，代价是"把某一层删空，R1–R9 也会空转变绿"。
 * 本测试<b>不依赖 ArchUnit 的空语义</b>：不用 ArchRule，直接对导入的生产类计数，
 * 数量为 0 或低于已知下限就显式失败——任何人删空某一层，CI 在这里先红。
 *
 * <p>下限取"当前事实"而不是更高目标：只防删空/清空，不因正常增长误报。
 * 提高下限时同步更新 {@code DEPENDENCY-RULES.md} 的 R10 行。
 */
class V2ArchitectureCoverageTest {

    /**
     * 已按 domain/application/port 分层的上下文。
     *
     * <p>platform 目前按能力分包（event/jobs/media/moderation/notification/...），没有独立的
     * domain/application 层，R10 的"每个上下文三层齐全"对它尚未成立——等分层补齐后把它移进本列表，
     * 同时它已有 port 下限（见 {@link #MIN_PORT_INTERFACES}）与全模块非空断言兜底。
     */
    private static final List<String> LAYERED_CONTEXTS = List.of(
            "identity", "content", "social", "commerce", "money");

    /**
     * port/ 目录下 public interface 的已知下限（2026-09-19 实测：identity 17、content 12、
     * social 16、commerce 11、money 13、platform 33）。port/ 里另有三个不是端口的类型
     * （social/ProfileAccess、money/GatewayUnavailableException、platform/PolicyFilter），
     * 按"public interface"计数自然排除。
     */
    private static final Map<String, Integer> MIN_PORT_INTERFACES = Map.of(
            "identity", 17,
            "content", 12,
            "social", 16,
            "commerce", 11,
            "money", 13,
            "platform", 33);

    private static final Predicate<JavaClass> ANY = clazz -> true;

    private static final Predicate<JavaClass> PUBLIC_INTERFACE =
            clazz -> clazz.isInterface() && clazz.getModifiers().contains(JavaModifier.PUBLIC);

    private static final Predicate<JavaClass> NOT_AN_INTERFACE =
            Predicate.not(JavaClass::isInterface);

    private static final Predicate<JavaClass> CONTROLLER =
            clazz -> clazz.getSimpleName().endsWith("Controller");

    private static List<JavaClass> productionClasses;

    @BeforeAll
    static void importProductionClasses() {
        productionClasses = new ArrayList<>();
        new ClassFileImporter()
                .withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages("com.feige.v2")
                .forEach(productionClasses::add);
    }

    @Test
    @DisplayName("导入器本身有效：生产类集合非空（否则下面的计数全部失真）")
    void importIsNotEmpty() {
        assertThat(productionClasses).as("com.feige.v2 下必须能导入到生产类，导入为 0 说明构建/包名变了").isNotEmpty();
    }

    @Test
    @DisplayName("R10：每个分上下文的 domain 层非空")
    void domainsAreNotEmpty() {
        for (String context : LAYERED_CONTEXTS) {
            assertThat(countIn("com.feige.v2." + context + ".domain", ANY))
                    .as("%s.domain 被删空：聚合/状态机/策略荡然无存，依赖规则也随之空转", context)
                    .isPositive();
        }
    }

    @Test
    @DisplayName("R10：每个分上下文的 application 层非空")
    void applicationsAreNotEmpty() {
        for (String context : LAYERED_CONTEXTS) {
            assertThat(countIn("com.feige.v2." + context + ".application", ANY))
                    .as("%s.application 被删空：用例编排与事务边界声明荡然无存", context)
                    .isPositive();
        }
    }

    @Test
    @DisplayName("R10：port 接口数不低于各上下文已知下限（102 个端口一个都不能被悄悄清掉）")
    void portsKeepKnownInterfaceFloors() {
        for (Map.Entry<String, Integer> floor : MIN_PORT_INTERFACES.entrySet()) {
            String context = floor.getKey();
            long actual = countIn("com.feige.v2." + context + ".port", PUBLIC_INTERFACE);
            assertThat(actual)
                    .as("%s.port 的 public interface 只剩 %d 个，低于已知下限 %d（确认是有意删减并更新了"
                            + " DEPENDENCY-RULES.md，还是误删）", context, actual, floor.getValue())
                    .isGreaterThanOrEqualTo(floor.getValue());
        }
    }

    @Test
    @DisplayName("R10：feige-infrastructure 至少还有 1 个适配器实现")
    void infrastructureKeepsAdapters() {
        assertThat(countIn("com.feige.v2.infrastructure", NOT_AN_INTERFACE))
                .as("feige-infrastructure 被清空：所有端口实现（jOOQ/Redis/Rabbit/ES 适配器）荡然无存")
                .isPositive();
    }

    @Test
    @DisplayName("R10：feige-web 至少还有 1 个 controller")
    void webKeepsAController() {
        assertThat(countIn("com.feige.v2.web", CONTROLLER))
                .as("feige-web 被清空：REST 交付面荡然无存")
                .isPositive();
    }

    @Test
    @DisplayName("R10：kernel 与 contracts 非空")
    void kernelAndContractsAreNotEmpty() {
        assertThat(countIn("com.feige.v2.kernel", ANY))
                .as("kernel 被清空：ID/金额/时间/错误码等纯值对象荡然无存")
                .isPositive();
        assertThat(countIn("com.feige.v2.contracts", ANY))
                .as("contracts 被清空：跨上下文契约荡然无存，R3 的隔离前提随之失效")
                .isPositive();
    }

    /** 显式计数：不走 ArchRule，绕开 {@code failOnEmptyShould=false} 的空集合语义。 */
    private static long countIn(String basePackage, Predicate<JavaClass> filter) {
        return productionClasses.stream()
                .filter(clazz -> inPackageOrBelow(clazz, basePackage))
                .filter(filter)
                .count();
    }

    private static boolean inPackageOrBelow(JavaClass clazz, String basePackage) {
        String packageName = clazz.getPackageName();
        return packageName.equals(basePackage) || packageName.startsWith(basePackage + ".");
    }
}
