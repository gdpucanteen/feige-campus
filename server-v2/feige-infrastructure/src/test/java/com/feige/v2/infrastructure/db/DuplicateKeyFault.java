package com.feige.v2.infrastructure.db;

import java.sql.SQLIntegrityConstraintViolationException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.jooq.exception.DataAccessException;

/**
 * 单测夹具：造一条"真库与 jOOQ 一起会给出的唯一键冲突"，供各包 {@code RecordingDatabase} 复用。
 *
 * <p>为什么要有这个类：夹具原先造的是 {@code DataAccessException("DML failed", "Duplicate entry
 * for key 'uk_x'")}——键名出现在**最内层、且没有任何前缀**。而生产上 MySQL 8 点名形如
 * {@code for key 'notification.uk_notification_dedupe'}，jOOQ 又在外层 {@code DataAccessException}
 * 的消息里**先放整段 SQL** 再拼厂商消息。{@code DuplicateKeys.detail} 是给 human 看的排障文案，
 * 截到 300 字符：宽表 INSERT 的 SQL 前缀把窗口吃光，尾部键名进不了返回值。
 *
 * <p>于是旧形状的单测永远看不见这条缺陷——"撞错键被判成没撞"要 SQL 前缀够长才成立，而替身给的消息
 * 里前缀是 {@code "DML failed"}（10 个字符）。替身与生产不同源，110 个判重用例量的是另一个形状。
 * 这里按生产顺序拼消息，让每条既有的"PRIMARY 必须上抛 / 目标键必须命中"用例自动带上截断压力。
 */
public final class DuplicateKeyFault {

    /** 冲突值不参与判定，取一个与真库同形的复键串，只为让消息长度接近真实。 */
    private static final String CONFLICTING_VALUE =
            "01970000-0000-7000-8000-000000000001-SECONDHAND-vote-2";

    /** MySQL 8 的点名带表限定；替身也照这个写，顺带让"去表前缀"那段实现真的被跑到。 */
    private static final Pattern INSERT_INTO = Pattern.compile("insert\\s+into\\s+`?([a-z0-9_]+)`?",
            Pattern.CASE_INSENSITIVE);

    /** 没有前置语句可借形时（先入队再执行）用的宽表占位 INSERT——真实列数级别，不是随手一行。 */
    private static final String WIDE_PLACEHOLDER = "insert into `t` (" + IntStream.rangeClosed(1, 24)
            .mapToObj(i -> "`column_" + i + "`")
            .collect(Collectors.joining(", ")) + ") values (" + IntStream.rangeClosed(1, 24)
            .mapToObj(i -> "?")
            .collect(Collectors.joining(", ")) + ")";

    private DuplicateKeyFault() {
    }

    /**
     * @param statement 被测仓储刚渲染出的那条 INSERT；没有就传 null，用宽表占位
     * @param indexName 数据库点名的裸索引名（{@code uk_xxx} 或 {@code PRIMARY}）
     */
    public static DataAccessException of(String statement, String indexName) {
        String sql = statement == null || statement.isBlank() ? WIDE_PLACEHOLDER : statement;
        String vendor = "Duplicate entry '" + CONFLICTING_VALUE + "' for key '"
                + tableOf(sql) + "." + indexName + "'";
        return new DataAccessException("SQL [" + sql + "]; " + vendor,
                new SQLIntegrityConstraintViolationException(vendor, "23000", 1062));
    }

    private static String tableOf(String sql) {
        Matcher matcher = INSERT_INTO.matcher(sql);
        return matcher.find() ? matcher.group(1).toLowerCase(Locale.ROOT) : "t";
    }
}
