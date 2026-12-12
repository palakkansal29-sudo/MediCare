package validation;

import exception.HospitalException;
import model.Doctor;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.NoSuchElementException;
import java.util.Scanner;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Centralized validation utility for Doctor Management and Doctor Availability schedules.
 *
 * <p>Keeps all validation rules strictly decoupled from JDBC / SQL database operations.</p>
 */
public final class DoctorValidator {

    private static final Pattern NAME_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z .'-]{1,98}$");
    private static final Pattern PHONE_PATTERN = Pattern.compile("^\\+?[0-9\\-\\s]{7,18}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

    public static final int MAX_EXPERIENCE_YEARS = 70;
    public static final double MAX_CONSULTATION_FEE = 100000.0;

    public static final Set<String> VALID_AVAILABILITY_STATUSES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    Doctor.STATUS_ACTIVE,
                    Doctor.STATUS_INACTIVE,
                    Doctor.STATUS_ON_LEAVE
            )));

    private DoctorValidator() {
        // Utility class; prevent instantiation.
    }

    public static int validateDoctorId(int doctorId) {
        if (doctorId <= 0) {
            throw new HospitalException("Validation Error: Doctor ID must be a positive integer.");
        }
        return doctorId;
    }

    public static String validateDoctorName(String doctorName) {
        String trimmed = validateRequiredField(doctorName, "Doctor name");
        if (!NAME_PATTERN.matcher(trimmed).matches()) {
            throw new HospitalException(
                    "Validation Error: Doctor name must contain valid alphabetic characters (2-100 chars).");
        }
        return trimmed;
    }

    public static String validateSpecialization(String specialization) {
        String trimmed = validateRequiredField(specialization, "Specialization");
        if (trimmed.length() < 2 || trimmed.length() > 100) {
            throw new HospitalException(
                    "Validation Error: Specialization must be between 2 and 100 characters.");
        }
        return trimmed;
    }

    public static String validateQualification(String qualification) {
        String trimmed = validateRequiredField(qualification, "Qualification");
        if (trimmed.length() < 2 || trimmed.length() > 100) {
            throw new HospitalException(
                    "Validation Error: Qualification must be between 2 and 100 characters.");
        }
        return trimmed;
    }

    public static int validateExperience(int experience) {
        if (experience < 0 || experience > MAX_EXPERIENCE_YEARS) {
            throw new HospitalException(
                    "Validation Error: Experience must be between 0 and " + MAX_EXPERIENCE_YEARS + " years.");
        }
        return experience;
    }

    public static String validateContactNumber(String contactNumber) {
        String trimmed = validateRequiredField(contactNumber, "Contact number");
        String digitsOnly = trimmed.replaceAll("[^0-9]", "");
        if (!PHONE_PATTERN.matcher(trimmed).matches() || digitsOnly.length() < 7 || digitsOnly.length() > 15) {
            throw new HospitalException(
                    "Validation Error: Contact number must contain 7 to 15 digits.");
        }
        return trimmed;
    }

    public static String validateEmail(String email) {
        String trimmed = validateRequiredField(email, "Email");
        if (!EMAIL_PATTERN.matcher(trimmed).matches()) {
            throw new HospitalException(
                    "Validation Error: Invalid email format '" + email + "'.");
        }
        return trimmed.toLowerCase();
    }

    public static String validateDepartment(String department) {
        String trimmed = validateRequiredField(department, "Department");
        if (trimmed.length() < 2 || trimmed.length() > 100) {
            throw new HospitalException(
                    "Validation Error: Department must be between 2 and 100 characters.");
        }
        return trimmed;
    }

    public static double validateConsultationFee(double consultationFee) {
        if (Double.isNaN(consultationFee) || Double.isInfinite(consultationFee)
                || consultationFee < 0.0 || consultationFee > MAX_CONSULTATION_FEE) {
            throw new HospitalException(
                    "Validation Error: Consultation fee must be between 0.00 and " + MAX_CONSULTATION_FEE + ".");
        }
        return Math.round(consultationFee * 100.0) / 100.0;
    }

    public static String validateAvailabilityStatus(String status) {
        String trimmed = validateRequiredField(status, "Availability status").toUpperCase();
        if (!VALID_AVAILABILITY_STATUSES.contains(trimmed)) {
            throw new HospitalException(
                    "Validation Error: Invalid availability status '" + status
                    + "'. Allowed values: " + VALID_AVAILABILITY_STATUSES);
        }
        return trimmed;
    }

    public static String validateRequiredField(String value, String fieldName) {
        if (value == null || value.trim().isEmpty()) {
            throw new HospitalException(
                    "Validation Error: " + fieldName + " is required and cannot be blank.");
        }
        return value.trim();
    }

    /**
     * Validates all core attributes of a {@link Doctor} before registration or update.
     *
     * @param doctor doctor entity to validate
     */
    public static void validateDoctor(Doctor doctor) {
        if (doctor == null) {
            throw new HospitalException("Validation Error: Doctor object cannot be null.");
        }
        doctor.setDoctorName(validateDoctorName(doctor.getDoctorName()));
        doctor.setSpecialization(validateSpecialization(doctor.getSpecialization()));
        doctor.setQualification(validateQualification(doctor.getQualification()));
        doctor.setExperience(validateExperience(doctor.getExperience()));
        doctor.setContactNumber(validateContactNumber(doctor.getContactNumber()));
        doctor.setEmail(validateEmail(doctor.getEmail()));
        doctor.setDepartment(validateDepartment(doctor.getDepartment()));
        doctor.setConsultationFee(validateConsultationFee(doctor.getConsultationFee()));
        doctor.setAvailabilityStatus(validateAvailabilityStatus(doctor.getAvailabilityStatus()));
    }

    /**
     * Validates an availability schedule date and time window without database access.
     *
     * @param availableDate date of availability
     * @param startTime     window start time
     * @param endTime       window end time
     */
    public static void validateAvailabilitySchedule(LocalDate availableDate,
                                                    LocalTime startTime,
                                                    LocalTime endTime) {
        if (availableDate == null) {
            throw new HospitalException("Validation Error: Availability date is required.");
        }
        if (availableDate.isBefore(LocalDate.now())) {
            throw new HospitalException(
                    "Validation Error: Availability date (" + availableDate + ") cannot be in the past.");
        }
        if (startTime == null || endTime == null) {
            throw new HospitalException("Validation Error: Start time and end time are required.");
        }
        if (!endTime.isAfter(startTime)) {
            throw new HospitalException(
                    "Validation Error: End time (" + endTime + ") must be strictly after start time ("
                    + startTime + ").");
        }
    }

    /**
     * Checks whether a candidate time range {@code [startA, endA)} overlaps with {@code [startB, endB)}.
     *
     * @return {@code true} if the two intervals overlap
     */
    public static boolean schedulesOverlap(LocalTime startA, LocalTime endA,
                                           LocalTime startB, LocalTime endB) {
        return startA.isBefore(endB) && endA.isAfter(startB);
    }

    // ==================== CONSOLE INPUT HELPERS ====================

    public static int readIntInRange(Scanner scanner, String prompt, int min, int max) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                throw new NoSuchElementException("Input stream closed.");
            }
            String input = scanner.nextLine().trim();
            try {
                int value = Integer.parseInt(input);
                if (value < min || value > max) {
                    System.out.println("Please enter a choice between " + min + " and " + max + ".");
                    continue;
                }
                return value;
            } catch (NumberFormatException ex) {
                System.out.println("Invalid numeric input. Please enter a whole number.");
            }
        }
    }

    public static int readPositiveInt(Scanner scanner, String prompt, String fieldName) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                throw new NoSuchElementException("Input stream closed.");
            }
            String input = scanner.nextLine().trim();
            try {
                int value = Integer.parseInt(input);
                if (value <= 0) {
                    System.out.println(fieldName + " must be a positive integer.");
                    continue;
                }
                return value;
            } catch (NumberFormatException ex) {
                System.out.println("Invalid " + fieldName + ". Please enter a valid positive number.");
            }
        }
    }

    public static int readNonNegativeInt(Scanner scanner, String prompt, String fieldName) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                throw new NoSuchElementException("Input stream closed.");
            }
            String input = scanner.nextLine().trim();
            try {
                int value = Integer.parseInt(input);
                if (value < 0) {
                    System.out.println(fieldName + " cannot be negative.");
                    continue;
                }
                return value;
            } catch (NumberFormatException ex) {
                System.out.println("Invalid " + fieldName + ". Please enter a valid whole number.");
            }
        }
    }

    public static double readNonNegativeDouble(Scanner scanner, String prompt, String fieldName) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                throw new NoSuchElementException("Input stream closed.");
            }
            String input = scanner.nextLine().trim();
            try {
                double value = Double.parseDouble(input);
                if (value < 0) {
                    System.out.println(fieldName + " cannot be negative.");
                    continue;
                }
                return value;
            } catch (NumberFormatException ex) {
                System.out.println("Invalid " + fieldName + ". Please enter a valid numeric value.");
            }
        }
    }

    public static String readValidatedString(Scanner scanner, String prompt,
                                             java.util.function.UnaryOperator<String> validator) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                throw new NoSuchElementException("Input stream closed.");
            }
            String raw = scanner.nextLine();
            try {
                return validator.apply(raw);
            } catch (HospitalException ex) {
                System.out.println(ex.getMessage());
            }
        }
    }

    public static LocalDate readDate(Scanner scanner, String prompt) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                throw new NoSuchElementException("Input stream closed.");
            }
            String raw = scanner.nextLine().trim();
            try {
                return LocalDate.parse(raw);
            } catch (DateTimeParseException ex) {
                System.out.println("Invalid date format. Use YYYY-MM-DD (e.g., 2026-12-15).");
            }
        }
    }

    public static LocalTime readTime(Scanner scanner, String prompt) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                throw new NoSuchElementException("Input stream closed.");
            }
            String raw = scanner.nextLine().trim();
            try {
                return LocalTime.parse(raw);
            } catch (DateTimeParseException ex) {
                System.out.println("Invalid time format. Use HH:MM in 24-hour format (e.g., 09:30 or 14:00).");
            }
        }
    }
}
