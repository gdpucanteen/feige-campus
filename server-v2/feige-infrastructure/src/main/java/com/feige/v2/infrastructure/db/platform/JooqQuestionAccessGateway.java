package com.feige.v2.infrastructure.db.platform;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.QuestionAccessGateway;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * 题库答案授权端口（{@code QuestionAccessGateway}）的 jOOQ 只读实现。
 *
 * <p>端口契约：平台侧不允许写"是不是老师/是不是管理员"这类 if——但**策略实现本身**必须 somewhere
 * 把结论算出来，本类就是那个 somewhere（content/identity 侧策略在 infrastructure 的落点）。
 * 判定只用库内事实与 {@link ViewerAccess} 已携带的结论字段，规则按端口 javadoc 的"典型实现依据"
 * 收窄到当前 schema 可判定的事实（选课关系表 V2 尚未建模，见移交清单）：
 * <ol>
 *   <li>管理/审核视角（{@code role.administrative()}）→ 可读（组卷/批改/争议处理），
 *       审计由调用方动作链落；</li>
 *   <li>题目租户 ≠ 读者活动租户 → 拒（TENANT_MISMATCH，租户谓词也用于批量预筛）；</li>
 *   <li>同校已认证读者（{@code verified() && verificationSchoolId == 题目租户}）→ 可读
 *       （题库面向本校教学场景）；</li>
 *   <li>其余 → 拒（STUDENT_VERIFICATION_REQUIRED）。</li>
 * </ol>
 * 批量方法与单条共用同一规则；缺失的题目按不可读处理且不出现在结果里。
 */
public final class JooqQuestionAccessGateway implements QuestionAccessGateway {

    private static final Table<?> QUESTION = table(name("question_bank_item"));
    private static final Field<byte[]> Q_ID = field(name("id"), byte[].class);
    private static final Field<Long> Q_TENANT = field(name("tenant_id"), Long.class);

    private final DSLContext dsl;

    public JooqQuestionAccessGateway(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public AccessDecision decideAnswer(ViewerAccess viewer, PublicId questionId) {
        Objects.requireNonNull(viewer, "viewer");
        Objects.requireNonNull(questionId, "questionId");
        Record row = dsl.select(Q_ID, Q_TENANT)
                .from(QUESTION)
                .where(Q_ID.eq(com.feige.v2.infrastructure.db.UuidBytes.toBytes(questionId.uuid())))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return AccessDecision.deny(ErrorCode.RESOURCE_NOT_FOUND);
        }
        return decide(viewer, Objects.requireNonNull(row.get(Q_TENANT), "tenant_id"));
    }

    @Override
    public List<PublicId> answerReadableBy(ViewerAccess viewer, Collection<PublicId> questionIds) {
        Objects.requireNonNull(viewer, "viewer");
        if (questionIds == null || questionIds.isEmpty()) {
            return List.of();
        }
        // 租户谓词预筛：题目表按读者活动租户收窄，余下再走与单条一致的逐题判定
        List<PublicId> readable = new ArrayList<>();
        Map<PublicId, Long> tenants = new LinkedHashMap<>();
        dsl.select(Q_ID, Q_TENANT)
                .from(QUESTION)
                .where(Q_ID.in(questionIds.stream()
                        .map(id -> com.feige.v2.infrastructure.db.UuidBytes.toBytes(id.uuid()))
                        .toList()))
                .fetch()
                .forEach(row -> tenants.put(
                        PublicId.of(com.feige.v2.infrastructure.db.UuidBytes.fromBytes(row.get(Q_ID))),
                        row.get(Q_TENANT)));
        for (PublicId questionId : questionIds) {
            Long tenantId = tenants.get(questionId);
            if (tenantId == null) {
                continue; // 缺失项按不可读处理且不出现在结果里
            }
            if (decide(viewer, tenantId).allowed()) {
                readable.add(questionId);
            }
        }
        return readable;
    }

    private AccessDecision decide(ViewerAccess viewer, long questionTenantId) {
        if (viewer.role() == ActorRole.ANONYMOUS || viewer.actorId() == null) {
            return AccessDecision.deny(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
        }
        if (viewer.administrative()) {
            return AccessDecision.allow();
        }
        if (viewer.activeTenantId() != questionTenantId) {
            return AccessDecision.deny(ErrorCode.TENANT_MISMATCH);
        }
        if (viewer.verified()
                && viewer.verificationSchoolId() != null
                && viewer.verificationSchoolId() == questionTenantId) {
            return AccessDecision.allow();
        }
        return AccessDecision.deny(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
    }
}
