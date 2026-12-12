package database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Centralized database and schema initializer for the MediCare Hospital Management System.
 *
 * <p>Coordinates schema creation and verification across all four team modules:
 * {@code patients} (Member 1), {@code doctors}, {@code doctor_availability},
 * {@code appointments} (Member 2), and {@code bills} (Member 3).</p>
 */
public final class DatabaseInitializer {

    private static final Logger LOGGER = Logger.getLogger(DatabaseInitializer.class.getName());

    private static final List<String> REQUIRED_TABLES = Collections.unmodifiableList(Arrays.asList(
            "patients",
            "doctors",
            "doctor_availability",
            "appointments",
            "bills"
    ));

    private static final Map<String, String> EXPECTED_PRIMARY_KEYS;
    private static final List<ForeignKeySpec> EXPECTED_FOREIGN_KEYS;
    private static final List<IndexSpec> REQUIRED_INDEXES;

    static {
        Map<String, String> pks = new LinkedHashMap<>();
        pks.put("patients", "patient_id");
        pks.put("doctors", "doctor_id");
        pks.put("doctor_availability", "availability_id");
        pks.put("appointments", "appointment_id");
        pks.put("bills", "bill_id");
        EXPECTED_PRIMARY_KEYS = Collections.unmodifiableMap(pks);

        EXPECTED_FOREIGN_KEYS = Collections.unmodifiableList(Arrays.asList(
                new ForeignKeySpec("doctor_availability", "doctor_id", "doctors", "doctor_id"),
                new ForeignKeySpec("appointments", "patient_id", "patients", "patient_id"),
                new ForeignKeySpec("appointments", "doctor_id", "doctors", "doctor_id"),
                new ForeignKeySpec("bills", "patient_id", "patients", "patient_id"),
                new ForeignKeySpec("bills", "appointment_id", "appointments", "appointment_id")
        ));

        REQUIRED_INDEXES = Collections.unmodifiableList(Arrays.asList(
                new IndexSpec("patients", "idx_patients_full_name", "full_name"),
                new IndexSpec("patients", "idx_patients_blood_group", "blood_group"),
                new IndexSpec("doctors", "idx_doctors_specialization", "specialization"),
                new IndexSpec("doctors", "idx_doctors_department", "department"),
                new IndexSpec("doctor_availability", "idx_availability_doctor_date", "doctor_id, available_date"),
                new IndexSpec("appointments", "idx_appointments_patient", "patient_id"),
                new IndexSpec("appointments", "idx_appointments_doctor_date", "doctor_id, appointment_date"),
                new IndexSpec("appointments", "idx_appointments_status", "appointment_status"),
                new IndexSpec("bills", "idx_bills_patient", "patient_id"),
                new IndexSpec("bills", "idx_bills_status", "payment_status"),
                new IndexSpec("bills", "idx_bills_date", "bill_date")
        ));
    }

    private static final String CREATE_PATIENTS_TABLE =
            "CREATE TABLE IF NOT EXISTS patients ("
            + "patient_id INT PRIMARY KEY AUTO_INCREMENT, "
            + "full_name VARCHAR(120) NOT NULL, "
            + "age INT NOT NULL, "
            + "gender VARCHAR(20) NOT NULL, "
            + "blood_group VARCHAR(10), "
            + "contact_number VARCHAR(20) NOT NULL, "
            + "email VARCHAR(120), "
            + "address VARCHAR(255), "
            + "emergency_contact VARCHAR(20), "
            + "medical_history TEXT, "
            + "registration_date TIMESTAMP DEFAULT CURRENT_TIMESTAMP, "
            + "UNIQUE KEY uk_patients_contact (contact_number)"
            + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4";

    private static final String CREATE_DOCTORS_TABLE =
            "CREATE TABLE IF NOT EXISTS doctors ("
            + "doctor_id INT PRIMARY KEY AUTO_INCREMENT, "
            + "doctor_name VARCHAR(100) NOT NULL, "
            + "specialization VARCHAR(100) NOT NULL, "
            + "qualification VARCHAR(100), "
            + "experience INT NOT NULL DEFAULT 0, "
            + "contact_number VARCHAR(20) NOT NULL, "
            + "email VARCHAR(100), "
            + "department VARCHAR(100), "
            + "consultation_fee DECIMAL(10,2) NOT NULL DEFAULT 0.00, "
            + "availability_status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE', "
            + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, "
            + "UNIQUE KEY uk_doctors_contact (contact_number), "
            + "UNIQUE KEY uk_doctors_email (email)"
            + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4";

