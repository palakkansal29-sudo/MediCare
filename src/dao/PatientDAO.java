package dao;

import exception.HospitalException;
import model.Patient;
import validation.PatientValidator;

import java.io.FileInputStream;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Properties;
import java.util.stream.Collectors;
import java.util.Scanner;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Data Access Object (DAO) responsible for all MySQL persistence operations
 * for the Patient Management module (Member 1).
 *
 * <p>Database Connectivity Contract:
 * Automatically delegates to Member 3's {@code database.DBConnection#getConnection()}
 * when present on the classpath. If Member 3's class is not yet available, falls back
 * to {@code config/db.properties} (or {@code db.properties}) or environment variables
 * ({@code HMS_DB_URL}, {@code HMS_DB_USERNAME}, {@code HMS_DB_PASSWORD}) without
 * hardcoding credentials in source code.</p>
 */
public class PatientDAO {

    private static final Logger LOGGER = Logger.getLogger(PatientDAO.class.getName());
    private static final String DEFAULT_DB_URL =
            "jdbc:mysql://localhost:3306/hospital_management?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
    private static final String MYSQL_DRIVER = "com.mysql.cj.jdbc.Driver";

    private static final String INSERT_PATIENT_SQL =
            "INSERT INTO patients (full_name, age, gender, blood_group, contact_number, "
            + "email, address, emergency_contact, medical_history) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private static final String CHECK_DUPLICATE_SQL =
            "SELECT patient_id FROM patients WHERE patient_id <> ? "
            + "AND (contact_number = ? OR (? IS NOT NULL AND ? <> '' AND LOWER(email) = LOWER(?))) "
            + "LIMIT 1";

    private static final String SELECT_REG_DATE_SQL =
            "SELECT registration_date FROM patients WHERE patient_id = ?";

    private static final String UPDATE_PATIENT_SQL =
            "UPDATE patients SET full_name = ?, age = ?, gender = ?, blood_group = ?, "
            + "contact_number = ?, email = ?, address = ?, emergency_contact = ?, "
            + "medical_history = ? WHERE patient_id = ?";

    private static final String DELETE_PATIENT_SQL =
            "DELETE FROM patients WHERE patient_id = ?";

    private static final String EXISTS_BY_ID_SQL =
            "SELECT 1 FROM patients WHERE patient_id = ? LIMIT 1";

    private static final String SELECT_ALL_PATIENTS_SQL =
            "SELECT patient_id, full_name, age, gender, blood_group, contact_number, "
            + "email, address, emergency_contact, medical_history, registration_date "
            + "FROM patients ORDER BY patient_id ASC";

    private static final String SELECT_PATIENT_BY_ID_SQL =
            "SELECT patient_id, full_name, age, gender, blood_group, contact_number, "
            + "email, address, emergency_contact, medical_history, registration_date "
            + "FROM patients WHERE patient_id = ?";

    private static final String COUNT_PATIENTS_SQL =
            "SELECT COUNT(*) FROM patients";

    private final String customUrl;
    private final String customUsername;
    private final String customPassword;

    /**
     * Creates a PatientDAO using Member 3's {@code database.DBConnection} when
     * available, or configured properties/environment variables otherwise.
     */
    public PatientDAO() {
        this(null, null, null);
    }

    /**
     * Creates a PatientDAO with explicit connection parameters (primarily for
     * configuration injection or automated tests).
     *
     * @param customUrl      JDBC connection URL
     * @param customUsername database username
     * @param customPassword database password
     */
    public PatientDAO(String customUrl, String customUsername, String customPassword) {
        this.customUrl = customUrl;
        this.customUsername = customUsername;
        this.customPassword = customPassword;
    }

