package com.archive.store;

import org.apache.jena.query.Dataset;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import javax.sql.DataSource;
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
    private final String fusekiUrl;
    private final boolean closeDataset;

    private HybridStore(DataSource dataSource, Dataset dataset, String fusekiUrl, boolean closeDataset) {
        this.dataSource = dataSource;
        this.jdbc = new JdbcTemplate(dataSource);
        this.dataset = dataset;
        this.fusekiUrl = fusekiUrl;
        this.closeDataset = closeDataset;
    }

    public static HybridStore open(DataSource dataSource, String fusekiUrl) {
        if (dataSource == null) {
            throw new IllegalArgumentException("dataSource is required");
        }
        if (fusekiUrl == null || fusekiUrl.isBlank()) {
            throw new IllegalArgumentException("fuseki url is required");
        }
        applySchema(dataSource);
        Dataset dataset = FusekiDataset.connect(fusekiUrl);
        return new HybridStore(dataSource, dataset, fusekiUrl, true);
    }

    public static void applySchema(DataSource dataSource) {
        try {
            dataSource.getConnection().close();
        } catch (Exception ex) {
            throw new IllegalStateException("PostgreSQL is unavailable: " + ex.getMessage(), ex);
        }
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

    public String fusekiUrl() {
        return fusekiUrl;
    }

    public boolean semanticStoreEmpty() {
        if (dataset instanceof FusekiDataset fuseki) {
            return fuseki.isEmptyStore();
        }
        boolean[] empty = {true};
        dataset.executeRead(() -> empty[0] = dataset.isEmpty());
        return empty[0];
    }

    public void replaceSemanticDataset(Dataset source) {
        Dataset copy = Tdb2ToFusekiMigrator.copyOf(source);
        try {
            if (dataset instanceof FusekiDataset fuseki) {
                fuseki.replaceWith(copy);
                return;
            }
            dataset.executeWrite(() -> {
                List<String> graphs = new java.util.ArrayList<>();
                dataset.listNames().forEachRemaining(graphs::add);
                for (String graph : graphs) {
                    dataset.removeNamedModel(graph);
                }
                dataset.getDefaultModel().removeAll();
                copy.listNames().forEachRemaining(name -> dataset.addNamedModel(name, copy.getNamedModel(name)));
                dataset.getDefaultModel().add(copy.getDefaultModel());
            });
        } finally {
            copy.close();
        }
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