    private static final String CREATE_DOCTOR_AVAILABILITY_TABLE =
            "CREATE TABLE IF NOT EXISTS doctor_availability ("
            + "availability_id INT PRIMARY KEY AUTO_INCREMENT, "
            + "doctor_id INT NOT NULL, "
            + "available_date DATE NOT NULL, "
            + "start_time TIME NOT NULL, "
            + "end_time TIME NOT NULL, "
            + "is_available BOOLEAN NOT NULL DEFAULT TRUE, "
            + "CONSTRAINT fk_availability_doctor FOREIGN KEY (doctor_id) "
            + "REFERENCES doctors(doctor_id) ON DELETE CASCADE ON UPDATE CASCADE, "
            + "CONSTRAINT chk_availability_time CHECK (end_time > start_time)"
            + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4";

    private static final String CREATE_APPOINTMENTS_TABLE =
            "CREATE TABLE IF NOT EXISTS appointments ("
            + "appointment_id INT PRIMARY KEY AUTO_INCREMENT, "
            + "patient_id INT NOT NULL, "
            + "doctor_id INT NOT NULL, "
            + "appointment_date DATE NOT NULL, "
            + "appointment_time TIME NOT NULL, "
            + "appointment_reason VARCHAR(255) NOT NULL, "
            + "appointment_status VARCHAR(30) NOT NULL DEFAULT 'SCHEDULED', "
            + "status VARCHAR(30) GENERATED ALWAYS AS (appointment_status) VIRTUAL, "
            + "notes TEXT, "
            + "booking_date TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, "
            + "active_slot_doctor_id INT GENERATED ALWAYS AS ("
            + "CASE WHEN appointment_status IN ('SCHEDULED', 'CONFIRMED', 'RESCHEDULED') THEN doctor_id ELSE NULL END"
            + ") STORED, "
            + "active_slot_date DATE GENERATED ALWAYS AS ("
            + "CASE WHEN appointment_status IN ('SCHEDULED', 'CONFIRMED', 'RESCHEDULED') THEN appointment_date ELSE NULL END"
            + ") STORED, "
            + "active_slot_time TIME GENERATED ALWAYS AS ("
            + "CASE WHEN appointment_status IN ('SCHEDULED', 'CONFIRMED', 'RESCHEDULED') THEN appointment_time ELSE NULL END"
            + ") STORED, "
            + "CONSTRAINT fk_appointments_patient FOREIGN KEY (patient_id) "
            + "REFERENCES patients(patient_id) ON DELETE RESTRICT, "
            + "CONSTRAINT fk_appointments_doctor FOREIGN KEY (doctor_id) "
            + "REFERENCES doctors(doctor_id) ON DELETE RESTRICT, "
            + "UNIQUE KEY uk_appointments_active_slot (active_slot_doctor_id, active_slot_date, active_slot_time)"
            + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4";

    private static final String CREATE_BILLS_TABLE =
            "CREATE TABLE IF NOT EXISTS bills ("
            + "bill_id INT PRIMARY KEY AUTO_INCREMENT, "
            + "patient_id INT NOT NULL, "
            + "appointment_id INT NULL, "
            + "consultation_fee DECIMAL(10,2) NOT NULL, "
            + "additional_charges DECIMAL(10,2) NOT NULL DEFAULT 0.00, "
            + "discount DECIMAL(10,2) NOT NULL DEFAULT 0.00, "
            + "tax_amount DECIMAL(10,2) NOT NULL DEFAULT 0.00, "
            + "total_amount DECIMAL(10,2) NOT NULL, "
            + "paid_amount DECIMAL(10,2) NOT NULL DEFAULT 0.00, "
            + "balance_amount DECIMAL(10,2) NOT NULL, "
            + "payment_status VARCHAR(30) NOT NULL DEFAULT 'UNPAID', "
            + "payment_method VARCHAR(30) NULL, "
            + "bill_date TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, "
            + "CONSTRAINT fk_bills_patient FOREIGN KEY (patient_id) "
            + "REFERENCES patients(patient_id) ON DELETE RESTRICT ON UPDATE CASCADE, "
            + "CONSTRAINT fk_bills_appointment FOREIGN KEY (appointment_id) "
            + "REFERENCES appointments(appointment_id) ON DELETE RESTRICT ON UPDATE CASCADE, "
            + "CONSTRAINT uq_bills_appointment UNIQUE (appointment_id), "
            + "CONSTRAINT chk_bills_amounts CHECK ("
            + "consultation_fee >= 0 AND additional_charges >= 0 AND discount >= 0 "
            + "AND tax_amount >= 0 AND total_amount >= 0 AND paid_amount >= 0 AND balance_amount >= 0)"
            + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4";

