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

    /** 批量写入尚不存在的关系，一次提交。 */
    public void writeMissing(List<PersonRelation> relations) {
        if (relations == null || relations.isEmpty()) {
            return;
        }
        java.util.Set<String> endpoints = new java.util.LinkedHashSet<>();
        for (PersonRelation relation : relations) {
            if (!isExistingPerson(relation.fromIri()) || !isExistingPerson(relation.toIri())) {
                throw new IllegalArgumentException("relation endpoints must be existing persons");
            }
            if (relation.type() == null || !ontology.analysisCatalog().hasRelationType(relation.type())) {
                throw new IllegalArgumentException("unknown relation type");
            }
            endpoints.add(relation.fromIri());
            endpoints.add(relation.toIri());
        }
        java.util.Set<String> known = new java.util.HashSet<>();
        store.listByPersons(endpoints).values().forEach(list -> list.forEach(item -> known.add(key(item))));
        List<PersonRelation> pending = new java.util.ArrayList<>();
        for (PersonRelation relation : relations) {
            if (known.contains(key(relation))) {
                continue;
            }
            String iri = "https://archive.local/id/relation/" + UUID.randomUUID();
            PersonRelation forward = new PersonRelation(
                iri, relation.fromIri(), relation.toIri(), relation.type(), relation.layer(),
                relation.ownerUserId(), relation.confidence(), relation.sourceBatchId(), false);
            PersonRelation reverse = new PersonRelation(
                iri + "#reverse", relation.toIri(), relation.fromIri(), relation.type(), relation.layer(),
                relation.ownerUserId(), relation.confidence(), relation.sourceBatchId(), true);
            known.add(key(forward));
            known.add(key(reverse));
            pending.add(forward);
            pending.add(reverse);
        }
        store.addPairs(pending);
    }

    private static String key(PersonRelation relation) {
        return relation.fromIri() + "\0" + relation.toIri() + "\0" + relation.type() + "\0"
            + relation.layer() + "\0" + relation.ownerUserId();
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
