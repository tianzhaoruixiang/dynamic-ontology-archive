package com.archive.store;

import org.apache.jena.query.Dataset;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.tdb2.TDB2Factory;

import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Tdb2ToFusekiMigrator {
    public static final String MIGRATION_ID = "tdb2-to-fuseki-v1";

    private Tdb2ToFusekiMigrator() {
    }

    public static void migrateIfNeeded(HybridStore store, Path legacyTdb2Path) {
        if (store == null) {
            throw new IllegalArgumentException("store is required");
        }
        if (alreadyMigrated(store)) {
            return;
        }
        if (!looksLikeTdb2(legacyTdb2Path)) {
            return;
        }
        Dataset legacy = null;
        try {
            legacy = TDB2Factory.connectDataset(legacyTdb2Path.toString());
            if (isEmpty(legacy)) {
                markMigrated(store);
                return;
            }
            if (!store.semanticStoreEmpty()) {
                return;
            }
            store.replaceSemanticDataset(legacy);
            markMigrated(store);
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("failed to migrate legacy TDB2 data: " + ex.getMessage(), ex);
        } finally {
            if (legacy != null) {
                legacy.close();
            }
        }
    }

    static boolean looksLikeTdb2(Path path) {
        if (path == null || !Files.isDirectory(path)) {
            return false;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(path)) {
            return stream.iterator().hasNext();
        } catch (Exception ex) {
            throw new IllegalStateException("failed to inspect legacy TDB2 path " + path + ": " + ex.getMessage(), ex);
        }
    }

    private static boolean isEmpty(Dataset dataset) {
        boolean[] empty = {true};
        dataset.executeRead(() -> {
            if (!dataset.getDefaultModel().isEmpty()) {
                empty[0] = false;
                return;
            }
            empty[0] = !dataset.listNames().hasNext();
        });
        return empty[0];
    }

    static Dataset copyOf(Dataset source) {
        Dataset copy = org.apache.jena.query.DatasetFactory.createTxnMem();
        source.executeRead(() -> copy.executeWrite(() -> {
            source.listNames().forEachRemaining(name -> {
                Model model = ModelFactory.createDefaultModel();
                model.add(source.getNamedModel(name));
                copy.addNamedModel(name, model);
            });
            copy.getDefaultModel().add(source.getDefaultModel());
        }));
        return copy;
    }

    private static boolean alreadyMigrated(HybridStore store) {
        Integer count = store.jdbc().queryForObject(
            "SELECT COUNT(*) FROM archive_schema_migration WHERE id = ?", Integer.class, MIGRATION_ID);
        return count != null && count > 0;
    }

    private static void markMigrated(HybridStore store) {
        store.jdbc().update("INSERT INTO archive_schema_migration(id) VALUES (?)", MIGRATION_ID);
    }
}
