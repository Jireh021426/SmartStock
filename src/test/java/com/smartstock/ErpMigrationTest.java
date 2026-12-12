package com.smartstock;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.Statement;
import org.h2.tools.Restore;
import org.h2.tools.RunScript;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ErpMigrationTest {
    @TempDir Path directory;

    @Test
    void migrationIsRepeatableAndPreservesHistoricalBalancesAndSaleCostsInBackup() throws Exception {
        Path sql = Path.of("database/migrations/2026-12-12_dcism_h2_erp_controls.sql");
        Path archive = directory.resolve("snapshot.zip");
        try (var connection = DriverManager.getConnection("jdbc:h2:file:" + directory.resolve("phase1"), "sa", "");
             var statement = connection.createStatement()) {
            for (String table : new String[]{"supplier", "product", "stock_movement", "stock_location",
                    "stock_transfer", "employee", "cashier_remittance", "independent_delivery_dispatch", "daily_stock_closing"}) {
                statement.execute("CREATE TABLE " + table + " (id BIGINT PRIMARY KEY)");
            }
            statement.execute("CREATE TABLE physical_stock_audit (id BIGINT PRIMARY KEY, product_id BIGINT)");
            statement.execute("CREATE TABLE sale (id BIGINT PRIMARY KEY, cost_at_sale NUMERIC(16,2))");
            statement.execute("CREATE TABLE location_inventory (id BIGINT PRIMARY KEY, stock_kg NUMERIC(14,3))");
            statement.execute("INSERT INTO supplier VALUES (1)");
            statement.execute("INSERT INTO stock_movement VALUES (3)");
            statement.execute("INSERT INTO sale VALUES (7, 321.45)");
            statement.execute("INSERT INTO location_inventory VALUES (2, 8.375)");
            for (int round = 0; round < 2; round++) {
                try (var reader = Files.newBufferedReader(sql)) {
                    RunScript.execute(connection, reader);
                }
            }
            assertState(statement);
            statement.execute("BACKUP TO '" + archive.toString().replace("'", "''") + "'");
        }
        assertTrue(Files.size(archive) > 0);
        Path restored = Files.createDirectory(directory.resolve("restored"));
        Restore.execute(archive.toString(), restored.toString(), "recovered");
        try (var connection = DriverManager.getConnection(
                "jdbc:h2:file:" + restored.resolve("recovered") + ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r", "sa", "");
             var statement = connection.createStatement()) {
            assertState(statement);
        }
    }

    private void assertState(Statement statement) throws Exception {
        try (var row = statement.executeQuery("SELECT cost_at_sale, legacy_cost_weight_kg FROM sale WHERE id=7")) {
            assertTrue(row.next());
            assertEquals("321.45", row.getBigDecimal(1).toPlainString());
            assertNull(row.getBigDecimal(2));
        }
        try (var row = statement.executeQuery("SELECT stock_kg, stock_version FROM location_inventory WHERE id=2")) {
            assertTrue(row.next());
            assertEquals("8.375", row.getBigDecimal(1).toPlainString());
            assertEquals(0L, row.getLong(2));
        }
        try (var row = statement.executeQuery("SELECT COUNT(*) FROM supplier_payable")) {
            assertTrue(row.next());
            assertEquals(0L, row.getLong(1));
        }
    }
}
