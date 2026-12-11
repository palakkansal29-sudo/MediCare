package dao;

import exception.HospitalException;
import model.Doctor;
import validation.DoctorValidator;

import java.io.FileInputStream;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Data Access Object (DAO) responsible for all MySQL persistence operations
 * for Member 2's Doctor Management module.
 *
 * <p>Reuses Member 3's {@code database.DBConnection#getConnection()} when present
 * on the classpath, falling back to {@code config/db.properties} or environment
 * variables ({@code DB_URL}/{@code DB_USERNAME}/{@code DB_PASSWORD} or
 * {@code HMS_DB_*}) only when the shared class has not yet been merged.</p>
 */
public class DoctorDAO {

    private static final Logger LOGGER = Logger.getLogger(DoctorDAO.class.getName());
    private static final String MYSQL_DRIVER = "com.mysql.cj.jdbc.Driver";
    private static final String DEFAULT_DB_URL =
            "jdbc:mysql://localhost:3306/hospital_management?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&connectTimeout=5000&socketTimeout=15000";

    private static final String BASE_COLUMNS =
            "doctor_id, doctor_name, specialization, qualification, experience, "
            + "contact_number, email, department, consultation_fee, availability_status";

    private static final String INSERT_DOCTOR_SQL =
            "INSERT INTO doctors (doctor_name, specialization, qualification, experience, "
            + "contact_number, email, department, consultation_fee, availability_status) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private static final String CHECK_DUPLICATE_DOCTOR_SQL =
            "SELECT doctor_id FROM doctors WHERE doctor_id <> ? "
            + "AND (contact_number = ? OR LOWER(email) = LOWER(?)) LIMIT 1";

    private static final String SELECT_ALL_DOCTORS_SQL =
            "SELECT " + BASE_COLUMNS + " FROM doctors ORDER BY doctor_id ASC";

    private static final String SELECT_DOCTOR_BY_ID_SQL =
            "SELECT " + BASE_COLUMNS + " FROM doctors WHERE doctor_id = ?";

    private static final String SELECT_DOCTORS_BY_SPECIALIZATION_SQL =
            "SELECT " + BASE_COLUMNS + " FROM doctors WHERE LOWER(specialization) LIKE LOWER(?) ORDER BY doctor_name ASC";

    private static final String UPDATE_DOCTOR_SQL =
            "UPDATE doctors SET doctor_name = ?, specialization = ?, qualification = ?, experience = ?, "
            + "contact_number = ?, email = ?, department = ?, consultation_fee = ?, availability_status = ? "
            + "WHERE doctor_id = ?";

    private static final String DELETE_DOCTOR_SQL =
            "DELETE FROM doctors WHERE doctor_id = ?";

    private static final String DOCTOR_EXISTS_SQL =
            "SELECT 1 FROM doctors WHERE doctor_id = ? LIMIT 1";

    private static final String DOCTOR_HAS_APPOINTMENTS_SQL =
            "SELECT 1 FROM appointments WHERE doctor_id = ? LIMIT 1";

    private static final String COUNT_DOCTORS_SQL =
            "SELECT COUNT(*) FROM doctors";

    private final String customUrl;
    private final String customUsername;
    private final String customPassword;

    /**
     * Default constructor using Member 3's {@code database.DBConnection} when available.
     */
    public DoctorDAO() {
        this(null, null, null);
    }

    /**
     * Constructor with explicit connection settings for integration testing.
     *
     * @param customUrl      JDBC URL
     * @param customUsername database username
     * @param customPassword database password
     */
    public DoctorDAO(String customUrl, String customUsername, String customPassword) {
        this.customUrl = customUrl;
        this.customUsername = customUsername;
        this.customPassword = customPassword;
    }

