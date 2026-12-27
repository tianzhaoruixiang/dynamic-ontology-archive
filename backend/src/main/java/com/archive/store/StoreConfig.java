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
            @Value("${archive.tdb2.path:./data/tdb2}") String tdb2Path,
            @Value("${archive.data-dir:./data}") String dataDir) {
        HybridStore store = HybridStore.open(dataSource, Path.of(tdb2Path));
        JsonToHybridMigrator.migrateIfNeeded(store, Path.of(dataDir));
        return store;
    }
}
