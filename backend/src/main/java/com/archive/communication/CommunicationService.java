package com.archive.communication;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.store.HybridStore;
import com.archive.store.PostgresCommunicationRepository;

import java.util.List;
import java.util.Set;

public class CommunicationService {
    private static final Set<String> DIRECTIONS = Set.of("inbound", "outbound", "unknown");

    private final PostgresCommunicationRepository repository;
    private final ArchiveService archives;
    private final OntologyService ontology;

    public CommunicationService(
            PostgresCommunicationRepository repository,
            ArchiveService archives,
            OntologyService ontology) {
        this.repository = repository;
        this.archives = archives;
        this.ontology = ontology;
    }

    public static CommunicationService open(HybridStore store, ArchiveService archives, OntologyService ontology) {
        if (store == null) {
            throw new IllegalArgumentException("store is required");
        }
        if (archives == null) {
            throw new IllegalArgumentException("archive service is required");
        }
        if (ontology == null) {
            throw new IllegalArgumentException("ontology is required");
        }
        return new CommunicationService(new PostgresCommunicationRepository(store.jdbc()), archives, ontology);
    }

    public void write(CommunicationEvent event) {
        if (event == null || !isExistingPerson(event.subjectIri()) || !isExistingPerson(event.peerIri())) {
            throw new IllegalArgumentException("communication endpoints must be existing persons");
        }
        if (event.channel() == null || !ontology.analysisCatalog().hasChannel(event.channel())) {
            throw new IllegalArgumentException("unknown communication channel");
        }
        if (event.occurredAt() == null) {
            throw new IllegalArgumentException("occurredAt is required");
        }
        if (event.direction() == null || !DIRECTIONS.contains(event.direction())) {
            throw new IllegalArgumentException("unknown communication direction");
        }
        repository.insert(event);
    }

    public void delete(String id) {
        repository.delete(id);
    }

    public List<CommunicationEvent> listByPerson(String personIri) {
        return repository.listByPerson(personIri);
    }

    private boolean isExistingPerson(String iri) {
        return archives.hasSubject(iri) && "Person".equals(archives.subjectType(iri));
    }
}
