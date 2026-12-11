package dao;

import exception.HospitalException;
import model.Appointment;
import validation.AppointmentValidator;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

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
