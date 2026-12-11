package org.ib.ibbackend.maintenance;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.exception.FlywayValidateException;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.flywaydb.core.api.MigrationInfo;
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
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class FlywayV56RepairTool {
    private static final String VERSION = "56";
    private static final String SCRIPT = "V56__create_retail_procurement_and_supplier_ledger.sql";
    private static final String DEFAULT_HISTORY_TABLE = "flyway_schema_history";
    private static final Map<String, Set<String>> REQUIRED_COLUMNS = Map.of(
            "retail_suppliers", Set.of("id", "tenant_id", "name", "contact_name", "phone",
                    "email", "gstin", "address", "active", "created_at"),
            "retail_purchase_orders", Set.of("id", "tenant_id", "supplier_id",
                    "purchase_order_number", "status", "supplier_invoice_number", "invoice_date",
                    "due_date", "invoice_amount", "notes", "created_by", "created_at", "updated_at"),
            "retail_purchase_order_items", Set.of("id", "purchase_order_id", "product_id",
                    "ordered_quantity", "received_quantity", "received_inventory_quantity",
                    "returned_inventory_quantity", "ordered_unit", "inventory_unit",
                    "units_per_order_unit", "unit_cost", "tax_rate"),
            "retail_purchase_receipts", Set.of("id", "tenant_id", "purchase_order_id", "grn_number",
                    "supplier_delivery_reference", "idempotency_key", "request_hash", "received_by",
                    "received_at"),
            "retail_purchase_receipt_items", Set.of("id", "receipt_id", "purchase_order_item_id",
                    "quantity", "inventory_quantity"),
            "retail_supplier_payments", Set.of("id", "tenant_id", "purchase_order_id", "amount",
                    "method", "reference_no", "idempotency_key", "request_hash", "paid_by", "paid_at"),
            "retail_supplier_returns", Set.of("id", "tenant_id", "purchase_order_id",
                    "credit_note_number", "reason", "idempotency_key", "request_hash", "created_by",
                    "created_at"),
            "retail_supplier_return_items", Set.of("id", "supplier_return_id",
                    "purchase_order_item_id", "product_id", "quantity", "credit_amount"),
            "retail_supplier_ledger_entries", Set.of("id", "tenant_id", "supplier_id", "entry_type",
                    "transaction_date", "balance_delta", "description", "source_type", "source_id",
                    "created_by", "created_at"));
    private static final Set<String> REQUIRED_INDEXES = Set.of(
            "uk_retail_suppliers_tenant_gstin",
            "idx_retail_suppliers_tenant_name",
            "idx_retail_purchase_orders_tenant_created",
            "idx_retail_purchase_orders_supplier",
            "idx_retail_purchase_items_order",
            "idx_retail_purchase_receipts_order",
            "idx_retail_receipt_items_order_item",
            "idx_retail_supplier_payments_order",
            "idx_retail_supplier_returns_order",
            "idx_retail_supplier_return_items_order_item",
            "idx_retail_supplier_ledger_history");
    private static final Set<String> REQUIRED_CONSTRAINTS = Set.of(
            "chk_retail_purchase_order_status",
            "chk_retail_purchase_order_invoice_amount",
            "uk_retail_purchase_order_number",
            "uk_retail_purchase_order_supplier_invoice",
            "chk_retail_purchase_item_quantities",
            "chk_retail_purchase_item_unit_factor",
            "chk_retail_purchase_item_unit_names",
            "chk_retail_purchase_item_same_unit_factor",
            "chk_retail_purchase_item_cost",
            "chk_retail_purchase_item_tax",
            "uk_retail_grn_number",
            "uk_retail_grn_idempotency",
            "chk_retail_receipt_item_quantities",
            "chk_retail_supplier_payment_amount",
            "uk_retail_supplier_payment_idempotency",
            "uk_retail_supplier_return_credit",
            "uk_retail_supplier_return_idempotency",
            "chk_retail_supplier_return_item_quantity",
            "chk_retail_supplier_return_item_credit",
            "chk_retail_supplier_ledger_entry_type",
            "chk_retail_supplier_ledger_source_type",
            "uk_retail_supplier_ledger_source");
    private static final Set<String> REQUIRED_FOREIGN_KEYS = Set.of(
            "retail_suppliers.tenant_id->tenants.id",
            "retail_purchase_orders.tenant_id->tenants.id",
            "retail_purchase_orders.supplier_id->retail_suppliers.id",
            "retail_purchase_orders.created_by->users.id",
            "retail_purchase_order_items.purchase_order_id->retail_purchase_orders.id",
            "retail_purchase_order_items.product_id->products.id",
            "retail_purchase_receipts.tenant_id->tenants.id",
            "retail_purchase_receipts.purchase_order_id->retail_purchase_orders.id",
            "retail_purchase_receipts.received_by->users.id",
            "retail_purchase_receipt_items.receipt_id->retail_purchase_receipts.id",
            "retail_purchase_receipt_items.purchase_order_item_id->retail_purchase_order_items.id",
            "retail_supplier_payments.tenant_id->tenants.id",
            "retail_supplier_payments.purchase_order_id->retail_purchase_orders.id",
            "retail_supplier_payments.paid_by->users.id",
            "retail_supplier_returns.tenant_id->tenants.id",
            "retail_supplier_returns.purchase_order_id->retail_purchase_orders.id",
            "retail_supplier_returns.created_by->users.id",
            "retail_supplier_return_items.supplier_return_id->retail_supplier_returns.id",
            "retail_supplier_return_items.purchase_order_item_id->retail_purchase_order_items.id",
            "retail_supplier_return_items.product_id->products.id",
            "retail_supplier_ledger_entries.tenant_id->tenants.id",
            "retail_supplier_ledger_entries.supplier_id->retail_suppliers.id",
            "retail_supplier_ledger_entries.created_by->users.id");

    private FlywayV56RepairTool() {
    }

    public static void main(String[] args) throws Exception {
        boolean apply = Arrays.asList(args).contains("--apply-v56-repair");
        String confirmedDatabase = argumentValue(args, "--confirm-database=");
        String[] springArgs = Arrays.stream(args)
                .filter(argument -> !argument.equals("--apply-v56-repair"))
                .filter(argument -> !argument.startsWith("--confirm-database="))
                .toArray(String[]::new);

        SpringApplication application = new SpringApplication(RepairConfiguration.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);

        try (ConfigurableApplicationContext context = application.run(springArgs)) {
            Environment environment = context.getEnvironment();
            verifyFlywayConfiguration(environment);
            DataSource dataSource = context.getBean(DataSource.class);
            Flyway flyway = createFlyway(dataSource, environment);
            Target target = inspectTarget(dataSource, flyway);
            System.out.printf("Connected database: %s%n", target.databaseName());
            System.out.printf("V56 status: %s; failed history row: %s%n",
                    target.migrationState(), target.failedHistoryRow());
            if (!target.schemaProblems().isEmpty()) {
                target.schemaProblems().forEach(problem -> System.err.println("- " + problem));
                throw new IllegalStateException(
                        "Repair refused: existing retail schema is incomplete or differs from V56.");
            }

            if ("SUCCESS".equalsIgnoreCase(target.migrationState())) {
                flyway.validate();
                System.out.printf("V56 is already applied and validated for database '%s'.%n",
                        target.databaseName());
                return;
            }

            verifyOnlyV56Pending(target.migrationState());
            verifyNoEarlierPendingMigrations(flyway);
            verifyValidationFailureIsOnlyV56(flyway, target.failedHistoryRow());
            if (!apply) {
                System.out.printf(
                        "Preflight passed for database '%s'; no changes were made.%n"
                                + "Run with --apply-v56-repair --confirm-database=%s to apply V56 "
                                + "against the verified existing schema.%n",
                        target.databaseName(), target.databaseName());
                return;
            }

            if (confirmedDatabase == null || !confirmedDatabase.equals(target.databaseName())) {
                throw new IllegalStateException(
                        "Repair refused: --confirm-database must exactly match the connected database name.");
            }

            if (target.failedHistoryRow()) {
                flyway.repair();
            }
            Flyway targetFlyway = baseFlywayConfiguration(dataSource, environment)
                    .target(MigrationVersion.fromVersion(VERSION))
                    .load();
            targetFlyway.migrate();
            targetFlyway.validate();
            verifyAppliedHistory(dataSource);
            System.out.printf("V56 was recorded as applied and validated for database '%s'.%n",
                    target.databaseName());
        }
    }

    static void verifyOnlyV56Pending(String migrationState) {
        if (!"PENDING".equalsIgnoreCase(migrationState)
                && (migrationState == null
                || !migrationState.toLowerCase().startsWith("failed"))) {
            throw new IllegalStateException(
                    "Repair refused: V56 is not pending or failed.");
        }
    }

    private static void verifyNoEarlierPendingMigrations(Flyway flyway) {
        for (MigrationInfo migration : flyway.info().all()) {
            if (migration.getVersion() != null
                    && migration.getVersion().compareTo(MigrationVersion.fromVersion(VERSION)) < 0
                    && "PENDING".equalsIgnoreCase(migration.getState().getDisplayName())) {
                throw new IllegalStateException(
                        "Repair refused: an earlier migration is still pending.");
            }
        }
    }

    private static void verifyValidationFailureIsOnlyV56(Flyway flyway, boolean failedHistoryRow) {
        try {
            flyway.validate();
            if (failedHistoryRow) {
                throw new IllegalStateException(
                        "Repair refused: Flyway validation passed despite a failed V56 history row.");
            }
        } catch (FlywayValidateException exception) {
            String message = exception.getMessage();
            if (!failedHistoryRow
                    || message == null
                    || !message.contains("version 56")
                    || occurrences(message, "Detected failed migration") != 1
                    || occurrences(message, "Migration checksum mismatch") > 0) {
                throw new IllegalStateException(
                        "Repair refused: validation reports issues beyond the expected failed V56.", exception);
            }
        }
    }

    private static Target inspectTarget(DataSource dataSource, Flyway flyway) throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            String product = connection.getMetaData().getDatabaseProductName();
            if (product == null || !product.toLowerCase().contains("postgresql")) {
                throw new IllegalStateException("Repair supports only the configured PostgreSQL database.");
            }
            String databaseName = connection.getCatalog();
            if (databaseName == null || databaseName.isBlank()) {
                throw new IllegalStateException("Could not identify the connected database name.");
            }

            History history = readV56History(connection);
            if (history.script() != null && !SCRIPT.equals(history.script())) {
                throw new IllegalStateException(
                        "Repair refused: V56 history records a different migration script.");
            }
            if (hasOtherFailedRows(connection)) {
                throw new IllegalStateException(
                        "Repair refused: Flyway history contains failed migrations other than V56.");
            }
            if (hasLaterSuccessfulMigrations(connection, history.state())) {
                throw new IllegalStateException(
                        "Repair refused: a later migration is already applied after the incomplete V56.");
            }

            List<String> problems = inspectSchema(connection, "SUCCESS".equals(history.state()));
            MigrationInfo v56 = Arrays.stream(flyway.info().all())
                    .filter(migration -> migration.getVersion() != null
                            && VERSION.equals(migration.getVersion().getVersion()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException(
                            "Repair refused: V56 is not resolved from the configured migration locations."));
            if (!SCRIPT.equals(v56.getScript())) {
                throw new IllegalStateException(
                        "Repair refused: local V56 script does not match the expected migration.");
            }
            return new Target(databaseName, history.state(), history.failed(),
                    v56.getState().getDisplayName(), List.copyOf(problems));
        }
    }

    private static List<String> inspectSchema(Connection connection, boolean migrationApplied) throws Exception {
        List<String> problems = new ArrayList<>();
        String schema = connection.getSchema();
        for (Map.Entry<String, Set<String>> table : REQUIRED_COLUMNS.entrySet()) {
            Set<String> found = new HashSet<>();
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT column_name FROM information_schema.columns "
                            + "WHERE table_schema = ? AND table_name = ?")) {
                statement.setString(1, schema);
                statement.setString(2, table.getKey());
                try (ResultSet result = statement.executeQuery()) {
                    while (result.next()) {
                        found.add(result.getString(1));
                    }
                }
            }
            if (found.isEmpty()) {
                problems.add("missing table " + table.getKey());
                continue;
            }
            Set<String> missingColumns = new HashSet<>(table.getValue());
            missingColumns.removeAll(found);
            missingColumns.forEach(column -> problems.add(
                    "missing column " + table.getKey() + "." + column));
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT data_type, is_identity, column_default "
                            + "FROM information_schema.columns WHERE table_schema = ? "
                            + "AND table_name = ? AND column_name = 'id'")) {
                statement.setString(1, schema);
                statement.setString(2, table.getKey());
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next()) {
                        problems.add("missing primary id column " + table.getKey() + ".id");
                    } else {
                        String defaultValue = result.getString(3);
                        if (!"bigint".equals(result.getString(1))
                                || (!"YES".equals(result.getString(2))
                                && (defaultValue == null || !defaultValue.startsWith("nextval(")))) {
                            problems.add("id column is not generated as a bigint in " + table.getKey());
                        }
                    }
                }
            }
        }

        Set<String> foundConstraints = new HashSet<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT constraint_name FROM information_schema.table_constraints "
                        + "WHERE table_schema = ?")) {
            statement.setString(1, schema);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    foundConstraints.add(result.getString(1));
                }
            }
        }
        Set<String> missingConstraints = new HashSet<>(REQUIRED_CONSTRAINTS);
        missingConstraints.removeAll(foundConstraints);
        if (migrationApplied) {
            missingConstraints.forEach(name -> problems.add("missing constraint " + name));
        } else if (!missingConstraints.isEmpty()
                && missingConstraints.size() != REQUIRED_CONSTRAINTS.size()) {
            problems.add("only some V56 named constraints are present; manual verification is required");
        }

        Set<String> foundIndexes = new HashSet<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT indexname FROM pg_indexes WHERE schemaname = ?")) {
            statement.setString(1, schema);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    foundIndexes.add(result.getString(1));
                }
            }
        }
        Set<String> missingIndexes = new HashSet<>(REQUIRED_INDEXES);
        missingIndexes.removeAll(foundIndexes);
        if (migrationApplied) {
            missingIndexes.forEach(name -> problems.add("missing index " + name));
        } else if (!missingIndexes.isEmpty()
                && missingIndexes.size() != REQUIRED_INDEXES.size()) {
            problems.add("only some V56 named indexes are present; manual verification is required");
        }

        Set<String> foundForeignKeys = new HashSet<>();
        DatabaseMetaData metadata = connection.getMetaData();
        for (String table : REQUIRED_COLUMNS.keySet()) {
            try (ResultSet result = metadata.getImportedKeys(connection.getCatalog(), schema, table)) {
                while (result.next()) {
                    foundForeignKeys.add(result.getString("FKTABLE_NAME") + "."
                            + result.getString("FKCOLUMN_NAME") + "->"
                            + result.getString("PKTABLE_NAME") + "."
                            + result.getString("PKCOLUMN_NAME"));
                }
            }
        }
        Set<String> missingForeignKeys = new HashSet<>(REQUIRED_FOREIGN_KEYS);
        missingForeignKeys.removeAll(foundForeignKeys);
        missingForeignKeys.forEach(name -> problems.add("missing foreign key " + name));
        return problems;
    }

    private static History readV56History(Connection connection) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT script, success FROM flyway_schema_history "
                        + "WHERE version = ? ORDER BY installed_rank")) {
            statement.setString(1, VERSION);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return new History(null, "PENDING", false);
                }
                String script = result.getString(1);
                boolean success = result.getBoolean(2);
                if (result.next()) {
                    throw new IllegalStateException(
                            "Repair refused: multiple V56 history rows exist.");
                }
                return new History(script, success ? "SUCCESS" : "FAILED", !success);
            }
        }
    }

    private static boolean hasOtherFailedRows(Connection connection) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM flyway_schema_history "
                        + "WHERE success = FALSE AND version IS DISTINCT FROM ?")) {
            statement.setString(1, VERSION);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getLong(1) > 0;
            }
        }
    }

    private static boolean hasLaterSuccessfulMigrations(Connection connection, String v56State)
            throws Exception {
        if ("SUCCESS".equals(v56State)) {
            return false;
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM flyway_schema_history "
                        + "WHERE success = TRUE AND version IS NOT NULL "
                        + "AND version::numeric > CAST(? AS numeric)")) {
            statement.setString(1, VERSION);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getLong(1) > 0;
            }
        }
    }

    private static void verifyAppliedHistory(DataSource dataSource) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT script, success FROM flyway_schema_history WHERE version = ?")) {
            statement.setString(1, VERSION);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()
                        || !SCRIPT.equals(result.getString(1))
                        || !result.getBoolean(2)
                        || result.next()) {
                    throw new IllegalStateException(
                            "V56 was recorded, but post-repair history verification failed.");
                }
            }
        }
    }

    private static Flyway createFlyway(DataSource dataSource, Environment environment) {
        return baseFlywayConfiguration(dataSource, environment)
                .ignoreMigrationPatterns("*:pending")
                .load();
    }

    private static FluentConfiguration baseFlywayConfiguration(DataSource dataSource, Environment environment) {
        String[] locations = environment.getProperty(
                "spring.flyway.locations", String[].class, new String[]{"classpath:db/migration"});
        boolean baselineOnMigrate = environment.getProperty(
                "spring.flyway.baseline-on-migrate", Boolean.class, false);
        return Flyway.configure()
                .dataSource(dataSource)
                .locations(locations)
                .baselineOnMigrate(baselineOnMigrate);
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

    private record History(String script, String state, boolean failed) {
    }

    private record Target(String databaseName, String historyState, boolean failedHistoryRow,
                          String migrationState, List<String> schemaProblems) {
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
