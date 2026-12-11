package model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * Domain model representing a hospital patient bill in the MediCare system.
 *
 * <p>Uses {@link BigDecimal} with scale 2 and {@link RoundingMode#HALF_UP} for all
 * monetary attributes to guarantee exact financial arithmetic without floating-point
 * rounding errors.</p>
 */
public class Bill {

    public static final String STATUS_UNPAID = "UNPAID";
    public static final String STATUS_PARTIALLY_PAID = "PARTIALLY_PAID";
    public static final String STATUS_PAID = "PAID";

    public static final String METHOD_CASH = "CASH";
    public static final String METHOD_CARD = "CARD";
    public static final String METHOD_UPI = "UPI";
    public static final String METHOD_BANK_TRANSFER = "BANK_TRANSFER";

    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final DateTimeFormatter RECEIPT_DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private int billId;
    private int patientId;
    private int appointmentId;
    private BigDecimal consultationFee;
    private BigDecimal additionalCharges;
    private BigDecimal discount;
    private BigDecimal taxAmount;
    private BigDecimal totalAmount;
    private BigDecimal paidAmount;
    private BigDecimal balanceAmount;
    private String paymentStatus;
    private String paymentMethod;
    private LocalDateTime billDate;

    /**
     * Default constructor initializing monetary fields to {@code 0.00}
     * and payment status to {@code UNPAID}.
     */
    public Bill() {
        this.billId = 0;
        this.patientId = 0;
        this.appointmentId = 0;
        this.consultationFee = zeroMoney();
        this.additionalCharges = zeroMoney();
        this.discount = zeroMoney();
        this.taxAmount = zeroMoney();
        this.totalAmount = zeroMoney();
        this.paidAmount = zeroMoney();
        this.balanceAmount = zeroMoney();
        this.paymentStatus = STATUS_UNPAID;
        this.paymentMethod = null;
        this.billDate = LocalDateTime.now();
    }

    /**
     * Convenience constructor for creating a new bill from charge components
     * and a configurable tax percentage before database insertion.
     *
     * @param patientId         patient identifier
     * @param appointmentId     appointment identifier ({@code <= 0} if walk-in / unlinked)
     * @param consultationFee   doctor consultation charge
     * @param additionalCharges additional service charges
     * @param discount          discount amount
     * @param taxPercentage     tax percentage applied to discounted subtotal
     */
    public Bill(int patientId, int appointmentId, BigDecimal consultationFee,
                BigDecimal additionalCharges, BigDecimal discount, BigDecimal taxPercentage) {
        this();
        this.patientId = patientId;
        this.appointmentId = Math.max(0, appointmentId);
        this.consultationFee = normalizeMoney(consultationFee);
        this.additionalCharges = normalizeMoney(additionalCharges);
        this.discount = normalizeMoney(discount);
        recalculateTotals(taxPercentage);
    }

    /**
     * Full parameterized constructor initializing every attribute of a {@link Bill}.
     *
     * @param billId            unique database bill ID
     * @param patientId         patient ID
     * @param appointmentId     appointment ID ({@code 0} when null in database)
     * @param consultationFee   consultation fee
     * @param additionalCharges additional charges
     * @param discount          discount amount
     * @param taxAmount         tax amount
     * @param totalAmount       final payable bill total
     * @param paidAmount        total amount paid so far
     * @param balanceAmount     remaining outstanding balance
     * @param paymentStatus     payment status ({@code UNPAID}, {@code PARTIALLY_PAID}, {@code PAID})
     * @param paymentMethod     latest payment method (nullable when unpaid)
     * @param billDate          timestamp when the bill was generated
     */
    public Bill(int billId, int patientId, int appointmentId,
                BigDecimal consultationFee, BigDecimal additionalCharges,
                BigDecimal discount, BigDecimal taxAmount, BigDecimal totalAmount,
                BigDecimal paidAmount, BigDecimal balanceAmount,
                String paymentStatus, String paymentMethod, LocalDateTime billDate) {
        this.billId = billId;
        this.patientId = patientId;
        this.appointmentId = Math.max(0, appointmentId);
        this.consultationFee = normalizeMoney(consultationFee);
        this.additionalCharges = normalizeMoney(additionalCharges);
        this.discount = normalizeMoney(discount);
        this.taxAmount = normalizeMoney(taxAmount);
        this.totalAmount = normalizeMoney(totalAmount);
        this.paidAmount = normalizeMoney(paidAmount);
        this.balanceAmount = normalizeMoney(balanceAmount);
        this.paymentStatus = normalizeStatus(paymentStatus);
        this.paymentMethod = normalizeMethod(paymentMethod);
        this.billDate = billDate != null ? billDate : LocalDateTime.now();
    }

    /**
     * Computes {@code consultationFee + additionalCharges}.
     *
     * @return pre-discount subtotal
     */
    public BigDecimal calculateSubtotal() {
        return normalizeMoney(this.consultationFee).add(normalizeMoney(this.additionalCharges));
    }

    /**
     * Computes {@code subtotal - discount}.
     *
     * @return discounted subtotal
     */
    public BigDecimal calculateDiscountedSubtotal() {
        return calculateSubtotal().subtract(normalizeMoney(this.discount));
    }

    /**
     * Recalculates {@code taxAmount}, {@code totalAmount}, {@code balanceAmount},
     * and {@code paymentStatus} using the supplied tax percentage.
     *
     * @param taxPercentage percentage (e.g. {@code 5.00} for 5%)
     */
    public void recalculateTotals(BigDecimal taxPercentage) {
        BigDecimal discountedSubtotal = calculateDiscountedSubtotal();
        BigDecimal safeRate = taxPercentage == null ? BigDecimal.ZERO : taxPercentage;
        this.taxAmount = discountedSubtotal
                .multiply(safeRate)
                .divide(HUNDRED, 2, RoundingMode.HALF_UP);
        this.totalAmount = normalizeMoney(discountedSubtotal.add(this.taxAmount));
        recalculateBalanceAndStatus();
    }

    /**
     * Recalculates {@code balanceAmount} from {@code totalAmount - paidAmount}
     * and keeps {@code paymentStatus} synchronized.
     */
    public void recalculateBalanceAndStatus() {
        BigDecimal total = normalizeMoney(this.totalAmount);
        BigDecimal paid = normalizeMoney(this.paidAmount);
        this.balanceAmount = normalizeMoney(total.subtract(paid));
        this.paymentStatus = deriveStatus(total, paid, this.balanceAmount);
    }

    /**
     * Derives the canonical payment status from monetary totals.
     *
     * @param total   total bill amount
     * @param paid    paid amount
     * @param balance remaining balance
     * @return {@code UNPAID}, {@code PARTIALLY_PAID}, or {@code PAID}
     */
    public static String deriveStatus(BigDecimal total, BigDecimal paid, BigDecimal balance) {
        BigDecimal safeTotal = normalizeMoney(total);
        BigDecimal safePaid = normalizeMoney(paid);
        BigDecimal safeBalance = normalizeMoney(balance);

        if (safeTotal.compareTo(BigDecimal.ZERO) > 0 && safePaid.compareTo(BigDecimal.ZERO) == 0) {
            return STATUS_UNPAID;
        }
        if (safeBalance.compareTo(BigDecimal.ZERO) <= 0) {
            return STATUS_PAID;
        }
        return STATUS_PARTIALLY_PAID;
    }

    public boolean hasAppointment() {
        return this.appointmentId > 0;
    }

    public int getBillId() {
        return this.billId;
    }

    public void setBillId(int billId) {
        this.billId = billId;
    }

    public int getPatientId() {
        return this.patientId;
    }

    public void setPatientId(int patientId) {
        this.patientId = patientId;
    }

    public int getAppointmentId() {
        return this.appointmentId;
    }

    public void setAppointmentId(int appointmentId) {
        this.appointmentId = Math.max(0, appointmentId);
    }

    public BigDecimal getConsultationFee() {
        return this.consultationFee;
    }

    public void setConsultationFee(BigDecimal consultationFee) {
        this.consultationFee = normalizeMoney(consultationFee);
    }

    public BigDecimal getAdditionalCharges() {
        return this.additionalCharges;
    }

    public void setAdditionalCharges(BigDecimal additionalCharges) {
        this.additionalCharges = normalizeMoney(additionalCharges);
    }

    public BigDecimal getDiscount() {
        return this.discount;
    }

    public void setDiscount(BigDecimal discount) {
        this.discount = normalizeMoney(discount);
    }

    public BigDecimal getTaxAmount() {
        return this.taxAmount;
    }

    public void setTaxAmount(BigDecimal taxAmount) {
        this.taxAmount = normalizeMoney(taxAmount);
    }

    public BigDecimal getTotalAmount() {
        return this.totalAmount;
    }

    public void setTotalAmount(BigDecimal totalAmount) {
        this.totalAmount = normalizeMoney(totalAmount);
    }

    public BigDecimal getPaidAmount() {
        return this.paidAmount;
    }

    public void setPaidAmount(BigDecimal paidAmount) {
        this.paidAmount = normalizeMoney(paidAmount);
    }

    public BigDecimal getBalanceAmount() {
        return this.balanceAmount;
    }

    public void setBalanceAmount(BigDecimal balanceAmount) {
        this.balanceAmount = normalizeMoney(balanceAmount);
    }

    public String getPaymentStatus() {
        return this.paymentStatus;
    }

    public void setPaymentStatus(String paymentStatus) {
        this.paymentStatus = normalizeStatus(paymentStatus);
    }

    public String getPaymentMethod() {
        return this.paymentMethod;
    }

    public void setPaymentMethod(String paymentMethod) {
        this.paymentMethod = normalizeMethod(paymentMethod);
    }

    public LocalDateTime getBillDate() {
        return this.billDate;
    }

    public void setBillDate(LocalDateTime billDate) {
        this.billDate = billDate;
    }

    /**
     * Produces a formatted console receipt suitable for display after bill generation or lookup.
     *
     * @return formatted receipt string
     */
    public String toFormattedReceipt() {
        String dateText = this.billDate != null ? this.billDate.format(RECEIPT_DATE_FORMAT) : "N/A";
        String apptText = this.appointmentId > 0 ? String.valueOf(this.appointmentId) : "Walk-In / None";
        String methodText = this.paymentMethod != null ? this.paymentMethod : "N/A";

        StringBuilder sb = new StringBuilder();
        sb.append("==================================================\n");
        sb.append("              MEDICARE HOSPITAL BILL              \n");
        sb.append("==================================================\n");
        sb.append(String.format("Bill ID            : %d%n", this.billId));
        sb.append(String.format("Patient ID         : %d%n", this.patientId));
        sb.append(String.format("Appointment ID     : %s%n", apptText));
        sb.append(String.format("Bill Date          : %s%n", dateText));
        sb.append("--------------------------------------------------\n");
        sb.append(String.format("Consultation Fee   : %10s%n", this.consultationFee.toPlainString()));
        sb.append(String.format("Additional Charges : %10s%n", this.additionalCharges.toPlainString()));
        sb.append(String.format("Subtotal           : %10s%n", calculateSubtotal().toPlainString()));
        sb.append(String.format("Discount           : -%9s%n", this.discount.toPlainString()));
        sb.append(String.format("Tax Amount         : +%9s%n", this.taxAmount.toPlainString()));
        sb.append("--------------------------------------------------\n");
        sb.append(String.format("Total Payable      : %10s%n", this.totalAmount.toPlainString()));
        sb.append(String.format("Paid Amount        : %10s%n", this.paidAmount.toPlainString()));
        sb.append(String.format("Balance Due        : %10s%n", this.balanceAmount.toPlainString()));
        sb.append(String.format("Payment Status     : %s%n", this.paymentStatus));
        sb.append(String.format("Payment Method     : %s%n", methodText));
        sb.append("==================================================");
        return sb.toString();
    }

    private static BigDecimal zeroMoney() {
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal normalizeMoney(BigDecimal value) {
        if (value == null) {
            return zeroMoney();
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private static String normalizeStatus(String status) {
        if (status == null || status.trim().isEmpty()) {
            return STATUS_UNPAID;
        }
        return status.trim().toUpperCase();
    }

    private static String normalizeMethod(String method) {
        if (method == null || method.trim().isEmpty()) {
            return null;
        }
        return method.trim().toUpperCase();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof Bill)) {
            return false;
        }
        Bill other = (Bill) obj;
        if (this.billId > 0 && other.billId > 0) {
            return this.billId == other.billId;
        }
        return this.billId == other.billId
                && this.patientId == other.patientId
                && this.appointmentId == other.appointmentId
                && Objects.equals(this.totalAmount, other.totalAmount)
                && Objects.equals(this.paidAmount, other.paidAmount)
                && Objects.equals(this.paymentStatus, other.paymentStatus);
    }

    @Override
    public int hashCode() {
        if (this.billId > 0) {
            return Objects.hash(this.billId);
        }
        return Objects.hash(this.patientId, this.appointmentId, this.totalAmount,
                this.paidAmount, this.paymentStatus);
    }

    @Override
    public String toString() {
        String dateText = this.billDate != null ? this.billDate.format(RECEIPT_DATE_FORMAT) : "N/A";
        return "Bill{"
                + "billId=" + this.billId
                + ", patientId=" + this.patientId
                + ", appointmentId=" + (this.appointmentId > 0 ? this.appointmentId : "None")
                + ", consultationFee=" + this.consultationFee
                + ", additionalCharges=" + this.additionalCharges
                + ", discount=" + this.discount
                + ", taxAmount=" + this.taxAmount
                + ", totalAmount=" + this.totalAmount
                + ", paidAmount=" + this.paidAmount
                + ", balanceAmount=" + this.balanceAmount
                + ", paymentStatus='" + this.paymentStatus + '\''
                + ", paymentMethod='" + (this.paymentMethod != null ? this.paymentMethod : "N/A") + '\''
                + ", billDate='" + dateText + '\''
                + '}';
    }
}
