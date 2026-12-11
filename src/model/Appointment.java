package model;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Objects;

/**
 * Domain entity representing a scheduled hospital appointment in the MediCare system.
 *
 * <p>Uses {@link LocalDate}, {@link LocalTime}, and {@link LocalDateTime} for type-safe
 * scheduling and maps directly to the MySQL {@code appointments} table while preserving
 * backward-compatible accessors for existing service classes.</p>
 */
public class Appointment {

    public static final String STATUS_SCHEDULED = "SCHEDULED";
    public static final String STATUS_CONFIRMED = "CONFIRMED";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_CANCELLED = "CANCELLED";
    public static final String STATUS_RESCHEDULED = "RESCHEDULED";

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter BOOKING_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private int appointmentId;
    private int patientId;
    private int doctorId;
    private LocalDate appointmentDate;
    private LocalTime appointmentTime;
    private String appointmentReason;
    private String appointmentStatus;
    private String notes;
    private LocalDateTime bookingDate;

    // Optional joined display metadata populated by SQL JOIN queries
    private String patientName;
    private String doctorName;

    /**
     * Default constructor initializing safe defaults.
     */
    public Appointment() {
        this.appointmentId = 0;
        this.patientId = 0;
        this.doctorId = 0;
        this.appointmentDate = null;
        this.appointmentTime = null;
        this.appointmentReason = "";
        this.appointmentStatus = STATUS_SCHEDULED;
        this.notes = "";
        this.bookingDate = LocalDateTime.now();
        this.patientName = "";
        this.doctorName = "";
    }

    /**
     * Backward-compatible constructor used by existing Phase 1 modules
     * ({@code AppointmentService}, {@code Main}).
     *
     * @param appointmentId   appointment identifier
     * @param patientId       patient identifier
     * @param doctorId        doctor identifier
     * @param appointmentDate date string (ISO {@code yyyy-MM-dd} preferred)
     * @param appointmentTime time string ({@code HH:mm} or {@code HH:mm:ss} preferred)
     * @param status          appointment status
     */
    public Appointment(int appointmentId, int patientId, int doctorId,
                       String appointmentDate, String appointmentTime, String status) {
        this(appointmentId, patientId, doctorId,
                parseDateSafe(appointmentDate),
                parseTimeSafe(appointmentTime),
                "",
                normalizeStatus(status),
                "",
                LocalDateTime.now());
    }

    /**
     * Booking constructor for creating a new appointment prior to MySQL ID generation.
     *
     * @param patientId         patient identifier
     * @param doctorId          doctor identifier
     * @param appointmentDate   scheduled date
     * @param appointmentTime   scheduled time
     * @param appointmentReason reason for consultation
     * @param notes             optional clinical or scheduling notes
     */
    public Appointment(int patientId, int doctorId, LocalDate appointmentDate,
                       LocalTime appointmentTime, String appointmentReason, String notes) {
        this(0, patientId, doctorId, appointmentDate, appointmentTime,
                appointmentReason, STATUS_SCHEDULED, notes, LocalDateTime.now());
    }

    /**
     * Full parameterized constructor initializing all database-mapped attributes.
     *
     * @param appointmentId     unique appointment ID
     * @param patientId         referenced patient ID
     * @param doctorId          referenced doctor ID
     * @param appointmentDate   scheduled date
     * @param appointmentTime   scheduled time
     * @param appointmentReason consultation reason
     * @param appointmentStatus current lifecycle status
     * @param notes             additional notes
     * @param bookingDate       timestamp when the appointment was created
     */
    public Appointment(int appointmentId, int patientId, int doctorId,
                       LocalDate appointmentDate, LocalTime appointmentTime,
                       String appointmentReason, String appointmentStatus,
                       String notes, LocalDateTime bookingDate) {
        this.appointmentId = appointmentId;
        this.patientId = patientId;
        this.doctorId = doctorId;
        this.appointmentDate = appointmentDate;
        this.appointmentTime = appointmentTime;
        this.appointmentReason = safeTrim(appointmentReason);
        this.appointmentStatus = normalizeStatus(appointmentStatus);
        this.notes = safeTrim(notes);
        this.bookingDate = bookingDate != null ? bookingDate : LocalDateTime.now();
        this.patientName = "";
        this.doctorName = "";
    }

    public int getAppointmentId() {
        return this.appointmentId;
    }

    public void setAppointmentId(int appointmentId) {
        this.appointmentId = appointmentId;
    }

    public int getPatientId() {
        return this.patientId;
    }

    public void setPatientId(int patientId) {
        this.patientId = patientId;
    }

    public int getDoctorId() {
        return this.doctorId;
    }

    public void setDoctorId(int doctorId) {
        this.doctorId = doctorId;
    }

    public LocalDate getAppointmentDate() {
        return this.appointmentDate;
    }

    public void setAppointmentDate(LocalDate appointmentDate) {
        this.appointmentDate = appointmentDate;
    }

    public LocalTime getAppointmentTime() {
        return this.appointmentTime;
    }

    public void setAppointmentTime(LocalTime appointmentTime) {
        this.appointmentTime = appointmentTime;
    }

    public String getAppointmentReason() {
        return this.appointmentReason;
    }

    public void setAppointmentReason(String appointmentReason) {
        this.appointmentReason = safeTrim(appointmentReason);
    }

    public String getAppointmentStatus() {
        return this.appointmentStatus;
    }