    /**
     * Acquires a JDBC {@link Connection} via Member 3's shared {@code database.DBConnection}
     * or configured fallback properties/environment variables.
     *
     * @return open JDBC connection
     * @throws SQLException if connection fails
     */
    public Connection getConnection() throws SQLException {
        if (this.customUrl != null && this.customUsername != null && this.customPassword != null) {
            return openDirectConnection(this.customUrl, this.customUsername, this.customPassword);
        }

        try {
            Class<?> dbConnClass = Class.forName("database.DBConnection");
            Method getConnMethod = dbConnClass.getMethod("getConnection");
            Object result = getConnMethod.invoke(null);
            if (result instanceof Connection) {
                return (Connection) result;
            }
        } catch (ClassNotFoundException ignored) {
            // Shared database.DBConnection not yet present on classpath; use configured fallback.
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
                System.getenv("DB_URL"),
                System.getenv("HMS_DB_URL"),
                props.getProperty("db.url"),
                DEFAULT_DB_URL);
        String username = firstNonBlank(
                System.getenv("DB_USERNAME"),
                System.getenv("DB_USER"),
                System.getenv("HMS_DB_USERNAME"),
                System.getenv("HMS_DB_USER"),
                props.getProperty("db.username"));
        String password = firstNonNull(
                System.getenv("DB_PASSWORD"),
                System.getenv("HMS_DB_PASSWORD"),
                props.getProperty("db.password"));

        if (username == null || username.trim().isEmpty() || password == null) {
            throw new SQLException(
                    "Database credentials are not configured. Ensure Member 3's database.DBConnection "
                    + "is on the classpath or configure config/db.properties or DB_USERNAME/DB_PASSWORD.",
                    "28000");
        }
        return openDirectConnection(url, username.trim(), password);
    }

    /**
     * Validates and registers a new doctor in the MySQL {@code doctors} table.
     *
     * @param doctor doctor entity to register
     * @return persisted {@link Doctor} populated with generated {@code doctorId}
     * @throws SQLException if a database error occurs
     */
    public Doctor registerDoctor(Doctor doctor) throws SQLException {
        DoctorValidator.validateDoctor(doctor);

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            ensureNoDuplicateContactOrEmail(conn, 0, doctor.getContactNumber(), doctor.getEmail());

            try (PreparedStatement ps = conn.prepareStatement(INSERT_DOCTOR_SQL, Statement.RETURN_GENERATED_KEYS)) {
                bindDoctorParameters(ps, doctor);
                int affected = ps.executeUpdate();
                if (affected == 0) {
                    throw new SQLException("Doctor registration failed; no rows inserted.");
                }
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (keys.next()) {
                        doctor.setDoctorId(keys.getInt(1));
                    } else {
                        throw new SQLException("Doctor registration failed; no generated doctor_id returned.");
                    }
                }
            }

