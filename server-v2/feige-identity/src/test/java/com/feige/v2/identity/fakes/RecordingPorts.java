package com.feige.v2.identity.fakes;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.DomainEventPublisher;
import com.feige.v2.identity.port.VerificationEvidencePort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/** 观察型端口替身：审计、事件、证据签名都留痕，测试据此断言"该发的一定发了、该拒的一定留了档"。 */
public final class RecordingPorts {

    private RecordingPorts() {
    }

    public static final class Audits implements AuditTrailPort, Snapshotable {

        private final List<Fact> facts = new ArrayList<>();

        @Override
        public void record(Fact fact) {
            facts.add(fact);
        }

        public List<Fact> facts() {
            return List.copyOf(facts);
        }

        public List<Fact> withAction(String action) {
            return facts.stream().filter(f -> f.action().equals(action)).toList();
        }

        public List<Fact> denied() {
            return facts.stream().filter(f -> f.outcome() == Outcome.DENIED).toList();
        }

        public boolean anyDeniedContaining(String needle) {
            return denied().stream().anyMatch(f -> String.valueOf(f).contains(needle));
        }

        /** 把所有审计行拼起来，用于断言"敏感值没有出现在审计里"。 */
        public String dump() {
            StringBuilder builder = new StringBuilder();
            for (Fact fact : facts) {
                builder.append(fact).append('\n');
            }
            return builder.toString();
        }

        @Override
        public Object snapshotState() {
            return List.copyOf(facts);
        }

        @Override
        @SuppressWarnings("unchecked")
        public void restoreState(Object state) {
            facts.clear();
            facts.addAll((List<Fact>) state);
        }
    }

    public static final class Events implements DomainEventPublisher {

        private final List<DomainEventEnvelope<?>> published = new ArrayList<>();

        @Override
        public void publish(DomainEventEnvelope<?> event) {
            published.add(event);
        }

        public List<DomainEventEnvelope<?>> all() {
            return List.copyOf(published);
        }

        public List<DomainEventEnvelope<?>> ofKind(EventKind kind) {
            return published.stream()
                    .filter(e -> e.eventType().equals(kind.eventType()) && e.eventVersion() == kind.eventVersion())
                    .toList();
        }

        public int countOf(EventKind kind) {
            return ofKind(kind).size();
        }

        @SuppressWarnings("unchecked")
        public <T> DomainEventEnvelope<T> lastOf(EventKind kind) {
            List<DomainEventEnvelope<?>> matches = ofKind(kind);
            if (matches.isEmpty()) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("尚未发布事件 " + kind.eventType());
            }
            return (DomainEventEnvelope<T>) matches.get(matches.size() - 1);
        }

        public String dump() {
            StringBuilder builder = new StringBuilder();
            for (DomainEventEnvelope<?> event : published) {
                builder.append(event.eventType()).append('@').append(event.eventVersion())
                        .append(' ').append(event.payload()).append('\n');
            }
            return builder.toString();
        }
    }

    public static final class Evidences implements VerificationEvidencePort {

        private final Map<String, String> sealed = new LinkedHashMap<>();
        private final Map<String, Instant> purged = new LinkedHashMap<>();
        private final List<String> signed = new ArrayList<>();
        private final List<String> written = new ArrayList<>();
        private final Map<String, byte[]> bytes = new LinkedHashMap<>();
        private int staged;

        @Override public FrozenEvidence freeze(String staging, String destination, Instant now) {
            byte[] image = bytes.get(staging);
            if (image == null) throw ErrorCode.CONFLICT.of("材料尚未上传");
            byte[] existing = bytes.putIfAbsent(destination, image.clone());
            if (existing != null && !java.util.Arrays.equals(existing, image)) throw ErrorCode.CONFLICT.of("材料已经冻结");
            sealed.put(destination, "frozen");
            return new FrozenEvidence(image.length, "image/png", java.util.HexFormat.of().formatHex(image), now);
        }
        @Override public void purge(String key) {
            bytes.remove(key);
            sealed.remove(key);
        }

        @Override
        public StagedEvidence stage(PublicId actorId, long schoolId, com.feige.v2.identity.domain.VerificationType type,
                                    Instant now, Duration uploadWindow) {
            staged++;
            String ref = "ev-" + staged + '-' + schoolId + '-' + type.name() + '-' + actorId.value();
            return new StagedEvidence(ref, "https://upload.test/" + ref + "?sig=staged-" + staged,
                    now.plus(uploadWindow));
        }

        @Override
        public SignedEvidenceUrl reissueUpload(String evidenceRef, PublicId actorId, Instant now,
                                               Duration uploadWindow) {
            if (purged.containsKey(evidenceRef)) {
                throw ErrorCode.ACCESS_DENIED.of("材料已排程清除，拒绝重签上传 URL");
            }
            return new SignedEvidenceUrl(evidenceRef, "https://upload.test/" + evidenceRef + "?sig=reissued",
                    now.plus(uploadWindow));
        }

        @Override
        public SignedEvidenceUrl signForRead(String evidenceRef, Instant now, Duration ttl) {
            if (!sealed.containsKey(evidenceRef)) {
                throw ErrorCode.ACCESS_DENIED.of("未封存的材料不得签发读取 URL");
            }
            signed.add(evidenceRef);
            return new SignedEvidenceUrl(evidenceRef, "https://read.test/" + evidenceRef + "?sig=" + signed.size(),
                    now.plus(ttl));
        }

        @Override
        public void putBytes(String evidenceRef, byte[] payload) {
            if (purged.containsKey(evidenceRef)) {
                throw ErrorCode.ACCESS_DENIED.of("材料已排程清除，拒绝写入");
            }
            if (payload == null || payload.length == 0) {
                throw ErrorCode.VALIDATION_FAILED.of("材料内容为空");
            }
            written.add(evidenceRef);
            bytes.put(evidenceRef, payload.clone());
        }

        public List<String> writtenRefs() {
            return List.copyOf(written);
        }

        public int stagedCount() {
            return staged;
        }

        public List<String> sealedRefs() {
            return List.copyOf(sealed.keySet());
        }

        public List<String> signedRefs() {
            return List.copyOf(signed);
        }

        public Map<String, Instant> purgeSchedule() {
            return Map.copyOf(purged);
        }
    }
}
