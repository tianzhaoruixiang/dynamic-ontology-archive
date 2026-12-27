package com.archive.ontology;

import com.archive.platform.CurrentUser;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProposedPropertyServiceTest {

    private static final String WORK_EXPERIENCE = OntologyService.ARCHIVE_NS + "workExperience";
    private final CurrentUser writer = new CurrentUser(
        2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write"));

    private com.archive.store.HybridServices hybrid;

    @org.junit.jupiter.api.BeforeEach
    void openHybridStore() {
        hybrid = com.archive.store.HybridServices.open();
    }

    @org.junit.jupiter.api.AfterEach
    void closeHybridStore() {
        if (hybrid != null) {
            hybrid.close();
        }
    }

    @Test
    void synonymProposalMapsToSchemaOrg() {
        ProposedPropertyService service = ProposedPropertyService.open(hybrid.ontology, hybrid.archives, hybrid.store);
        OntologyProposal proposal = service.acceptProposal("email", "邮箱", "Person", "string", true, "mail");
        assertEquals("mapped", proposal.status());
        assertEquals("https://schema.org/email", proposal.iri());
        assertTrue(hybrid.ontology.uiSchema("Person").properties().stream()
            .noneMatch(property -> property.iri().equals("https://archive.local/ontology/archive#email")));
    }

    @Test
    void duplicateProposalReusesDraftIri() {
        ProposedPropertyService service = ProposedPropertyService.open(hybrid.ontology, hybrid.archives, hybrid.store);
        OntologyProposal first = service.acceptProposal("riskLevel", "风险等级", "Person", "string", false, "a");
        OntologyProposal second = service.acceptProposal("riskLevel", "风险等级", "Person", "string", false, "b");
        assertEquals(first.iri(), second.iri());
        assertEquals(1, service.listProposals().size());
        assertTrue(hybrid.ontology.uiSchema("Person").properties().stream()
            .noneMatch(property -> property.iri().endsWith("riskLevel")));
    }

    @Test
    void adminCanUpdateDraftProposalLabel() {
        ProposedPropertyService service = ProposedPropertyService.open(hybrid.ontology, hybrid.archives, hybrid.store);
        OntologyProposal proposal = service.acceptProposal("riskLevel", "风险等级", "Person", "string", false, "a");
        OntologyProposal updated = service.updateProposal(proposal.iri(), "风险级别", "string");
        assertEquals("风险级别", updated.label());
        hybrid.ontology.publish();
        assertTrue(hybrid.ontology.uiSchema("Person").properties().stream()
            .anyMatch(property -> property.iri().equals(proposal.iri()) && "风险级别".equals(property.label())));
    }

    @Test
    void proposalNamedLikePublishedRecordPropertyIsRejected() {
        ProposedPropertyService service = ProposedPropertyService.open(hybrid.ontology, hybrid.archives, hybrid.store);
        for (String name : List.of("workExperience", "WorkExperience", WORK_EXPERIENCE)) {
            assertThrows(IllegalArgumentException.class,
                () -> service.acceptProposal(name, "工作经历", "Person", "string", true, "履历"), name);
        }
        assertTrue(service.listProposals().isEmpty());
    }

    @Test
    void invalidPendingFactStaysPendingAndDoesNotBlockOthers() {
        ProposedPropertyService service = ProposedPropertyService.open(hybrid.ontology, hybrid.archives, hybrid.store);
        String person = hybrid.archives.create("Person", Map.of("https://schema.org/name", "赵六"), writer);
        String risk = service.acceptProposal("riskLevel", "风险等级", "Person", "string", false, "a").iri();
        String source = service.acceptProposal("sourceChannel", "来源渠道", "Person", "string", false, "b").iri();
        service.storePendingFact(person, risk, "高", 0.9, null, "public", null, "batch");
        PendingFact invalid = service.storePendingFact(
            person, WORK_EXPERIENCE, "某公司工程师", 0.9, null, "public", null, "batch");
        service.storePendingFact(person, source, "走访", 0.9, null, "public", null, "batch");
        hybrid.ontology.publish();

        assertEquals(2, service.promotePublishedFacts());

        assertEquals(List.of(invalid), service.listPendingFacts());
        Map<String, Object> values = hybrid.archives.getVisible(person, writer).publicValues();
        assertEquals("高", values.get(risk));
        assertEquals("走访", values.get(source));
        assertFalse(values.containsKey(WORK_EXPERIENCE));
        ProposedPropertyService reopened = ProposedPropertyService.open(hybrid.ontology, hybrid.archives, hybrid.store);
        assertEquals(List.of(invalid), reopened.listPendingFacts());
    }

    @Test
    void pendingFactWithoutValueStaysPendingAndDoesNotBlockOthers() {
        ProposedPropertyService service = ProposedPropertyService.open(hybrid.ontology, hybrid.archives, hybrid.store);
        String person = hybrid.archives.create("Person", Map.of("https://schema.org/name", "赵六"), writer);
        String risk = service.acceptProposal("riskLevel", "风险等级", "Person", "string", false, "a").iri();
        String source = service.acceptProposal("sourceChannel", "来源渠道", "Person", "string", false, "b").iri();
        service.storePendingFact(person, risk, "高", 0.9, null, "public", null, "batch");
        PendingFact empty = service.storePendingFact(person, source, null, 0.9, null, "public", null, "batch");
        hybrid.ontology.publish();

        assertEquals(1, service.promotePublishedFacts());

        assertEquals(List.of(empty), service.listPendingFacts());
        Map<String, Object> values = hybrid.archives.getVisible(person, writer).publicValues();
        assertEquals("高", values.get(risk));
        assertFalse(values.containsKey(source));
    }

    @Test
    void storageFailureWhilePromotingIsNotSwallowed() {
        ProposedPropertyService service = ProposedPropertyService.open(hybrid.ontology, hybrid.archives, hybrid.store);
        String person = hybrid.archives.create("Person", Map.of("https://schema.org/name", "赵六"), writer);
        String risk = service.acceptProposal("riskLevel", "风险等级", "Person", "string", false, "a").iri();
        PendingFact fact = service.storePendingFact(person, risk, "高", 0.9, null, "public", null, "batch");
        hybrid.ontology.publish();

        hybrid.store.jdbc().execute("ALTER TABLE archive_subject RENAME TO archive_subject_broken");
        try {
            assertThrows(DataAccessException.class, service::promotePublishedFacts);
        } finally {
            hybrid.store.jdbc().execute("ALTER TABLE archive_subject_broken RENAME TO archive_subject");
        }
        assertEquals(List.of(fact), service.listPendingFacts());
    }
}