    /**
     * Acquires a JDBC {@link Connection} to the MySQL database.
     *
     * @return an open JDBC connection
     * @throws SQLException if driver loading, configuration, or MySQL connection fails
     */
    protected Connection getConnection() throws SQLException {
        if (this.customUrl != null && this.customUsername != null && this.customPassword != null) {
            return openDirectConnection(this.customUrl, this.customUsername, this.customPassword);
        }

        // Prefer Member 3's shared database.DBConnection when available
        try {
            Class<?> dbConnClass = Class.forName("database.DBConnection");
            Method getConnMethod = dbConnClass.getMethod("getConnection");
            Object result = getConnMethod.invoke(null);
            if (result instanceof Connection) {
                return (Connection) result;
            }
        } catch (ClassNotFoundException ignored) {
            // Member 3's DBConnection is not yet present on classpath; use configured fallback
        } catch (InvocationTargetException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof SQLException) {
                throw (SQLException) cause;
            }
            throw new SQLException("Failed to acquire connection from database.DBConnection: "
                    + (cause != null ? cause.getMessage() : ex.getMessage()), cause);
        } catch (ReflectiveOperationException ex) {
            throw new SQLException("Incompatible database.DBConnection signature: " + ex.getMessage(), ex);
        }

        Properties props = loadFallbackProperties();
        String url = firstNonBlank(
                firstNonBlank(System.getenv("DB_URL"), System.getenv("HMS_DB_URL"), null),
                props.getProperty("db.url"),
                DEFAULT_DB_URL);
        String username = firstNonBlank(
                firstNonBlank(System.getenv("DB_USERNAME"), System.getenv("DB_USER"), null),
                firstNonBlank(System.getenv("HMS_DB_USERNAME"), System.getenv("HMS_DB_USER"), null),
                props.getProperty("db.username"));
        String password = System.getenv("DB_PASSWORD");
        if (password == null) {
            password = System.getenv("HMS_DB_PASSWORD");
        }
        if (password == null) {
            password = props.getProperty("db.password");
        }

        if (username == null || username.trim().isEmpty() || password == null) {
            throw new SQLException(
                    "Database credentials are not configured. Ensure Member 3's database.DBConnection "
                    + "is present, or configure config/db.properties (db.url, db.username, db.password) "
                    + "or environment variables DB_USERNAME/DB_PASSWORD (or HMS_DB_USERNAME/HMS_DB_PASSWORD).");
        }

