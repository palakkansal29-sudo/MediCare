package dao;

import exception.HospitalException;
import model.Patient;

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
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.text.SimpleDateFormat;
import java.util.Properties;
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
            "SELECT patient_id FROM patients "
            + "WHERE contact_number = ? OR (? IS NOT NULL AND ? <> '' AND LOWER(email) = LOWER(?)) "
            + "LIMIT 1";

    private static final String SELECT_REG_DATE_SQL =
            "SELECT registration_date FROM patients WHERE patient_id = ?";

    private static final String EXISTS_BY_ID_SQL =
            "SELECT 1 FROM patients WHERE patient_id = ? LIMIT 1";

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
                System.getenv("HMS_DB_URL"),
                props.getProperty("db.url"),
                DEFAULT_DB_URL);
        String username = firstNonBlank(
                System.getenv("HMS_DB_USERNAME"),
                System.getenv("HMS_DB_USER"),
                props.getProperty("db.username"));
        String password = System.getenv("HMS_DB_PASSWORD");
        if (password == null) {
            password = props.getProperty("db.password");
        }

        if (username == null || username.trim().isEmpty() || password == null) {
            throw new SQLException(
                    "Database credentials are not configured. Ensure Member 3's database.DBConnection "
                    + "is present, or configure config/db.properties (db.url, db.username, db.password) "
                    + "or environment variables HMS_DB_USERNAME and HMS_DB_PASSWORD.");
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
        if (patient == null) {
            throw new HospitalException("Patient details cannot be null.");
        }
        if (patient.getFullName() == null || patient.getFullName().trim().isEmpty()) {
            throw new HospitalException("Patient full name is required.");
        }
        if (patient.getContactNumber() == null || patient.getContactNumber().trim().isEmpty()) {
            throw new HospitalException("Patient contact number is required.");
        }

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            if (isDuplicatePatient(conn, patient.getContactNumber(), patient.getEmail())) {
                throw new HospitalException(
                        "A patient with this contact number or email is already registered.");
            }

            int generatedId;
            try (PreparedStatement ps = conn.prepareStatement(INSERT_PATIENT_SQL, Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, patient.getFullName().trim());
                ps.setInt(2, patient.getAge());
                ps.setString(3, safeRequired(patient.getGender(), "Other"));
                setNullableString(ps, 4, patient.getBloodGroup());
                ps.setString(5, patient.getContactNumber().trim());
                setNullableString(ps, 6, patient.getEmail());
                setNullableString(ps, 7, patient.getAddress());
                setNullableString(ps, 8, patient.getEmergencyContact());
                setNullableString(ps, 9, patient.getMedicalHistory());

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

    private boolean isDuplicatePatient(Connection conn, String contactNumber, String email) throws SQLException {
        String cleanPhone = contactNumber != null ? contactNumber.trim() : "";
        String cleanEmail = email != null ? email.trim() : "";
        try (PreparedStatement ps = conn.prepareStatement(CHECK_DUPLICATE_SQL)) {
            ps.setString(1, cleanPhone);
            ps.setString(2, cleanEmail);
            ps.setString(3, cleanEmail);
            ps.setString(4, cleanEmail);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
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
            System.out.print("Enter your choice: ");

            String rawChoice = scanner.nextLine().trim();
            int choice;
            try {
                choice = Integer.parseInt(rawChoice);
            } catch (NumberFormatException ex) {
                System.out.println("Invalid menu choice. Please enter a number between 1 and 9.");
                continue;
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
                    case 6:
                        System.out.println("Total Registered Patients: " + getPatientCount());
                        break;
                    default:
                        System.out.println("Invalid choice. Please select a valid option.");
                }
            } catch (SQLException ex) {
                LOGGER.log(Level.WARNING, "Database error during patient operation", ex);
                System.out.println("Database error: " + ex.getMessage());
            } catch (HospitalException | IllegalArgumentException ex) {
                System.out.println("Operation failed: " + ex.getMessage());
            }
        }
    }

    private void handleRegisterPatient(Scanner scanner) throws SQLException {
        System.out.println("\n--- Register New Patient ---");
        System.out.print("Full Name: ");
        String fullName = scanner.nextLine().trim();

        System.out.print("Age: ");
        int age = Integer.parseInt(scanner.nextLine().trim());

        System.out.print("Gender (Male/Female/Other): ");
        String gender = scanner.nextLine().trim();

        System.out.print("Blood Group (e.g., A+, O-): ");
        String bloodGroup = scanner.nextLine().trim().toUpperCase();

        System.out.print("Contact Number: ");
        String contactNumber = scanner.nextLine().trim();

        System.out.print("Email: ");
        String email = scanner.nextLine().trim();

        System.out.print("Address: ");
        String address = scanner.nextLine().trim();

        System.out.print("Emergency Contact: ");
        String emergencyContact = scanner.nextLine().trim();

        System.out.print("Medical History (optional): ");
        String medicalHistory = scanner.nextLine().trim();

        Patient patient = new Patient(fullName, age, gender, bloodGroup,
                contactNumber, email, address, emergencyContact, medicalHistory);
        Patient saved = registerPatient(patient);

        System.out.println("Patient registered successfully!");
        System.out.println("Generated Patient ID : " + saved.getPatientId());
        System.out.println("Registration Date    : " + saved.getRegistrationDate());
    }
}