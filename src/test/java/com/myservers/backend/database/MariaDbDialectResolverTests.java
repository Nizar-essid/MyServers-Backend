package com.myservers.backend.database;

import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.jdbc.dialect.spi.DialectResolutionInfo;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MariaDbDialectResolverTests {

    private final MariaDbDialectResolver resolver = new MariaDbDialectResolver();

    @Test
    void mariaDbBehindConnectorJIsRecognizedWithItsRealVersion() {
        DatabaseVersion version = MariaDbDialectResolver.mariaDbVersion("MySQL", "5.5.5-10.4.32-MariaDB");

        assertThat(version.getDatabaseMajorVersion()).isEqualTo(10);
        assertThat(version.getDatabaseMinorVersion()).isEqualTo(4);
        assertThat(version.getDatabaseMicroVersion()).isEqualTo(32);
    }

    @Test
    void distributionSuffixesAndNewerServersAreRecognized() {
        assertThat(MariaDbDialectResolver.mariaDbVersion("MySQL", "10.11.6-MariaDB-1:10.11.6+maria~ubu2204")
                .getDatabaseMinorVersion()).isEqualTo(11);
        assertThat(MariaDbDialectResolver.mariaDbVersion("MariaDB", "11.4.2-MariaDB").getDatabaseMajorVersion())
                .isEqualTo(11);
    }

    @Test
    void otherDatabasesAreLeftToHibernate() {
        assertThat(MariaDbDialectResolver.mariaDbVersion("MySQL", "8.0.36")).isNull();
        assertThat(MariaDbDialectResolver.mariaDbVersion("H2", "2.3.232 (2024-08-11)")).isNull();
        assertThat(MariaDbDialectResolver.mariaDbVersion("PostgreSQL", "16.2-MariaDB")).isNull();
        assertThat(MariaDbDialectResolver.mariaDbVersion(null, null)).isNull();
    }

    @Test
    void resolvesTheMariaDbDialectOnlyForMariaDb() {
        DialectResolutionInfo maria = mock(DialectResolutionInfo.class);
        when(maria.getDatabaseName()).thenReturn("MySQL");
        when(maria.getDatabaseVersion()).thenReturn("5.5.5-10.4.32-MariaDB");
        DialectResolutionInfo mysql = mock(DialectResolutionInfo.class);
        when(mysql.getDatabaseName()).thenReturn("MySQL");
        when(mysql.getDatabaseVersion()).thenReturn("8.4.0");

        Dialect dialect = resolver.resolveDialect(maria);
        assertThat(dialect).isInstanceOf(MariaDbTableSequencesDialect.class);
        assertThat(dialect.getVersion().getDatabaseMajorVersion()).isEqualTo(10);
        // Id counters stay in the *_seq tables the schema has (no CREATE SEQUENCE objects expected).
        assertThat(dialect.getSequenceSupport().supportsSequences()).isFalse();
        // Plain "for update", which MariaDB accepts, not MySQL 8's "for update of <alias>".
        assertThat(dialect.getForUpdateString("u1_0")).doesNotContain(" of ");
        assertThat(resolver.resolveDialect(mysql)).isNull();
    }
}
