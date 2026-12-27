package com.archive.store;

import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class HybridStoreFixture {
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16")
        .withDatabaseName("archive")
        .withUsername("archive")
        .withPassword("archive");

    static {
        POSTGRES.start();
    }

    private HybridStoreFixture() {
    }

    public static DataSource dataSource() {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setURL(POSTGRES.getJdbcUrl());
        dataSource.setUser(POSTGRES.getUsername());
        dataSource.setPassword(POSTGRES.getPassword());
        return dataSource;
    }

    public static String jdbcUrl() {
        return POSTGRES.getJdbcUrl();
    }

    public static String username() {
        return POSTGRES.getUsername();
    }

    public static String password() {
        return POSTGRES.getPassword();
    }

    public static HybridStore openTempStore() {
        try {
            Path dir = Files.createTempDirectory("archive-tdb2");
            HybridStore store = HybridStore.open(dataSource(), dir);
            store.clearBusinessData();
            return store;
        } catch (IOException ex) {
            throw new IllegalStateException("failed to create temp tdb2 directory", ex);
        }
    }
}