    private DatabaseInitializer() {
        // Utility class; prevent instantiation.
    }

    /**
     * Immutable specification for a foreign key relationship check.
     */
    private static final class ForeignKeySpec {
        private final String tableName;
        private final String columnName;
        private final String referencedTable;
        private final String referencedColumn;

        private ForeignKeySpec(String tableName, String columnName,
                               String referencedTable, String referencedColumn) {
            this.tableName = tableName;
            this.columnName = columnName;
            this.referencedTable = referencedTable;
            this.referencedColumn = referencedColumn;
        }
    }

    /**
     * Immutable specification for a required database index.
     */
    private static final class IndexSpec {
        private final String tableName;
        private final String indexName;
        private final String columnsSql;

        private IndexSpec(String tableName, String indexName, String columnsSql) {
            this.tableName = tableName;
            this.indexName = indexName;
            this.columnsSql = columnsSql;
        }
    }

    /**
     * Initializes the {@code hospital_management} database, tables, constraints, and indexes,
     * and verifies schema integrity.
     *
     * @return {@code true} if initialization and schema verification both succeed
     * @throws SQLException if MySQL connectivity or DDL execution fails
     */
    public static boolean initializeDatabase() throws SQLException {
        String dbName = validateIdentifier(DBConnection.getDatabaseName());
        System.out.println("[DatabaseInitializer] Verifying MySQL server connectivity...");

        ensureDatabaseExists(dbName);

        try (Connection conn = DBConnection.getConnection()) {
            if (conn == null || !conn.isValid(3)) {
                throw new SQLException("Unable to establish a valid connection to database '" + dbName + "'.");
            }
            System.out.println("[DatabaseInitializer] Connected to database '" + dbName + "'.");

            createTables(conn);
            ensureIndexesExist(conn);

            List<String> issues = verifySchemaInternal(conn, dbName);
            if (!issues.isEmpty()) {
                for (String issue : issues) {
                    System.out.println("[DatabaseInitializer] Schema issue: " + issue);
                }
                throw new SQLException("Schema verification failed with " + issues.size() + " issue(s): "
                        + String.join("; ", issues));
            }

            System.out.println("[DatabaseInitializer] All 5 tables, primary keys, foreign keys, and indexes verified.");
            return true;
        } catch (SQLException ex) {
            LOGGER.log(Level.SEVERE, "Database initialization error: " + ex.getMessage(), ex);
            throw ex;
        }
    }

    /**
     * Verifies whether the database schema (tables, primary keys, foreign keys, and indexes)
     * is complete and valid without modifying any objects.
     *
     * @return list of validation issues (empty when schema is healthy)
     * @throws SQLException if querying metadata fails
     */
    public static List<String> verifySchema() throws SQLException {
        String dbName = validateIdentifier(DBConnection.getDatabaseName());
        try (Connection conn = DBConnection.getConnection()) {
            return verifySchemaInternal(conn, dbName);
        }
    }

    private static void ensureDatabaseExists(String dbName) throws SQLException {
        try (Connection serverConn = DBConnection.getServerConnection();
             Statement stmt = serverConn.createStatement()) {
            stmt.executeUpdate(
                    "CREATE DATABASE IF NOT EXISTS `" + dbName
                    + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
            System.out.println("[DatabaseInitializer] Database '" + dbName + "' is ready.");
        } catch (SQLException ex) {
            // If user lacks CREATE DATABASE privilege but schema already exists, verify direct DB access.
            if (ex.getErrorCode() == 1044 || ex.getErrorCode() == 1227) {
                LOGGER.log(Level.WARNING,
                        "Insufficient privileges to create database '" + dbName + "'; checking direct access.", ex);
                try (Connection directConn = DBConnection.getConnection()) {
                    if (directConn != null && directConn.isValid(3)) {
                        System.out.println("[DatabaseInitializer] Using pre-provisioned database '" + dbName + "'.");
                        return;
                    }
                }
            }
            throw new SQLException("Failed to verify or create database '" + dbName + "': " + ex.getMessage(),
                    ex.getSQLState(), ex.getErrorCode(), ex);
        }
    }

    private static void createTables(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.executeUpdate(CREATE_PATIENTS_TABLE);
            stmt.executeUpdate(CREATE_DOCTORS_TABLE);
            stmt.executeUpdate(CREATE_DOCTOR_AVAILABILITY_TABLE);
            stmt.executeUpdate(CREATE_APPOINTMENTS_TABLE);
            stmt.executeUpdate(CREATE_BILLS_TABLE);
        }
    }

