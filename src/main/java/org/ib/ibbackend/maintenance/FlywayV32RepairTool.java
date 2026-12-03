package org.ib.ibbackend.maintenance;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.exception.FlywayValidateException;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.autoconfigure.sql.init.SqlInitializationAutoConfiguration;
import org.springframework.boot.autoconfigure.data.jpa.JpaRepositoriesAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class FlywayV32RepairTool {
    private static final String APPLIED_CHECKSUM = "-230000541";
    private static final String RESOLVED_CHECKSUM = "1162829635";
    private static final String DEFAULT_HISTORY_TABLE = "flyway_schema_history";

    private FlywayV32RepairTool() {
    }

    public static void main(String[] args) throws Exception {
        boolean apply = Arrays.asList(args).contains("--apply-v32-repair");
        String confirmedDatabase = argumentValue(args, "--confirm-database=");
        String[] springArgs = Arrays.stream(args)
                .filter(argument -> !argument.equals("--apply-v32-repair"))
                .filter(argument -> !argument.startsWith("--confirm-database="))
                .toArray(String[]::new);

        SpringApplication application = new SpringApplication(RepairConfiguration.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);

        try (ConfigurableApplicationContext context = application.run(springArgs)) {
            Environment environment = context.getEnvironment();
            verifyFlywayConfiguration(environment);
            DataSource dataSource = context.getBean(DataSource.class);
            RepairTarget target = inspectTarget(dataSource);
            Flyway flyway = createFlyway(dataSource, environment);

            if (target.checksum().equals(RESOLVED_CHECKSUM)) {
                flyway.validate();
                System.out.printf("V32 is already repaired and validated for database '%s'.%n",
                        target.databaseName());
                return;
            }

            verifyExpectedMismatch(flyway);
            if (!apply) {
                System.out.printf(
                        "Preflight passed for database '%s'; no changes were made.%n"
                                + "Run with --apply-v32-repair --confirm-database=%s to update Flyway history.%n",
                        target.databaseName(), target.databaseName());
                return;
            }

            if (confirmedDatabase == null || !confirmedDatabase.equals(target.databaseName())) {
                throw new IllegalStateException(
                        "Repair refused: --confirm-database must exactly match the connected database name.");
            }

            flyway.repair();
            flyway.validate();
            String repairedChecksum = readV32Checksum(dataSource);
            if (!RESOLVED_CHECKSUM.equals(repairedChecksum)) {
                throw new IllegalStateException("Flyway repair completed, but V32 checksum verification failed.");
            }
            System.out.printf("V32 checksum repaired and validated for database '%s'.%n",
                    target.databaseName());
        }
    }

    static void verifyExpectedMismatch(Flyway flyway) {
        try {
            flyway.validate();
        } catch (FlywayValidateException exception) {
            verifyExpectedMismatch(exception.getMessage());
            return;
        }
        throw new IllegalStateException("Flyway validation passed; no V32 repair is needed.");
    }

    static void verifyExpectedMismatch(String message) {
        if (message == null
                || occurrences(message, "Migration checksum mismatch") != 1
                || !message.contains("Migration checksum mismatch for migration version 32")
                || !message.contains(APPLIED_CHECKSUM)
                || !message.contains(RESOLVED_CHECKSUM)) {
            throw new IllegalStateException(
                    "Repair refused: Flyway validation does not show only the expected V32 checksum mismatch.");
        }
    }

    private static RepairTarget inspectTarget(DataSource dataSource) throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            String product = connection.getMetaData().getDatabaseProductName();
            if (product == null || !product.toLowerCase().contains("postgresql")) {
                throw new IllegalStateException("Repair supports only the configured PostgreSQL database.");
            }

            String databaseName = connection.getCatalog();
            if (databaseName == null || databaseName.isBlank()) {
                throw new IllegalStateException("Could not identify the connected database name.");
            }

            String checksum = readV32Checksum(connection);
            if (!checksum.equals(APPLIED_CHECKSUM) && !checksum.equals(RESOLVED_CHECKSUM)) {
                throw new IllegalStateException(
                        "Repair refused: V32 has neither the reported applied checksum nor the current checksum.");
            }

            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT COUNT(DISTINCT column_name) FROM information_schema.columns "
                            + "WHERE table_schema = current_schema() AND table_name = 'tenants' "
                            + "AND column_name IN ('state', 'gstin', 'phone', 'email')");
                 ResultSet result = statement.executeQuery()) {
                if (!result.next() || result.getInt(1) != 4) {
                    throw new IllegalStateException(
                            "Repair refused: expected V32 tenant legal/contact columns are not all present.");
                }
            }

            return new RepairTarget(databaseName, checksum);
        }
    }

    private static String readV32Checksum(DataSource dataSource) throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            return readV32Checksum(connection);
        }
    }

    private static String readV32Checksum(Connection connection) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT checksum FROM flyway_schema_history WHERE version = '32' AND success = TRUE");
             ResultSet result = statement.executeQuery()) {
            if (!result.next()) {
                throw new IllegalStateException("Repair refused: no successful V32 history row exists.");
            }
            String checksum = result.getString(1);
            if (result.next()) {
                throw new IllegalStateException("Repair refused: multiple successful V32 history rows exist.");
            }
            return checksum;
        }
    }

    private static Flyway createFlyway(DataSource dataSource, Environment environment) {
        String[] locations = environment.getProperty(
                "spring.flyway.locations", String[].class, new String[]{"classpath:db/migration"});
        boolean baselineOnMigrate = environment.getProperty(
                "spring.flyway.baseline-on-migrate", Boolean.class, false);

        return Flyway.configure()
                .dataSource(dataSource)
                .locations(locations)
                .baselineOnMigrate(baselineOnMigrate)
                .load();
    }

    private static void verifyFlywayConfiguration(Environment environment) {
        if (!environment.getProperty("spring.flyway.enabled", Boolean.class, true)) {
            throw new IllegalStateException("Repair refused: spring.flyway.enabled is false.");
        }
        if (!DEFAULT_HISTORY_TABLE.equals(
                environment.getProperty("spring.flyway.table", DEFAULT_HISTORY_TABLE))) {
            throw new IllegalStateException(
                    "Repair refused: custom Flyway history table configuration is not supported.");
        }
        if (hasText(environment.getProperty("spring.flyway.schemas"))
                || hasText(environment.getProperty("spring.flyway.default-schema"))) {
            throw new IllegalStateException(
                    "Repair refused: custom Flyway schema configuration is not supported.");
        }
    }

    private static String argumentValue(String[] args, String prefix) {
        List<String> values = new ArrayList<>();
        for (String argument : args) {
            if (argument.startsWith(prefix)) {
                values.add(argument.substring(prefix.length()));
            }
        }
        if (values.size() > 1) {
            throw new IllegalArgumentException("Provide --confirm-database only once.");
        }
        return values.isEmpty() ? null : values.get(0);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static int occurrences(String value, String target) {
        int count = 0;
        int index = 0;
        while ((index = value.indexOf(target, index)) >= 0) {
            count++;
            index += target.length();
        }
        return count;
    }

    private record RepairTarget(String databaseName, String checksum) {
    }

    @EnableAutoConfiguration(exclude = {
            FlywayAutoConfiguration.class,
            HibernateJpaAutoConfiguration.class,
            SqlInitializationAutoConfiguration.class,
            JpaRepositoriesAutoConfiguration.class
    })
    public static class RepairConfiguration {
    }
}
