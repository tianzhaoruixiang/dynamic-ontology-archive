package com.archive.store;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.nio.file.Path;

@Configuration
public class StoreConfig {
    @Bean(destroyMethod = "close")
    public HybridStore hybridStore(
            DataSource dataSource,
            @Value("${archive.fuseki.url:http://127.0.0.1:3030/archive}") String fusekiUrl,
            @Value("${archive.tdb2.path:./data/tdb2}") String legacyTdb2Path,
            @Value("${archive.data-dir:./data}") String dataDir) {
        HybridStore store = HybridStore.open(dataSource, fusekiUrl);
        Tdb2ToFusekiMigrator.migrateIfNeeded(store, Path.of(legacyTdb2Path));
        JsonToHybridMigrator.migrateIfNeeded(store, Path.of(dataDir));
        return store;
    }
}
