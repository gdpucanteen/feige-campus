package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.Locale;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqWechatBindingRepository#insert} 的唯一键冲突分类（{@code DuplicateKeys} 那一族纪律
 * 在绑定表上的落点）。
 *
 * <p>要钉死的三件事，前两件都来自"weapp 只剩微信一个登录入口"这个新形状：
 * <ul>
 *   <li>端口承诺 {@code false = 该 openid 已绑定（幂等重放，不产生新行）}。弱网双击与重试必然撞在这里，
 *       撞错要落回同一条绑定，而不是把 1062 抛穿成 500——用户此刻没有第二条路可走；</li>
 *   <li>撞上的若是<b>别人</b>的绑定（openid 已归另一账号，或账号已被另一 openid 占着），必须是 CONFLICT，
 *       且文案不带 openid、账号 ID 与手机号：认领链路对端的身份不能从错误信息里读出来；</li>
 *   <li>列宽/非空这类真 bug 不得被洗成"已存在"，写入也不得退回 {@code INSERT IGNORE}。</li>
 * </ul>
 */
class JooqWechatBindingRepositoryTest {

    /** 与仓储 {@code fetchOne} 投影同序同命名：行按位置填，回读才认得列。 */
    private static final Field<?>[] ROW = {
            field(name("wechat_binding", "id"), byte[].class),
            field(name("wechat_binding", "tenant_id"), Long.class),
            field(name("wechat_binding", "account_id"), byte[].class),
            field(name("wechat_binding", "openid"), String.class),
    };

    private static final long TENANT = 7L;
    private static final PublicId ACCOUNT = PublicId.random();
    private static final PublicId OTHER_ACCOUNT = PublicId.random();
    private static final String OPENID = "openid-fixture";

    private static Object[] row(PublicId accountId, long tenantId, String openid) {
        return new Object[] {UuidBytes.toBytes(PublicId.random().uuid()), tenantId,
                UuidBytes.toBytes(accountId.uuid()), openid};
    }

    @Test
    @DisplayName("写入是普通 INSERT：不得退回 IGNORE / ON DUPLICATE，绑定值就是本行三元组")
    void insertIsPlainAndBindsOwnTriple() {
        RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);

        assertThat(new JooqWechatBindingRepository(db.dsl()).insert(TENANT, ACCOUNT, OPENID)).isTrue();

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("insert into").contains("wechat_binding");
        assertThat(sql).doesNotContain("ignore").doesNotContain("on duplicate");
        assertThat(db.lastBindings()).contains(UuidBytes.toBytes(ACCOUNT.uuid()), TENANT, OPENID);
    }

    @Test
    @DisplayName("同一条绑定的并发重放：1062 之后回读确认是同一三元组 ⇒ false，且不再写第二条")
    void sameBindingReplayIsIdempotent() {
        RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
        db.enqueueDuplicateKey("wechat_binding.uk_wechat_openid");
        db.enqueueRows(ROW, row(ACCOUNT, TENANT, OPENID));

        assertThat(new JooqWechatBindingRepository(db.dsl()).insert(TENANT, ACCOUNT, OPENID)).isFalse();

        assertThat(db.statementCount()).isEqualTo(2);
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).contains("select").contains("openid");
    }

    @Test
    @DisplayName("openid 已归另一账号：CONFLICT 而不是 500，且同一句文案里不带对端身份")
    void openidHeldByAnotherAccountIsConflict() {
        RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
        db.enqueueDuplicateKey("wechat_binding.uk_wechat_openid");
        db.enqueueRows(ROW, row(OTHER_ACCOUNT, TENANT, OPENID));

        Throwable thrown = catchThrowable(() -> new JooqWechatBindingRepository(db.dsl())
                .insert(TENANT, ACCOUNT, OPENID));

        assertThat(thrown).isInstanceOfSatisfying(V2Exception.class, error -> {
            assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT);
            assertThat(error.detail()).contains("绑定");
            assertThat(error.detail()).doesNotContain(OPENID)
                    .doesNotContain(OTHER_ACCOUNT.value())
                    .doesNotContain(ACCOUNT.value());
        });
    }

    @Test
    @DisplayName("账号已被另一 openid 占着（按 openid 回读取不到行）：同样落 CONFLICT")
    void accountBoundToAnotherOpenidIsConflict() {
        RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
        db.enqueueDuplicateKey("wechat_binding.uk_wechat_account");
        db.enqueueEmptySelect();

        assertRejected(ErrorCode.CONFLICT, "绑定", () -> new JooqWechatBindingRepository(db.dsl())
                .insert(TENANT, ACCOUNT, OPENID));
        assertThat(db.statementCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("列宽溢出这类真 bug 原样抛出：不得伪装成\"已存在\"，也不得当成幂等重放")
    void widthOverflowStaysARealFailure() {
        RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
        db.enqueueFailure(new org.jooq.exception.DataAccessException("DML failed",
                new java.sql.SQLDataException("Data too long for column 'openid'", "22001", 1406)));

        assertThatThrownBy(() -> new JooqWechatBindingRepository(db.dsl()).insert(TENANT, ACCOUNT, OPENID))
                .isNotInstanceOf(V2Exception.class)
                .hasMessageContaining("DML failed");
    }
}
