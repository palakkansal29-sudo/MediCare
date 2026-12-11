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
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.sql.Time;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Properties;
import java.util.Scanner;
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

    public static final int SLOT_DURATION_MINUTES = 30;

    private static final String LOCK_DOCTOR_SQL =
            "SELECT availability_status FROM doctors WHERE doctor_id = ? FOR UPDATE";

    private static final String INSERT_AVAILABILITY_SQL =
            "INSERT INTO doctor_availability (doctor_id, available_date, start_time, end_time, is_available) "
            + "VALUES (?, ?, ?, ?, ?)";

    private static final String SELECT_AVAILABILITY_BY_DOCTOR_SQL =
            "SELECT availability_id, doctor_id, available_date, start_time, end_time, is_available "
            + "FROM doctor_availability WHERE doctor_id = ? ORDER BY available_date ASC, start_time ASC";

    private static final String SELECT_AVAILABILITY_BY_DOCTOR_DATE_FOR_UPDATE_SQL =
            "SELECT availability_id, start_time, end_time FROM doctor_availability "
            + "WHERE doctor_id = ? AND available_date = ? FOR UPDATE";

    private static final String SELECT_AVAILABILITY_BY_ID_FOR_UPDATE_SQL =
            "SELECT availability_id, doctor_id, available_date, start_time, end_time, is_available "
            + "FROM doctor_availability WHERE availability_id = ? FOR UPDATE";

    private static final String UPDATE_AVAILABILITY_SQL =
            "UPDATE doctor_availability SET available_date = ?, start_time = ?, end_time = ?, is_available = ? "
            + "WHERE availability_id = ?";

    private static final String SELECT_AVAILABLE_DOCTORS_SQL =
            "SELECT DISTINCT d." + BASE_COLUMNS.replace(", ", ", d.")
            + " FROM doctors d "
            + "JOIN doctor_availability da ON d.doctor_id = da.doctor_id "
            + "WHERE d.availability_status = 'ACTIVE' "
            + "  AND da.is_available = TRUE "
            + "  AND da.available_date = ? "
            + "  AND da.start_time <= ? "
            + "  AND da.end_time >= ? "
            + "  AND NOT EXISTS ("
            + "      SELECT 1 FROM appointments a "
            + "      WHERE a.doctor_id = d.doctor_id "
            + "        AND a.appointment_date = ? "
            + "        AND a.appointment_status IN ('SCHEDULED', 'CONFIRMED', 'RESCHEDULED') "
            + "        AND a.appointment_time < ? "
            + "        AND ADDTIME(a.appointment_time, SEC_TO_TIME(? * 60)) > ?"
            + "  ) "
            + "ORDER BY d.doctor_name ASC";

    private static final String SELECT_ACTIVE_APPOINTMENT_TIMES_SQL =
            "SELECT appointment_time FROM appointments "
            + "WHERE doctor_id = ? AND appointment_date = ? "
            + "  AND appointment_status IN ('SCHEDULED', 'CONFIRMED', 'RESCHEDULED') "
            + "ORDER BY appointment_time ASC";

    /**
     * Represents a single availability schedule window for a doctor.
     */
    public static final class AvailabilitySlot {
        private final int availabilityId;
        private final int doctorId;
        private final LocalDate availableDate;
        private final LocalTime startTime;
        private final LocalTime endTime;
        private final boolean available;

        public AvailabilitySlot(int availabilityId, int doctorId, LocalDate availableDate,
                                LocalTime startTime, LocalTime endTime, boolean available) {
            this.availabilityId = availabilityId;
            this.doctorId = doctorId;
            this.availableDate = availableDate;
            this.startTime = startTime;
            this.endTime = endTime;
            this.available = available;
        }

        public int getAvailabilityId() {
            return this.availabilityId;
        }

        public int getDoctorId() {
            return this.doctorId;
        }

        public LocalDate getAvailableDate() {
            return this.availableDate;
        }

        public LocalTime getStartTime() {
            return this.startTime;
        }

        public LocalTime getEndTime() {
            return this.endTime;
        }

        public boolean isAvailable() {
            return this.available;
        }

        @Override
        public String toString() {
            return String.format("Slot #%d | Doctor #%d | Date: %s | %s - %s | Available: %s",
                    this.availabilityId, this.doctorId, this.availableDate,
                    this.startTime, this.endTime, this.available ? "YES" : "NO");
        }
    }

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

    // ==================== DOCTOR AVAILABILITY MANAGEMENT ====================

    /**
     * Adds an availability schedule window for a doctor inside a transaction,
     * rejecting past dates, invalid time ranges, and overlapping windows.
     *
     * @param doctorId      doctor identifier
     * @param availableDate availability date
     * @param startTime     window start time
     * @param endTime       window end time
     * @param isAvailable   whether the slot is open for bookings
     * @return created {@link AvailabilitySlot} with generated {@code availabilityId}
     * @throws SQLException if a database error occurs
     */
    public AvailabilitySlot addAvailability(int doctorId, LocalDate availableDate,
                                            LocalTime startTime, LocalTime endTime,
                                            boolean isAvailable) throws SQLException {
        DoctorValidator.validateDoctorId(doctorId);
        DoctorValidator.validateAvailabilitySchedule(availableDate, startTime, endTime);

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            if (!lockDoctorExists(conn, doctorId)) {
                throw new HospitalException("Validation Error: Doctor ID " + doctorId + " does not exist.");
            }
            ensureNoOverlappingSchedule(conn, doctorId, availableDate, startTime, endTime, 0);

            int generatedId;
            try (PreparedStatement ps = conn.prepareStatement(INSERT_AVAILABILITY_SQL, Statement.RETURN_GENERATED_KEYS)) {
                ps.setInt(1, doctorId);
                ps.setDate(2, Date.valueOf(availableDate));
                ps.setTime(3, Time.valueOf(startTime));
                ps.setTime(4, Time.valueOf(endTime));
                ps.setBoolean(5, isAvailable);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (keys.next()) {
                        generatedId = keys.getInt(1);
                    } else {
                        throw new SQLException("Failed to retrieve generated availability_id.");
                    }
                }
            }

            conn.commit();
            return new AvailabilitySlot(generatedId, doctorId, availableDate, startTime, endTime, isAvailable);
        } catch (SQLException | RuntimeException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    /**
     * Updates an existing doctor availability schedule entry while preventing overlaps.
     *
     * @param availabilityId schedule entry ID
     * @param availableDate  updated date
     * @param startTime      updated start time
     * @param endTime        updated end time
     * @param isAvailable    availability flag
     * @return {@code true} if updated
     * @throws SQLException if a database error occurs
     */
    public boolean updateAvailability(int availabilityId, LocalDate availableDate,
                                      LocalTime startTime, LocalTime endTime,
                                      boolean isAvailable) throws SQLException {
        if (availabilityId <= 0) {
            throw new HospitalException("Validation Error: Availability ID must be positive.");
        }
        DoctorValidator.validateAvailabilitySchedule(availableDate, startTime, endTime);

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            int doctorId;
            try (PreparedStatement ps = conn.prepareStatement(SELECT_AVAILABILITY_BY_ID_FOR_UPDATE_SQL)) {
                ps.setInt(1, availabilityId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        conn.rollback();
                        return false;
                    }
                    doctorId = rs.getInt("doctor_id");
                }
            }

            ensureNoOverlappingSchedule(conn, doctorId, availableDate, startTime, endTime, availabilityId);

            try (PreparedStatement ps = conn.prepareStatement(UPDATE_AVAILABILITY_SQL)) {
                ps.setDate(1, Date.valueOf(availableDate));
                ps.setTime(2, Time.valueOf(startTime));
                ps.setTime(3, Time.valueOf(endTime));
                ps.setBoolean(4, isAvailable);
                ps.setInt(5, availabilityId);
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
     * Retrieves all availability schedule entries for a doctor.
     *
     * @param doctorId doctor identifier
     * @return ordered list of {@link AvailabilitySlot}
     * @throws SQLException if query fails
     */
    public List<AvailabilitySlot> getDoctorAvailability(int doctorId) throws SQLException {
        DoctorValidator.validateDoctorId(doctorId);
        List<AvailabilitySlot> slots = new ArrayList<>();
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_AVAILABILITY_BY_DOCTOR_SQL)) {
            ps.setInt(1, doctorId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    slots.add(new AvailabilitySlot(
                            rs.getInt("availability_id"),
                            rs.getInt("doctor_id"),
                            rs.getDate("available_date").toLocalDate(),
                            rs.getTime("start_time").toLocalTime(),
                            rs.getTime("end_time").toLocalTime(),
                            rs.getBoolean("is_available")
                    ));
                }
            }
        }
        return slots;
    }

    /**
     * Checks whether a doctor is actively scheduled and free at the requested date and time.
     * Checks the actual {@code doctor_availability} schedule (not only {@code availability_status}).
     *
     * @param doctorId doctor identifier
     * @param date     target appointment date
     * @param time     target appointment start time
     * @return {@code true} if the doctor is {@code ACTIVE}, scheduled, and unbooked for that 30-min slot
     * @throws SQLException if query fails
     */
    public boolean isDoctorAvailable(int doctorId, LocalDate date, LocalTime time) throws SQLException {
        DoctorValidator.validateDoctorId(doctorId);
        if (date == null || time == null) {
            return false;
        }
        try (Connection conn = getConnection()) {
            return isDoctorAvailableWithConnection(conn, doctorId, date, time, 0);
        }
    }

    /**
     * Internal transactional availability check allowing exclusion of a specific appointment ID
     * during rescheduling.
     */
    protected boolean isDoctorAvailableWithConnection(Connection conn, int doctorId,
                                                      LocalDate date, LocalTime time,
                                                      int excludeAppointmentId) throws SQLException {
        Doctor doctor = null;
        try (PreparedStatement ps = conn.prepareStatement(SELECT_DOCTOR_BY_ID_SQL)) {
            ps.setInt(1, doctorId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    doctor = mapResultSetToDoctor(rs);
                }
            }
        }
        if (doctor == null || !Doctor.STATUS_ACTIVE.equalsIgnoreCase(doctor.getAvailabilityStatus())) {
            return false;
        }

        LocalTime slotEnd = time.plusMinutes(SLOT_DURATION_MINUTES);
        if (!slotEnd.isAfter(time)) {
            return false;
        }

        String scheduleSql = "SELECT 1 FROM doctor_availability "
                + "WHERE doctor_id = ? AND available_date = ? AND is_available = TRUE "
                + "  AND start_time <= ? AND end_time >= ? LIMIT 1";
        boolean withinSchedule;
        try (PreparedStatement ps = conn.prepareStatement(scheduleSql)) {
            ps.setInt(1, doctorId);
            ps.setDate(2, Date.valueOf(date));
            ps.setTime(3, Time.valueOf(time));
            ps.setTime(4, Time.valueOf(slotEnd));
            try (ResultSet rs = ps.executeQuery()) {
                withinSchedule = rs.next();
            }
        }
        if (!withinSchedule) {
            return false;
        }

        String conflictSql = "SELECT 1 FROM appointments "
                + "WHERE doctor_id = ? AND appointment_date = ? "
                + "  AND appointment_id <> ? "
                + "  AND appointment_status IN ('SCHEDULED', 'CONFIRMED', 'RESCHEDULED') "
                + "  AND appointment_time < ? "
                + "  AND ADDTIME(appointment_time, SEC_TO_TIME(? * 60)) > ? "
                + "LIMIT 1";
        try (PreparedStatement ps = conn.prepareStatement(conflictSql)) {
            ps.setInt(1, doctorId);
            ps.setDate(2, Date.valueOf(date));
            ps.setInt(3, excludeAppointmentId);
            ps.setTime(4, Time.valueOf(slotEnd));
            ps.setInt(5, SLOT_DURATION_MINUTES);
            ps.setTime(6, Time.valueOf(time));
            try (ResultSet rs = ps.executeQuery()) {
                return !rs.next();
            }
        }
    }

    /**
     * Retrieves all doctors who are active, scheduled, and unbooked at the given date and time.
     *
     * @param date target date
     * @param time target start time
     * @return list of available doctors
     * @throws SQLException if query fails
     */
    public List<Doctor> getAvailableDoctors(LocalDate date, LocalTime time) throws SQLException {
        if (date == null || time == null) {
            throw new HospitalException("Validation Error: Date and time are required.");
        }
        LocalTime slotEnd = time.plusMinutes(SLOT_DURATION_MINUTES);
        List<Doctor> doctors = new ArrayList<>();
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_AVAILABLE_DOCTORS_SQL)) {
            ps.setDate(1, Date.valueOf(date));
            ps.setTime(2, Time.valueOf(time));
            ps.setTime(3, Time.valueOf(slotEnd));
            ps.setDate(4, Date.valueOf(date));
            ps.setTime(5, Time.valueOf(slotEnd));
            ps.setInt(6, SLOT_DURATION_MINUTES);
            ps.setTime(7, Time.valueOf(time));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    doctors.add(mapResultSetToDoctor(rs));
                }
            }
        }
        return doctors;
    }

    /**
     * Computes available 30-minute appointment start times for a doctor on a specific date
     * based on their {@code doctor_availability} schedule minus active appointments.
     *
     * @param doctorId doctor identifier
     * @param date     target date
     * @return ordered list of available {@link LocalTime} slots
     * @throws SQLException if query fails
     */
    public List<LocalTime> getAvailableTimeSlots(int doctorId, LocalDate date) throws SQLException {
        DoctorValidator.validateDoctorId(doctorId);
        if (date == null) {
            throw new HospitalException("Validation Error: Date is required.");
        }

        Doctor doctor = getDoctorById(doctorId);
        if (doctor == null || !Doctor.STATUS_ACTIVE.equalsIgnoreCase(doctor.getAvailabilityStatus())) {
            return new ArrayList<>();
        }

        List<AvailabilitySlot> dayWindows = new ArrayList<>();
        for (AvailabilitySlot slot : getDoctorAvailability(doctorId)) {
            if (slot.isAvailable() && date.equals(slot.getAvailableDate())) {
                dayWindows.add(slot);
            }
        }
        if (dayWindows.isEmpty()) {
            return new ArrayList<>();
        }

        List<LocalTime> bookedStarts = new ArrayList<>();
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_ACTIVE_APPOINTMENT_TIMES_SQL)) {
            ps.setInt(1, doctorId);
            ps.setDate(2, Date.valueOf(date));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    bookedStarts.add(rs.getTime("appointment_time").toLocalTime());
                }
            }
        }

        List<LocalTime> availableSlots = new ArrayList<>();
        for (AvailabilitySlot window : dayWindows) {
            LocalTime cursor = window.getStartTime();
            while (!cursor.plusMinutes(SLOT_DURATION_MINUTES).isAfter(window.getEndTime())) {
                LocalTime candidateEnd = cursor.plusMinutes(SLOT_DURATION_MINUTES);
                boolean conflict = false;
                for (LocalTime booked : bookedStarts) {
                    LocalTime bookedEnd = booked.plusMinutes(SLOT_DURATION_MINUTES);
                    if (DoctorValidator.schedulesOverlap(cursor, candidateEnd, booked, bookedEnd)) {
                        conflict = true;
                        break;
                    }
                }
                if (!conflict && !availableSlots.contains(cursor)) {
                    availableSlots.add(cursor);
                }
                cursor = cursor.plusMinutes(SLOT_DURATION_MINUTES);
            }
        }
        return availableSlots;
    }

    private boolean lockDoctorExists(Connection conn, int doctorId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(LOCK_DOCTOR_SQL)) {
            ps.setInt(1, doctorId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private void ensureNoOverlappingSchedule(Connection conn, int doctorId, LocalDate date,
                                             LocalTime start, LocalTime end,
                                             int excludeAvailabilityId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(SELECT_AVAILABILITY_BY_DOCTOR_DATE_FOR_UPDATE_SQL)) {
            ps.setInt(1, doctorId);
            ps.setDate(2, Date.valueOf(date));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int existingId = rs.getInt("availability_id");
                    if (existingId == excludeAvailabilityId) {
                        continue;
                    }
                    LocalTime existingStart = rs.getTime("start_time").toLocalTime();
                    LocalTime existingEnd = rs.getTime("end_time").toLocalTime();
                    if (DoctorValidator.schedulesOverlap(start, end, existingStart, existingEnd)) {
                        throw new HospitalException(
                                "Schedule Conflict: Time window " + start + "-" + end
                                + " overlaps existing schedule #" + existingId
                                + " (" + existingStart + "-" + existingEnd + ") on " + date + ".");
                    }
                }
            }
        }
    }

    // ==================== CONSOLE MENU INTEGRATION ====================

    /**
     * Public integration entry point for Member 4's main application menu.
     */
    public static void showDoctorMenu() {
        showDoctorMenu(new Scanner(System.in));
    }

    /**
     * Launches the interactive Doctor Management console menu using a shared {@link Scanner}.
     *
     * @param scanner shared console input scanner
     */
    public static void showDoctorMenu(Scanner scanner) {
        Scanner activeScanner = scanner != null ? scanner : new Scanner(System.in);
        new DoctorDAO().launchDoctorMenu(activeScanner);
    }

    /**
     * Interactive menu runner for Member 2's Doctor Management module.
     *
     * @param scanner shared console scanner
     */
    public void launchDoctorMenu(Scanner scanner) {
        while (true) {
            System.out.println("\n========== DOCTOR MANAGEMENT ==========");
            System.out.println("1. Register Doctor");
            System.out.println("2. View All Doctors");
            System.out.println("3. Search Doctor by ID");
            System.out.println("4. Update Doctor");
            System.out.println("5. Add Doctor Availability");
            System.out.println("6. View Doctor Availability");
            System.out.println("7. Search Doctors by Specialization");
            System.out.println("8. Return");

            int choice;
            try {
                choice = DoctorValidator.readIntInRange(scanner, "Enter your choice (1-8): ", 1, 8);
            } catch (NoSuchElementException ex) {
                System.out.println("Menu closed: " + ex.getMessage());
                return;
            }

            if (choice == 8) {
                System.out.println("Returning to Main Menu...");
                return;
            }

            try {
                switch (choice) {
                    case 1:
                        handleRegisterDoctor(scanner);
                        break;
                    case 2:
                        displayDoctorsTable(getAllDoctors(), "ALL REGISTERED DOCTORS");
                        break;
                    case 3:
                        handleSearchDoctorById(scanner);
                        break;
                    case 4:
                        handleUpdateDoctor(scanner);
                        break;
                    case 5:
                        handleAddAvailability(scanner);
                        break;
                    case 6:
                        handleViewAvailability(scanner);
                        break;
                    case 7:
                        handleSearchBySpecialization(scanner);
                        break;
                    default:
                        System.out.println("Invalid menu choice.");
                }
            } catch (SQLTimeoutException | SQLNonTransientConnectionException | SQLRecoverableException ex) {
                LOGGER.log(Level.WARNING, "MySQL connection failure [state=" + ex.getSQLState()
                        + ", code=" + ex.getErrorCode() + "]", ex);
                System.out.println("Database connection unavailable. Please verify MySQL Server is running.");
            } catch (SQLIntegrityConstraintViolationException ex) {
                LOGGER.log(Level.WARNING, "Database constraint violation", ex);
                System.out.println("Data conflict: Duplicate contact/email or referential constraint violated.");
            } catch (SQLException ex) {
                LOGGER.log(Level.WARNING, "SQL failure [state=" + ex.getSQLState() + "]", ex);
                System.out.println("Database operation failed: " + ex.getMessage());
            } catch (HospitalException | IllegalArgumentException ex) {
                System.out.println(ex.getMessage());
            } catch (NoSuchElementException ex) {
                System.out.println("Input aborted.");
                return;
            }
        }
    }

    private void handleRegisterDoctor(Scanner scanner) throws SQLException {
        System.out.println("\n--- Register New Doctor ---");
        String name = DoctorValidator.readValidatedString(
                scanner, "Doctor Name: ", DoctorValidator::validateDoctorName);
        String spec = DoctorValidator.readValidatedString(
                scanner, "Specialization: ", DoctorValidator::validateSpecialization);
        String qual = DoctorValidator.readValidatedString(
                scanner, "Qualification: ", DoctorValidator::validateQualification);
        int exp = DoctorValidator.readNonNegativeInt(scanner, "Experience (years): ", "Experience");
        DoctorValidator.validateExperience(exp);
        String phone = DoctorValidator.readValidatedString(
                scanner, "Contact Number: ", DoctorValidator::validateContactNumber);
        String email = DoctorValidator.readValidatedString(
                scanner, "Email: ", DoctorValidator::validateEmail);
        String dept = DoctorValidator.readValidatedString(
                scanner, "Department: ", DoctorValidator::validateDepartment);
        double fee = DoctorValidator.readNonNegativeDouble(
                scanner, "Consultation Fee: ", "Consultation fee");

        Doctor doctor = new Doctor(name, spec, qual, exp, phone, email, dept, fee);
        Doctor saved = registerDoctor(doctor);
        System.out.println("Doctor registered successfully! Generated Doctor ID: " + saved.getDoctorId());
        System.out.println(saved.toDetailedProfile());
    }

    private void handleSearchDoctorById(Scanner scanner) throws SQLException {
        int doctorId = DoctorValidator.readPositiveInt(scanner, "Enter Doctor ID: ", "Doctor ID");
        Doctor doctor = getDoctorById(doctorId);
        if (doctor == null) {
            System.out.println("Doctor with ID #" + doctorId + " was not found.");
            return;
        }
        System.out.println(doctor.toDetailedProfile());
    }

    private void handleUpdateDoctor(Scanner scanner) throws SQLException {
        System.out.println("\n--- Update Doctor ---");
        int doctorId = DoctorValidator.readPositiveInt(scanner, "Enter Doctor ID to update: ", "Doctor ID");
        Doctor existing = getDoctorById(doctorId);
        if (existing == null) {
            System.out.println("Doctor with ID #" + doctorId + " does not exist.");
            return;
        }
        System.out.println(existing.toDetailedProfile());
        System.out.println("Press Enter to keep existing values.");

        String name = readOptionalUpdate(scanner, "Doctor Name [" + existing.getDoctorName() + "]: ",
                existing.getDoctorName(), DoctorValidator::validateDoctorName);
        String spec = readOptionalUpdate(scanner, "Specialization [" + existing.getSpecialization() + "]: ",
                existing.getSpecialization(), DoctorValidator::validateSpecialization);
        String qual = readOptionalUpdate(scanner, "Qualification [" + existing.getQualification() + "]: ",
                existing.getQualification(), DoctorValidator::validateQualification);
        String expStr = readOptionalUpdate(scanner, "Experience [" + existing.getExperience() + "]: ",
                String.valueOf(existing.getExperience()),
                v -> String.valueOf(DoctorValidator.validateExperience(Integer.parseInt(v.trim()))));
        String phone = readOptionalUpdate(scanner, "Contact Number [" + existing.getContactNumber() + "]: ",
                existing.getContactNumber(), DoctorValidator::validateContactNumber);
        String email = readOptionalUpdate(scanner, "Email [" + existing.getEmail() + "]: ",
                existing.getEmail(), DoctorValidator::validateEmail);
        String dept = readOptionalUpdate(scanner, "Department [" + existing.getDepartment() + "]: ",
                existing.getDepartment(), DoctorValidator::validateDepartment);
        String feeStr = readOptionalUpdate(scanner, "Consultation Fee [" + existing.getConsultationFee() + "]: ",
                String.valueOf(existing.getConsultationFee()),
                v -> String.valueOf(DoctorValidator.validateConsultationFee(Double.parseDouble(v.trim()))));
        String status = readOptionalUpdate(scanner,
                "Availability Status (ACTIVE/INACTIVE/ON_LEAVE) [" + existing.getAvailabilityStatus() + "]: ",
                existing.getAvailabilityStatus(), DoctorValidator::validateAvailabilityStatus);

        Doctor updated = new Doctor(doctorId, name, spec, qual, Integer.parseInt(expStr),
                phone, email, dept, Double.parseDouble(feeStr), status);
        if (updateDoctor(updated)) {
            System.out.println("Doctor #" + doctorId + " updated successfully.");
        } else {
            System.out.println("Update failed; Doctor #" + doctorId + " was not found.");
        }
    }

    private void handleAddAvailability(Scanner scanner) throws SQLException {
        System.out.println("\n--- Add Doctor Availability ---");
        int doctorId = DoctorValidator.readPositiveInt(scanner, "Enter Doctor ID: ", "Doctor ID");
        LocalDate date = DoctorValidator.readDate(scanner, "Available Date (YYYY-MM-DD): ");
        LocalTime start = DoctorValidator.readTime(scanner, "Start Time (HH:MM): ");
        LocalTime end = DoctorValidator.readTime(scanner, "End Time (HH:MM): ");
        AvailabilitySlot slot = addAvailability(doctorId, date, start, end, true);
        System.out.println("Availability schedule added: " + slot);
    }

    private void handleViewAvailability(Scanner scanner) throws SQLException {
        int doctorId = DoctorValidator.readPositiveInt(scanner, "Enter Doctor ID: ", "Doctor ID");
        Doctor doctor = getDoctorById(doctorId);
        if (doctor == null) {
            System.out.println("Doctor with ID #" + doctorId + " does not exist.");
            return;
        }
        System.out.println("\n--- Availability Schedule for Dr. " + doctor.getDoctorName()
                + " (Status: " + doctor.getAvailabilityStatus() + ") ---");
        List<AvailabilitySlot> slots = getDoctorAvailability(doctorId);
        if (slots.isEmpty()) {
            System.out.println("No availability schedule entries found for this doctor.");
            return;
        }
        for (AvailabilitySlot s : slots) {
            System.out.println("  " + s);
        }
    }

    private void handleSearchBySpecialization(Scanner scanner) throws SQLException {
        String spec = DoctorValidator.readValidatedString(
                scanner, "Enter Specialization (e.g., Cardiologist): ", DoctorValidator::validateSpecialization);
        displayDoctorsTable(getDoctorsBySpecialization(spec), "DOCTORS SPECIALIZING IN: " + spec.toUpperCase());
    }

    private void displayDoctorsTable(List<Doctor> doctors, String title) {
        System.out.println("\n--- " + title + " ---");
        if (doctors == null || doctors.isEmpty()) {
            System.out.println("No doctor records found.");
            return;
        }
        System.out.printf("%-5s %-22s %-18s %-12s %-5s %-14s %-15s %-9s %-10s%n",
                "ID", "Name", "Specialization", "Qual.", "Exp", "Contact", "Department", "Fee", "Status");
        System.out.println("----------------------------------------------------------------------------------------------------------------");
        for (Doctor d : doctors) {
            System.out.printf("%-5d %-22s %-18s %-12s %-5d %-14s %-15s %-9.2f %-10s%n",
                    d.getDoctorId(),
                    truncate(d.getDoctorName(), 21),
                    truncate(d.getSpecialization(), 17),
                    truncate(d.getQualification(), 11),
                    d.getExperience(),
                    truncate(d.getContactNumber(), 13),
                    truncate(d.getDepartment(), 14),
                    d.getConsultationFee(),
                    d.getAvailabilityStatus());
        }
    }

    private static String readOptionalUpdate(Scanner scanner, String prompt, String currentValue,
                                             java.util.function.UnaryOperator<String> validator) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                return currentValue;
            }
            String input = scanner.nextLine().trim();
            if (input.isEmpty()) {
                return currentValue;
            }
            try {
                return validator.apply(input);
            } catch (HospitalException | NumberFormatException ex) {
                System.out.println("Invalid value: " + ex.getMessage());
            }
        }
    }

    private static String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen - 2) + "..";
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
