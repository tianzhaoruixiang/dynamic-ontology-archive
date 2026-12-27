package com.archive.relation;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.store.HybridStore;
import com.archive.store.Tdb2RelationStore;

import java.util.List;
import java.util.UUID;

public class RelationService {
    private final Tdb2RelationStore store;
    private final ArchiveService archives;
    private final OntologyService ontology;

    public RelationService(Tdb2RelationStore store, ArchiveService archives, OntologyService ontology) {
        this.store = store;
        this.archives = archives;
        this.ontology = ontology;
    }

    public static RelationService open(HybridStore store, ArchiveService archives, OntologyService ontology) {
        if (store == null) {
            throw new IllegalArgumentException("store is required");
        }
        if (archives == null) {
            throw new IllegalArgumentException("archive service is required");
        }
        if (ontology == null) {
            throw new IllegalArgumentException("ontology is required");
        }
        return new RelationService(new Tdb2RelationStore(store.dataset()), archives, ontology);
    }

    public String write(PersonRelation relation) {
        if (relation == null || !isExistingPerson(relation.fromIri()) || !isExistingPerson(relation.toIri())) {
            throw new IllegalArgumentException("relation endpoints must be existing persons");
        }
        if (relation.type() == null || !ontology.analysisCatalog().hasRelationType(relation.type())) {
            throw new IllegalArgumentException("unknown relation type");
        }
        String iri = relation.iri() == null || relation.iri().isBlank()
            ? "https://archive.local/id/relation/" + UUID.randomUUID()
            : relation.iri();
        PersonRelation forward = new PersonRelation(
            iri, relation.fromIri(), relation.toIri(), relation.type(), relation.layer(),
            relation.ownerUserId(), relation.confidence(), relation.sourceBatchId(), false);
        PersonRelation reverse = new PersonRelation(
            iri + "#reverse", relation.toIri(), relation.fromIri(), relation.type(), relation.layer(),
            relation.ownerUserId(), relation.confidence(), relation.sourceBatchId(), true);
        store.replacePair(forward, reverse);
        return iri;
    }

    public void delete(String iri) {
        if (iri == null || iri.isBlank()) {
            return;
        }
        String forwardIri = iri.endsWith("#reverse") ? iri.substring(0, iri.length() - "#reverse".length()) : iri;
        store.deletePair(forwardIri, forwardIri + "#reverse");
    }

    private boolean isExistingPerson(String iri) {
        return archives.hasSubject(iri) && "Person".equals(archives.subjectType(iri));
    }

    public List<PersonRelation> listByPerson(String personIri) {
        return store.listByPerson(personIri);
    }
}
