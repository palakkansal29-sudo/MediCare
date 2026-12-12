package validation;

import exception.HospitalException;
import model.Bill;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.NoSuchElementException;
import java.util.Scanner;
import java.util.Set;
import java.util.function.IntPredicate;

/**
 * Centralized validation utility for billing and payment operations.
 *
 * <p>Keeps all business validation rules strictly decoupled from JDBC / SQL logic.
 * Existence checks against database records are injected via {@link IntPredicate}
 * callbacks supplied by the DAO layer.</p>
 */
public final class BillingValidator {

    public static final BigDecimal MAX_TAX_PERCENTAGE = new BigDecimal("100.00");

    public static final Set<String> VALID_PAYMENT_METHODS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    Bill.METHOD_CASH,
                    Bill.METHOD_CARD,
                    Bill.METHOD_UPI,
                    Bill.METHOD_BANK_TRANSFER
            )));

    public static final Set<String> VALID_PAYMENT_STATUSES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    Bill.STATUS_UNPAID,
                    Bill.STATUS_PARTIALLY_PAID,
                    Bill.STATUS_PAID
            )));

    private BillingValidator() {
        // Utility class; prevent instantiation.
    }

    /**
     * Validates that a patient ID is strictly positive.
     *
     * @param patientId patient identifier
     * @return validated patient ID
     */
    public static int validatePatientId(int patientId) {
        if (patientId <= 0) {
            throw new HospitalException("Validation Error: Patient ID must be a positive integer.");
        }
        return patientId;
    }

    /**
     * Validates an appointment ID. When {@code required} is {@code false}, {@code 0}
     * is permitted to represent a walk-in / non-appointment bill, while negative values
     * are always rejected.
     *
     * @param appointmentId appointment identifier
     * @param required      whether an appointment link is mandatory
     * @return validated appointment ID
     */
    public static int validateAppointmentId(int appointmentId, boolean required) {
        if (appointmentId < 0) {
            throw new HospitalException("Validation Error: Appointment ID cannot be negative.");
        }
        if (required && appointmentId == 0) {
            throw new HospitalException("Validation Error: Appointment ID is required for this operation.");
        }
        return appointmentId;
    }

    /**
     * Validates a bill total amount (must be non-null and strictly positive).
     *
     * @param billAmount bill total amount
     * @return normalized scale-2 {@link BigDecimal}
     */
    public static BigDecimal validateBillAmount(BigDecimal billAmount) {
        BigDecimal normalized = requireNonNullMoney(billAmount, "Bill amount");
        if (normalized.compareTo(BigDecimal.ZERO) <= 0) {
            throw new HospitalException("Validation Error: Bill total amount must be greater than zero.");
        }
        return normalized;
    }

    /**
     * Validates consultation fee (non-null and non-negative).
     *
     * @param consultationFee consultation charge
     * @return normalized scale-2 {@link BigDecimal}
     */
    public static BigDecimal validateConsultationFee(BigDecimal consultationFee) {
        return requireNonNegativeMoney(consultationFee, "Consultation fee");
    }

    /**
     * Validates additional service charges (non-null and non-negative).
     *
     * @param additionalCharges additional service charge
     * @return normalized scale-2 {@link BigDecimal}
     */
    public static BigDecimal validateAdditionalCharges(BigDecimal additionalCharges) {
        return requireNonNegativeMoney(additionalCharges, "Additional charges");
    }

    /**
     * Validates discount against the pre-discount subtotal.
     *
     * @param discount discount amount
     * @param subtotal consultation fee + additional charges
     * @return normalized scale-2 {@link BigDecimal}
     */
    public static BigDecimal validateDiscount(BigDecimal discount, BigDecimal subtotal) {
        BigDecimal safeDiscount = requireNonNegativeMoney(discount, "Discount");
        BigDecimal safeSubtotal = requireNonNegativeMoney(subtotal, "Subtotal");
        if (safeDiscount.compareTo(safeSubtotal) > 0) {
            throw new HospitalException(
                    "Validation Error: Discount (" + safeDiscount + ") cannot exceed subtotal ("
                    + safeSubtotal + ").");
        }
        return safeDiscount;
    }

    /**
     * Validates tax percentage (non-null, between 0 and 100 inclusive).
     *
     * @param taxPercentage tax rate percentage
     * @return normalized scale-2 {@link BigDecimal}
     */
    public static BigDecimal validateTaxPercentage(BigDecimal taxPercentage) {
        BigDecimal safeRate = requireNonNegativeMoney(taxPercentage, "Tax percentage");
        if (safeRate.compareTo(MAX_TAX_PERCENTAGE) > 0) {
            throw new HospitalException(
                    "Validation Error: Tax percentage cannot exceed " + MAX_TAX_PERCENTAGE + "%.");
        }
        return safeRate;
    }

    /**
     * Validates a payment amount against the current outstanding balance.
     *
     * @param paymentAmount      payment amount submitted
     * @param outstandingBalance remaining unpaid balance on the bill
     * @return normalized scale-2 {@link BigDecimal}
     */
    public static BigDecimal validatePaymentAmount(BigDecimal paymentAmount, BigDecimal outstandingBalance) {
        BigDecimal safePayment = requireNonNullMoney(paymentAmount, "Payment amount");
        BigDecimal safeBalance = requireNonNegativeMoney(outstandingBalance, "Outstanding balance");

        if (safePayment.compareTo(BigDecimal.ZERO) <= 0) {
            throw new HospitalException("Validation Error: Payment amount must be greater than zero.");
        }
        if (safeBalance.compareTo(BigDecimal.ZERO) <= 0) {
            throw new HospitalException("Validation Error: This bill has no outstanding balance remaining.");
        }
        if (safePayment.compareTo(safeBalance) > 0) {
            throw new HospitalException(
                    "Validation Error: Payment amount (" + safePayment
                    + ") exceeds outstanding balance (" + safeBalance + ").");
        }
        return safePayment;
    }

    /**
     * Validates and normalizes a payment method.
     *
     * @param paymentMethod payment method string
     * @return normalized uppercase payment method
     */
    public static String validatePaymentMethod(String paymentMethod) {
        String normalized = validateRequiredField(paymentMethod, "Payment method").toUpperCase();
        if (!VALID_PAYMENT_METHODS.contains(normalized)) {
            throw new HospitalException(
                    "Validation Error: Invalid payment method '" + paymentMethod
                    + "'. Supported methods: " + VALID_PAYMENT_METHODS);
        }
        return normalized;
    }

    /**
     * Validates and normalizes a payment status.
     *
     * @param paymentStatus payment status string
     * @return normalized uppercase payment status
     */
    public static String validatePaymentStatus(String paymentStatus) {
        String normalized = validateRequiredField(paymentStatus, "Payment status").toUpperCase();
        if (!VALID_PAYMENT_STATUSES.contains(normalized)) {
            throw new HospitalException(
                    "Validation Error: Invalid payment status '" + paymentStatus
                    + "'. Supported statuses: " + VALID_PAYMENT_STATUSES);
        }
        return normalized;
    }

    /**
     * Validates that a required text field is neither null nor blank.
     *
     * @param value     text input
     * @param fieldName label for error reporting
     * @return trimmed non-blank string
     */
    public static String validateRequiredField(String value, String fieldName) {
        if (value == null || value.trim().isEmpty()) {
            throw new HospitalException("Validation Error: " + fieldName + " is required and cannot be blank.");
        }
        return value.trim();
    }

    /**
     * Ensures that the referenced patient ID exists using the provided lookup predicate.
     *
     * @param patientId           patient identifier
     * @param patientExistsLookup predicate returning {@code true} if the patient exists
     */
    public static void validatePatientExists(int patientId, IntPredicate patientExistsLookup) {
        validatePatientId(patientId);
        if (patientExistsLookup == null || !patientExistsLookup.test(patientId)) {
            throw new HospitalException(
                    "Validation Error: Patient ID " + patientId + " does not exist in the system.");
        }
    }

    /**
     * Ensures that the referenced appointment ID exists when required or supplied.
     *
     * @param appointmentId           appointment identifier
     * @param required                whether appointment linkage is mandatory
     * @param appointmentExistsLookup predicate returning {@code true} if the appointment exists
     */
    public static void validateAppointmentExists(int appointmentId, boolean required,
                                                 IntPredicate appointmentExistsLookup) {
        validateAppointmentId(appointmentId, required);
        if (appointmentId > 0) {
            if (appointmentExistsLookup == null || !appointmentExistsLookup.test(appointmentId)) {
                throw new HospitalException(
                        "Validation Error: Appointment ID " + appointmentId + " does not exist in the system.");
            }
        }
    }

    /**
     * Performs complete structural and financial validation of a {@link Bill} object.
     *
     * @param bill bill entity to validate
     */
    public static void validateBill(Bill bill) {
        if (bill == null) {
            throw new HospitalException("Validation Error: Bill object cannot be null.");
        }
        validatePatientId(bill.getPatientId());
        validateAppointmentId(bill.getAppointmentId(), false);

        BigDecimal fee = validateConsultationFee(bill.getConsultationFee());
        BigDecimal extra = validateAdditionalCharges(bill.getAdditionalCharges());
        BigDecimal subtotal = fee.add(extra);
        BigDecimal discount = validateDiscount(bill.getDiscount(), subtotal);
        BigDecimal tax = requireNonNegativeMoney(bill.getTaxAmount(), "Tax amount");

        BigDecimal expectedTotal = subtotal.subtract(discount).add(tax).setScale(2, RoundingMode.HALF_UP);
        BigDecimal total = validateBillAmount(bill.getTotalAmount());
        if (total.compareTo(expectedTotal) != 0) {
            throw new HospitalException(
                    "Validation Error: Total amount (" + total + ") does not match calculated total ("
                    + expectedTotal + ").");
        }

        BigDecimal paid = requireNonNegativeMoney(bill.getPaidAmount(), "Paid amount");
        if (paid.compareTo(total) > 0) {
            throw new HospitalException(
                    "Validation Error: Paid amount (" + paid + ") cannot exceed total amount (" + total + ").");
        }

        BigDecimal expectedBalance = total.subtract(paid).setScale(2, RoundingMode.HALF_UP);
        BigDecimal balance = requireNonNegativeMoney(bill.getBalanceAmount(), "Balance amount");
        if (balance.compareTo(expectedBalance) != 0) {
            throw new HospitalException(
                    "Validation Error: Balance amount (" + balance + ") does not match expected balance ("
                    + expectedBalance + ").");
        }

        String status = validatePaymentStatus(bill.getPaymentStatus());
        if (Bill.STATUS_PAID.equals(status) && balance.compareTo(BigDecimal.ZERO) > 0) {
            throw new HospitalException(
                    "Validation Error: Bill cannot have status PAID while balance (" + balance + ") remains.");
        }
        if (Bill.STATUS_UNPAID.equals(status) && paid.compareTo(BigDecimal.ZERO) > 0) {
            throw new HospitalException(
                    "Validation Error: Bill cannot have status UNPAID when payments (" + paid + ") exist.");
        }
        if (bill.getPaymentMethod() != null && !bill.getPaymentMethod().trim().isEmpty()) {
            validatePaymentMethod(bill.getPaymentMethod());
        }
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
                    System.out.println("Please enter a number between " + min + " and " + max + ".");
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

    public static int readOptionalNonNegativeInt(Scanner scanner, String prompt, String fieldName) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                throw new NoSuchElementException("Input stream closed.");
            }
            String input = scanner.nextLine().trim();
            if (input.isEmpty()) {
                return 0;
            }
            try {
                int value = Integer.parseInt(input);
                if (value < 0) {
                    System.out.println(fieldName + " cannot be negative.");
                    continue;
                }
                return value;
            } catch (NumberFormatException ex) {
                System.out.println("Invalid " + fieldName + ". Enter a positive number or 0.");
            }
        }
    }

    public static BigDecimal readNonNegativeBigDecimal(Scanner scanner, String prompt, String fieldName) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                throw new NoSuchElementException("Input stream closed.");
            }
            String input = scanner.nextLine().trim();
            try {
                BigDecimal value = new BigDecimal(input);
                if (value.compareTo(BigDecimal.ZERO) < 0) {
                    System.out.println(fieldName + " cannot be negative.");
                    continue;
                }
                return value.setScale(2, RoundingMode.HALF_UP);
            } catch (NumberFormatException ex) {
                System.out.println("Invalid " + fieldName + ". Please enter a valid decimal amount (e.g., 250.00).");
            }
        }
    }

    public static BigDecimal readPositiveBigDecimal(Scanner scanner, String prompt, String fieldName) {
        while (true) {
            BigDecimal value = readNonNegativeBigDecimal(scanner, prompt, fieldName);
            if (value.compareTo(BigDecimal.ZERO) <= 0) {
                System.out.println(fieldName + " must be greater than zero.");
                continue;
            }
            return value;
        }
    }

    public static BigDecimal readOptionalBigDecimal(Scanner scanner, String prompt,
                                                    String fieldName, BigDecimal defaultValue) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                throw new NoSuchElementException("Input stream closed.");
            }
            String input = scanner.nextLine().trim();
            if (input.isEmpty()) {
                return defaultValue.setScale(2, RoundingMode.HALF_UP);
            }
            try {
                BigDecimal value = new BigDecimal(input);
                if (value.compareTo(BigDecimal.ZERO) < 0) {
                    System.out.println(fieldName + " cannot be negative.");
                    continue;
                }
                return value.setScale(2, RoundingMode.HALF_UP);
            } catch (NumberFormatException ex) {
                System.out.println("Invalid " + fieldName + ". Please enter a valid decimal number.");
            }
        }
    }

    public static String readPaymentMethod(Scanner scanner, String prompt) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                throw new NoSuchElementException("Input stream closed.");
            }
            String input = scanner.nextLine().trim();
            try {
                return validatePaymentMethod(input);
            } catch (HospitalException ex) {
                System.out.println(ex.getMessage());
            }
        }
    }

    public static String readPaymentStatus(Scanner scanner, String prompt) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                throw new NoSuchElementException("Input stream closed.");
            }
            String input = scanner.nextLine().trim();
            try {
                return validatePaymentStatus(input);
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
            String input = scanner.nextLine().trim();
            try {
                return LocalDate.parse(input);
            } catch (DateTimeParseException ex) {
                System.out.println("Invalid date format. Please use YYYY-MM-DD (e.g., 2026-12-11).");
            }
        }
    }

    private static BigDecimal requireNonNullMoney(BigDecimal value, String fieldName) {
        if (value == null) {
            throw new HospitalException("Validation Error: " + fieldName + " cannot be null.");
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal requireNonNegativeMoney(BigDecimal value, String fieldName) {
        BigDecimal normalized = requireNonNullMoney(value, fieldName);
        if (normalized.compareTo(BigDecimal.ZERO) < 0) {
            throw new HospitalException("Validation Error: " + fieldName + " cannot be negative.");
        }
        return normalized;
    }
}