    public void setAppointmentStatus(String appointmentStatus) {
        this.appointmentStatus = normalizeStatus(appointmentStatus);
    }

    /**
     * Backward-compatible alias for {@link #getAppointmentStatus()}.
     *
     * @return current appointment status
     */
    public String getStatus() {
        return this.appointmentStatus;
    }

    /**
     * Backward-compatible alias for {@link #setAppointmentStatus(String)}.
     *
     * @param status updated appointment status
     */
    public void setStatus(String status) {
        setAppointmentStatus(status);
    }

    public String getNotes() {
        return this.notes;
    }

    public void setNotes(String notes) {
        this.notes = safeTrim(notes);
    }

    public LocalDateTime getBookingDate() {
        return this.bookingDate;
    }

    public void setBookingDate(LocalDateTime bookingDate) {
        this.bookingDate = bookingDate;
    }

    public String getPatientName() {
        return this.patientName;
    }

    public void setPatientName(String patientName) {
        this.patientName = safeTrim(patientName);
    }

    public String getDoctorName() {
        return this.doctorName;
    }

    public void setDoctorName(String doctorName) {
        this.doctorName = safeTrim(doctorName);
    }

    /**
     * Returns whether this appointment currently holds an active doctor time slot.
     *
     * @return {@code true} if status is {@code SCHEDULED}, {@code CONFIRMED}, or {@code RESCHEDULED}
     */
    public boolean isActiveSlot() {
        return STATUS_SCHEDULED.equalsIgnoreCase(this.appointmentStatus)
                || STATUS_CONFIRMED.equalsIgnoreCase(this.appointmentStatus)
                || STATUS_RESCHEDULED.equalsIgnoreCase(this.appointmentStatus);
    }

    /**
     * Formats complete appointment information including joined patient/doctor names when available.
     *
     * @return formatted multi-line appointment summary
     */
    public String toDetailedSummary() {
        String dateText = this.appointmentDate != null ? this.appointmentDate.format(DATE_FORMAT) : "N/A";
        String timeText = this.appointmentTime != null ? this.appointmentTime.format(TIME_FORMAT) : "N/A";
        String bookedText = this.bookingDate != null ? this.bookingDate.format(BOOKING_FORMAT) : "N/A";
        String patientLabel = !this.patientName.isEmpty()
                ? this.patientId + " (" + this.patientName + ")"
                : String.valueOf(this.patientId);
        String doctorLabel = !this.doctorName.isEmpty()
                ? this.doctorId + " (" + this.doctorName + ")"
                : String.valueOf(this.doctorId);

        StringBuilder sb = new StringBuilder();
        sb.append("--------------------------------------------------\n");
        sb.append("Appointment ID : ").append(this.appointmentId).append('\n');
        sb.append("Patient        : ").append(patientLabel).append('\n');
        sb.append("Doctor         : ").append(doctorLabel).append('\n');
        sb.append("Date           : ").append(dateText).append('\n');
        sb.append("Time           : ").append(timeText).append('\n');
        sb.append("Reason         : ").append(this.appointmentReason.isEmpty() ? "N/A" : this.appointmentReason).append('\n');
        sb.append("Status         : ").append(this.appointmentStatus).append('\n');
        sb.append("Notes          : ").append(this.notes.isEmpty() ? "None" : this.notes).append('\n');
        sb.append("Booked On      : ").append(bookedText).append('\n');
        sb.append("--------------------------------------------------");
        return sb.toString();
    }

    private static String normalizeStatus(String status) {
        if (status == null || status.trim().isEmpty()) {
            return STATUS_SCHEDULED;
        }
        String upper = status.trim().toUpperCase();
        if ("BOOKED".equals(upper)) {
            return STATUS_SCHEDULED;
        }
        return upper;
    }

    private static String safeTrim(String value) {
        return value == null ? "" : value.trim();
    }

    private static LocalDate parseDateSafe(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    private static LocalTime parseTimeSafe(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return LocalTime.parse(value.trim());
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof Appointment)) {
            return false;
        }
        Appointment other = (Appointment) obj;
        if (this.appointmentId > 0 && other.appointmentId > 0) {
            return this.appointmentId == other.appointmentId;
        }
        return this.appointmentId == other.appointmentId
                && this.patientId == other.patientId
                && this.doctorId == other.doctorId
                && Objects.equals(this.appointmentDate, other.appointmentDate)
                && Objects.equals(this.appointmentTime, other.appointmentTime);
    }

    @Override
    public int hashCode() {
        if (this.appointmentId > 0) {
            return Objects.hash(this.appointmentId);
        }
        return Objects.hash(this.patientId, this.doctorId, this.appointmentDate, this.appointmentTime);
    }

    @Override
    public String toString() {
        String dateText = this.appointmentDate != null ? this.appointmentDate.format(DATE_FORMAT) : "N/A";
        String timeText = this.appointmentTime != null ? this.appointmentTime.format(TIME_FORMAT) : "N/A";
        return "Appointment{"
                + "appointmentId=" + this.appointmentId
                + ", patientId=" + this.patientId
                + (!this.patientName.isEmpty() ? " (" + this.patientName + ")" : "")
                + ", doctorId=" + this.doctorId
                + (!this.doctorName.isEmpty() ? " (" + this.doctorName + ")" : "")
                + ", date=" + dateText
                + ", time=" + timeText
                + ", reason='" + this.appointmentReason + '\''
                + ", status='" + this.appointmentStatus + '\''
                + '}';
    }
}
