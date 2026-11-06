package com.feige.v2.infrastructure.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLIntegrityConstraintViolationException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 唯一键冲突的分类判定。
 *
 * <p>{@link DuplicateKeys#conflictingIndexName(Throwable)} 存在的理由是一条真库读数：jOOQ 的
 * {@code DataAccessException} 消息以整段 {@code SQL [insert into …(15 列) values (?, …)]} 开头，
 * 尾部才点名索引；而 {@link DuplicateKeys#detail(Throwable)} 有 300 字符截断窗口，窗口被 SQL
 * 文本吃光后，"撞的是哪把键"就恒为未知 —— 于是 {@code uk_notification_dedupe} 的重复投递被
 * 误判成主键冲突并抛 CONFLICT（通知幂等语义被写坏）。分类因此不许再看截断后的明细，只认
 * 数据库自己点名的那把键。
 */
@DisplayName("唯一键冲突：按数据库点名的索引分类，而不是按截断后的消息片段")
class DuplicateKeysTest {

    /** 与真库现读同形：前缀整段 SQL，尾部才是 for key。 */
    private static final String LONG_JOOP_MESSAGE = "SQL [insert into `notification` (`id`, `tenant_id`, "
            + "`recipient_id`, `dedupe_key`, `event_id`, `kind`, `title_ciphertext`, `body_ciphertext`, "
            + "`masked`, `target_type`, `target_id`, `route`, `read_at`, `delivered_channels`, `created_at`) "
            + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)]; Duplicate entry "
            + "'01970000-0000-7000-8000-000000000001:APPROVAL:operation_approval:x' "
            + "for key 'notification.uk_notification_dedupe'";

    @Test
    @DisplayName("长 SQL 前缀不吃掉判定：detail() 被截断时仍能点出去重键")
    void classifiesBeyondTheTruncationWindow() {
        RuntimeException failure = new RuntimeException(LONG_JOOP_MESSAGE);

        assertThat(DuplicateKeys.conflictingIndexName(failure)).isEqualTo("uk_notification_dedupe");
        // 对照：旧的分类依据确实看不见键名——这一条红了就说明 300 字符窗口那条路本来就是瞎的
        assertThat(DuplicateKeys.detail(failure)).hasSize(300)
                .doesNotContain("uk_notification_dedupe");
        assertThat(DuplicateKeys.isDuplicateKey(failure)).isTrue();
    }

    @Test
    @DisplayName("沿 cause 链找，不看最外层包装；不带 for key 的消息返回 null（交给调用方兜底）")
    void walksCauseChainAndStaysSilentWhenTheDatabaseDidNotNameAKey() {
        Throwable wrapped = new IllegalStateException("包装层",
                new SQLIntegrityConstraintViolationException("Duplicate entry '1-2' for key 'credential.PRIMARY'"));

        assertThat(DuplicateKeys.conflictingIndexName(wrapped)).isEqualTo("PRIMARY");
        assertThat(DuplicateKeys.conflictingIndexName(new IllegalStateException("连接超时"))).isNull();
        assertThat(DuplicateKeys.conflictingIndexName(
                new IllegalStateException("Duplicate entry without a key clause"))).isNull();
    }

    @Test
    @DisplayName("自引用 cause 不死循环；未加表前缀的方言写法也认")
    void toleratesSelfReferencingCauseAndUnqualifiedIndexNames() {
        SelfCaused loop = new SelfCaused();
        assertThat(DuplicateKeys.conflictingIndexName(loop)).isNull();

        assertThat(DuplicateKeys.conflictingIndexName(
                new RuntimeException("Duplicate entry 'a' for key 'uk_identifier'"))).isEqualTo("uk_identifier");
    }

    @Test
    @DisplayName("conflictsOn：只有数据库点名的正是这把键才为真，撞别的键为假")
    void conflictsOnOnlyWhenTheNamedKeyMatches() {
        RuntimeException dedupe = new RuntimeException(LONG_JOOP_MESSAGE);
        assertThat(DuplicateKeys.conflictsOn(dedupe, "uk_notification_dedupe"))
                .as("SQL 前缀把 detail() 的窗口吃光，也仍然认得去重键").isTrue();
        assertThat(DuplicateKeys.conflictsOn(dedupe, "PRIMARY")).isFalse();

        RuntimeException primary = new RuntimeException("SQL [insert into `notification` (`id`) values (?)]; "
                + "Duplicate entry '1' for key 'notification.PRIMARY'");
        assertThat(DuplicateKeys.conflictsOn(primary, "uk_notification_dedupe"))
                .as("主键重复不能被判成重放已通知过，否则少一条通知查不出来").isFalse();
        assertThat(DuplicateKeys.conflictsOn(primary, "PRIMARY")).isTrue();
    }

    @Test
    @DisplayName("裸名相等而不是子串：uk_payment_escrow_live 不许被 uk_payment_escrow_live_v2 冒充")
    void comparesExactNameRatherThanSubstring() {
        RuntimeException newer = new RuntimeException(
                "Duplicate entry 'x' for key 'payment_order.uk_payment_escrow_live_v2'");

        // 旧的 contains(文案) 写法在这里是"命中"，于是别的键的冲突被吸收成担保闸门拒绝
        assertThat(DuplicateKeys.conflictsOn(newer, "uk_payment_escrow_live")).isFalse();
        assertThat(DuplicateKeys.conflictsOn(newer, "uk_payment_escrow_live_v2")).isTrue();
    }

    @Test
    @DisplayName("数据库没点名时才退回文案匹配：退回的判据不比原来宽")
    void fallsBackToTextOnlyWhenNoKeyWasNamed() {
        RuntimeException unnamed = new RuntimeException("Duplicate entry 'a' by some old driver uk_legacy");

        assertThat(DuplicateKeys.conflictsOn(unnamed, "uk_legacy"))
                .as("消息里没有 for key '…' 时仍按文案兜底，换个驱动不至于全部误判").isTrue();
        assertThat(DuplicateKeys.conflictsOn(unnamed, "uk_other")).isFalse();
        assertThat(DuplicateKeys.conflictsOn(new IllegalStateException("连接超时"), "uk_legacy"))
                .as("根本不是唯一键冲突的失败不能被判成任何键").isFalse();
    }

    @Test
    @DisplayName("conflictKey：排障文案要表限定名，截断窗口下也拿得到；点不到才退回明细")
    void conflictKeyPrefersTheQualifiedIndexName() {
        assertThat(DuplicateKeys.conflictKey(new RuntimeException(LONG_JOOP_MESSAGE)))
                .isEqualTo("notification.uk_notification_dedupe");
        assertThat(DuplicateKeys.conflictKey(new IllegalStateException("连接超时")))
                .isEqualTo("未从数据库取得冲突明细");
    }

    /** 防御分支的下家：cause 指向自身的异常必须被走成终止，而不是无限循环。 */
    private static final class SelfCaused extends RuntimeException {
        SelfCaused() {
            // 消息里刻意不带 for key：否则第一条就命中返回了，永远走不到自引用 cause 那个终止分支
            super("Duplicate entry 'x' without a key clause");
        }

        @Override
        public synchronized Throwable getCause() {
            return this;
        }
    }
}
