package com.feige.v2.infrastructure.db;

/**
 * "这一条失败到底是不是唯一键冲突"——全模块只有一个判定点。
 *
 * <p>由来：仓储早期普遍用 {@code onConflictDoNothing()}（MySQL 渲染成 {@code INSERT IGNORE}），
 * 再把"0 行受影响"翻译成唯一键冲突或幂等重放。{@code IGNORE} 不只抑制重复键：它会把列宽溢出、
 * 非空违规、数据截断这些**真 bug** 一并降级成 warning，于是 0 行既可能是"确实已存在"，
 * 也可能是"这条数据根本写不进去"。两者被混为一谈的后果按表而定——身份侧表现为
 * "每个新账号都撞唯一键"，Outbox 侧则是事件被静默丢弃而业务事务照常提交。
 *
 * <p>因此写入方一律改成：正常 {@code INSERT}（错误照抛）+ 捕获后**只**按唯一键冲突分类。
 * 识别要覆盖两种包装，取决于 DSLContext 是不是 Spring 建的：
 * <ul>
 *   <li>{@code org.jooq.exception.DataAccessException} → cause 是
 *       {@code SQLIntegrityConstraintViolationException}；</li>
 *   <li>Spring 的 {@code DuplicateKeyException}（Boot 注册了异常翻译器时）。</li>
 * </ul>
 * 所以沿 cause 链找，而不是只看最外层类型；MySQL 的 1062 与 {@code Duplicate entry}
 * 文案作为兜底，避免换个驱动包装类就漏判。
 */
public final class DuplicateKeys {

    private DuplicateKeys() {
    }

    public static boolean isDuplicateKey(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            // 注意：不能只看 SQLIntegrityConstraintViolationException——MySQL 的 NOT NULL 违规
            // 也属于它（SQLState 23000）。把它一并当成"重复键"就会把非空违规伪装成"已存在"，
            // 正是真库第一次跑就暴露的那个坑。只认 1062 与 Duplicate entry 文案。
            if (current instanceof java.sql.SQLIntegrityConstraintViolationException
                    && containsDuplicateEntry(current.getMessage())) {
                return true;
            }
            if (current instanceof org.springframework.dao.DuplicateKeyException) {
                return true;
            }
            if (current instanceof com.feige.v2.kernel.error.V2Exception) {
                return false;   // 已经是领域错误，不再往下猜
            }
            if (current instanceof java.sql.SQLException sql && sql.getErrorCode() == MYSQL_DUPLICATE_ENTRY) {
                return true;
            }
            if (containsDuplicateEntry(current.getMessage())) {
                return true;
            }
            if (current.getCause() == current) {
                break;   // 防御自引用 cause 造成的死循环
            }
        }
        return false;
    }

    /**
     * 冲突时点名的索引名来自数据库本身，不靠我们猜。
     *
     * <p>MySQL 的文案是 {@code Duplicate entry ... for key 'credential.PRIMARY'}；把它带进
     * 稳定错误信息，排障时才能一眼看出是主键、id 唯一键还是登录名索引在挡，而不是对着
     * "已存在"三个字反复猜。只取数据库消息，不含 SQL 与绑定值（里面有口令摘要）。
     */
    public static String detail(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            String message = current.getMessage();
            if (message != null && (message.contains("Duplicate entry") || message.contains("Duplicate key name"))) {
                return message.length() > 300 ? message.substring(0, 300) : message;
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return "未从数据库取得冲突明细";
    }

    private static final int MYSQL_DUPLICATE_ENTRY = 1062;

    private static boolean containsDuplicateEntry(String message) {
        return message != null && (message.contains("Duplicate entry") || message.contains("Duplicate key name"));
    }
}
