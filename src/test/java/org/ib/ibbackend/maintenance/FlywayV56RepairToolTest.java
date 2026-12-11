package org.ib.ibbackend.maintenance;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FlywayV56RepairToolTest {
    @Test
    void acceptsOnlyPendingOrFailedV56States() {
        assertDoesNotThrow(() -> FlywayV56RepairTool.verifyOnlyV56Pending("Pending"));
        assertDoesNotThrow(() -> FlywayV56RepairTool.verifyOnlyV56Pending("Failed"));
        assertThrows(IllegalStateException.class,
                () -> FlywayV56RepairTool.verifyOnlyV56Pending("Success"));
        assertThrows(IllegalStateException.class,
                () -> FlywayV56RepairTool.verifyOnlyV56Pending("Out of Order"));
    }
}
