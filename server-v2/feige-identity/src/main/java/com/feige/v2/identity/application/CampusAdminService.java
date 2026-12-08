package com.feige.v2.identity.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.domain.School;
import com.feige.v2.identity.domain.SchoolStatus;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.SchoolRepository;
import com.feige.v2.identity.port.TenantAccountProvisioningPort;
import com.feige.v2.identity.port.TenantMembershipRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 校区（学校/租户）管理用例（V69）：管理端"校区管理"页面的唯一写入口。
 *
 * <p>权限模型：
 * <ul>
 *   <li>新建校区：仅平台管理员——校区是租户本身，校级管理员没有"造邻校"的授权；</li>
 *   <li>改名称/启停/坐标（V78）：仅平台管理员——坐标进公开校区列表，是平台级事实；</li>
 *   <li>改本校切校策略：本校管理员或平台管理员（V2AdminRequests 的 scope 谓词在 web 层先拦一道，
 *       这里按角色再拦一道，两道各管各的失误面）。</li>
 * </ul>
 *
 * <p>每个动作都落一行身份侧审计（{@code school.create}/{@code school.update}），
 * 拒绝同样落 DENIED——"谁想动校区结构"与"谁动了"同等重要。
 */
public class CampusAdminService {

    private final SchoolRepository schools;
    private final TenantMembershipRepository memberships;
    private final AuditTrailPort audit;
    private final DomainEventFactory ids;
    private final TimeProvider time;
    private final TenantAccountProvisioningPort tenantAccounts;
    private final UnitOfWork unitOfWork;

