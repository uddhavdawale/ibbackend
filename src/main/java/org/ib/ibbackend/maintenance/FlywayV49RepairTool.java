package org.ib.ibbackend.maintenance;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.exception.FlywayValidateException;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.data.jpa.JpaRepositoriesAutoConfiguration;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.autoconfigure.sql.init.SqlInitializationAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

public final class FlywayV49RepairTool {
    private static final String APPLIED_CHECKSUM = "135403182";
    private static final String RESOLVED_CHECKSUM = "1952893387";
    private static final String MIGRATION_SCRIPT = "V49__add_pharmacy_bank_reconciliation.sql";
    private static final String FORWARD_MIGRATION =
            "/db/migration/V53__complete_pharmacy_bank_reconciliation_tenant_constraints.sql";
    private static final String DEFAULT_HISTORY_TABLE = "flyway_schema_history";
    private static final Set<String> FORWARD_REPAIRABLE_DIFFERENCES = Set.of(
            "constraint uk_pharmacy_bank_statement_tenant_id on pharmacy_bank_statements",
            "constraint uk_pharmacy_supplier_payment_tenant_id on pharmacy_supplier_payments",
            "constraint fk_pharmacy_bank_statement_line_statement on pharmacy_bank_statement_lines",
            "constraint fk_pharmacy_bank_statement_line_payment on pharmacy_bank_statement_lines");

    private static final List<ConstraintRef> REQUIRED_CONSTRAINTS = List.of(
            new ConstraintRef("pharmacy_bank_statements", "chk_pharmacy_bank_statement_period"),
            new ConstraintRef("pharmacy_bank_statements", "chk_pharmacy_bank_statement_status"),
            new ConstraintRef("pharmacy_bank_statements", "chk_pharmacy_bank_statement_completion"),
            new ConstraintRef("pharmacy_bank_statements", "uk_pharmacy_bank_statement_tenant_id"),
            new ConstraintRef("pharmacy_bank_statements", "uk_pharmacy_bank_statement_idempotency"),
            new ConstraintRef("pharmacy_supplier_payments", "uk_pharmacy_supplier_payment_tenant_id"),
            new ConstraintRef("pharmacy_bank_statement_lines", "chk_pharmacy_bank_statement_line_number"),
            new ConstraintRef("pharmacy_bank_statement_lines", "chk_pharmacy_bank_statement_line_amount"),
            new ConstraintRef("pharmacy_bank_statement_lines", "chk_pharmacy_bank_statement_line_direction"),
            new ConstraintRef("pharmacy_bank_statement_lines", "chk_pharmacy_bank_statement_line_status"),
            new ConstraintRef("pharmacy_bank_statement_lines", "chk_pharmacy_bank_statement_line_review"),
            new ConstraintRef("pharmacy_bank_statement_lines", "fk_pharmacy_bank_statement_line_statement"),
            new ConstraintRef("pharmacy_bank_statement_lines", "fk_pharmacy_bank_statement_line_payment"),
            new ConstraintRef("pharmacy_bank_statement_lines", "uk_pharmacy_bank_statement_payment"),
            new ConstraintRef("pharmacy_bank_statement_lines", "uk_pharmacy_bank_statement_line_number"));

    private static final List<String> REQUIRED_INDEXES = List.of(
            "idx_pharmacy_bank_statements_tenant_created",
            "idx_pharmacy_bank_statement_lines_statement_status");

    private FlywayV49RepairTool() {
    }