            conn.commit();
            return doctor;
        } catch (SQLException | RuntimeException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    /**
     * Retrieves all doctors from MySQL ordered by {@code doctor_id}.
     *
     * @return list of registered doctors
     * @throws SQLException if a database query error occurs
     */
    public List<Doctor> getAllDoctors() throws SQLException {
        List<Doctor> doctors = new ArrayList<>();
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_ALL_DOCTORS_SQL);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                doctors.add(mapResultSetToDoctor(rs));
            }
        }
        return doctors;
    }

    /**
     * Searches for a doctor by unique {@code doctor_id}.
     *
     * @param doctorId doctor identifier
     * @return matching {@link Doctor}, or {@code null} if not found
     * @throws SQLException if a database query error occurs
     */
    public Doctor getDoctorById(int doctorId) throws SQLException {
        DoctorValidator.validateDoctorId(doctorId);
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_DOCTOR_BY_ID_SQL)) {
            ps.setInt(1, doctorId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapResultSetToDoctor(rs) : null;
            }
        }
    }

    /**
     * Searches for doctors matching a specialization (case-insensitive partial match).
     *
     * @param specialization specialization keyword (e.g., Cardiologist)
     * @return matching doctors
     * @throws SQLException if a database query error occurs
     */
    public List<Doctor> getDoctorsBySpecialization(String specialization) throws SQLException {
        String validSpec = DoctorValidator.validateSpecialization(specialization);
        List<Doctor> doctors = new ArrayList<>();
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_DOCTORS_BY_SPECIALIZATION_SQL)) {
            ps.setString(1, "%" + validSpec + "%");
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    doctors.add(mapResultSetToDoctor(rs));
                }
            }
        }
        return doctors;
    }

    /**
     * Updates an existing doctor record in MySQL within a transaction.
     *
     * @param doctor updated doctor entity
     * @return {@code true} if the doctor existed and was updated
     * @throws SQLException if a database error occurs
     */
    public boolean updateDoctor(Doctor doctor) throws SQLException {
        if (doctor == null) {
            throw new HospitalException("Validation Error: Doctor object cannot be null.");
        }
        DoctorValidator.validateDoctorId(doctor.getDoctorId());
        DoctorValidator.validateDoctor(doctor);

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            if (!checkDoctorExists(conn, doctor.getDoctorId())) {
                conn.rollback();
                return false;
            }
            ensureNoDuplicateContactOrEmail(conn, doctor.getDoctorId(),
                    doctor.getContactNumber(), doctor.getEmail());

            try (PreparedStatement ps = conn.prepareStatement(UPDATE_DOCTOR_SQL)) {
                bindDoctorParameters(ps, doctor);
                ps.setInt(10, doctor.getDoctorId());
                int affected = ps.executeUpdate();
                conn.commit();
                return affected > 0;
            }
        } catch (SQLException | RuntimeException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    /**
     * Deletes a doctor record when no appointments reference them.
     *
     * @param doctorId doctor identifier
     * @return {@code true} if deleted
     * @throws SQLException if a database error occurs
     */
    public boolean deleteDoctor(int doctorId) throws SQLException {
        DoctorValidator.validateDoctorId(doctorId);

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            if (!checkDoctorExists(conn, doctorId)) {
                conn.rollback();
                return false;
            }

            try (PreparedStatement checkAppt = conn.prepareStatement(DOCTOR_HAS_APPOINTMENTS_SQL)) {
                checkAppt.setInt(1, doctorId);
                try (ResultSet rs = checkAppt.executeQuery()) {
                    if (rs.next()) {
                        throw new HospitalException(
                                "Cannot delete Doctor #" + doctorId
                                + " because appointment records exist for this doctor.");
                    }
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(DELETE_DOCTOR_SQL)) {
                ps.setInt(1, doctorId);
                int affected = ps.executeUpdate();
                conn.commit();
                return affected > 0;
            }
        } catch (SQLException | RuntimeException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    /**
     * Checks whether a doctor exists in MySQL.
     *
     * @param doctorId doctor identifier
     * @return {@code true} if present
     * @throws SQLException if query fails
     */
    public boolean doctorExists(int doctorId) throws SQLException {
        if (doctorId <= 0) {
            return false;
        }
        try (Connection conn = getConnection()) {
            return checkDoctorExists(conn, doctorId);
        }
    }

    /**
     * Counts registered doctors in MySQL.
     *
     * @return doctor count
     * @throws SQLException if query fails
     */
    public int getDoctorCount() throws SQLException {
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(COUNT_DOCTORS_SQL);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    protected boolean checkDoctorExists(Connection conn, int doctorId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(DOCTOR_EXISTS_SQL)) {
            ps.setInt(1, doctorId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private void ensureNoDuplicateContactOrEmail(Connection conn, int excludeDoctorId,
                                                 String contact, String email) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(CHECK_DUPLICATE_DOCTOR_SQL)) {
            ps.setInt(1, excludeDoctorId);
            ps.setString(2, contact);
            ps.setString(3, email);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    throw new HospitalException(
                            "Duplicate Doctor: Another doctor already uses contact number '"
                            + contact + "' or email '" + email + "'.");
                }
            }
        }
    }

    private void bindDoctorParameters(PreparedStatement ps, Doctor doctor) throws SQLException {
        ps.setString(1, doctor.getDoctorName());
        ps.setString(2, doctor.getSpecialization());
        ps.setString(3, doctor.getQualification());
        ps.setInt(4, doctor.getExperience());
        ps.setString(5, doctor.getContactNumber());
        ps.setString(6, doctor.getEmail());
        ps.setString(7, doctor.getDepartment());
        ps.setBigDecimal(8, BigDecimal.valueOf(doctor.getConsultationFee()));
        ps.setString(9, doctor.getAvailabilityStatus());
    }

    protected Doctor mapResultSetToDoctor(ResultSet rs) throws SQLException {
        BigDecimal fee = rs.getBigDecimal("consultation_fee");
        return new Doctor(
                rs.getInt("doctor_id"),
                rs.getString("doctor_name"),
                rs.getString("specialization"),
                rs.getString("qualification"),
                rs.getInt("experience"),
                rs.getString("contact_number"),
                rs.getString("email"),
                rs.getString("department"),
                fee != null ? fee.doubleValue() : 0.0,
                rs.getString("availability_status")
        );
    }

    private Connection openDirectConnection(String url, String username, String password) throws SQLException {
        try {
            Class.forName(MYSQL_DRIVER);
        } catch (ClassNotFoundException ex) {
            throw new SQLException(
                    "MySQL JDBC driver (" + MYSQL_DRIVER + ") not found on classpath.", "08001", ex);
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

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
        }
        return null;
    }

    private static String firstNonNull(String... values) {
        for (String value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    protected static void rollbackQuietly(Connection conn) {
        if (conn != null) {
            try {
                conn.rollback();
            } catch (SQLException ex) {
                LOGGER.log(Level.SEVERE, "Transaction rollback failed", ex);
            }
        }
    }

    protected static void restoreAndClose(Connection conn, boolean originalAutoCommit) {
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
}
