package com.archive.store;

import org.apache.jena.query.Dataset;
import org.apache.jena.tdb2.TDB2Factory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class HybridStore implements AutoCloseable {
    private static final List<String> BUSINESS_TABLES = List.of(
        "archive_alignment_key",
        "archive_private_owner",
        "archive_tag_grant",
        "archive_tag_assignment",
        "archive_tag_suppression",
        "archive_extract_task",
        "archive_extract_item",
        "archive_extract_review",
        "archive_source_document",
        "archive_extract_batch",
        "archive_export_job",
        "archive_tagging_run",
        "archive_audit",
        "archive_tag",
        "archive_communication_event",
        "archive_subject",
        "archive_ontology_proposal",
        "archive_pending_fact",
        "archive_schema_migration"
    );

    private final DataSource dataSource;
    private final JdbcTemplate jdbc;
    private final Dataset dataset;
    private final Path tdb2Path;
    private final boolean closeDataset;

    private HybridStore(DataSource dataSource, Dataset dataset, Path tdb2Path, boolean closeDataset) {
        this.dataSource = dataSource;
        this.jdbc = new JdbcTemplate(dataSource);
        this.dataset = dataset;
        this.tdb2Path = tdb2Path;
        this.closeDataset = closeDataset;
    }

    public static HybridStore open(DataSource dataSource, Path tdb2Path) {
        if (dataSource == null) {
            throw new IllegalArgumentException("dataSource is required");
        }
        if (tdb2Path == null) {
            throw new IllegalArgumentException("tdb2 path is required");
        }
        try {
            Files.createDirectories(tdb2Path);
        } catch (IOException ex) {
            throw new IllegalStateException("failed to create tdb2 directory: " + ex.getMessage(), ex);
        }
        applySchema(dataSource);
        Dataset dataset = TDB2Factory.connectDataset(tdb2Path.toString());
        return new HybridStore(dataSource, dataset, tdb2Path, true);
    }

    public static void applySchema(DataSource dataSource) {
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator();
        populator.addScript(new ClassPathResource("db/schema.sql"));
        populator.setContinueOnError(false);
        populator.execute(dataSource);
    }

    public DataSource dataSource() {
        return dataSource;
    }

    public JdbcTemplate jdbc() {
        return jdbc;
    }

    public Dataset dataset() {
        return dataset;
    }

    public Path tdb2Path() {
        return tdb2Path;
    }

    public void clearBusinessData() {
        jdbc.execute("TRUNCATE TABLE " + String.join(", ", BUSINESS_TABLES) + " CASCADE");
        dataset.executeWrite(() -> {
            List<String> graphs = new java.util.ArrayList<>();
            dataset.listNames().forEachRemaining(graphs::add);
            for (String graph : graphs) {
                dataset.removeNamedModel(graph);
            }
            dataset.getDefaultModel().removeAll();
        });
    }

    @Override
    public void close() {
        if (closeDataset) {
            dataset.close();
        }
    }
}
