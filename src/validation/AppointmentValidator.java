package validation;

import exception.HospitalException;
import model.Appointment;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.NoSuchElementException;
import java.util.Scanner;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;

/**
 * Centralized validation utility for Appointment booking, status transitions,
 * and scheduling conflict checks.
 *
 * <p>Keeps all validation rules decoupled from JDBC / SQL logic. Database existence
 * and schedule checks are supplied via {@link IntPredicate} and {@link BooleanSupplier}
 * callbacks by the DAO layer.</p>
 */
public final class AppointmentValidator {

    public static final int SLOT_DURATION_MINUTES = 30;

    public static final Set<String> VALID_APPOINTMENT_STATUSES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    Appointment.STATUS_SCHEDULED,
                    Appointment.STATUS_CONFIRMED,
                    Appointment.STATUS_COMPLETED,
                    Appointment.STATUS_CANCELLED,
                    Appointment.STATUS_RESCHEDULED
            )));

    private AppointmentValidator() {
        // Utility class; prevent instantiation.
    }

    public static int validateAppointmentId(int appointmentId) {
        if (appointmentId <= 0) {
            throw new HospitalException("Validation Error: Appointment ID must be a positive integer.");
        }
        return appointmentId;
    }

    public static int validatePatientId(int patientId) {
        if (patientId <= 0) {
            throw new HospitalException("Validation Error: Patient ID must be a positive integer.");
        }
        return patientId;
    }

    public static int validateDoctorId(int doctorId) {
        if (doctorId <= 0) {
            throw new HospitalException("Validation Error: Doctor ID must be a positive integer.");
        }
        return doctorId;
    }

    public static LocalDate validateAppointmentDate(LocalDate appointmentDate) {
        if (appointmentDate == null) {
            throw new HospitalException("Validation Error: Appointment date is required.");
        }
        if (appointmentDate.isBefore(LocalDate.now())) {
            throw new HospitalException(
                    "Validation Error: Cannot schedule an appointment in the past (" + appointmentDate + ").");
        }
        return appointmentDate;
    }

    public static LocalTime validateAppointmentTime(LocalDate appointmentDate, LocalTime appointmentTime) {
        if (appointmentTime == null) {
            throw new HospitalException("Validation Error: Appointment time is required.");
        }
        if (appointmentDate != null && appointmentDate.equals(LocalDate.now())
                && appointmentTime.isBefore(LocalTime.now())) {
            throw new HospitalException(
                    "Validation Error: Appointment time (" + appointmentTime + ") has already passed for today.");
        }
        return appointmentTime;
    }

    public static String validateAppointmentReason(String reason) {
        if (reason == null || reason.trim().isEmpty()) {
            throw new HospitalException("Validation Error: Appointment reason is required and cannot be blank.");
        }
        String trimmed = reason.trim();
        if (trimmed.length() < 3 || trimmed.length() > 255) {
            throw new HospitalException(
                    "Validation Error: Appointment reason must be between 3 and 255 characters.");
        }
        return trimmed;
    }

    public static String validateAppointmentStatus(String status) {
        if (status == null || status.trim().isEmpty()) {
            throw new HospitalException("Validation Error: Appointment status cannot be blank.");
        }
        String normalized = status.trim().toUpperCase();
        if (!VALID_APPOINTMENT_STATUSES.contains(normalized)) {
            throw new HospitalException(
                    "Validation Error: Invalid appointment status '" + status
                    + "'. Supported statuses: " + VALID_APPOINTMENT_STATUSES);
        }
        return normalized;
    }

    public static void validatePatientExists(int patientId, IntPredicate patientExistsLookup) {
        validatePatientId(patientId);
        if (patientExistsLookup == null || !patientExistsLookup.test(patientId)) {
            throw new HospitalException(
                    "Validation Error: Patient ID " + patientId + " does not exist.");
        }
    }

    public static void validateDoctorExists(int doctorId, IntPredicate doctorExistsLookup) {
        validateDoctorId(doctorId);
        if (doctorExistsLookup == null || !doctorExistsLookup.test(doctorId)) {
            throw new HospitalException(
                    "Validation Error: Doctor ID " + doctorId + " does not exist.");
        }
    }

    public static void validateDoctorScheduleAvailable(BooleanSupplier scheduleCheck,
                                                       int doctorId,
                                                       LocalDate date,
                                                       LocalTime time) {
        if (scheduleCheck == null || !scheduleCheck.getAsBoolean()) {
            throw new HospitalException(
                    "Scheduling Error: Doctor #" + doctorId + " is not available on "
                    + date + " at " + time + " (outside active schedule or inactive status).");
        }
    }

    public static void validateNoSchedulingConflict(BooleanSupplier hasConflictCheck,
                                                    int doctorId,
                                                    LocalDate date,
                                                    LocalTime time) {
        if (hasConflictCheck != null && hasConflictCheck.getAsBoolean()) {
            throw new HospitalException(
                    "Slot Conflict: Doctor #" + doctorId + " already has an active appointment overlapping "
                    + date + " at " + time + ".");
        }
    }

    public static void validateNoDuplicatePatientSlot(BooleanSupplier duplicateCheck,
                                                      int patientId,
                                                      int doctorId,
                                                      LocalDate date,
                                                      LocalTime time) {
        if (duplicateCheck != null && duplicateCheck.getAsBoolean()) {
            throw new HospitalException(
                    "Duplicate Booking: Patient #" + patientId + " already has an active appointment with Doctor #"
                    + doctorId + " on " + date + " at " + time + ".");
        }
    }

    /**
     * Checks whether two appointment start times overlap given {@link #SLOT_DURATION_MINUTES}.
     *
     * @param timeA first appointment start time
     * @param timeB second appointment start time
     * @return {@code true} if the two 30-minute intervals overlap
     */
    public static boolean timesOverlap(LocalTime timeA, LocalTime timeB) {
        if (timeA == null || timeB == null) {
            return false;
        }
        LocalTime endA = timeA.plusMinutes(SLOT_DURATION_MINUTES);
        LocalTime endB = timeB.plusMinutes(SLOT_DURATION_MINUTES);
        return timeA.isBefore(endB) && endA.isAfter(timeB);
    }

    /**
     * Validates all structural fields of an {@link Appointment} prior to booking.
     *
     * @param appointment appointment entity to validate
     */
    public static void validateAppointmentForBooking(Appointment appointment) {
        if (appointment == null) {
            throw new HospitalException("Validation Error: Appointment object cannot be null.");
        }
        validatePatientId(appointment.getPatientId());
        validateDoctorId(appointment.getDoctorId());
        LocalDate date = validateAppointmentDate(appointment.getAppointmentDate());
        LocalTime time = validateAppointmentTime(date, appointment.getAppointmentTime());
        appointment.setAppointmentDate(date);
        appointment.setAppointmentTime(time);
        appointment.setAppointmentReason(validateAppointmentReason(appointment.getAppointmentReason()));
        appointment.setAppointmentStatus(validateAppointmentStatus(appointment.getAppointmentStatus()));
        if (appointment.getBookingDate() == null) {
            appointment.setBookingDate(LocalDateTime.now());
        }
    }

    // ==================== CONSOLE INPUT HELPERS ====================

    public static int readIntInRange(Scanner scanner, String prompt, int min, int max) {
        return DoctorValidator.readIntInRange(scanner, prompt, min, max);
    }

    public static int readPositiveInt(Scanner scanner, String prompt, String fieldName) {
        return DoctorValidator.readPositiveInt(scanner, prompt, fieldName);
    }

    public static LocalDate readDate(Scanner scanner, String prompt) {
        return DoctorValidator.readDate(scanner, prompt);
    }

    public static LocalTime readTime(Scanner scanner, String prompt) {
        return DoctorValidator.readTime(scanner, prompt);
    }

    public static String readRequiredText(Scanner scanner, String prompt, String fieldName) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                throw new NoSuchElementException("Input stream closed.");
            }
            String input = scanner.nextLine().trim();
            if (input.isEmpty()) {
                System.out.println(fieldName + " cannot be blank.");
                continue;
            }
            return input;
        }
    }

    public static String readAppointmentStatus(Scanner scanner, String prompt) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                throw new NoSuchElementException("Input stream closed.");
            }
            String input = scanner.nextLine().trim();
            try {
                return validateAppointmentStatus(input);
            } catch (HospitalException ex) {
                System.out.println(ex.getMessage());
            }
        }
    }

    public static LocalDate parseDateSafe(String text) {
        try {
            return LocalDate.parse(text.trim());
        } catch (DateTimeParseException ex) {
            throw new HospitalException("Invalid date format: " + text + ". Expected YYYY-MM-DD.");
        }
    }
}
