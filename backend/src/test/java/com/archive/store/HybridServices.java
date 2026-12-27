package com.archive.store;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.search.SearchService;
import com.archive.tag.TagService;

public final class HybridServices implements AutoCloseable {
    public final HybridStore store;
    public final OntologyService ontology;
    public final ArchiveService archives;
    public final TagService tags;
    public final SearchService search;

    private HybridServices(
            HybridStore store,
            OntologyService ontology,
            ArchiveService archives,
            TagService tags,
            SearchService search) {
        this.store = store;
        this.ontology = ontology;
        this.archives = archives;
        this.tags = tags;
        this.search = search;
    }

    public static HybridServices open() {
        HybridStore store = HybridStoreFixture.openTempStore();
        OntologyService ontology = OntologyService.open(store);
        ArchiveService archives = ArchiveService.open(ontology, store);
        TagService tags = TagService.open(archives, store);
        SearchService search = SearchService.open(archives, tags, ontology, store);
        archives.setChangeListener(search::refreshAll);
        tags.setChangeListener(search::refreshAll);
        search.refreshAll();
        return new HybridServices(store, ontology, archives, tags, search);
    }

    public static HybridServices open(HybridStore store) {
        OntologyService ontology = OntologyService.open(store);
        ArchiveService archives = ArchiveService.open(ontology, store);
        TagService tags = TagService.open(archives, store);
        SearchService search = SearchService.open(archives, tags, ontology, store);
        archives.setChangeListener(search::refreshAll);
        tags.setChangeListener(search::refreshAll);
        search.refreshAll();
        return new HybridServices(store, ontology, archives, tags, search);
    }

    @Override
    public void close() {
        store.close();
    }
}
