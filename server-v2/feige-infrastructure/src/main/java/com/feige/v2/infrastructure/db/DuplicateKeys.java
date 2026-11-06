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

    /**
     * 数据库点名的**裸**索引名（{@code notification.uk_notification_dedupe} 取
     * {@code uk_notification_dedupe}），取不到返回 null。
     *
     * <p>为什么不能沿用 {@link #detail(Throwable)} 做这个判定：jOOQ 的
     * {@code DataAccessException} 消息形如 {@code SQL [insert into ...(..., ?, ?)]; Duplicate entry '…'
     * for key 'tbl.uk_x'}——前面那段 SQL 文本就把 300 字符的截断窗口吃光了，尾部点名的索引名根本
     * 进不了 {@code detail()} 的返回值。于是"这张表撞的是哪把键"在长 INSERT 上恒为未知，
     * 去重键冲突会被误判成主键冲突并抛出 CONFLICT（真库 IT 现读，见 HANDOFF §96.4）。
     *
     * <p>这里不受窗口限制：整条 cause 链上找 {@code for key '} 的捕获组，只看数据库自己点名的那把键。
     */
    public static String conflictingIndexName(Throwable failure) {
        String qualified = qualifiedIndexName(failure);
        if (qualified == null) {
            return null;
        }
        int dot = qualified.lastIndexOf('.');
        return dot < 0 ? qualified : qualified.substring(dot + 1);
    }

    /**
     * 数据库点名的**表限定**索引名（{@code credential.PRIMARY}、{@code notification.uk_x}），取不到返回 null。
     *
     * <p>与裸名分开的理由只有一个：写进给人看的错误文案时，"哪张表的哪把键"比光一个
     * {@code PRIMARY} 有用得多——同一次失败里表名是免费的，排障时省掉一轮猜测。
     */
    public static String qualifiedIndexName(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            String name = indexOf(current.getMessage());
            if (name != null) {
                return name;
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return null;
    }

    /**
     * 排障文案里的"撞了哪把键"：优先数据库自己点名的表限定键名（不受截断窗口影响），
     * 点不到才退回 {@link #detail(Throwable)}。
     */
    public static String conflictKey(Throwable failure) {
        String qualified = qualifiedIndexName(failure);
        return qualified != null ? qualified : detail(failure);
    }

    /**
     * "这次失败撞的到底是不是这把键"——分类的唯一入口。
     *
     * <p>不许再用 {@code detail(failure).contains(uk)} 做这个判断：{@link #detail(Throwable)} 是给
     * 人看的排障文案，有 300 字符窗口，而 jOOQ 把整段 SQL 放在消息开头、MySQL 的
     * {@code for key 'tbl.uk_x'} 点名在尾部。列多的那张表（本仓的资金/通知/审核仓储都是 15～25 列
     * 的 INSERT）前缀就把窗口吃光了，返回值里根本没有键名 ⇒ {@code contains} 恒为假 ⇒
     * 本该幂等命中的重复投递被翻成 CONFLICT。反过来，"撞了别的键却被判成命中"也是同一处判据的失效，
     * 只是方向相反、更难发现（该抛的没抛）。
     *
     * <p>这里先取数据库自己点名的裸键名（不受窗口限制）；只有在整条 cause 链都没点名时
     * （换驱动、别的包装类）才退回文案匹配——退回的是"读得到的那段"，判据不比原来宽。
     */
    public static boolean conflictsOn(Throwable failure, String indexName) {
        String named = conflictingIndexName(failure);
        if (named != null) {
            return named.equals(indexName);
        }
        return detail(failure).contains(indexName);
    }

    private static String indexOf(String message) {
        if (message == null) {
            return null;
        }
        int marker = message.indexOf("for key '");
        if (marker < 0) {
            return null;
        }
        int start = marker + "for key '".length();
        int end = message.indexOf('\'', start);
        if (end <= start) {
            return null;
        }
        // 原样返回表限定名：拆裸名是调用方的事（conflictingIndexName），文案要的正是带表名的这一串
        return message.substring(start, end);
    }

    private static boolean containsDuplicateEntry(String message) {
        return message != null && (message.contains("Duplicate entry") || message.contains("Duplicate key name"));
    }
}
