package org.ib.ibbackend.pharmacy.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;

@Component
@ConditionalOnProperty(value = "app.pharmacy.compliance.enabled", havingValue = "true", matchIfMissing = true)
public class PharmacyComplianceDailyCheckJob {
    private static final Logger log = LoggerFactory.getLogger(PharmacyComplianceDailyCheckJob.class);
    private static final long POSTGRES_ADVISORY_LOCK_KEY = 0x5048434F4D504CL;

    private final JdbcTemplate jdbcTemplate;
    private final PharmacyComplianceSourceCheckService checkService;

    public PharmacyComplianceDailyCheckJob(JdbcTemplate jdbcTemplate,
                                           PharmacyComplianceSourceCheckService checkService) {
        this.jdbcTemplate = jdbcTemplate;
        this.checkService = checkService;
    }

    @Scheduled(cron = "${app.pharmacy.compliance.cron:0 20 3 * * *}",
            zone = "${app.pharmacy.compliance.zone:Asia/Kolkata}")
    public void scheduledCheck() {
        Boolean ran = jdbcTemplate.execute((ConnectionCallback<Boolean>) connection -> {
            if (!tryAcquireLock(connection)) {
                return false;
            }
            try {
                checkService.checkAll(Instant.now());
                return true;
            } finally {
                releaseLock(connection);
            }
        });
        if (!Boolean.TRUE.equals(ran)) {
            log.debug("Government compliance check skipped because another application instance owns the lock");
        }
    }

    private boolean tryAcquireLock(java.sql.Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
            statement.setLong(1, POSTGRES_ADVISORY_LOCK_KEY);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    private void releaseLock(java.sql.Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT pg_advisory_unlock(?)")) {
            statement.setLong(1, POSTGRES_ADVISORY_LOCK_KEY);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next() || !result.getBoolean(1)) {
                    throw new SQLException("Government compliance check lock was not released");
                }
            }
        }
    }
}
