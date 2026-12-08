package com.feige.v2.identity.port;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.kernel.id.PublicId;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public interface SchoolPolicyWorkflowRepository {
    enum Operation { SAVE, PUBLISH, SCHEDULE, CANCEL, ROLLBACK }
    enum Setting { INHERIT, ALLOW, DENY }
    record Columns(Setting unverified, Setting verified) { }
    record Proposal(SchoolAccessPolicyMode mode, boolean studentVerificationEnabled, Map<String, Columns> actions) {
        public Proposal { actions = actions == null ? Map.of() : Map.copyOf(actions); }
    }
    record Revision(long version, Proposal proposal, String source, String actor, String reason, Instant at) { }
    record Draft(long version, long baseVersion, Proposal proposal, String status, Instant scheduledAt,
                 String actor, String reason, int attempts, String failureCode, Instant retryAt) {
        public Draft(long version,long baseVersion,Proposal proposal,String status,Instant scheduledAt,String actor,String reason) {
            this(version,baseVersion,proposal,status,scheduledAt,actor,reason,0,null,null);
        }
    }
    record Receipt(long policyVersion, long draftVersion) { }
    record OperationEntry(String operation, String actor, String reason, long policyVersion, long draftVersion,
                          Instant at, Instant scheduledAt, Long rollbackVersion) { }
    record Logged(String digest, Receipt receipt) { }

    long lock(long school);
    Revision revision(long school, long version);
    List<Revision> history(long school, Long before);
    default List<Revision> history(long school) { return history(school,null); }
    Draft draft(long school);
    List<OperationEntry> operations(long school, Long before);
    void saveDraft(long school, Draft draft);
    Logged logged(long school, PublicId actor, Operation operation, String key);
    void log(long school, PublicId actor, String key, String digest, Operation operation, String reason, Instant at,
             Instant scheduledAt, Long rollbackVersion, Receipt receipt);
    void publish(long school, long expectedVersion, Proposal proposal, PublicId actor, String reason, Instant at);
    record Appointment(long school, long draftVersion) {}
    List<Appointment> due(Instant now, long afterSchool);
}
