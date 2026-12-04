package com.myservers.backend.migrations;

import org.springframework.test.context.DynamicPropertyRegistry;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * A database on a real MySQL or MariaDB server for the migration tests. Opt-in: the tests run only
 * when {@code MIGRATIONS_DB_URL} names a server they may create databases on, for example
 * <pre>MIGRATIONS_DB_URL=jdbc:mysql://127.0.0.1:3306/ MIGRATIONS_DB_USER=root mvn test -Dtest='*MigrationTests'</pre>
 * Never point it at a production server: each test drops and recreates its own database.
 */
final class MigrationDatabase {

    static final String URL_VARIABLE = "MIGRATIONS_DB_URL";
    private static final String PARAMETERS = "?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";

    private final String name;

    MigrationDatabase(String name) {
        this.name = name;
    }

    private static String server() {
        String url = System.getenv(URL_VARIABLE);
        return url.endsWith("/") ? url : url + "/";
    }

    private static String user() {
        String user = System.getenv("MIGRATIONS_DB_USER");
        return user == null ? "root" : user;
    }

    private static String password() {
        String password = System.getenv("MIGRATIONS_DB_PASSWORD");
        return password == null ? "" : password;
    }

    String url() {
        return server() + name + PARAMETERS;
    }

    Connection connect() throws SQLException {
        return DriverManager.getConnection(url(), user(), password());
    }

    /** Drops the database if it exists and creates it empty. */
    MigrationDatabase recreate() throws SQLException {
        try (Connection connection = DriverManager.getConnection(server() + PARAMETERS, user(), password());
             Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + name);
            statement.execute("CREATE DATABASE " + name + " CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }
        return this;
    }

    /** Runs a classpath SQL script statement by statement (no Flyway history). */
    MigrationDatabase runScript(String resource) throws SQLException, IOException {
        try (InputStream in = MigrationDatabase.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("Missing " + resource);
            }
            run(statements(new String(in.readAllBytes(), StandardCharsets.UTF_8)).toArray(String[]::new));
        }
        return this;
    }

    MigrationDatabase run(String... statements) throws SQLException {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
        }
        return this;
    }

    /** Points the Spring context at this database, with Flyway on and Hibernate validating. */
    void register(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", this::url);
        registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("spring.datasource.username", MigrationDatabase::user);
        registry.add("spring.datasource.password", MigrationDatabase::password);
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        // The production engine is MySQL; a MariaDB test server is read with the same dialect.
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.MySQLDialect");
    }

    private static List<String> statements(String script) {
        StringBuilder sql = new StringBuilder();
        for (String line : script.split("\\R")) {
            if (!line.trim().startsWith("--")) {
                sql.append(line).append('\n');
            }
        }
        List<String> statements = new ArrayList<>();
        for (String statement : sql.toString().split(";\\s*\\n")) {
            if (!statement.isBlank()) {
                statements.add(statement.trim());
            }
        }
        return statements;
    }
}
