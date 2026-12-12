package validation;

import model.Patient;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Scanner;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Centralized validation and safe console input parsing utility for the
 * Patient Management module (Member 1).
 *
 * <p>Keeps all validation rules decoupled from JDBC persistence logic in
 * {@code dao.PatientDAO} and prevents application crashes or infinite input loops.</p>
 */
public class PatientValidator {

    public static final int MIN_AGE = 1;
    public static final int MAX_AGE = 120;
    public static final int MAX_INPUT_ATTEMPTS = 3;

    private static final Pattern NAME_PATTERN =
            Pattern.compile("^[\\p{L}][\\p{L}\\s.'-]{1,99}$");
    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final Pattern PHONE_CHAR_PATTERN =
            Pattern.compile("^\\+?[0-9][0-9\\s-]{8,19}$");

    private static final Set<String> VALID_GENDERS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("MALE", "FEMALE", "OTHER")));

    private static final Set<String> VALID_BLOOD_GROUPS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("A+", "A-", "B+", "B-", "AB+", "AB-", "O+", "O-")));

    public PatientValidator() {
    }

    /**
     * Validates all required and formatted fields of a {@link Patient} object,
     * normalizing accepted values in place.
     *
     * @param patient patient entity to validate
     * @throws IllegalArgumentException if {@code patient} is null or any field violates validation rules
     */
    public static void validatePatient(Patient patient) {
        if (patient == null) {
            throw new IllegalArgumentException("Patient details cannot be null.");
        }

        List<String> errors = new ArrayList<>();

        try {
            patient.setFullName(validateFullName(patient.getFullName()));
        } catch (IllegalArgumentException ex) {
            errors.add(ex.getMessage());
        }

        try {
            patient.setAge(validateAge(patient.getAge()));
        } catch (IllegalArgumentException ex) {
            errors.add(ex.getMessage());
        }

        try {
            patient.setGender(validateGender(patient.getGender()));
        } catch (IllegalArgumentException ex) {
            errors.add(ex.getMessage());
        }

        try {
            patient.setBloodGroup(validateBloodGroup(patient.getBloodGroup()));
        } catch (IllegalArgumentException ex) {
            errors.add(ex.getMessage());
        }

        try {
            patient.setContactNumber(validateContactNumber(patient.getContactNumber()));
        } catch (IllegalArgumentException ex) {
            errors.add(ex.getMessage());
        }

        try {
            patient.setEmail(validateEmail(patient.getEmail()));
        } catch (IllegalArgumentException ex) {
            errors.add(ex.getMessage());
        }

        try {
            patient.setAddress(validateAddress(patient.getAddress()));
        } catch (IllegalArgumentException ex) {
            errors.add(ex.getMessage());
        }

        try {
            patient.setEmergencyContact(validateEmergencyContact(patient.getEmergencyContact()));
        } catch (IllegalArgumentException ex) {
            errors.add(ex.getMessage());
        }

        patient.setMedicalHistory(normalizeMedicalHistory(patient.getMedicalHistory()));

        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join(" | ", errors));
        }
    }

    public static int validatePatientId(int patientId) {
        if (patientId <= 0) {
            throw new IllegalArgumentException("Patient ID must be a positive integer.");
        }
        return patientId;
    }

    public static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(fieldName + " is required and cannot be blank.");
        }
        return value.trim();
    }

    public static String validateFullName(String fullName) {
        String clean = requireNonBlank(fullName, "Patient full name");
        if (clean.length() < 2 || clean.length() > 100) {
            throw new IllegalArgumentException("Patient full name must be between 2 and 100 characters.");
        }
        if (!NAME_PATTERN.matcher(clean).matches()) {
            throw new IllegalArgumentException(
                    "Patient full name contains invalid characters. Use letters, spaces, periods, hyphens, or apostrophes.");
        }
        return clean;
    }

    public static int validateAge(int age) {
        if (age < MIN_AGE || age > MAX_AGE) {
            throw new IllegalArgumentException(
                    "Age must be between " + MIN_AGE + " and " + MAX_AGE + " years.");
        }
        return age;
    }

    public static String validateGender(String gender) {
        String clean = requireNonBlank(gender, "Gender");
        String upper = clean.toUpperCase();
        if (!VALID_GENDERS.contains(upper)) {
            throw new IllegalArgumentException("Invalid gender '" + clean + "'. Accepted values: Male, Female, Other.");
        }
        return Character.toUpperCase(upper.charAt(0)) + upper.substring(1).toLowerCase();
    }

    public static String validateBloodGroup(String bloodGroup) {
        String clean = requireNonBlank(bloodGroup, "Blood group").toUpperCase();
        if (!VALID_BLOOD_GROUPS.contains(clean)) {
            throw new IllegalArgumentException(
                    "Invalid blood group '" + bloodGroup + "'. Accepted values: A+, A-, B+, B-, AB+, AB-, O+, O-.");
        }
        return clean;
    }

    public static String validateContactNumber(String contactNumber) {
        return validatePhoneField(contactNumber, "Contact number");
    }

    public static String validateEmergencyContact(String emergencyContact) {
        return validatePhoneField(emergencyContact, "Emergency contact");
    }

    private static String validatePhoneField(String phone, String fieldName) {
        String clean = requireNonBlank(phone, fieldName);
        if (clean.length() > 20 || !PHONE_CHAR_PATTERN.matcher(clean).matches()) {
            throw new IllegalArgumentException(
                    fieldName + " must be a valid phone number (10-15 digits, optional leading '+', spaces or hyphens).");
        }
        String digitsOnly = clean.replaceAll("[^0-9]", "");
        if (digitsOnly.length() < 10 || digitsOnly.length() > 15) {
            throw new IllegalArgumentException(
                    fieldName + " must contain between 10 and 15 digits.");
        }
        return clean;
    }

    public static String validateEmail(String email) {
        String clean = requireNonBlank(email, "Email");
        if (clean.length() > 100 || !EMAIL_PATTERN.matcher(clean).matches()) {
            throw new IllegalArgumentException("Invalid email format: " + clean);
        }
        return clean;
    }

    public static String validateAddress(String address) {
        String clean = requireNonBlank(address, "Address");
        if (clean.length() < 5 || clean.length() > 255) {
            throw new IllegalArgumentException("Address must be between 5 and 255 characters.");
        }
        return clean;
    }

    public static String normalizeMedicalHistory(String medicalHistory) {
        if (medicalHistory == null || medicalHistory.trim().isEmpty()) {
            return "None";
        }
        return medicalHistory.trim();
    }

    /**
     * Parses a positive integer string with a clear domain error message.
     *
     * @param rawInput  raw console text
     * @param fieldName label for error messages
     * @return parsed positive integer
     * @throws IllegalArgumentException if blank, non-numeric, or <= 0
     */
    public static int parsePositiveInt(String rawInput, String fieldName) {
        String clean = requireNonBlank(rawInput, fieldName);
        try {
            int value = Integer.parseInt(clean);
            if (value <= 0) {
                throw new IllegalArgumentException(fieldName + " must be a positive number.");
            }
            return value;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(fieldName + " must be a valid whole number.");
        }
    }

    /**
     * Reads an integer within {@code [min, max]} from console input with bounded retries
     * to prevent infinite loops on malformed or closed input streams.
     */
    public static int readIntInRange(Scanner scanner, String prompt, int min, int max) {
        for (int attempt = 1; attempt <= MAX_INPUT_ATTEMPTS; attempt++) {
            System.out.print(prompt);
            String line = safeReadLine(scanner);
            try {
                int value = Integer.parseInt(line.trim());
                if (value < min || value > max) {
                    System.out.println("Please enter a number between " + min + " and " + max + ".");
                } else {
                    return value;
                }
            } catch (NumberFormatException ex) {
                System.out.println("Invalid numeric input. Please enter a whole number.");
            }
        }
        throw new IllegalArgumentException("Maximum invalid input attempts reached.");
    }

    /**
     * Reads a positive integer from console input with bounded retries.
     */
    public static int readPositiveInt(Scanner scanner, String prompt, String fieldName) {
        for (int attempt = 1; attempt <= MAX_INPUT_ATTEMPTS; attempt++) {
            System.out.print(prompt);
            String line = safeReadLine(scanner);
            try {
                return parsePositiveInt(line, fieldName);
            } catch (IllegalArgumentException ex) {
                System.out.println("Validation error: " + ex.getMessage());
            }
        }
        throw new IllegalArgumentException("Maximum invalid input attempts reached for " + fieldName + ".");
    }

    /**
     * Reads and validates age interactively with bounded retries.
     */
    public static int readValidatedAge(Scanner scanner, String prompt) {
        for (int attempt = 1; attempt <= MAX_INPUT_ATTEMPTS; attempt++) {
            System.out.print(prompt);
            String line = safeReadLine(scanner);
            try {
                int parsed = Integer.parseInt(requireNonBlank(line, "Age"));
                return validateAge(parsed);
            } catch (NumberFormatException ex) {
                System.out.println("Validation error: Age must be a valid whole number.");
            } catch (IllegalArgumentException ex) {
                System.out.println("Validation error: " + ex.getMessage());
            }
        }
        throw new IllegalArgumentException("Maximum invalid input attempts reached for Age.");
    }

    /**
     * Reads a required string validated by the supplied validator function,
     * retrying up to {@link #MAX_INPUT_ATTEMPTS} times.
     */
    public static String readValidatedField(Scanner scanner, String prompt,
                                            Function<String, String> validator) {
        for (int attempt = 1; attempt <= MAX_INPUT_ATTEMPTS; attempt++) {
            System.out.print(prompt);
            String line = safeReadLine(scanner);
            try {
                return validator.apply(line);
            } catch (IllegalArgumentException ex) {
                System.out.println("Validation error: " + ex.getMessage());
            }
        }
        throw new IllegalArgumentException("Maximum invalid input attempts reached.");
    }

    /**
     * Reads an optional update value: pressing Enter keeps {@code currentValue},
     * whereas entering text validates it before returning.
     */
    public static String readOptionalValidatedField(Scanner scanner, String prompt,
                                                    String currentValue,
                                                    Function<String, String> validator) {
        for (int attempt = 1; attempt <= MAX_INPUT_ATTEMPTS; attempt++) {
            System.out.print(prompt);
            String line = safeReadLine(scanner);
            if (line.trim().isEmpty()) {
                return currentValue;
            }
            try {
                return validator.apply(line);
            } catch (IllegalArgumentException ex) {
                System.out.println("Validation error: " + ex.getMessage());
            }
        }
        throw new IllegalArgumentException("Maximum invalid input attempts reached during update.");
    }

    private static String safeReadLine(Scanner scanner) {
        try {
            if (!scanner.hasNextLine()) {
                throw new IllegalArgumentException("Input stream ended unexpectedly.");
            }
            return scanner.nextLine();
        } catch (NoSuchElementException | IllegalStateException ex) {
            throw new IllegalArgumentException("Console input is unavailable: " + ex.getMessage());
        }
    }
}