        return openDirectConnection(url, username.trim(), password);
    }

    private Connection openDirectConnection(String url, String username, String password) throws SQLException {
        try {
            Class.forName(MYSQL_DRIVER);
        } catch (ClassNotFoundException ex) {
            throw new SQLException(
                    "MySQL JDBC driver (" + MYSQL_DRIVER + ") not found on classpath. "
                    + "Include mysql-connector-j-*.jar when running the application.", ex);
        }
        return DriverManager.getConnection(url, username, password);
    }

    private Properties loadFallbackProperties() {
        Properties props = new Properties();
        Path[] candidates = {
            Paths.get("config", "db.properties"),
            Paths.get("db.properties")
        };
        for (Path path : candidates) {
            if (Files.exists(path)) {
                try (FileInputStream fis = new FileInputStream(path.toFile())) {
                    props.load(fis);
                    break;
                } catch (IOException ex) {
                    LOGGER.log(Level.WARNING, "Could not read database properties from " + path, ex);
                }
            }
        }
        return props;
    }

    private static String firstNonBlank(String first, String second, String third) {
        if (first != null && !first.trim().isEmpty()) {
            return first.trim();
        }
        if (second != null && !second.trim().isEmpty()) {
            return second.trim();
        }
        return third;
    }

    /**
     * Registers a new patient atomically inside a JDBC transaction.
     * Prevents duplicate contact numbers or email addresses and captures the
     * MySQL-generated {@code patient_id} and {@code registration_date}.
     *
     * @param patient patient record to persist
     * @return the persisted {@link Patient} populated with generated ID and registration timestamp
     * @throws SQLException      if a database error occurs
     * @throws HospitalException if required patient data is missing or duplicates an existing record
     */
    public Patient registerPatient(Patient patient) throws SQLException {
        PatientValidator.validatePatient(patient);

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            if (hasDuplicateContactOrEmail(conn, 0, patient.getContactNumber(), patient.getEmail())) {
                throw new HospitalException(
                        "A patient with this contact number or email is already registered.");
            }

            int generatedId;
            try (PreparedStatement ps = conn.prepareStatement(INSERT_PATIENT_SQL, Statement.RETURN_GENERATED_KEYS)) {
                bindPatientFields(ps, patient);

                int affectedRows = ps.executeUpdate();
                if (affectedRows == 0) {
                    throw new SQLException("Creating patient failed; no rows inserted.");
                }

                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (keys.next()) {
                        generatedId = keys.getInt(1);
                    } else {
                        throw new SQLException("Creating patient failed; no generated ID returned.");
                    }
                }
            }

            patient.setPatientId(generatedId);
            try (PreparedStatement datePs = conn.prepareStatement(SELECT_REG_DATE_SQL)) {
                datePs.setInt(1, generatedId);
                try (ResultSet rs = datePs.executeQuery()) {
                    if (rs.next()) {
                        patient.setRegistrationDate(formatTimestamp(rs.getTimestamp("registration_date")));
                    }
                }
            }

            conn.commit();
            return patient;
        } catch (SQLException | RuntimeException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    /**
     * Updates an existing patient's record inside a JDBC transaction.
     * Verifies existence first, rejects duplicate contact/email conflicts with other
     * patients, and updates only the row matching {@code patient.getPatientId()}.
     *
     * @param patient updated patient state with valid {@code patientId}
     * @return {@code true} if the record existed and was updated, {@code false} if not found
     * @throws SQLException             if a database error occurs
     * @throws IllegalArgumentException if {@code patient} is null or ID is non-positive
     * @throws HospitalException        if updated contact/email conflicts with another patient
     */
    public boolean updatePatient(Patient patient) throws SQLException {
        if (patient == null) {
            throw new IllegalArgumentException("Patient details cannot be null.");
        }
        PatientValidator.validatePatientId(patient.getPatientId());
        PatientValidator.validatePatient(patient);

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            if (!existsInConnection(conn, patient.getPatientId())) {
                conn.rollback();
                return false;
            }

            if (hasDuplicateContactOrEmail(conn, patient.getPatientId(),
                    patient.getContactNumber(), patient.getEmail())) {
                throw new HospitalException(
                        "Another patient already uses this contact number or email.");
            }

            int updatedRows;
            try (PreparedStatement ps = conn.prepareStatement(UPDATE_PATIENT_SQL)) {
                bindPatientFields(ps, patient);
                ps.setInt(10, patient.getPatientId());
                updatedRows = ps.executeUpdate();
            }

            conn.commit();
            return updatedRows > 0;
        } catch (SQLException | RuntimeException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    private void bindPatientFields(PreparedStatement ps, Patient patient) throws SQLException {
        ps.setString(1, patient.getFullName().trim());
        ps.setInt(2, patient.getAge());
        ps.setString(3, safeRequired(patient.getGender(), "Other"));
        setNullableString(ps, 4, patient.getBloodGroup());
        ps.setString(5, patient.getContactNumber().trim());
        setNullableString(ps, 6, patient.getEmail());
        setNullableString(ps, 7, patient.getAddress());
        setNullableString(ps, 8, patient.getEmergencyContact());
        setNullableString(ps, 9, patient.getMedicalHistory());
    }

    private boolean existsInConnection(Connection conn, int patientId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(EXISTS_BY_ID_SQL)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private boolean hasDuplicateContactOrEmail(Connection conn, int excludedPatientId,
                                               String contactNumber, String email) throws SQLException {
        String cleanPhone = contactNumber != null ? contactNumber.trim() : "";
        String cleanEmail = email != null ? email.trim() : "";
        try (PreparedStatement ps = conn.prepareStatement(CHECK_DUPLICATE_SQL)) {
            ps.setInt(1, excludedPatientId);
            ps.setString(2, cleanPhone);
            ps.setString(3, cleanEmail);
            ps.setString(4, cleanEmail);
            ps.setString(5, cleanEmail);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /**
     * Deletes a patient record by ID inside a JDBC transaction.
     * Verifies existence before deletion and handles nonexistent IDs or
     * referential integrity constraints safely.
     *
     * @param patientId primary key of the patient to delete
     * @return {@code true} if deleted, {@code false} if the patient does not exist
     * @throws SQLException             if a database error occurs
     * @throws IllegalArgumentException if {@code patientId <= 0}
     * @throws HospitalException        if dependent records prevent deletion
     */
    public boolean deletePatient(int patientId) throws SQLException {
        PatientValidator.validatePatientId(patientId);

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            if (!existsInConnection(conn, patientId)) {
                conn.rollback();
                return false;
            }

            int deletedRows;
            try (PreparedStatement ps = conn.prepareStatement(DELETE_PATIENT_SQL)) {
                ps.setInt(1, patientId);
                deletedRows = ps.executeUpdate();
            }

            conn.commit();
            return deletedRows > 0;
        } catch (SQLIntegrityConstraintViolationException ex) {
            rollbackQuietly(conn);
            throw new HospitalException(
                    "Cannot delete Patient ID " + patientId
                    + " because linked hospital records (appointments/billing) reference this patient.");
        } catch (SQLException | RuntimeException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    /**
     * Checks whether a patient with the specified ID exists in MySQL.
     *
     * @param patientId patient primary key
     * @return {@code true} if the patient exists, {@code false} otherwise
     * @throws SQLException if a database error occurs
     */
    public boolean isPatientIdExists(int patientId) throws SQLException {
        if (patientId <= 0) {
            return false;
        }
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(EXISTS_BY_ID_SQL)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /**
     * Retrieves a single patient record from MySQL by primary key.
     *
     * @param patientId unique patient ID (must be positive)
     * @return matching {@link Patient}, or {@code null} if no record exists
     * @throws SQLException             if a database query error occurs
     * @throws IllegalArgumentException if {@code patientId <= 0}
     */
    public Patient getPatientById(int patientId) throws SQLException {
        PatientValidator.validatePatientId(patientId);
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_PATIENT_BY_ID_SQL)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapResultSetToPatient(rs) : null;
            }
        }
    }

    /**
     * Returns the total number of registered patients in MySQL.
     *
     * @return total patient record count
     * @throws SQLException if a database error occurs
     */
    public int getPatientCount() throws SQLException {
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(COUNT_PATIENTS_SQL);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    /**
     * Retrieves all registered patients from MySQL ordered by {@code patient_id}.
     *
     * @return list of all {@link Patient} records (empty list if none exist)
     * @throws SQLException if a database query error occurs
     */
    public List<Patient> getAllPatients() throws SQLException {
        List<Patient> patients = new ArrayList<>();
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_ALL_PATIENTS_SQL);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                patients.add(mapResultSetToPatient(rs));
            }
        }
        return patients;
    }

    /**
     * Filters patients by blood group using the Java Stream API.
     *
     * @param bloodGroup target blood group (e.g., {@code O+})
     * @return matching patients
     * @throws SQLException if database retrieval fails
     */
    public List<Patient> filterPatientsByBloodGroup(String bloodGroup) throws SQLException {
        if (bloodGroup == null || bloodGroup.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String target = bloodGroup.trim();
        return getAllPatients().stream()
                .filter(p -> p.getBloodGroup() != null && p.getBloodGroup().equalsIgnoreCase(target))
                .collect(Collectors.toList());
    }

    /**
     * Filters patients whose age falls within {@code [minAge, maxAge]} inclusive.
     *
     * @param minAge minimum age
     * @param maxAge maximum age
     * @return matching patients
     * @throws SQLException if database retrieval fails
     */
    public List<Patient> filterPatientsByAgeRange(int minAge, int maxAge) throws SQLException {
        PatientValidator.validateAge(minAge);
        PatientValidator.validateAge(maxAge);
        if (minAge > maxAge) {
            throw new IllegalArgumentException("Minimum age cannot exceed maximum age.");
        }
        return getAllPatients().stream()
                .filter(p -> p.getAge() >= minAge && p.getAge() <= maxAge)
                .collect(Collectors.toList());
    }

    /**
     * Filters patients by gender using a case-insensitive stream predicate.
     *
     * @param gender target gender
     * @return matching patients
     * @throws SQLException if database retrieval fails
     */
    public List<Patient> filterPatientsByGender(String gender) throws SQLException {
        if (gender == null || gender.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String target = gender.trim();
        return getAllPatients().stream()
                .filter(p -> p.getGender() != null && p.getGender().equalsIgnoreCase(target))
                .collect(Collectors.toList());
    }

    /**
     * Returns all patients sorted alphabetically by full name using {@link Patient#compareTo(Patient)}.
     *
     * @return sorted list of patients
     * @throws SQLException if database retrieval fails
     */
    public List<Patient> sortPatientsByName() throws SQLException {
        List<Patient> patients = getAllPatients();
        Collections.sort(patients);
        return patients;
    }

    /**
     * Returns all patients sorted by age ascending, then patient ID ascending.
     *
     * @return sorted list of patients
     * @throws SQLException if database retrieval fails
     */
    public List<Patient> sortPatientsByAge() throws SQLException {
        return getAllPatients().stream()
                .sorted(Comparator.comparingInt(Patient::getAge).thenComparingInt(Patient::getPatientId))
                .collect(Collectors.toList());
    }

    /**
     * Aggregates patient counts grouped by blood group using Stream collectors.
     *
     * @return map of blood group to patient count
     * @throws SQLException if database retrieval fails
     */
    public Map<String, Long> countPatientsByBloodGroup() throws SQLException {
        return getAllPatients().stream()
                .collect(Collectors.groupingBy(
                        p -> (p.getBloodGroup() == null || p.getBloodGroup().trim().isEmpty())
                                ? "Unspecified"
                                : p.getBloodGroup().trim().toUpperCase(),
                        Collectors.counting()));
    }

    /**
     * Prints a formatted tabular view of patients with masked sensitive contact data.
     *
     * @param patients list of patients to render
     */
    public static void displayPatientsTable(List<Patient> patients) {
        if (patients == null || patients.isEmpty()) {
            System.out.println("No patient records found in the database.");
            return;
        }

        String divider = "+------+----------------------+-----+--------+-------+----------------+---------------------+";
        System.out.println(divider);
        System.out.printf("| %-4s | %-20s | %-3s | %-6s | %-5s | %-14s | %-19s |%n",
                "ID", "Full Name", "Age", "Gender", "Blood", "Contact", "Registration Date");
        System.out.println(divider);

        Iterator<Patient> iterator = patients.iterator();
        while (iterator.hasNext()) {
            Patient p = iterator.next();
            System.out.printf("| %-4d | %-20s | %-3d | %-6s | %-5s | %-14s | %-19s |%n",
                    p.getPatientId(),
                    truncate(p.getFullName(), 20),
                    p.getAge(),
                    truncate(p.getGender(), 6),
                    truncate(p.getBloodGroup(), 5),
                    truncate(Patient.maskContact(p.getContactNumber()), 14),
                    truncate(p.getRegistrationDate(), 19));
        }
        System.out.println(divider);
        System.out.println("Displayed Records: " + patients.size());
    }

    private static String truncate(String value, int maxLength) {
        if (value == null || value.trim().isEmpty()) {
            return "N/A";
        }
        String trimmed = value.trim();
        if (trimmed.length() <= maxLength) {
            return trimmed;
        }
        return trimmed.substring(0, Math.max(0, maxLength - 3)) + "...";
    }


    /**
     * Maps the current row of a {@link ResultSet} into a {@link Patient} object.
     *
     * @param rs active ResultSet positioned at a valid row
     * @return mapped {@link Patient} instance
     * @throws SQLException if column retrieval fails
     */
    protected Patient mapResultSetToPatient(ResultSet rs) throws SQLException {
        int id = rs.getInt("patient_id");
        String fullName = rs.getString("full_name");
        int age = rs.getInt("age");
        String gender = rs.getString("gender");
        String bloodGroup = rs.getString("blood_group");
        String contactNumber = rs.getString("contact_number");
        String email = rs.getString("email");
        String address = rs.getString("address");
        String emergencyContact = rs.getString("emergency_contact");
        String medicalHistory = rs.getString("medical_history");
        String registrationDate = formatTimestamp(rs.getTimestamp("registration_date"));

        return new Patient(id, fullName, age, gender, bloodGroup, contactNumber,
                email, address, emergencyContact, medicalHistory, registrationDate);
    }

    private static void setNullableString(PreparedStatement ps, int index, String value) throws SQLException {
        if (value == null || value.trim().isEmpty()) {
            ps.setNull(index, Types.VARCHAR);
        } else {
            ps.setString(index, value.trim());
        }
    }

    private static String safeRequired(String value, String fallback) {
        return (value == null || value.trim().isEmpty()) ? fallback : value.trim();
    }

    private static String formatTimestamp(Timestamp ts) {
        if (ts == null) {
            return "";
        }
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(ts);
    }

    private static void rollbackQuietly(Connection conn) {
        if (conn != null) {
            try {
                conn.rollback();
            } catch (SQLException ex) {
                LOGGER.log(Level.SEVERE, "Transaction rollback failed", ex);
            }
        }
    }

    private static void restoreAndClose(Connection conn, boolean originalAutoCommit) {
        if (conn != null) {
            try {
                conn.setAutoCommit(originalAutoCommit);
            } catch (SQLException ex) {
                LOGGER.log(Level.WARNING, "Failed to restore autoCommit", ex);
            }
            try {
                conn.close();
            } catch (SQLException ex) {
                LOGGER.log(Level.WARNING, "Failed to close JDBC connection", ex);
            }
        }
    }

    /**
     * Public integration entry point for Member 4's main application menu
     * ({@code HospitalApplication} / {@code Main}).
     */
    public static void showPatientMenu() {
        showPatientMenu(new Scanner(System.in));
    }

    /**
     * Launches the interactive Patient Management console menu using a shared {@link Scanner}.
     *
     * @param scanner shared console input scanner owned by the caller
     */
    public static void showPatientMenu(Scanner scanner) {
        if (scanner == null) {
            scanner = new Scanner(System.in);
        }
        new PatientDAO().launchPatientMenu(scanner);
    }

    /**
     * Instance menu runner supporting Member 1's Patient Management operations.
     *
     * @param scanner shared console input scanner
     */
    public void launchPatientMenu(Scanner scanner) {
        while (true) {
            System.out.println("\n========== PATIENT MANAGEMENT ==========");
            System.out.println("1. Register New Patient");
            System.out.println("2. View All Patients");
            System.out.println("3. Search Patient by ID");
            System.out.println("4. Update Patient");
            System.out.println("5. Delete Patient");
            System.out.println("6. Display Total Patients");
            System.out.println("7. Filter Patients");
            System.out.println("8. Sort Patients");
            System.out.println("9. Return to Main Menu");

            int choice;
            try {
                choice = PatientValidator.readIntInRange(scanner, "Enter your choice (1-9): ", 1, 9);
            } catch (IllegalArgumentException ex) {
                System.out.println("Menu aborted: " + ex.getMessage());
                return;
            }

            if (choice == 9) {
                System.out.println("Returning to Main Menu...");
                return;
            }

            try {
                switch (choice) {
                    case 1:
                        handleRegisterPatient(scanner);
                        break;
                    case 2:
                        handleViewAllPatients();
                        break;
                    case 3:
                        handleSearchPatientById(scanner);
                        break;
                    case 4:
                        handleUpdatePatient(scanner);
                        break;
                    case 5:
                        handleDeletePatient(scanner);
                        break;
                    case 6:
                        System.out.println("Total Registered Patients: " + getPatientCount());
                        break;
                    case 7:
                        handleFilterPatients(scanner);
                        break;
                    case 8:
                        handleSortPatients(scanner);
                        break;
                    default:
                        System.out.println("Invalid choice. Please select a valid option.");
                }
            } catch (SQLTimeoutException | SQLNonTransientConnectionException | SQLRecoverableException ex) {
                LOGGER.warning("MySQL connection failure [SQLState=" + ex.getSQLState() + ", code=" + ex.getErrorCode() + "]: " + ex.getMessage());
                LOGGER.log(Level.FINE, "Connection exception stack trace", ex);
                System.out.println("Database connection unavailable. Please verify MySQL Server is running and credentials are configured.");
            } catch (SQLIntegrityConstraintViolationException ex) {
                LOGGER.warning("Database constraint violation [SQLState=" + ex.getSQLState() + ", code=" + ex.getErrorCode() + "]: " + ex.getMessage());
                LOGGER.log(Level.FINE, "Constraint violation stack trace", ex);
                System.out.println("Data conflict: Operation violates database uniqueness or referential constraints.");
            } catch (SQLException ex) {
                LOGGER.warning("SQL failure [SQLState=" + ex.getSQLState() + ", code=" + ex.getErrorCode() + "]: " + ex.getMessage());
                LOGGER.log(Level.FINE, "SQL exception stack trace", ex);
                System.out.println("Database operation failed: " + formatFriendlySqlMessage(ex));
            } catch (HospitalException | IllegalArgumentException | NoSuchElementException ex) {
                System.out.println("Validation / Operation Error: " + ex.getMessage());
            }
        }
    }

    private static String formatFriendlySqlMessage(SQLException ex) {
        String msg = ex.getMessage();
        if (msg == null || msg.trim().isEmpty()) {
            return "Unexpected SQL error (code " + ex.getErrorCode() + ").";
        }
        return msg;
    }

    private void handleRegisterPatient(Scanner scanner) throws SQLException {
        System.out.println("\n--- Register New Patient ---");
        String fullName = PatientValidator.readValidatedField(
                scanner, "Full Name: ", PatientValidator::validateFullName);
        int age = PatientValidator.readValidatedAge(scanner, "Age (1-120): ");
        String gender = PatientValidator.readValidatedField(
                scanner, "Gender (Male/Female/Other): ", PatientValidator::validateGender);
        String bloodGroup = PatientValidator.readValidatedField(
                scanner, "Blood Group (A+, A-, B+, B-, AB+, AB-, O+, O-): ", PatientValidator::validateBloodGroup);
        String contactNumber = PatientValidator.readValidatedField(
                scanner, "Contact Number: ", PatientValidator::validateContactNumber);
        String email = PatientValidator.readValidatedField(
                scanner, "Email: ", PatientValidator::validateEmail);
        String address = PatientValidator.readValidatedField(
                scanner, "Address: ", PatientValidator::validateAddress);
        String emergencyContact = PatientValidator.readValidatedField(
                scanner, "Emergency Contact: ", PatientValidator::validateEmergencyContact);

        System.out.print("Medical History (optional, press Enter for None): ");
        String medicalHistory = PatientValidator.normalizeMedicalHistory(
                scanner.hasNextLine() ? scanner.nextLine() : "");

        Patient patient = new Patient(fullName, age, gender, bloodGroup,
                contactNumber, email, address, emergencyContact, medicalHistory);
        Patient saved = registerPatient(patient);

        System.out.println("Patient registered successfully!");
        System.out.println("Generated Patient ID : " + saved.getPatientId());
        System.out.println("Registration Date    : " + saved.getRegistrationDate());
    }

    private void handleDeletePatient(Scanner scanner) throws SQLException {
        System.out.println("\n--- Delete Patient ---");
        int patientId = PatientValidator.readPositiveInt(scanner, "Enter Patient ID to delete: ", "Patient ID");

        Patient existing = getPatientById(patientId);
        if (existing == null) {
            System.out.println("Patient with ID " + patientId + " does not exist.");
            return;
        }

        System.out.println("Target Record: " + existing);
        System.out.print("Are you sure you want to delete this patient? (yes/no): ");
        String confirm = scanner.hasNextLine() ? scanner.nextLine().trim() : "";

        if (!confirm.equalsIgnoreCase("yes") && !confirm.equalsIgnoreCase("y")) {
            System.out.println("Deletion cancelled.");
            return;
        }

        if (deletePatient(patientId)) {
            System.out.println("Patient ID " + patientId + " deleted successfully.");
        } else {
            System.out.println("Deletion failed: Patient ID " + patientId + " no longer exists.");
        }
    }

    private void handleViewAllPatients() throws SQLException {
        System.out.println("\n--- All Registered Patients ---");
        List<Patient> patients = getAllPatients();
        displayPatientsTable(patients);
    }

    private void handleSearchPatientById(Scanner scanner) throws SQLException {
        System.out.println("\n--- Search Patient by ID ---");
        int patientId = PatientValidator.readPositiveInt(scanner, "Enter Patient ID: ", "Patient ID");
        Patient patient = getPatientById(patientId);
        if (patient == null) {
            System.out.println("No patient found with ID: " + patientId);
        } else {
            System.out.println(patient.toDetailedProfile());
        }
    }

    private void handleUpdatePatient(Scanner scanner) throws SQLException {
        System.out.println("\n--- Update Patient ---");
        int patientId = PatientValidator.readPositiveInt(scanner, "Enter Patient ID to update: ", "Patient ID");

        Patient existing = getPatientById(patientId);
        if (existing == null) {
            System.out.println("Patient with ID " + patientId + " does not exist.");
            return;
        }

        System.out.println("Current Record:");
        System.out.println(existing.toDetailedProfile());
        System.out.println("Press Enter to keep the existing value for any field.");

        existing.setFullName(PatientValidator.readOptionalValidatedField(
                scanner, "Full Name [" + existing.getFullName() + "]: ",
                existing.getFullName(), PatientValidator::validateFullName));

        String ageStr = PatientValidator.readOptionalValidatedField(
                scanner, "Age [" + existing.getAge() + "]: ",
                String.valueOf(existing.getAge()),
                val -> String.valueOf(PatientValidator.validateAge(
                        PatientValidator.parsePositiveInt(val, "Age"))));
        existing.setAge(Integer.parseInt(ageStr));

        existing.setGender(PatientValidator.readOptionalValidatedField(
                scanner, "Gender [" + existing.getGender() + "]: ",
                existing.getGender(), PatientValidator::validateGender));

        existing.setBloodGroup(PatientValidator.readOptionalValidatedField(
                scanner, "Blood Group [" + existing.getBloodGroup() + "]: ",
                existing.getBloodGroup(), PatientValidator::validateBloodGroup));

        existing.setContactNumber(PatientValidator.readOptionalValidatedField(
                scanner, "Contact Number [" + existing.getContactNumber() + "]: ",
                existing.getContactNumber(), PatientValidator::validateContactNumber));

        existing.setEmail(PatientValidator.readOptionalValidatedField(
                scanner, "Email [" + existing.getEmail() + "]: ",
                existing.getEmail(), PatientValidator::validateEmail));

        existing.setAddress(PatientValidator.readOptionalValidatedField(
                scanner, "Address [" + existing.getAddress() + "]: ",
                existing.getAddress(), PatientValidator::validateAddress));

        existing.setEmergencyContact(PatientValidator.readOptionalValidatedField(
                scanner, "Emergency Contact [" + existing.getEmergencyContact() + "]: ",
                existing.getEmergencyContact(), PatientValidator::validateEmergencyContact));

        System.out.print("Medical History [" + existing.getMedicalHistory() + "]: ");
        String history = scanner.hasNextLine() ? scanner.nextLine().trim() : "";
        if (!history.isEmpty()) {
            existing.setMedicalHistory(history);
        }

        if (updatePatient(existing)) {
            System.out.println("Patient ID " + patientId + " updated successfully.");
        } else {
            System.out.println("Update failed: Patient ID " + patientId + " no longer exists.");
        }
    }

    private void handleFilterPatients(Scanner scanner) throws SQLException {
        System.out.println("\n--- Filter Patients ---");
        System.out.println("1. By Blood Group");
        System.out.println("2. By Age Range");
        System.out.println("3. By Gender");
        System.out.println("4. Summary Count by Blood Group");
        int option = PatientValidator.readIntInRange(scanner, "Select filter option (1-4): ", 1, 4);

        switch (option) {
            case 1:
                String bg = PatientValidator.readValidatedField(
                        scanner, "Enter Blood Group (e.g., O+): ", PatientValidator::validateBloodGroup);
                displayPatientsTable(filterPatientsByBloodGroup(bg));
                break;
            case 2:
                int minAge = PatientValidator.readValidatedAge(scanner, "Minimum Age: ");
                int maxAge = PatientValidator.readValidatedAge(scanner, "Maximum Age: ");
                displayPatientsTable(filterPatientsByAgeRange(minAge, maxAge));
                break;
            case 3:
                String gender = PatientValidator.readValidatedField(
                        scanner, "Enter Gender (Male/Female/Other): ", PatientValidator::validateGender);
                displayPatientsTable(filterPatientsByGender(gender));
                break;
            case 4:
                Map<String, Long> summary = countPatientsByBloodGroup();
                if (summary.isEmpty()) {
                    System.out.println("No patient records found in the database.");
                } else {
                    summary.forEach((group, count) ->
                            System.out.println("  " + group + " : " + count + " patient(s)"));
                }
                break;
        }
    }

    private void handleSortPatients(Scanner scanner) throws SQLException {
        System.out.println("\n--- Sort Patients ---");
        System.out.println("1. Sort by Full Name (A-Z)");
        System.out.println("2. Sort by Age (Ascending)");
        System.out.println("3. Sort by Patient ID (Default)");
        int option = PatientValidator.readIntInRange(scanner, "Select sort option (1-3): ", 1, 3);

        switch (option) {
            case 1:
                displayPatientsTable(sortPatientsByName());
                break;
            case 2:
                displayPatientsTable(sortPatientsByAge());
                break;
            case 3:
                displayPatientsTable(getAllPatients());
                break;
        }
    }
}