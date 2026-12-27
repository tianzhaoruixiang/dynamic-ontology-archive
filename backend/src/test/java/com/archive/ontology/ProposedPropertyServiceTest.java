package com.archive.ontology;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProposedPropertyServiceTest {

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
}
