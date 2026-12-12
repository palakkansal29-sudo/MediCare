package dao;

import exception.HospitalException;
import model.Appointment;
import validation.AppointmentValidator;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Scanner;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Data Access Object (DAO) responsible for all MySQL persistence operations
 * for Member 2's Appointment Management module.
 *
 * <p>Reuses {@link DoctorDAO#getConnection()} (which delegates to Member 3's
 * {@code database.DBConnection#getConnection()}) and uses {@link PreparedStatement}
 * and {@link ResultSet} with {@code try-with-resources} for all queries.</p>
 */
public class AppointmentDAO {

    private static final Logger LOGGER = Logger.getLogger(AppointmentDAO.class.getName());

    private static final String BASE_JOIN_SELECT =
            "SELECT a.appointment_id, a.patient_id, p.full_name AS patient_name, "
            + "a.doctor_id, d.doctor_name AS doctor_name, "
            + "a.appointment_date, a.appointment_time, a.appointment_reason, "
            + "a.appointment_status, a.notes, a.booking_date "
            + "FROM appointments a "
            + "JOIN patients p ON a.patient_id = p.patient_id "
            + "JOIN doctors d ON a.doctor_id = d.doctor_id ";

    private static final String SELECT_ALL_APPOINTMENTS_SQL =
            BASE_JOIN_SELECT + "ORDER BY a.appointment_date ASC, a.appointment_time ASC, a.appointment_id ASC";

    private static final String SELECT_APPOINTMENT_BY_ID_SQL =
            BASE_JOIN_SELECT + "WHERE a.appointment_id = ?";

    private static final String UPDATE_APPOINTMENT_SQL =
            "UPDATE appointments SET appointment_date = ?, appointment_time = ?, "
            + "appointment_reason = ?, appointment_status = ?, notes = ? "
            + "WHERE appointment_id = ?";

    private static final String COUNT_APPOINTMENTS_SQL =
            "SELECT COUNT(*) FROM appointments";

    private static final String PATIENT_EXISTS_SQL =
            "SELECT 1 FROM patients WHERE patient_id = ? LIMIT 1";

    private static final String LOCK_DOCTOR_ROW_SQL =
            "SELECT availability_status FROM doctors WHERE doctor_id = ? FOR UPDATE";

    private static final String CHECK_SCHEDULE_WINDOW_SQL =
            "SELECT 1 FROM doctor_availability "
            + "WHERE doctor_id = ? AND available_date = ? AND is_available = TRUE "
            + "  AND start_time <= ? AND end_time >= ? LIMIT 1";

    private static final String CHECK_DOCTOR_CONFLICT_SQL =
            "SELECT appointment_id, appointment_time FROM appointments "
            + "WHERE doctor_id = ? AND appointment_date = ? "
            + "  AND appointment_id <> ? "
            + "  AND appointment_status IN ('SCHEDULED', 'CONFIRMED', 'RESCHEDULED') "
            + "FOR UPDATE";

    private static final String CHECK_PATIENT_DUPLICATE_SQL =
            "SELECT 1 FROM appointments "
            + "WHERE patient_id = ? AND doctor_id = ? AND appointment_date = ? AND appointment_time = ? "
            + "  AND appointment_id <> ? "
            + "  AND appointment_status IN ('SCHEDULED', 'CONFIRMED', 'RESCHEDULED') "
            + "LIMIT 1";

    private static final String INSERT_APPOINTMENT_SQL =
            "INSERT INTO appointments (patient_id, doctor_id, appointment_date, appointment_time, "
            + "appointment_reason, appointment_status, notes) VALUES (?, ?, ?, ?, ?, ?, ?)";

    private static final String SELECT_BOOKING_DATE_SQL =
            "SELECT booking_date FROM appointments WHERE appointment_id = ?";

    private static final String SELECT_BY_PATIENT_SQL =
            BASE_JOIN_SELECT + "WHERE a.patient_id = ? ORDER BY a.appointment_date DESC, a.appointment_time DESC";

    private static final String SELECT_BY_DOCTOR_SQL =
            BASE_JOIN_SELECT + "WHERE a.doctor_id = ? ORDER BY a.appointment_date ASC, a.appointment_time ASC";

    private static final String LOCK_APPOINTMENT_BY_ID_SQL =
            "SELECT appointment_id, patient_id, doctor_id, appointment_date, appointment_time, "
            + "appointment_reason, appointment_status, notes, booking_date "
            + "FROM appointments WHERE appointment_id = ? FOR UPDATE";

    private static final String CANCEL_APPOINTMENT_SQL =
            "UPDATE appointments SET appointment_status = ? WHERE appointment_id = ?";

    private static final String RESCHEDULE_APPOINTMENT_SQL =
            "UPDATE appointments SET appointment_date = ?, appointment_time = ?, "
            + "appointment_status = ? WHERE appointment_id = ?";

    private final DoctorDAO doctorDAO;

    /**
     * Default constructor using shared {@link DoctorDAO} connection resolution.
     */
    public AppointmentDAO() {
        this.doctorDAO = new DoctorDAO();
    }

    /**
     * Constructor allowing custom connection injection via {@link DoctorDAO} for testing.
     *
     * @param doctorDAO configured {@link DoctorDAO}
     */
    public AppointmentDAO(DoctorDAO doctorDAO) {
        this.doctorDAO = doctorDAO != null ? doctorDAO : new DoctorDAO();
    }

    protected Connection getConnection() throws SQLException {
        return this.doctorDAO.getConnection();
    }

    protected DoctorDAO getDoctorDAO() {
        return this.doctorDAO;
    }

    /**
     * Books a new appointment for a registered patient with an available doctor
     * inside an atomic transaction.
     *
     * <p>Locks the target doctor row ({@code FOR UPDATE}) to serialize simultaneous
     * booking attempts, verifies patient/doctor existence, checks active doctor
     * availability schedule, rejects overlapping active slots (while ignoring
     * {@code CANCELLED} and {@code COMPLETED} records), and inserts the appointment
     * with {@code SCHEDULED} status.</p>
     *
     * @param appointment appointment request details
     * @return persisted {@link Appointment} populated with generated ID and joined names
     * @throws SQLException if a database error occurs
     */
    public Appointment bookAppointment(Appointment appointment) throws SQLException {
        if (appointment == null) {
            throw new HospitalException("Validation Error: Appointment cannot be null.");
        }
        appointment.setAppointmentStatus(Appointment.STATUS_SCHEDULED);
        AppointmentValidator.validateAppointmentForBooking(appointment);

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            final Connection txConn = conn;
            AppointmentValidator.validatePatientExists(
                    appointment.getPatientId(), id -> checkPatientExistsQuiet(txConn, id));

            String doctorStatus = lockAndFetchDoctorStatus(conn, appointment.getDoctorId());
            AppointmentValidator.validateDoctorExists(
                    appointment.getDoctorId(), id -> doctorStatus != null);

            if (!"ACTIVE".equalsIgnoreCase(doctorStatus)) {
                throw new HospitalException(
                        "Scheduling Error: Doctor #" + appointment.getDoctorId()
                        + " has status '" + doctorStatus + "' and is not accepting appointments.");
            }

            validateScheduleAndConflicts(conn, appointment.getPatientId(), appointment.getDoctorId(),
                    appointment.getAppointmentDate(), appointment.getAppointmentTime(), 0);

            try (PreparedStatement ps = conn.prepareStatement(INSERT_APPOINTMENT_SQL, Statement.RETURN_GENERATED_KEYS)) {
                ps.setInt(1, appointment.getPatientId());
                ps.setInt(2, appointment.getDoctorId());
                ps.setDate(3, Date.valueOf(appointment.getAppointmentDate()));
                ps.setTime(4, Time.valueOf(appointment.getAppointmentTime()));
                ps.setString(5, appointment.getAppointmentReason());
                ps.setString(6, Appointment.STATUS_SCHEDULED);
                ps.setString(7, appointment.getNotes());
                ps.executeUpdate();

                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (keys.next()) {
                        appointment.setAppointmentId(keys.getInt(1));
                    } else {
                        throw new SQLException("Booking failed; no generated appointment_id returned.");
                    }
                }
            }

            try (PreparedStatement datePs = conn.prepareStatement(SELECT_BOOKING_DATE_SQL)) {
                datePs.setInt(1, appointment.getAppointmentId());
                try (ResultSet rs = datePs.executeQuery()) {
                    if (rs.next()) {
                        Timestamp ts = rs.getTimestamp("booking_date");
                        if (ts != null) {
                            appointment.setBookingDate(ts.toLocalDateTime());
                        }
                    }
                }
            }

            conn.commit();
            Appointment persisted = getAppointmentById(appointment.getAppointmentId());
            return persisted != null ? persisted : appointment;
        } catch (SQLIntegrityConstraintViolationException ex) {
            rollbackQuietly(conn);
            throw new HospitalException(
                    "Slot Conflict: Appointment slot is already booked or references invalid patient/doctor.");
        } catch (SQLException | RuntimeException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    /**
     * Convenience method to book an appointment directly from parameters.
     *
     * @return persisted {@link Appointment}
     * @throws SQLException if a database error occurs
     */
    public Appointment bookAppointment(int patientId, int doctorId, LocalDate date,
                                       LocalTime time, String reason, String notes) throws SQLException {
        return bookAppointment(new Appointment(patientId, doctorId, date, time, reason, notes));
    }

    /**
     * Retrieves all appointments for a specific patient ordered by most recent date/time.
     *
     * @param patientId patient identifier
     * @return list of appointments belonging to the patient
     * @throws SQLException if query fails
     */
    public List<Appointment> getAppointmentsByPatientId(int patientId) throws SQLException {
        AppointmentValidator.validatePatientId(patientId);
        List<Appointment> appointments = new ArrayList<>();
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_BY_PATIENT_SQL)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    appointments.add(mapResultSetToAppointment(rs));
                }
            }
        }
        return appointments;
    }

    /**
     * Retrieves all appointments assigned to a specific doctor ordered chronologically.
     *
     * @param doctorId doctor identifier
     * @return list of appointments for the doctor
     * @throws SQLException if query fails
     */
    public List<Appointment> getAppointmentsByDoctorId(int doctorId) throws SQLException {
        AppointmentValidator.validateDoctorId(doctorId);
        List<Appointment> appointments = new ArrayList<>();
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_BY_DOCTOR_SQL)) {
            ps.setInt(1, doctorId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    appointments.add(mapResultSetToAppointment(rs));
                }
            }
        }
        return appointments;
    }

    /**
     * Checks whether a patient record exists in MySQL.
     *
     * @param patientId patient identifier
     * @return {@code true} if present
     * @throws SQLException if query fails
     */
    public boolean patientExists(int patientId) throws SQLException {
        if (patientId <= 0) {
            return false;
        }
        try (Connection conn = getConnection()) {
            return checkPatientExistsQuiet(conn, patientId);
        }
    }

    /**
     * Cancels an existing appointment by updating its status to {@code CANCELLED}
     * while preserving the appointment record in MySQL.
     *
     * @param appointmentId appointment identifier
     * @return updated {@link Appointment}
     * @throws SQLException if a database error occurs
     */
    public Appointment cancelAppointment(int appointmentId) throws SQLException {
        AppointmentValidator.validateAppointmentId(appointmentId);

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            Appointment existing = lockAppointmentById(conn, appointmentId);
            if (existing == null) {
                throw new HospitalException("Appointment #" + appointmentId + " was not found.");
            }
            if (Appointment.STATUS_COMPLETED.equalsIgnoreCase(existing.getAppointmentStatus())) {
                throw new HospitalException(
                        "Cannot cancel Appointment #" + appointmentId + " because it is already COMPLETED.");
            }
            if (Appointment.STATUS_CANCELLED.equalsIgnoreCase(existing.getAppointmentStatus())) {
                throw new HospitalException(
                        "Appointment #" + appointmentId + " is already CANCELLED.");
            }

            try (PreparedStatement ps = conn.prepareStatement(CANCEL_APPOINTMENT_SQL)) {
                ps.setString(1, Appointment.STATUS_CANCELLED);
                ps.setInt(2, appointmentId);
                ps.executeUpdate();
            }

            conn.commit();
            return getAppointmentById(appointmentId);
        } catch (SQLException | RuntimeException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    /**
     * Reschedules an existing active appointment to a new date and time while
     * checking doctor availability and preventing slot conflicts.
     *
     * @param appointmentId appointment identifier
     * @param newDate       new appointment date
     * @param newTime       new appointment start time
     * @return updated {@link Appointment} with status {@code RESCHEDULED}
     * @throws SQLException if a database error occurs
     */
    public Appointment rescheduleAppointment(int appointmentId,
                                             LocalDate newDate,
                                             LocalTime newTime) throws SQLException {
        AppointmentValidator.validateAppointmentId(appointmentId);
        AppointmentValidator.validateAppointmentDate(newDate);
        AppointmentValidator.validateAppointmentTime(newDate, newTime);

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            Appointment existing = lockAppointmentById(conn, appointmentId);
            if (existing == null) {
                throw new HospitalException("Appointment #" + appointmentId + " was not found.");
            }
            if (Appointment.STATUS_COMPLETED.equalsIgnoreCase(existing.getAppointmentStatus())) {
                throw new HospitalException(
                        "Cannot reschedule Appointment #" + appointmentId + " because it is already COMPLETED.");
            }
            if (Appointment.STATUS_CANCELLED.equalsIgnoreCase(existing.getAppointmentStatus())) {
                throw new HospitalException(
                        "Cannot reschedule Appointment #" + appointmentId + " because it is CANCELLED.");
            }

            String doctorStatus = lockAndFetchDoctorStatus(conn, existing.getDoctorId());
            if (!"ACTIVE".equalsIgnoreCase(doctorStatus)) {
                throw new HospitalException(
                        "Scheduling Error: Doctor #" + existing.getDoctorId()
                        + " is currently '" + doctorStatus + "' and cannot accept rescheduled slots.");
            }

            validateScheduleAndConflicts(conn, existing.getPatientId(), existing.getDoctorId(),
                    newDate, newTime, appointmentId);

            try (PreparedStatement ps = conn.prepareStatement(RESCHEDULE_APPOINTMENT_SQL)) {
                ps.setDate(1, Date.valueOf(newDate));
                ps.setTime(2, Time.valueOf(newTime));
                ps.setString(3, Appointment.STATUS_RESCHEDULED);
                ps.setInt(4, appointmentId);
                ps.executeUpdate();
            }

            conn.commit();
            return getAppointmentById(appointmentId);
        } catch (SQLIntegrityConstraintViolationException ex) {
            rollbackQuietly(conn);
            throw new HospitalException("Slot Conflict: The requested rescheduled slot is already occupied.");
        } catch (SQLException | RuntimeException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    /**
     * Transitions an active appointment to {@code COMPLETED} or {@code CONFIRMED}.
     *
     * @param appointmentId appointment identifier
     * @param targetStatus  {@code CONFIRMED} or {@code COMPLETED}
     * @return updated {@link Appointment}
     * @throws SQLException if a database error occurs
     */
    public Appointment updateAppointmentStatus(int appointmentId, String targetStatus) throws SQLException {
        AppointmentValidator.validateAppointmentId(appointmentId);
        String validStatus = AppointmentValidator.validateAppointmentStatus(targetStatus);

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            Appointment existing = lockAppointmentById(conn, appointmentId);
            if (existing == null) {
                throw new HospitalException("Appointment #" + appointmentId + " was not found.");
            }
            if (Appointment.STATUS_CANCELLED.equalsIgnoreCase(existing.getAppointmentStatus())
                    && !Appointment.STATUS_CANCELLED.equals(validStatus)) {
                throw new HospitalException(
                        "Cannot change status of a CANCELLED appointment (#" + appointmentId + ").");
            }

            try (PreparedStatement ps = conn.prepareStatement(CANCEL_APPOINTMENT_SQL)) {
                ps.setString(1, validStatus);
                ps.setInt(2, appointmentId);
                ps.executeUpdate();
            }

            conn.commit();
            return getAppointmentById(appointmentId);
        } catch (SQLException | RuntimeException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    protected Appointment lockAppointmentById(Connection conn, int appointmentId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(LOCK_APPOINTMENT_BY_ID_SQL)) {
            ps.setInt(1, appointmentId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                Date sqlDate = rs.getDate("appointment_date");
                Time sqlTime = rs.getTime("appointment_time");
                Timestamp bookingTs = rs.getTimestamp("booking_date");
                return new Appointment(
                        rs.getInt("appointment_id"),
                        rs.getInt("patient_id"),
                        rs.getInt("doctor_id"),
                        sqlDate != null ? sqlDate.toLocalDate() : null,
                        sqlTime != null ? sqlTime.toLocalTime() : null,
                        rs.getString("appointment_reason"),
                        rs.getString("appointment_status"),
                        rs.getString("notes"),
                        bookingTs != null ? bookingTs.toLocalDateTime() : null
                );
            }
        }
    }

    protected void validateScheduleAndConflicts(Connection conn, int patientId, int doctorId,
                                                LocalDate date, LocalTime time,
                                                int excludeAppointmentId) throws SQLException {
        LocalTime slotEnd = time.plusMinutes(AppointmentValidator.SLOT_DURATION_MINUTES);
        boolean withinSchedule = false;
        if (slotEnd.isAfter(time)) {
            try (PreparedStatement ps = conn.prepareStatement(CHECK_SCHEDULE_WINDOW_SQL)) {
                ps.setInt(1, doctorId);
                ps.setDate(2, Date.valueOf(date));
                ps.setTime(3, Time.valueOf(time));
                ps.setTime(4, Time.valueOf(slotEnd));
                try (ResultSet rs = ps.executeQuery()) {
                    withinSchedule = rs.next();
                }
            }
        }
        final boolean scheduleOk = withinSchedule;
        AppointmentValidator.validateDoctorScheduleAvailable(() -> scheduleOk, doctorId, date, time);

        boolean duplicatePatientSlot = false;
        try (PreparedStatement ps = conn.prepareStatement(CHECK_PATIENT_DUPLICATE_SQL)) {
            ps.setInt(1, patientId);
            ps.setInt(2, doctorId);
            ps.setDate(3, Date.valueOf(date));
            ps.setTime(4, Time.valueOf(time));
            ps.setInt(5, excludeAppointmentId);
            try (ResultSet rs = ps.executeQuery()) {
                duplicatePatientSlot = rs.next();
            }
        }
        final boolean dupFound = duplicatePatientSlot;
        AppointmentValidator.validateNoDuplicatePatientSlot(() -> dupFound, patientId, doctorId, date, time);

        boolean overlappingDoctorSlot = false;
        try (PreparedStatement ps = conn.prepareStatement(CHECK_DOCTOR_CONFLICT_SQL)) {
            ps.setInt(1, doctorId);
            ps.setDate(2, Date.valueOf(date));
            ps.setInt(3, excludeAppointmentId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    LocalTime existingTime = rs.getTime("appointment_time").toLocalTime();
                    if (AppointmentValidator.timesOverlap(time, existingTime)) {
                        overlappingDoctorSlot = true;
                        break;
                    }
                }
            }
        }
        final boolean conflictFound = overlappingDoctorSlot;
        AppointmentValidator.validateNoSchedulingConflict(() -> conflictFound, doctorId, date, time);
    }

    protected String lockAndFetchDoctorStatus(Connection conn, int doctorId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(LOCK_DOCTOR_ROW_SQL)) {
            ps.setInt(1, doctorId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString("availability_status") : null;
            }
        }
    }

    private boolean checkPatientExistsQuiet(Connection conn, int patientId) {
        try (PreparedStatement ps = conn.prepareStatement(PATIENT_EXISTS_SQL)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException ex) {
            throw new HospitalException("Failed to verify patient ID: " + ex.getMessage());
        }
    }

    /**
     * Retrieves all appointments joined with patient and doctor names.
     *
     * @return list of all {@link Appointment} records
     * @throws SQLException if query fails
     */
    public List<Appointment> getAllAppointments() throws SQLException {
        List<Appointment> appointments = new ArrayList<>();
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_ALL_APPOINTMENTS_SQL);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                appointments.add(mapResultSetToAppointment(rs));
            }
        }
        return appointments;
    }

    /**
     * Searches for a single appointment by its ID (with joined patient and doctor names).
     *
     * @param appointmentId appointment identifier
     * @return matching {@link Appointment}, or {@code null} if not found
     * @throws SQLException if query fails
     */
    public Appointment getAppointmentById(int appointmentId) throws SQLException {
        AppointmentValidator.validateAppointmentId(appointmentId);
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_APPOINTMENT_BY_ID_SQL)) {
            ps.setInt(1, appointmentId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapResultSetToAppointment(rs) : null;
            }
        }
    }

    /**
     * Updates editable details (reason, status, notes, date, time) of an existing appointment
     * inside a transaction.
     *
     * @param appointment updated appointment entity
     * @return {@code true} if the appointment existed and was updated
     * @throws SQLException if database error occurs
     */
    public boolean updateAppointment(Appointment appointment) throws SQLException {
        if (appointment == null) {
            throw new HospitalException("Validation Error: Appointment cannot be null.");
        }
        AppointmentValidator.validateAppointmentId(appointment.getAppointmentId());
        AppointmentValidator.validateAppointmentStatus(appointment.getAppointmentStatus());
        AppointmentValidator.validateAppointmentReason(appointment.getAppointmentReason());
        if (appointment.getAppointmentDate() == null || appointment.getAppointmentTime() == null) {
            throw new HospitalException("Validation Error: Appointment date and time cannot be null.");
        }

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            try (PreparedStatement ps = conn.prepareStatement(UPDATE_APPOINTMENT_SQL)) {
                ps.setDate(1, Date.valueOf(appointment.getAppointmentDate()));
                ps.setTime(2, Time.valueOf(appointment.getAppointmentTime()));
                ps.setString(3, appointment.getAppointmentReason());
                ps.setString(4, appointment.getAppointmentStatus());
                ps.setString(5, appointment.getNotes());
                ps.setInt(6, appointment.getAppointmentId());
                int affected = ps.executeUpdate();
                conn.commit();
                return affected > 0;
            }
        } catch (SQLException ex) {
            DoctorDAO.rollbackQuietly(conn);
            throw ex;
        } finally {
            DoctorDAO.restoreAndClose(conn, originalAutoCommit);
        }
    }

    /**
     * Counts all appointments in the database.
     *
     * @return total appointment count
     * @throws SQLException if query fails
     */
    public int getAppointmentCount() throws SQLException {
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(COUNT_APPOINTMENTS_SQL);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    // ==================== STREAM API FILTERING & SORTING ====================

    /**
     * Filters appointments on a specific date using Stream {@code filter()} and {@code sorted()}.
     *
     * @param date target appointment date
     * @return matching appointments sorted by time and appointment ID
     * @throws SQLException if query fails
     */
    public List<Appointment> filterAppointmentsByDate(LocalDate date) throws SQLException {
        if (date == null) {
            throw new HospitalException("Validation Error: Filter date is required.");
        }
        return filterByDate(getAllAppointments(), date);
    }

    /**
     * Filters a given list of appointments by date using Java Streams.
     */
    public List<Appointment> filterByDate(List<Appointment> appointments, LocalDate date) {
        if (appointments == null || date == null) {
            return Collections.emptyList();
        }
        return appointments.stream()
                .filter(a -> a != null && date.equals(a.getAppointmentDate()))
                .sorted(Comparator.comparing(Appointment::getAppointmentTime,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparingInt(Appointment::getAppointmentId))
                .collect(Collectors.toList());
    }

    /**
     * Filters appointments by doctor ID using Stream {@code filter()}.
     */
    public List<Appointment> filterAppointmentsByDoctor(int doctorId) throws SQLException {
        AppointmentValidator.validateDoctorId(doctorId);
        return filterByDoctor(getAllAppointments(), doctorId);
    }

    public List<Appointment> filterByDoctor(List<Appointment> appointments, int doctorId) {
        if (appointments == null || doctorId <= 0) {
            return Collections.emptyList();
        }
        return appointments.stream()
                .filter(a -> a != null && a.getDoctorId() == doctorId)
                .sorted(dateTimeComparator())
                .collect(Collectors.toList());
    }

    /**
     * Filters appointments by patient ID using Stream {@code filter()}.
     */
    public List<Appointment> filterAppointmentsByPatient(int patientId) throws SQLException {
        AppointmentValidator.validatePatientId(patientId);
        return filterByPatient(getAllAppointments(), patientId);
    }

    public List<Appointment> filterByPatient(List<Appointment> appointments, int patientId) {
        if (appointments == null || patientId <= 0) {
            return Collections.emptyList();
        }
        return appointments.stream()
                .filter(a -> a != null && a.getPatientId() == patientId)
                .sorted(dateTimeComparator())
                .collect(Collectors.toList());
    }

    /**
     * Filters appointments by status using Stream {@code filter()}.
     */
    public List<Appointment> filterAppointmentsByStatus(String status) throws SQLException {
        String validStatus = AppointmentValidator.validateAppointmentStatus(status);
        return filterByStatus(getAllAppointments(), validStatus);
    }

    public List<Appointment> filterByStatus(List<Appointment> appointments, String status) {
        if (appointments == null || status == null) {
            return Collections.emptyList();
        }
        String validStatus = AppointmentValidator.validateAppointmentStatus(status);
        return appointments.stream()
                .filter(a -> a != null && validStatus.equalsIgnoreCase(a.getAppointmentStatus()))
                .sorted(dateTimeComparator())
                .collect(Collectors.toList());
    }

    /**
     * Sorts appointments chronologically by {@code appointmentDate}, then {@code appointmentTime},
     * then {@code appointmentId} using Stream {@code sorted()}.
     */
    public List<Appointment> sortAppointmentsByDateAndTime(List<Appointment> appointments) {
        if (appointments == null || appointments.isEmpty()) {
            return Collections.emptyList();
        }
        return appointments.stream()
                .filter(a -> a != null)
                .sorted(dateTimeComparator())
                .collect(Collectors.toList());
    }

    /**
     * Retrieves all appointments sorted chronologically via Streams.
     */
    public List<Appointment> getAppointmentsSortedByDateAndTime() throws SQLException {
        return sortAppointmentsByDateAndTime(getAllAppointments());
    }

    /**
     * Sorts appointments by ascending {@code appointmentId} using Stream {@code sorted()}.
     */
    public List<Appointment> sortAppointmentsById(List<Appointment> appointments) {
        if (appointments == null || appointments.isEmpty()) {
            return Collections.emptyList();
        }
        return appointments.stream()
                .filter(a -> a != null)
                .sorted(Comparator.comparingInt(Appointment::getAppointmentId))
                .collect(Collectors.toList());
    }

    /**
     * Retrieves distinct appointment statuses present using Stream {@code map()} and {@code distinct()}.
     */
    public List<String> getDistinctStatuses(List<Appointment> appointments) {
        if (appointments == null || appointments.isEmpty()) {
            return Collections.emptyList();
        }
        return appointments.stream()
                .map(Appointment::getAppointmentStatus)
                .filter(s -> s != null && !s.trim().isEmpty())
                .distinct()
                .sorted()
                .collect(Collectors.toList());
    }

    /**
     * Counts appointments matching a status using Stream {@code filter()} and {@code count()}.
     */
    public long countByStatus(List<Appointment> appointments, String status) {
        if (appointments == null || status == null) {
            return 0L;
        }
        String validStatus = AppointmentValidator.validateAppointmentStatus(status);
        return appointments.stream()
                .filter(a -> a != null && validStatus.equalsIgnoreCase(a.getAppointmentStatus()))
                .count();
    }

    /**
     * Returns a paginated slice of sorted appointments using Stream {@code skip()} and {@code limit()}.
     */
    public List<Appointment> getPaginatedAppointments(List<Appointment> appointments,
                                                      int pageNumber, int pageSize) {
        if (appointments == null || appointments.isEmpty() || pageNumber <= 0 || pageSize <= 0) {
            return Collections.emptyList();
        }
        long offset = (long) (pageNumber - 1) * pageSize;
        return appointments.stream()
                .sorted(dateTimeComparator())
                .skip(offset)
                .limit(pageSize)
                .collect(Collectors.toList());
    }

    /**
     * Groups appointments by doctor ID using {@link HashMap} and counts distinct patients
     * using {@link HashSet}.
     */
    public Map<Integer, List<Appointment>> groupAppointmentsByDoctor(List<Appointment> appointments) {
        Map<Integer, List<Appointment>> grouped = new HashMap<>();
        if (appointments == null) {
            return grouped;
        }
        for (Appointment appt : appointments) {
            if (appt != null) {
                grouped.computeIfAbsent(appt.getDoctorId(), k -> new ArrayList<>()).add(appt);
            }
        }
        return grouped;
    }

    public int countDistinctPatients(List<Appointment> appointments) {
        if (appointments == null || appointments.isEmpty()) {
            return 0;
        }
        Set<Integer> patientIds = new HashSet<>();
        for (Appointment appt : appointments) {
            if (appt != null && appt.getPatientId() > 0) {
                patientIds.add(appt.getPatientId());
            }
        }
        return patientIds.size();
    }

    private static Comparator<Appointment> dateTimeComparator() {
        return Comparator.comparing(Appointment::getAppointmentDate,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Appointment::getAppointmentTime,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparingInt(Appointment::getAppointmentId);
    }

    // ==================== CONSOLE MENU INTEGRATION ====================

    /**
     * Public integration entry point for Member 4's main application menu.
     */
    public static void showAppointmentMenu() {
        showAppointmentMenu(new Scanner(System.in));
    }

    /**
     * Launches the interactive Appointment Management console menu using a shared {@link Scanner}.
     *
     * @param scanner shared console input scanner
     */
    public static void showAppointmentMenu(Scanner scanner) {
        Scanner activeScanner = scanner != null ? scanner : new Scanner(System.in);
        new AppointmentDAO().launchAppointmentMenu(activeScanner);
    }

    /**
     * Interactive menu runner for Member 2's Appointment Management module.
     *
     * @param scanner shared console scanner
     */
    public void launchAppointmentMenu(Scanner scanner) {
        while (true) {
            System.out.println("\n========== APPOINTMENT MANAGEMENT ==========");
            System.out.println("1. Book Appointment");
            System.out.println("2. View All Appointments");
            System.out.println("3. Search Appointment by ID");
            System.out.println("4. View Appointments by Patient");
            System.out.println("5. View Appointments by Doctor");
            System.out.println("6. Cancel Appointment");
            System.out.println("7. Reschedule Appointment");
            System.out.println("8. Filter Appointments");
            System.out.println("9. Sort Appointments");
            System.out.println("10. Return");

            int choice;
            try {
                choice = AppointmentValidator.readIntInRange(scanner, "Enter your choice (1-10): ", 1, 10);
            } catch (NoSuchElementException ex) {
                System.out.println("Menu closed: " + ex.getMessage());
                return;
            }

            if (choice == 10) {
                System.out.println("Returning to Main Menu...");
                return;
            }

            try {
                switch (choice) {
                    case 1:
                        handleBookAppointment(scanner);
                        break;
                    case 2:
                        displayAppointmentsTable(getAllAppointments(), "ALL APPOINTMENTS");
                        break;
                    case 3:
                        handleSearchAppointmentById(scanner);
                        break;
                    case 4:
                        handleViewByPatient(scanner);
                        break;
                    case 5:
                        handleViewByDoctor(scanner);
                        break;
                    case 6:
                        handleCancelAppointment(scanner);
                        break;
                    case 7:
                        handleRescheduleAppointment(scanner);
                        break;
                    case 8:
                        handleFilterAppointments(scanner);
                        break;
                    case 9:
                        handleSortAppointments(scanner);
                        break;
                    default:
                        System.out.println("Invalid choice.");
                }
            } catch (SQLTimeoutException | SQLNonTransientConnectionException | SQLRecoverableException ex) {
                logSqlWarning("MySQL connection failure", ex);
                System.out.println("Database connection unavailable. Please verify MySQL Server is running.");
            } catch (SQLIntegrityConstraintViolationException ex) {
                logSqlWarning("Constraint violation", ex);
                System.out.println("Scheduling / Foreign Key conflict: " + ex.getMessage());
            } catch (SQLException ex) {
                logSqlWarning("SQL failure", ex);
                System.out.println("Database operation failed: " + ex.getMessage());
            } catch (HospitalException | IllegalArgumentException ex) {
                System.out.println(ex.getMessage());
            } catch (NoSuchElementException ex) {
                System.out.println("Input aborted.");
                return;
            }
        }
    }

    private void handleBookAppointment(Scanner scanner) throws SQLException {
        System.out.println("\n--- Book Appointment ---");
        int patientId = AppointmentValidator.readPositiveInt(scanner, "Patient ID: ", "Patient ID");
        int doctorId = AppointmentValidator.readPositiveInt(scanner, "Doctor ID: ", "Doctor ID");
        LocalDate date = AppointmentValidator.readDate(scanner, "Appointment Date (YYYY-MM-DD): ");

        List<LocalTime> openSlots = this.doctorDAO.getAvailableTimeSlots(doctorId, date);
        if (!openSlots.isEmpty()) {
            System.out.println("Available 30-min slots on " + date + ": " + openSlots);
        }

        LocalTime time = AppointmentValidator.readTime(scanner, "Appointment Time (HH:MM): ");
        String reason = AppointmentValidator.readRequiredText(scanner, "Appointment Reason: ", "Appointment reason");
        System.out.print("Notes (optional, press Enter to skip): ");
        String notes = scanner.hasNextLine() ? scanner.nextLine().trim() : "";

        Appointment created = bookAppointment(patientId, doctorId, date, time, reason, notes);
        System.out.println("\nAppointment booked successfully!");
        System.out.println(created.toDetailedSummary());
    }

    private void handleSearchAppointmentById(Scanner scanner) throws SQLException {
        int id = AppointmentValidator.readPositiveInt(scanner, "Enter Appointment ID: ", "Appointment ID");
        Appointment appt = getAppointmentById(id);
        if (appt == null) {
            System.out.println("Appointment #" + id + " was not found.");
            return;
        }
        System.out.println(appt.toDetailedSummary());
    }

    private void handleViewByPatient(Scanner scanner) throws SQLException {
        int patientId = AppointmentValidator.readPositiveInt(scanner, "Enter Patient ID: ", "Patient ID");
        displayAppointmentsTable(getAppointmentsByPatientId(patientId),
                "APPOINTMENTS FOR PATIENT #" + patientId);
    }

    private void handleViewByDoctor(Scanner scanner) throws SQLException {
        int doctorId = AppointmentValidator.readPositiveInt(scanner, "Enter Doctor ID: ", "Doctor ID");
        displayAppointmentsTable(getAppointmentsByDoctorId(doctorId),
                "APPOINTMENTS FOR DOCTOR #" + doctorId);
    }

    private void handleCancelAppointment(Scanner scanner) throws SQLException {
        int id = AppointmentValidator.readPositiveInt(scanner, "Enter Appointment ID to cancel: ", "Appointment ID");
        Appointment cancelled = cancelAppointment(id);
        System.out.println("Appointment #" + id + " cancelled successfully. Record preserved.");
        System.out.println(cancelled.toDetailedSummary());
    }

    private void handleRescheduleAppointment(Scanner scanner) throws SQLException {
        System.out.println("\n--- Reschedule Appointment ---");
        int id = AppointmentValidator.readPositiveInt(scanner, "Enter Appointment ID: ", "Appointment ID");
        LocalDate newDate = AppointmentValidator.readDate(scanner, "New Appointment Date (YYYY-MM-DD): ");
        LocalTime newTime = AppointmentValidator.readTime(scanner, "New Appointment Time (HH:MM): ");
        Appointment updated = rescheduleAppointment(id, newDate, newTime);
        System.out.println("Appointment #" + id + " rescheduled successfully!");
        System.out.println(updated.toDetailedSummary());
    }

    private void handleFilterAppointments(Scanner scanner) throws SQLException {
        System.out.println("\n--- Filter Appointments (Streams) ---");
        System.out.println("1. Filter by Date");
        System.out.println("2. Filter by Doctor ID");
        System.out.println("3. Filter by Patient ID");
        System.out.println("4. Filter by Status");
        int opt = AppointmentValidator.readIntInRange(scanner, "Select filter option (1-4): ", 1, 4);

        switch (opt) {
            case 1:
                LocalDate date = AppointmentValidator.readDate(scanner, "Enter Date (YYYY-MM-DD): ");
                displayAppointmentsTable(filterAppointmentsByDate(date), "APPOINTMENTS ON " + date);
                break;
            case 2:
                int docId = AppointmentValidator.readPositiveInt(scanner, "Enter Doctor ID: ", "Doctor ID");
                displayAppointmentsTable(filterAppointmentsByDoctor(docId), "APPOINTMENTS FOR DOCTOR #" + docId);
                break;
            case 3:
                int patId = AppointmentValidator.readPositiveInt(scanner, "Enter Patient ID: ", "Patient ID");
                displayAppointmentsTable(filterAppointmentsByPatient(patId), "APPOINTMENTS FOR PATIENT #" + patId);
                break;
            case 4:
                String status = AppointmentValidator.readAppointmentStatus(
                        scanner, "Enter Status (SCHEDULED/CONFIRMED/COMPLETED/CANCELLED/RESCHEDULED): ");
                displayAppointmentsTable(filterAppointmentsByStatus(status), "APPOINTMENTS WITH STATUS " + status);
                break;
            default:
                break;
        }
    }

    private void handleSortAppointments(Scanner scanner) throws SQLException {
        System.out.println("\n--- Sort Appointments (Streams) ---");
        System.out.println("1. Sort by Date and Time");
        System.out.println("2. Sort by Appointment ID");
        int opt = AppointmentValidator.readIntInRange(scanner, "Select sort option (1-2): ", 1, 2);

        List<Appointment> all = getAllAppointments();
        if (opt == 1) {
            displayAppointmentsTable(sortAppointmentsByDateAndTime(all), "APPOINTMENTS SORTED BY DATE & TIME");
        } else {
            displayAppointmentsTable(sortAppointmentsById(all), "APPOINTMENTS SORTED BY ID");
        }
    }

    private void displayAppointmentsTable(List<Appointment> appointments, String title) {
        System.out.println("\n--- " + title + " ---");
        if (appointments == null || appointments.isEmpty()) {
            System.out.println("No appointments found.");
            return;
        }
        System.out.printf("%-5s %-22s %-22s %-12s %-8s %-22s %-13s%n",
                "ID", "Patient", "Doctor", "Date", "Time", "Reason", "Status");
        System.out.println("--------------------------------------------------------------------------------------------------------------");
        for (Appointment a : appointments) {
            String pLabel = a.getPatientName().isEmpty()
                    ? String.valueOf(a.getPatientId())
                    : a.getPatientId() + " - " + a.getPatientName();
            String dLabel = a.getDoctorName().isEmpty()
                    ? String.valueOf(a.getDoctorId())
                    : a.getDoctorId() + " - " + a.getDoctorName();
            System.out.printf("%-5d %-22s %-22s %-12s %-8s %-22s %-13s%n",
                    a.getAppointmentId(),
                    truncate(pLabel, 21),
                    truncate(dLabel, 21),
                    a.getAppointmentDate() != null ? a.getAppointmentDate().toString() : "N/A",
                    a.getAppointmentTime() != null ? a.getAppointmentTime().toString() : "N/A",
                    truncate(a.getAppointmentReason(), 21),
                    a.getAppointmentStatus());
        }
    }

    private static String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen - 2) + "..";
    }

    protected Appointment mapResultSetToAppointment(ResultSet rs) throws SQLException {
        Date sqlDate = rs.getDate("appointment_date");
        Time sqlTime = rs.getTime("appointment_time");
        Timestamp bookingTs = rs.getTimestamp("booking_date");

        LocalDate apptDate = sqlDate != null ? sqlDate.toLocalDate() : null;
        LocalTime apptTime = sqlTime != null ? sqlTime.toLocalTime() : null;
        LocalDateTime bookingDate = bookingTs != null ? bookingTs.toLocalDateTime() : null;

        Appointment appt = new Appointment(
                rs.getInt("appointment_id"),
                rs.getInt("patient_id"),
                rs.getInt("doctor_id"),
                apptDate,
                apptTime,
                rs.getString("appointment_reason"),
                rs.getString("appointment_status"),
                rs.getString("notes"),
                bookingDate
        );
        appt.setPatientName(rs.getString("patient_name"));
        appt.setDoctorName(rs.getString("doctor_name"));
        return appt;
    }

    protected static void rollbackQuietly(Connection conn) {
        DoctorDAO.rollbackQuietly(conn);
    }

    protected static void restoreAndClose(Connection conn, boolean originalAutoCommit) {
        DoctorDAO.restoreAndClose(conn, originalAutoCommit);
    }

    protected static void logSqlWarning(String context, SQLException ex) {
        LOGGER.log(Level.WARNING, context + " [state=" + ex.getSQLState() + ", code=" + ex.getErrorCode() + "]", ex);
    }
}
