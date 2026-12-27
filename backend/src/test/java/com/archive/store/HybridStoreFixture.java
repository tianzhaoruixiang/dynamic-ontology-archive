package com.archive.store;

import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import javax.sql.DataSource;
import java.time.Duration;

public final class HybridStoreFixture {
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16")
        .withDatabaseName("archive")
        .withUsername("archive")
        .withPassword("archive");

    private static final GenericContainer<?> FUSEKI = new GenericContainer<>("stain/jena-fuseki")
        .withExposedPorts(3030)
        .withEnv("ADMIN_PASSWORD", "archive")
        .withEnv("TDB", "2")
        .withEnv("FUSEKI_DATASET_1", "archive")
        .waitingFor(Wait.forHttp("/archive/sparql?query=ASK%20%7B%7D").forPort(3030).forStatusCode(200))
        .withStartupTimeout(Duration.ofMinutes(5));

    static {
        POSTGRES.start();
        FUSEKI.start();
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

    public static String fusekiUrl() {
        return "http://" + FUSEKI.getHost() + ":" + FUSEKI.getMappedPort(3030) + "/archive";
    }

    public static HybridStore openTempStore() {
        HybridStore store = HybridStore.open(dataSource(), fusekiUrl());
        store.clearBusinessData();
        return store;
    }
}