    public CampusAdminService(SchoolRepository schools, TenantMembershipRepository memberships,
                              AuditTrailPort audit, DomainEventFactory ids, TimeProvider time,
                              TenantAccountProvisioningPort tenantAccounts, UnitOfWork unitOfWork) {
        this.schools = Objects.requireNonNull(schools, "schools");
        this.memberships = Objects.requireNonNull(memberships, "memberships");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.time = Objects.requireNonNull(time, "time");
        this.tenantAccounts = Objects.requireNonNull(tenantAccounts, "tenantAccounts");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    public List<CampusView> list(ActiveTenant actor) {
        if (!actor.isAdmin()) {
            throw ErrorCode.ACCESS_DENIED.of("该操作仅管理员可用");
        }
        List<CampusView> views = new ArrayList<>();
        for (School school : schools.findAll()) {
            views.add(new CampusView(school, memberships.countActiveBySchool(school.schoolId())));
        }
        return views;
    }

    /**
     * 公开校区目录（V78）：注册页选校区与"就近校区"检测的唯一读入口。
     * 只出 ACTIVE 校区的公开三件套（ID/名称/坐标），不判角色——这是
     * "本平台服务哪些学校"的公开事实，与 auth/register 同属公开集。
     */
    public List<PublicCampus> publicDirectory() {
        return schools.findAll().stream()
                .filter(School::active)
                .map(school -> new PublicCampus(school.schoolId(), school.name(),
                        school.latitude(), school.longitude()))
                .toList();
    }

    /** 公开目录行：只有 ID/名称/坐标，绝不携带成员关系或业务计数。 */
    public record PublicCampus(long schoolId, String name,
                               java.math.BigDecimal latitude, java.math.BigDecimal longitude) {
    }

    public CampusView create(ActiveTenant actor, RequestContext ctx, CreateCommand cmd) {
        Objects.requireNonNull(cmd, "cmd");
        Instant now = time.now();
        if (!actor.isPlatformAdmin()) {
            audit.deny(actor, "school.create", "school", cmd.name(),
                    "新建校区需平台管理员", now, ctx.traceId());
            throw ErrorCode.ACCESS_DENIED.of("新建校区仅平台管理员可用");
        }
        long schoolId = schools.nextSchoolId();
        // V78：坐标随首版聚合落库（insert 要求 fresh version，不能 withCoordinates 事后补）。
        School school = School.open(schoolId, ids.nextId(), cmd.name(), null, cmd.memberSwitchPolicy(),
                cmd.latitude(), cmd.longitude(), now);
        School saved;
        try {
            // 建校与资金侧开户同一事务：开户失败就不许有这所学校，否则它第一笔佣金确认
            // 会在资金侧找不到收入户而永远停在"结算失败"，卖家收不到钱。
            saved = unitOfWork.inTransaction(() -> {
                School inserted = schools.insert(school);
                tenantAccounts.provisionPlatformRevenue(schoolId, now);
                tenantAccounts.provisionPlatformSubsidy(schoolId, now);
                return inserted;
            });
        } catch (RuntimeException ex) {
            audit.deny(actor, "school.create", "school", cmd.name(),
                    "写入失败：" + ex.getMessage(), now, ctx.traceId());
            throw ex;
        }
        String coordinateSummary = saved.latitude() == null && saved.longitude() == null ? ""
                : "，坐标 (" + saved.latitude() + ", " + saved.longitude() + ")";
        audit.allow(actor, "school.create", "school", String.valueOf(saved.schoolId()),
                "新建校区 " + saved.name() + "，切校策略 " + saved.memberSwitchPolicy() + coordinateSummary,
                now, ctx.traceId());
        return new CampusView(saved, 0L);
    }

    public CampusView update(ActiveTenant actor, RequestContext ctx, UpdateCommand cmd) {
        Objects.requireNonNull(cmd, "cmd");
        Instant now = time.now();
        School current = schools.findBySchoolId(cmd.schoolId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("学校 " + cmd.schoolId() + " 不存在"));
        boolean platformAdmin = actor.isPlatformAdmin();
        boolean sameSchool = actor.tenantId() == cmd.schoolId();
        // 校级管理员只能动自己学校的切校策略；名称、启停与坐标（进公开列表）是平台级事实。
        boolean policyOnly = cmd.name() == null && cmd.status() == null
                && cmd.latitude() == null && cmd.longitude() == null;
        if (!platformAdmin && !(sameSchool && policyOnly && actor.isAdmin())) {
            audit.deny(actor, "school.update", "school", String.valueOf(cmd.schoolId()),
                    "越权：校级管理员只能调整本校切校策略", now, ctx.traceId());
            throw ErrorCode.ACCESS_DENIED.of("校区名称/启停/坐标仅平台管理员可改；切校策略限本校管理员");
        }
        School next = current;
        String summary;
        if (cmd.name() != null) {
            DomainGuardish.requireName(cmd.name());
            next = rename(next, cmd.name());
        }
        if (cmd.status() != null) {
            next = next.changeStatus(cmd.status(), actor.actorId(), cmd.reason(), now);
        }
        if (cmd.memberSwitchPolicy() != null) {
            next = next.changeMemberSwitchPolicy(cmd.memberSwitchPolicy(), now);
        }
        if (cmd.latitude() != null || cmd.longitude() != null) {
            // 只带一个分量时另一个保持现值：与 name/status 同一套"null = 未提供"合并语义，
            // 不让"只改纬度"把已配好的经度悄悄清掉。
            next = next.withCoordinates(
                    cmd.latitude() != null ? cmd.latitude() : next.latitude(),
                    cmd.longitude() != null ? cmd.longitude() : next.longitude(),
                    now);
        }
        if (next == current) {
            throw ErrorCode.VALIDATION_FAILED.of("未提供任何要修改的字段");
        }
        // 多字段合并只算一次版本：change*/rename/withCoordinates 各自 +1 会让 CAS 的
        // requireNextVersion 误判"版本不连续"（"改名+改策略"必 409 的真实根因）。
        // 所有字段合并完成后，统一把版本钉到 expectedVersion+1。
        next = new School(next.schoolId(), next.aggregateId(), next.name(), next.status(),
                next.domainSuffix(), next.createdAt(), now, cmd.expectedVersion() + 1,
                next.memberSwitchPolicy(), next.latitude(), next.longitude());
        summary = describeChange(current, next);
        School saved;
        try {
            saved = schools.update(next, cmd.expectedVersion());
        } catch (RuntimeException ex) {
            audit.deny(actor, "school.update", "school", String.valueOf(cmd.schoolId()),
                    "更新失败：" + summary, now, ctx.traceId());
            throw ex;
        }
        audit.allow(actor, "school.update", "school", String.valueOf(saved.schoolId()),
                cmd.reason() + "：" + summary + "（v" + saved.version() + "）", now, ctx.traceId());
        return new CampusView(saved, memberships.countActiveBySchool(saved.schoolId()));
    }

    /** 名称是唯一不走聚合状态机的字段：单独改名也要 bump 版本（仓储 CAS 依赖 version 连续）。 */
    private School rename(School school, String name) {
        return new School(school.schoolId(), school.aggregateId(), name.trim(), school.status(),
                school.domainSuffix(), school.createdAt(), time.now(), school.version() + 1,
                school.memberSwitchPolicy(), school.latitude(), school.longitude());
    }

    private static String describeChange(School before, School after) {
        List<String> changes = new ArrayList<>();
        if (!before.name().equals(after.name())) {
            changes.add("名称 " + before.name() + " → " + after.name());
        }
        if (before.status() != after.status()) {
            changes.add("状态 " + before.status() + " → " + after.status());
        }
        if (before.memberSwitchPolicy() != after.memberSwitchPolicy()) {
            changes.add("切校策略 " + before.memberSwitchPolicy() + " → " + after.memberSwitchPolicy());
        }
        if (!Objects.equals(before.latitude(), after.latitude())
                || !Objects.equals(before.longitude(), after.longitude())) {
            changes.add("坐标 (" + before.latitude() + ", " + before.longitude() + ") → ("
                    + after.latitude() + ", " + after.longitude() + ")");
        }
        return String.join("；", changes);
    }

    /** 校区视图：聚合事实 + 有效成员数（列表页的"多少人"一格）。 */
    public record CampusView(School school, long memberCount) {

        public long schoolId() {
            return school.schoolId();
        }

        public String name() {
            return school.name();
        }

        public String code() {
            return "S" + school.schoolId();
        }

        public String status() {
            return school.status().name();
        }

        public School.MemberSwitchPolicy memberSwitchPolicy() {
            return school.memberSwitchPolicy();
        }

        public long version() {
            return school.version();
        }

        public Instant createdAt() {
            return school.createdAt();
        }

        /** V78：校区坐标（可空，NULL = 未配置；客户端按无坐标不参与就近检测降级）。 */
        public BigDecimal latitude() {
            return school.latitude();
        }

        public BigDecimal longitude() {
            return school.longitude();
        }
    }

    public record CreateCommand(String name, School.MemberSwitchPolicy memberSwitchPolicy,
                                BigDecimal latitude, BigDecimal longitude) {

        public CreateCommand {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(memberSwitchPolicy, "memberSwitchPolicy");
            DomainGuardish.requireName(name);
        }
    }

    /** @param expectedVersion 列表视图回填的乐观锁版本；缺失在 web 层先 400 */
    public record UpdateCommand(long schoolId, String name, SchoolStatus status,
                                School.MemberSwitchPolicy memberSwitchPolicy,
                                BigDecimal latitude, BigDecimal longitude,
                                long expectedVersion, String reason) {

        public UpdateCommand {
            Objects.requireNonNull(reason, "reason");
            if (reason.isBlank()) {
                throw ErrorCode.VALIDATION_FAILED.of("校区变更必须记录理由");
            }
        }
    }

    /** 本类内的轻量文本闸：与 DomainGuard 同语义，避免给 identity 域加反向依赖。 */
    private static final class DomainGuardish {

        private DomainGuardish() {
        }

        static void requireName(String name) {
            if (name == null || name.isBlank()) {
                throw ErrorCode.VALIDATION_FAILED.of("校区名称不能为空");
            }
            if (name.trim().length() > 64) {
                throw ErrorCode.VALIDATION_FAILED.of("校区名称最长 64 字");
            }
        }
    }
}
