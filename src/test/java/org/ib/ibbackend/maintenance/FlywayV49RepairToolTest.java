package org.ib.ibbackend.maintenance;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FlywayV49RepairToolTest {
    @Test
    void acceptsOnlyTheReportedV49ChecksumMismatch() {
        String validationMessage = """
                Migration checksum mismatch for migration version 49
                -> Applied to database : 135403182
                -> Resolved locally    : 1952893387
                """;

        assertDoesNotThrow(() -> FlywayV49RepairTool.verifyExpectedMismatch(validationMessage));
    }

    @Test
    void refusesUnexpectedOrAdditionalMigrationMismatches() {
        String anotherVersion = """
                Migration checksum mismatch for migration version 50
                -> Applied to database : 135403182
                -> Resolved locally    : 1952893387
                """;
        String multipleMismatches = """
                Migration checksum mismatch for migration version 49
                -> Applied to database : 135403182
                -> Resolved locally    : 1952893387
                Migration checksum mismatch for migration version 48
                """;
        String unexpectedChecksum = """
                Migration checksum mismatch for migration version 49
                -> Applied to database : 1
                -> Resolved locally    : 1952893387
                """;

        assertThrows(IllegalStateException.class,
                () -> FlywayV49RepairTool.verifyExpectedMismatch(anotherVersion));
        assertThrows(IllegalStateException.class,
                () -> FlywayV49RepairTool.verifyExpectedMismatch(multipleMismatches));
        assertThrows(IllegalStateException.class,
                () -> FlywayV49RepairTool.verifyExpectedMismatch(unexpectedChecksum));
    }

    @Test
    void acceptsOnlySchemaDifferencesCoveredByTheForwardMigration() {
        assertDoesNotThrow(() -> FlywayV49RepairTool.verifyRepairableSchemaDifferences(List.of(
                "constraint uk_pharmacy_bank_statement_tenant_id on pharmacy_bank_statements",
                "constraint uk_pharmacy_supplier_payment_tenant_id on pharmacy_supplier_payments")));
        assertThrows(IllegalStateException.class,
                () -> FlywayV49RepairTool.verifyRepairableSchemaDifferences(
                        List.of("column pharmacy_bank_statement_lines.amount")));
    }

    @Test
    void acceptsAnAppliedForwardMigrationButRejectsAConflictingVersion() {
        assertDoesNotThrow(() -> FlywayV49RepairTool.verifyForwardMigrationHistory(53, true));
        assertThrows(IllegalStateException.class,
                () -> FlywayV49RepairTool.verifyForwardMigrationHistory(53, false));
    }
}