    public static void main(String[] args) throws Exception {
        boolean apply = Arrays.asList(args).contains("--apply-v49-repair");
        String confirmedDatabase = argumentValue(args, "--confirm-database=");
        String[] springArgs = Arrays.stream(args)
                .filter(argument -> !argument.equals("--apply-v49-repair"))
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
            System.out.printf("Connected database: %s%n", target.databaseName());
            System.out.printf("V49 history: script=%s checksum=%s%n",
                    target.script(), target.checksum());
            if (!target.missingSchemaObjects().isEmpty()) {
                System.err.println("V49 schema differences detected:");
                target.missingSchemaObjects().forEach(missing -> System.err.println("- " + missing));
                verifyRepairableSchemaDifferences(target.missingSchemaObjects());
            }
            if (!target.dataProblems().isEmpty()) {
                System.err.println("V49 data integrity problems detected:");
                target.dataProblems().forEach(problem -> System.err.println("- " + problem));
                throw new IllegalStateException("Repair refused: V53 tenant constraints would reject existing rows.");
            }
            verifyForwardMigrationAvailable();
            Flyway flyway = createFlyway(dataSource, environment);
            verifyForwardMigrationSlot(flyway, target.maximumAppliedVersion(),
                    target.forwardMigrationApplied());

            if (target.checksum().equals(RESOLVED_CHECKSUM)) {
                flyway.validate();
                System.out.printf("V49 is already repaired and validated for database '%s'.%n",
                        target.databaseName());
                return;
            }

            verifyExpectedMismatch(flyway);
            if (!apply) {
                System.out.printf(
                        "Preflight passed for database '%s'; no changes were made. "
                                + "V53 will add the reported tenant constraints during the next migration run.%n"
                                + "Run with --apply-v49-repair --confirm-database=%s to update Flyway history.%n",
                        target.databaseName(), target.databaseName());
                return;
            }

            if (confirmedDatabase == null || !confirmedDatabase.equals(target.databaseName())) {
                throw new IllegalStateException(
                        "Repair refused: --confirm-database must exactly match the connected database name.");
            }

            flyway.repair();
            flyway.validate();
            MigrationHistory repaired = readV49History(dataSource);
            if (!RESOLVED_CHECKSUM.equals(repaired.checksum())
                    || !MIGRATION_SCRIPT.equals(repaired.script())) {
                throw new IllegalStateException("Flyway repair completed, but V49 verification failed.");
            }
            System.out.printf("V49 checksum repaired and validated for database '%s'.%n",
                    target.databaseName());
            System.out.println("Start the application to apply pending migrations, including V53.");
        }
    }

    static void verifyExpectedMismatch(Flyway flyway) {
        try {
            flyway.validate();
        } catch (FlywayValidateException exception) {
            verifyExpectedMismatch(exception.getMessage());
            return;
        }
        throw new IllegalStateException("Flyway validation passed; no V49 repair is needed.");
    }

    static void verifyExpectedMismatch(String message) {
        if (message == null
                || occurrences(message, "Migration checksum mismatch") != 1
                || !message.contains("Migration checksum mismatch for migration version 49")
                || !message.contains(APPLIED_CHECKSUM)
                || !message.contains(RESOLVED_CHECKSUM)) {
            throw new IllegalStateException(
                    "Repair refused: Flyway validation does not show only the expected V49 checksum mismatch.");
        }
    }

    static void verifyRepairableSchemaDifferences(List<String> differences) {
        Set<String> unexpected = new java.util.HashSet<>(differences);
        unexpected.removeAll(FORWARD_REPAIRABLE_DIFFERENCES);
        if (!unexpected.isEmpty()) {
            throw new IllegalStateException(
                    "Repair refused: V49 has schema differences not covered by V53: " + unexpected);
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

            MigrationHistory history = readV49History(connection);
            if (!MIGRATION_SCRIPT.equals(history.script())) {
                throw new IllegalStateException("Repair refused: database V49 is recorded as '"
                        + history.script() + "', not '" + MIGRATION_SCRIPT
                        + "'. This may be a migration-version collision; do not repair it.");
            }
            if (!history.checksum().equals(APPLIED_CHECKSUM)
                    && !history.checksum().equals(RESOLVED_CHECKSUM)) {
                throw new IllegalStateException(
                        "Repair refused: V49 has neither the reported applied checksum nor the current checksum.");
            }

            List<String> missingSchemaObjects = new ArrayList<>();
            missingSchemaObjects.addAll(findMissingColumns(connection, "pharmacy_bank_statements", Set.of(
                    "id", "tenant_id", "created_by", "statement_reference", "period_start",
                    "period_end", "idempotency_key", "request_hash", "status", "created_at",
                    "reconciled_at")));
            missingSchemaObjects.addAll(findMissingColumns(connection, "pharmacy_bank_statement_lines", Set.of(
                    "id", "tenant_id", "statement_id", "supplier_payment_id", "reviewed_by",
                    "line_number", "transaction_date", "amount", "direction", "external_reference",
                    "status", "review_note", "reviewed_at")));
            for (ConstraintRef constraint : REQUIRED_CONSTRAINTS) {
                if (!hasConstraint(connection, constraint)
                        && !(constraint.name().equals("uk_pharmacy_bank_statement_payment")
                        && hasUniqueColumns(connection, constraint.table(), List.of("supplier_payment_id")))) {
                    missingSchemaObjects.add("constraint " + constraint.name()
                            + " on " + constraint.table());
                }
            }
            for (String index : REQUIRED_INDEXES) {
                if (!hasIndex(connection, index)) {
                    missingSchemaObjects.add("index " + index);
                }
            }

            List<String> dataProblems = findTenantDataProblems(connection);
            return new RepairTarget(databaseName, history.checksum(), history.script(),
                    List.copyOf(missingSchemaObjects),
                    dataProblems, readMaximumAppliedVersion(connection),
                    hasSuccessfulForwardMigration(connection));
        }
    }

    private static List<String> findMissingColumns(Connection connection, String table, Set<String> expected)
            throws Exception {
        Set<String> found = new java.util.HashSet<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT column_name FROM information_schema.columns "
                        + "WHERE table_schema = current_schema() AND table_name = ?")) {
            statement.setString(1, table);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    found.add(result.getString(1));
                }
            }
        }
        Set<String> missing = new java.util.TreeSet<>(expected);
        missing.removeAll(found);
        return missing.stream().map(column -> "column " + table + "." + column).toList();
    }

    private static boolean hasConstraint(Connection connection, ConstraintRef constraint)
            throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.table_constraints "
                        + "WHERE table_schema = current_schema() AND table_name = ? AND constraint_name = ?")) {
            statement.setString(1, constraint.table());
            statement.setString(2, constraint.name());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getInt(1) == 1;
            }
        }
    }

    private static boolean hasIndex(Connection connection, String indexName) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM pg_indexes "
                        + "WHERE schemaname = current_schema() AND indexname = ?")) {
            statement.setString(1, indexName);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getInt(1) == 1;
            }
        }
    }

    private static boolean hasUniqueColumns(Connection connection, String table, List<String> columns)
            throws Exception {
        String sql = "SELECT EXISTS ("
                + "SELECT 1 FROM pg_constraint constraint_row "
                + "WHERE constraint_row.conrelid = ?::regclass "
                + "AND constraint_row.contype IN ('u', 'p') "
                + "AND ARRAY("
                + "SELECT attribute_row.attname::text "
                + "FROM unnest(constraint_row.conkey) WITH ORDINALITY AS key_column(attnum, ord) "
                + "JOIN pg_attribute attribute_row ON attribute_row.attrelid = constraint_row.conrelid "
                + "AND attribute_row.attnum = key_column.attnum ORDER BY key_column.ord"
                + ") = ?::text[])";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, table);
            statement.setString(2, "{" + String.join(",", columns) + "}");
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    private static List<String> findTenantDataProblems(Connection connection) throws Exception {
        List<String> problems = new ArrayList<>();
        long statementMismatches = count(connection,
                "SELECT COUNT(*) FROM pharmacy_bank_statement_lines line "
                        + "JOIN pharmacy_bank_statements statement ON statement.id = line.statement_id "
                        + "WHERE line.tenant_id <> statement.tenant_id");
        if (statementMismatches > 0) {
            problems.add(statementMismatches
                    + " statement lines have a tenant_id different from their statement");
        }
        long paymentMismatches = count(connection,
                "SELECT COUNT(*) FROM pharmacy_bank_statement_lines line "
                        + "JOIN pharmacy_supplier_payments payment ON payment.id = line.supplier_payment_id "
                        + "WHERE line.supplier_payment_id IS NOT NULL "
                        + "AND line.tenant_id <> payment.tenant_id");
        if (paymentMismatches > 0) {
            problems.add(paymentMismatches
                    + " statement lines have a tenant_id different from their matched payment");
        }
        return problems;
    }

    private static long count(Connection connection, String sql) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet result = statement.executeQuery()) {
            if (!result.next()) {
                throw new IllegalStateException("Could not verify V49 tenant data consistency.");
            }
            return result.getLong(1);
        }
    }

    private static int readMaximumAppliedVersion(Connection connection) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COALESCE(MAX(version::INTEGER), 0) FROM flyway_schema_history "
                        + "WHERE success = TRUE AND version IS NOT NULL");
             ResultSet result = statement.executeQuery()) {
            if (!result.next()) {
                throw new IllegalStateException("Could not read the maximum applied migration version.");
            }
            return result.getInt(1);
        }
    }

    private static void verifyForwardMigrationAvailable() {
        if (FlywayV49RepairTool.class.getResource(FORWARD_MIGRATION) == null) {
            throw new IllegalStateException(
                    "Repair refused: required V53 forward migration is not packaged.");
        }
    }

    private static void verifyForwardMigrationSlot(Flyway flyway, int maximumAppliedVersion,
                                                   boolean forwardMigrationApplied) {
        verifyForwardMigrationHistory(maximumAppliedVersion, forwardMigrationApplied);
        boolean found = Arrays.stream(flyway.info().all())
                .anyMatch(migration -> migration.getVersion() != null
                        && "53".equals(migration.getVersion().getVersion())
                        && migration.getScript().equals(
                                "V53__complete_pharmacy_bank_reconciliation_tenant_constraints.sql"));
        if (!found) {
            throw new IllegalStateException(
                    "Repair refused: V53 is not resolved by the configured Flyway locations.");
        }
    }

    static void verifyForwardMigrationHistory(int maximumAppliedVersion, boolean forwardMigrationApplied) {
        if (maximumAppliedVersion >= 53 && !forwardMigrationApplied) {
            throw new IllegalStateException(
                    "Repair refused: migration version 53 is already used by another database migration.");
        }
    }

    private static boolean hasSuccessfulForwardMigration(Connection connection) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM flyway_schema_history "
                        + "WHERE version = '53' AND script = ? AND success = TRUE")) {
            statement.setString(1, "V53__complete_pharmacy_bank_reconciliation_tenant_constraints.sql");
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getInt(1) == 1;
            }
        }
    }

    private static MigrationHistory readV49History(DataSource dataSource) throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            return readV49History(connection);
        }
    }

    private static MigrationHistory readV49History(Connection connection) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT checksum, script FROM flyway_schema_history "
                        + "WHERE version = '49' AND success = TRUE");
             ResultSet result = statement.executeQuery()) {
            if (!result.next()) {
                throw new IllegalStateException("Repair refused: no successful V49 history row exists.");
            }
            MigrationHistory history = new MigrationHistory(
                    String.valueOf(result.getInt(1)), result.getString(2));
            if (result.next()) {
                throw new IllegalStateException("Repair refused: multiple successful V49 history rows exist.");
            }
            return history;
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
                .ignoreMigrationPatterns("*:pending")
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

    private record ConstraintRef(String table, String name) {
    }

    private record MigrationHistory(String checksum, String script) {
    }

    private record RepairTarget(String databaseName, String checksum, String script,
                                List<String> missingSchemaObjects,
                                List<String> dataProblems,
                                int maximumAppliedVersion,
                                boolean forwardMigrationApplied) {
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
