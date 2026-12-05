package com.myservers.backend.database;

import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.dialect.sequence.NoSequenceSupport;
import org.hibernate.dialect.sequence.SequenceSupport;

/**
 * The MariaDB dialect, with the id counters the schema has always had.
 * <p>
 * The schema keeps sequence-style id counters in plain {@code *_seq} tables (that is how Hibernate
 * stores them on MySQL, and how the database was created). The stock MariaDB dialect would instead
 * look for real {@code CREATE SEQUENCE} objects and refuse to start. Without sequence support Hibernate
 * goes on using the tables, so the same schema serves MySQL and MariaDB.
 */
public class MariaDbTableSequencesDialect extends MariaDBDialect {

    public MariaDbTableSequencesDialect(DatabaseVersion version) {
        super(version);
    }

    @Override
    public SequenceSupport getSequenceSupport() {
        return NoSequenceSupport.INSTANCE;
    }

    @Override
    public String getQuerySequencesString() {
        return null;
    }
}
