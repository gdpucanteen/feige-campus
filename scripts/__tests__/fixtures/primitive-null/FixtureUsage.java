package fixtures.primitivenull;

import java.util.List;

/**
 * check-primitive-null fixture: 真阳性 / 假阴性用法集合（V4-R3 T1.3 固化）。
 * 预期违规（真阳性）2 处：checkStock（局部变量接收者）、
 * checkEnhancedFor（增强 for 声明接收者，依赖声明前瞻字符集含 ':'）。
 * 预期跳过（假阴性/盲区）3 处：包装类型判空、同文件嵌套 DTO、继承字段。
 * 注意：本文件**不是合法可编译代码**（基本类型与 null 比较是编译错误），
 * 仅作为脚本正则扫描的输入。
 */
public class FixtureUsage {

    /** 真阳性 1: 方法参数接收者 → FixtureItem.stock 是 int */
    static boolean checkStock(FixtureItem item) {
        return item.getStock() != null;
    }

    /** 真阳性 2: 增强 for 声明接收者 → FixtureItem.expiresAt 是 long */
    static boolean checkEnhancedFor(List<FixtureItem> items) {
        for (FixtureItem it : items) {
            if (it.getExpiresAt() != null) {
                return true;
            }
        }
        return false;
    }

    /** 假阴性 1: 包装类型判空属正常防御（MyBatis-Plus 实体惯例），不得误报 */
    static boolean checkWrapper(FixtureItem item) {
        return item.getViewCount() == null;
    }

    /** 假阴性 2: 同文件嵌套 DTO 不在 classIndex（按文件名索引顶层类）→ 盲区跳过 */
    static boolean checkNestedDto() {
        NestedDto dto = new NestedDto();
        return dto.getScore() != null;
    }

    /** 假阴性 3: 继承字段（message 来自 RuntimeException）不在类文件本体 → 盲区跳过 */
    static boolean checkInherited(FixtureBizException e) {
        return e.getMessage() == null;
    }

    /** 嵌套 DTO（含基本类型字段）：无同名顶层类文件，验证盲区行为 */
    static class NestedDto {
        private int score;
        public int getScore() { return score; }
    }
}