    private static void ensureIndexesExist(Connection conn) throws SQLException {
        String dbName = validateIdentifier(DBConnection.getDatabaseName());
        for (IndexSpec idx : REQUIRED_INDEXES) {
            if (!indexExists(conn, dbName, idx.tableName, idx.indexName)) {
                String sql = "CREATE INDEX `" + idx.indexName + "` ON `" + idx.tableName
                        + "` (" + idx.columnsSql + ")";
                try (Statement stmt = conn.createStatement()) {
                    stmt.executeUpdate(sql);
                }
            }
        }
    }

    private static List<String> verifySchemaInternal(Connection conn, String dbName) throws SQLException {
        List<String> issues = new ArrayList<>();

        for (String table : REQUIRED_TABLES) {
            if (!tableExists(conn, dbName, table)) {
                issues.add("Missing table: " + table);
                continue;
            }
            String expectedPk = EXPECTED_PRIMARY_KEYS.get(table);
            if (!primaryKeyMatches(conn, dbName, table, expectedPk)) {
                issues.add("Missing or mismatched primary key on " + table + " (expected " + expectedPk + ")");
            }
        }

        for (ForeignKeySpec fk : EXPECTED_FOREIGN_KEYS) {
            if (!foreignKeyExists(conn, dbName, fk)) {
                issues.add("Missing foreign key: " + fk.tableName + "." + fk.columnName
                        + " -> " + fk.referencedTable + "." + fk.referencedColumn);
            }
        }

        for (IndexSpec idx : REQUIRED_INDEXES) {
            if (!indexExists(conn, dbName, idx.tableName, idx.indexName)) {
                issues.add("Missing index: " + idx.indexName + " on " + idx.tableName);
            }
        }

        return issues;
    }

    private static boolean tableExists(Connection conn, String dbName, String tableName) throws SQLException {
        String sql = "SELECT 1 FROM INFORMATION_SCHEMA.TABLES "
                + "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? LIMIT 1";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, dbName);
            ps.setString(2, tableName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static boolean primaryKeyMatches(Connection conn, String dbName,
                                             String tableName, String expectedColumn) throws SQLException {
        String sql = "SELECT kcu.COLUMN_NAME "
                + "FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc "
                + "JOIN INFORMATION_SCHEMA.KEY_COLUMN_USAGE kcu "
                + "  ON tc.CONSTRAINT_SCHEMA = kcu.CONSTRAINT_SCHEMA "
                + " AND tc.TABLE_NAME = kcu.TABLE_NAME "
                + " AND tc.CONSTRAINT_NAME = kcu.CONSTRAINT_NAME "
                + "WHERE tc.CONSTRAINT_SCHEMA = ? "
                + "  AND tc.TABLE_NAME = ? "
                + "  AND tc.CONSTRAINT_TYPE = 'PRIMARY KEY'";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, dbName);
            ps.setString(2, tableName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && expectedColumn.equalsIgnoreCase(rs.getString("COLUMN_NAME"));
            }
        }
    }

    private static boolean foreignKeyExists(Connection conn, String dbName, ForeignKeySpec fk) throws SQLException {
        String sql = "SELECT 1 FROM INFORMATION_SCHEMA.KEY_COLUMN_USAGE "
                + "WHERE CONSTRAINT_SCHEMA = ? "
                + "  AND TABLE_NAME = ? "
                + "  AND COLUMN_NAME = ? "
                + "  AND REFERENCED_TABLE_NAME = ? "
                + "  AND REFERENCED_COLUMN_NAME = ? "
                + "LIMIT 1";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, dbName);
            ps.setString(2, fk.tableName);
            ps.setString(3, fk.columnName);
            ps.setString(4, fk.referencedTable);
            ps.setString(5, fk.referencedColumn);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static boolean indexExists(Connection conn, String dbName,
                                       String tableName, String indexName) throws SQLException {
        String sql = "SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS "
                + "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? AND INDEX_NAME = ? LIMIT 1";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, dbName);
            ps.setString(2, tableName);
            ps.setString(3, indexName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static String validateIdentifier(String identifier) throws SQLException {
        if (identifier == null || !identifier.matches("[A-Za-z0-9_]+")) {
            throw new SQLException("Invalid database identifier: " + identifier, "42000");
        }
        return identifier;
    }
}
