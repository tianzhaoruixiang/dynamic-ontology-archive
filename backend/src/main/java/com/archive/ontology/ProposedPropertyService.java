package com.archive.ontology;

import com.archive.archive.ArchiveService;
import com.archive.platform.CurrentUser;
import com.archive.store.HybridStore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class ProposedPropertyService {
    private static final Logger log = LoggerFactory.getLogger(ProposedPropertyService.class);

    private final OntologyService ontologyService;
    private final ArchiveService archiveService;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, OntologyProposal> proposals = new ConcurrentHashMap<>();
    private final Map<String, PendingFact> pendingFacts = new ConcurrentHashMap<>();

    public ProposedPropertyService(OntologyService ontologyService, ArchiveService archiveService, HybridStore store) {
        this.ontologyService = ontologyService;
        this.archiveService = archiveService;
        this.jdbc = store == null ? null : store.jdbc();
        load();
    }

    public static ProposedPropertyService open(
            OntologyService ontologyService, ArchiveService archiveService, HybridStore store) {
        return new ProposedPropertyService(ontologyService, archiveService, store);
    }

    public synchronized OntologyProposal acceptProposal(
            String name,
            String label,
            String type,
            String valueType,
            boolean multiValued,
            String evidence) {
        if (type == null || (!"Person".equals(type) && !"Organization".equals(type))) {
            throw new IllegalArgumentException("proposal type must be Person or Organization");
        }
        if (valueType == null || valueType.isBlank()) {
            throw new IllegalArgumentException("proposal valueType is required");
        }
        String synonym = ontologyService.resolvePublishedSynonym(name, label);
        if (synonym != null) {
            OntologyProposal mapped = new OntologyProposal(
                synonym, type, name, label == null ? synonym : label, valueType, multiValued,
                "mapped", evidence, null);
            return mapped;
        }
        String iri = normalizeProposalIri(name);
        if (publishedRecordIri(type, iri) != null) {
            // 调用方据此转入人工复核；若照常受理，会留下永远无法转正的字符串待发布事实。
            throw new IllegalArgumentException("proposal conflicts with published record property: " + iri);
        }
        OntologyProposal existing = proposals.get(iri);
        if (existing != null && !"rejected".equals(existing.status()) && !"void".equals(existing.status())) {
            return existing;
        }
        ontologyService.ensureDraftProperty(type, iri, label == null || label.isBlank() ? name : label, valueType, multiValued);
        OntologyProposal proposal = new OntologyProposal(
            iri, type, name, label == null || label.isBlank() ? name : label, valueType, multiValued,
            "draft", evidence, null);
        proposals.put(iri, proposal);
        persistProposal(proposal);
        return proposal;
    }

    public synchronized PendingFact storePendingFact(
            String subjectIri,
            String propertyIri,
            Object value,
            double confidence,
            String evidence,
            String layer,
            Long ownerUserId,
            String sourceBatchId) {
        PendingFact fact = new PendingFact(
            UUID.randomUUID().toString(),
            subjectIri,
            propertyIri,
            value,
            confidence,
            evidence,
            layer,
            ownerUserId,
            sourceBatchId,
            "pending");
        pendingFacts.put(fact.id(), fact);
        persistPending(fact);
        return fact;
    }

    public synchronized List<OntologyProposal> listProposals() {
        return List.copyOf(proposals.values());
    }

    public synchronized List<PendingFact> listPendingFacts() {
        List<PendingFact> pending = new ArrayList<>();
        for (PendingFact fact : pendingFacts.values()) {
            if ("pending".equals(fact.status())) {
                pending.add(fact);
            }
        }
        return List.copyOf(pending);
    }

    public synchronized OntologyProposal rejectProposal(String iri, String reason) {
        OntologyProposal proposal = proposals.get(iri);
        if (proposal == null) {
            throw new IllegalArgumentException("proposal not found: " + iri);
        }
        OntologyProposal rejected = new OntologyProposal(
            proposal.iri(), proposal.subjectType(), proposal.proposedName(), proposal.label(),
            proposal.valueType(), proposal.multiValued(), "rejected", proposal.evidence(),
            reason == null || reason.isBlank() ? "rejected" : reason);
        proposals.put(iri, rejected);
        persistProposal(rejected);
        if (!ontologyService.isPublishedProperty(proposal.subjectType(), iri)) {
            try {
                ontologyService.deprecateProperty(iri);
            } catch (RuntimeException ignored) {
                // Draft-only proposals may not be published yet; deprecation is best-effort.
            }
        }
        for (PendingFact fact : List.copyOf(pendingFacts.values())) {
            if (iri.equals(fact.propertyIri()) && "pending".equals(fact.status())) {
                PendingFact voided = withStatus(fact, "void");
                pendingFacts.put(fact.id(), voided);
                persistPending(voided);
            }
        }
        return rejected;
    }

    public synchronized int promotePublishedFacts() {
        int promoted = 0;
        for (PendingFact fact : List.copyOf(pendingFacts.values())) {
            if (!"pending".equals(fact.status())) {
                continue;
            }
            String type;
            try {
                type = archiveService.subjectType(fact.subjectIri());
            } catch (RuntimeException ex) {
                continue;
            }
            if (!ontologyService.isPublishedProperty(type, fact.propertyIri())) {
                continue;
            }
            if (fact.value() == null) {
                log.warn("待发布事实没有值，保留为 pending：id={}，property={}", fact.id(), fact.propertyIri());
                continue;
            }
            CurrentUser writer = writerFor(fact);
            Map<String, Object> values = Map.of(fact.propertyIri(), fact.value());
            try {
                archiveService.ingestExisting(fact.subjectIri(), values, fact.layer(), writer);
            } catch (IllegalArgumentException ex) {
                log.warn("待发布事实未通过校验，保留为 pending：id={}，property={}，原因={}",
                    fact.id(), fact.propertyIri(), ex.getMessage());
                continue;
            }
            PendingFact done = withStatus(fact, "promoted");
            pendingFacts.put(fact.id(), done);
            persistPending(done);
            OntologyProposal proposal = proposals.get(fact.propertyIri());
            if (proposal != null && "draft".equals(proposal.status())) {
                OntologyProposal published = new OntologyProposal(
                    proposal.iri(), proposal.subjectType(), proposal.proposedName(), proposal.label(),
                    proposal.valueType(), proposal.multiValued(), "published", proposal.evidence(), null);
                proposals.put(proposal.iri(), published);
                persistProposal(published);
            }
            promoted++;
        }
        return promoted;
    }

    public boolean valueTypeValid(String valueType, Object value) {
        if (value == null || valueType == null) {
            return false;
        }
        if (value instanceof List<?> list) {
            if (list.isEmpty()) {
                return false;
            }
            for (Object item : list) {
                if (!valueTypeValid(valueType, item)) {
                    return false;
                }
            }
            return true;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return false;
        }
        return switch (valueType) {
            case "number" -> text.matches("-?\\d+(\\.\\d+)?");
            case "boolean" -> "true".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text);
            case "date" -> text.matches("\\d{4}-\\d{2}-\\d{2}.*");
            case "url" -> text.startsWith("http://") || text.startsWith("https://");
            case "object" -> text.startsWith("https://archive.local/id/");
            case "string" -> true;
            default -> false;
        };
    }

    /** 名称规范化后与该类型下已发布的 record 属性同名时返回其 IRI，否则返回 null。 */
    public String publishedRecordIri(String type, String name) {
        String iri;
        try {
            iri = normalizeProposalIri(name);
        } catch (IllegalArgumentException ex) {
            return null;
        }
        return ontologyService.uiSchema(type).properties().stream()
            .anyMatch(property -> iri.equals(property.iri()) && "record".equals(property.valueType())) ? iri : null;
    }

    private CurrentUser writerFor(PendingFact fact) {
        long userId = fact.ownerUserId() == null ? 1L : fact.ownerUserId();
        return new CurrentUser(userId, "promote", "promote", 0, List.of("ADMIN"), java.util.Set.of("*"));
    }

    private static PendingFact withStatus(PendingFact fact, String status) {
        return new PendingFact(
            fact.id(), fact.subjectIri(), fact.propertyIri(), fact.value(), fact.confidence(),
            fact.evidence(), fact.layer(), fact.ownerUserId(), fact.sourceBatchId(), status);
    }

    static String normalizeProposalIri(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("proposal name is required");
        }
        String trimmed = name.trim();
        if (trimmed.startsWith(OntologyService.ARCHIVE_NS)) {
            return trimmed;
        }
        String local = trimmed;
        int hash = local.lastIndexOf('#');
        int slash = local.lastIndexOf('/');
        int idx = Math.max(hash, slash);
        if (idx >= 0) {
            local = local.substring(idx + 1);
        }
        local = local.replaceAll("[^A-Za-z0-9]", "");
        if (local.isBlank()) {
            throw new IllegalArgumentException("proposal name is invalid: " + name);
        }
        return OntologyService.ARCHIVE_NS + local.substring(0, 1).toLowerCase(Locale.ROOT) + local.substring(1);
    }

    private void load() {
        if (jdbc == null) {
            return;
        }
        jdbc.query("SELECT iri, subject_type, proposed_name, label, value_type, multi_valued, status, evidence, reject_reason FROM archive_ontology_proposal",
            rs -> {
                OntologyProposal proposal = new OntologyProposal(
                    rs.getString("iri"),
                    rs.getString("subject_type"),
                    rs.getString("proposed_name"),
                    rs.getString("label"),
                    rs.getString("value_type"),
                    rs.getBoolean("multi_valued"),
                    rs.getString("status"),
                    rs.getString("evidence"),
                    rs.getString("reject_reason"));
                proposals.put(proposal.iri(), proposal);
            });
        jdbc.query("SELECT id, subject_iri, property_iri, value_json, confidence, evidence, layer, owner_user_id, source_batch_id, status FROM archive_pending_fact",
            rs -> {
                PendingFact fact = new PendingFact(
                    rs.getString("id"),
                    rs.getString("subject_iri"),
                    rs.getString("property_iri"),
                    readValue(rs.getString("value_json")),
                    rs.getDouble("confidence"),
                    rs.getString("evidence"),
                    rs.getString("layer"),
                    rs.getObject("owner_user_id") == null ? null : rs.getLong("owner_user_id"),
                    rs.getString("source_batch_id"),
                    rs.getString("status"));
                pendingFacts.put(fact.id(), fact);
            });
        restoreDraftProperties();
    }

    public synchronized OntologyProposal updateProposal(String iri, String label, String valueType) {
        OntologyProposal proposal = proposals.get(iri);
        if (proposal == null) {
            throw new IllegalArgumentException("proposal not found: " + iri);
        }
        if (!"draft".equals(proposal.status())) {
            throw new IllegalArgumentException("only draft proposals can be updated");
        }
        String nextLabel = label == null || label.isBlank() ? proposal.label() : label.trim();
        String nextValueType = valueType == null || valueType.isBlank() ? proposal.valueType() : valueType.trim();
        ontologyService.ensureDraftProperty(
            proposal.subjectType(), iri, nextLabel, nextValueType, proposal.multiValued());
        ontologyService.updateDraftProperty(iri, Map.of("label", nextLabel, "valueType", nextValueType));
        OntologyProposal updated = new OntologyProposal(
            proposal.iri(), proposal.subjectType(), proposal.proposedName(), nextLabel, nextValueType,
            proposal.multiValued(), proposal.status(), proposal.evidence(), proposal.rejectReason());
        proposals.put(iri, updated);
        persistProposal(updated);
        return updated;
    }

    public synchronized void restoreDraftProperties() {
        for (OntologyProposal proposal : proposals.values()) {
            if (!"draft".equals(proposal.status())) {
                continue;
            }
            try {
                ontologyService.ensureDraftProperty(
                    proposal.subjectType(), proposal.iri(), proposal.label(),
                    proposal.valueType(), proposal.multiValued());
            } catch (RuntimeException ignored) {
                // Keep the proposal record even if the current draft cannot accept it.
            }
        }
    }

    private void persistProposal(OntologyProposal proposal) {
        if (jdbc == null) {
            return;
        }
        jdbc.update("DELETE FROM archive_ontology_proposal WHERE iri = ?", proposal.iri());
        jdbc.update(
            "INSERT INTO archive_ontology_proposal(iri, subject_type, proposed_name, label, value_type, multi_valued, status, evidence, reject_reason) VALUES (?,?,?,?,?,?,?,?,?)",
            proposal.iri(), proposal.subjectType(), proposal.proposedName(), proposal.label(),
            proposal.valueType(), proposal.multiValued(), proposal.status(), proposal.evidence(), proposal.rejectReason());
    }

    private void persistPending(PendingFact fact) {
        if (jdbc == null) {
            return;
        }
        jdbc.update("DELETE FROM archive_pending_fact WHERE id = ?", fact.id());
        jdbc.update(
            "INSERT INTO archive_pending_fact(id, subject_iri, property_iri, value_json, confidence, evidence, layer, owner_user_id, source_batch_id, status) VALUES (?,?,?,?,?,?,?,?,?,?)",
            fact.id(), fact.subjectIri(), fact.propertyIri(), writeValue(fact.value()), fact.confidence(),
            fact.evidence(), fact.layer(), fact.ownerUserId(), fact.sourceBatchId(), fact.status());
    }

    private String writeValue(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("failed to serialize pending fact", ex);
        }
    }

    private Object readValue(String json) {
        try {
            return mapper.readValue(json, Object.class);
        } catch (Exception ex) {
            return json;
        }
    }
}
