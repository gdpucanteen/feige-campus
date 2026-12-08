package com.feige.v2.commerce.application;

import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.content.domain.AccessPolicyEngine;
import com.feige.v2.content.domain.AccessPolicyRequest;
import com.feige.v2.contracts.access.*;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.port.SchoolPolicyWorkflowRepository.*;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.content.JooqContentAccessPolicyRepository;
import com.feige.v2.infrastructure.db.identity.JooqSchoolPolicyWorkflowRepository;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;
import org.flywaydb.core.Flyway;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.time.Instant;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

@org.junit.jupiter.api.Tag("integration")
@Testcontainers
class SchoolPolicyMigrationIT {
    @Container static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    @Test
    void backfillPreservesActualTwoSchoolRulesAndFailedPublicationRollsBack() {
        var source = V2TestSchemas.dataSource(MYSQL);
        Flyway.configure().dataSource(source).locations("classpath:db/migration").target("195").load().migrate();
        var db = V2TestSchemas.transactionalDsl(source);
        db.execute("""
                INSERT INTO school_access_policy(school_id,mode,student_verification_enabled,policy_version,updated_at)
                VALUES (801,'VERIFIED_ONLY',false,4,UTC_TIMESTAMP(6)),(802,'OFF',true,8,UTC_TIMESTAMP(6))
                """);
        var account = PublicId.random();
        checkRules(db,801,false,account);
        checkRules(db,802,true,account);
        V2TestSchemas.migrate(source);
        checkRules(db,801,false,account);
        checkRules(db,802,true,account);
        var store = new JooqSchoolPolicyWorkflowRepository(db);
        var a = store.revision(801,4);
        var b = store.revision(802,8);
        assertThat(a.source()).isEqualTo("EXISTING_SCHOOL");
        assertThat(a.proposal().studentVerificationEnabled()).isFalse();
        assertThat(b.proposal().studentVerificationEnabled()).isTrue();
        assertThat(a.proposal().mode()).isEqualTo(SchoolAccessPolicyMode.VERIFIED_ONLY);
        var tx = new JooqUnitOfWork(db);
        var proposed = new Proposal(SchoolAccessPolicyMode.OFF,true,Map.of("forum.detail",new Columns(Setting.DENY,Setting.INHERIT)));
        assertThatThrownBy(() -> tx.inTransaction(() -> {
            store.lock(801);
            store.publish(801,4,proposed,account,"事务回滚验证",Instant.now());
            assertThat(store.revision(801,5).proposal()).isEqualTo(proposed);
            throw new IllegalStateException("abort publication");
        })).hasMessage("abort publication");
        assertThat(store.history(801)).containsExactly(a);
        assertThat(store.history(802)).containsExactly(b);
        assertThat(db.fetchSingle("SELECT policy_version FROM school_access_policy WHERE school_id=801").get(0,Long.class)).isEqualTo(4);
        checkRules(db,801,false,account);
    }

    private static void checkRules(DSLContext db,long school,boolean readable,PublicId account) {
        var policy = new JooqContentAccessPolicyRepository(db).findPolicy(school).orElseThrow();
        var post = new ContentVisibilitySnapshot(PublicId.random(),school,PublicId.random(),VerificationStatus.VERIFIED,school,
                false,null,ContentVisibilitySnapshot.Visibility.PUBLIC,policy.policyVersion());
        var viewer = ViewerAccess.anonymous(school,policy.policyVersion());
        assertThat(new AccessPolicyEngine().decide(AccessPolicyRequest.userRead(policy,viewer,post)).allowed()).isEqualTo(readable);
        var actor = ActiveTenant.of(school,account);
        assertThatThrownBy(() -> SecondhandCertificationGuard.requireCertifiedBuyer(
                (user,tenant) -> new StudentVerificationSnapshotPort.Snapshot(VerificationStatus.UNVERIFIED,null,false),actor,"购买"))
                .isInstanceOf(V2Exception.class);
        SecondhandCertificationGuard.requireCertifiedBuyer(
                (user,tenant) -> new StudentVerificationSnapshotPort.Snapshot(VerificationStatus.VERIFIED,tenant,false),actor,"购买");
    }
}
