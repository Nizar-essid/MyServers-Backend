package com.myservers.backend.database;

import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.jdbc.dialect.spi.DialectResolutionInfo;
import org.hibernate.engine.jdbc.dialect.spi.DialectResolver;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recognizes MariaDB reached through MySQL Connector/J.
 * <p>
 * That driver presents MariaDB as "MySQL" with version 5.5.5 (MariaDB 10 sends "5.5.5-10.4.32-MariaDB"),
 * so Hibernate picks {@code MySQLDialect} and writes SQL only MySQL 8 understands, such as
 * {@code select ... for update of u1_0}. MariaDB rejects it, and every locked read fails: balance
 * changes, purchases, password links and session refreshes. This resolver hands Hibernate the MariaDB
 * dialect with the real version (see {@link MariaDbTableSequencesDialect}); for any other database it
 * returns null and Hibernate's own detection applies. Registered with {@code hibernate.dialect_resolvers}
 * in application.properties.
 */
public class MariaDbDialectResolver implements DialectResolver {

    private static final Pattern MARIADB_VERSION =
            Pattern.compile("(\\d+)\\.(\\d+)\\.(\\d+)-MariaDB", Pattern.CASE_INSENSITIVE);

    @Override
    public Dialect resolveDialect(DialectResolutionInfo info) {
        DatabaseVersion version = mariaDbVersion(info.getDatabaseName(), info.getDatabaseVersion());
        return version == null ? null : new MariaDbTableSequencesDialect(version);
    }

    /** The MariaDB version in the server's version string, or null when the server is not MariaDB. */
    static DatabaseVersion mariaDbVersion(String productName, String productVersion) {
        if (productName == null || productVersion == null) {
            return null;
        }
        String product = productName.toLowerCase(Locale.ROOT);
        if (!product.contains("mysql") && !product.contains("mariadb")) {
            return null;
        }
        Matcher matcher = MARIADB_VERSION.matcher(productVersion);
        if (!matcher.find()) {
            return null;
        }
        return DatabaseVersion.make(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)),
                Integer.parseInt(matcher.group(3)));
    }
}
