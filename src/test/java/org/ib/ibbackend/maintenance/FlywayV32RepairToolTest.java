package org.ib.ibbackend.maintenance;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FlywayV32RepairToolTest {
    @Test
    void acceptsOnlyTheReportedV32ChecksumMismatch() {
        String validationMessage = """
                Migration checksum mismatch for migration version 32
                -> Applied to database : -230000541
                -> Resolved locally    : 1162829635
                """;

        assertDoesNotThrow(() -> FlywayV32RepairTool.verifyExpectedMismatch(validationMessage));
    }

    @Test
    void refusesUnexpectedOrAdditionalMigrationMismatches() {
        String anotherVersion = """
                Migration checksum mismatch for migration version 31
                -> Applied to database : -230000541
                -> Resolved locally    : 1162829635
                """;
        String multipleMismatches = """
                Migration checksum mismatch for migration version 32
                -> Applied to database : -230000541
                -> Resolved locally    : 1162829635
                Migration checksum mismatch for migration version 31
                """;

        assertThrows(IllegalStateException.class,
                () -> FlywayV32RepairTool.verifyExpectedMismatch(anotherVersion));
        assertThrows(IllegalStateException.class,
                () -> FlywayV32RepairTool.verifyExpectedMismatch(multipleMismatches));
    }
}
