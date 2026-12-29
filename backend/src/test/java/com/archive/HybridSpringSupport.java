package com.archive;

import com.archive.agent.TaggingJob;
import com.archive.archive.ArchiveService;
import com.archive.export.ExportService;
import com.archive.extract.ExtractService;
import com.archive.ontology.OntologyService;
import com.archive.search.SearchService;
import com.archive.store.HybridStore;
import com.archive.store.HybridStoreFixture;
import com.archive.tag.TagService;
import com.archive.qianxun.FakeDeepSeekServer;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class HybridSpringSupport {
    private static final Path DATA_DIR = createDataDir();
    private static final FakeDeepSeekServer FAKE_LLM = FakeDeepSeekServer.start();

    @Autowired HybridStore hybridStore;
    @Autowired OntologyService ontologyService;
    @Autowired ArchiveService archiveService;
    @Autowired TagService tagService;
    @Autowired SearchService searchService;
    @Autowired ExtractService extractService;
    @Autowired ExportService exportService;
    @Autowired TaggingJob taggingJob;

    @DynamicPropertySource
    static void hybridProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", HybridStoreFixture::jdbcUrl);
        registry.add("spring.datasource.username", HybridStoreFixture::username);
        registry.add("spring.datasource.password", HybridStoreFixture::password);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.sql.init.mode", () -> "always");
        registry.add("spring.autoconfigure.exclude", () -> "");
        registry.add("archive.data-dir", () -> DATA_DIR.toString());
        registry.add("archive.fuseki.url", HybridStoreFixture::fusekiUrl);
        registry.add("archive.tdb2.path", () -> DATA_DIR.resolve("legacy-tdb2").toString());
        registry.add("archive.qianxun.base-url", () -> "local");
        registry.add("archive.llm.base-url", FAKE_LLM::baseUrl);
        registry.add("archive.llm.api-key", () -> "test-key");
        registry.add("archive.llm.model", () -> "deepseek-flash");
        registry.add("archive.llm.timeout-ms", () -> "5000");
        registry.add("archive.llm.max-tokens", () -> "16384");
    }

    @BeforeEach
    void resetHybridState() {
        hybridStore.clearBusinessData();
        ontologyService.resetToDefaultPublished();
        archiveService.reloadFromStore();
        tagService.reloadFromStore();
        extractService.reloadFromStore();
        exportService.reloadFromStore();
        taggingJob.reloadFromStore();
        searchService.refreshAll();
    }

    private static Path createDataDir() {
        try {
            return Files.createTempDirectory("archive-spring-data");
        } catch (IOException ex) {
            throw new IllegalStateException("failed to create spring test data dir", ex);
        }
    }
}
