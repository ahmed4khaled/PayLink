package com.paylink.paylink.fees.infrastructure.jpa;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Serializes fee-rule configuration for one service, including its first rule. */
@Repository
public class FeeConfigurationLock {
    private static final String LOCK_SQL =
            "SELECT pg_advisory_xact_lock(hashtextextended(CAST(? AS text), 0))";

    private final JdbcTemplate jdbc;

    public FeeConfigurationLock(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockService(UUID serviceId) {
        jdbc.execute((ConnectionCallback<Void>) connection -> lock(connection, serviceId));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockBiller(UUID billerId) {
        jdbc.execute((ConnectionCallback<Void>) connection -> lock(connection, billerId));
    }

    private static Void lock(Connection connection, UUID serviceId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(LOCK_SQL)) {
            statement.setString(1, serviceId.toString());
            try (ResultSet result = statement.executeQuery()) {
                result.next();
            }
        }
        return null;
    }
}
