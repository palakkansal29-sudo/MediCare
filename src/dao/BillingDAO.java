package dao;

import database.DBConnection;
import exception.HospitalException;
import model.Bill;
import repository.HospitalRepository;
import validation.BillingValidator;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Data Access Object (DAO) handling all MySQL JDBC persistence operations
 * for Member 3's Billing Management module.
 *
 * <p>Uses {@link DBConnection#getConnection()} exclusively for database connectivity
 * and {@link PreparedStatement} with parameter binding for all SQL operations.</p>
 */
public class BillingDAO implements HospitalRepository<Bill> {

    private static final Logger LOGGER = Logger.getLogger(BillingDAO.class.getName());

    private static final String BASE_SELECT_COLUMNS =
            "bill_id, patient_id, appointment_id, consultation_fee, additional_charges, "
            + "discount, tax_amount, total_amount, paid_amount, balance_amount, "
            + "payment_status, payment_method, bill_date";

    private static final String INSERT_BILL_SQL =
            "INSERT INTO bills (patient_id, appointment_id, consultation_fee, additional_charges, "
            + "discount, tax_amount, total_amount, paid_amount, balance_amount, "
            + "payment_status, payment_method) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private static final String SELECT_ALL_BILLS_SQL =
            "SELECT " + BASE_SELECT_COLUMNS + " FROM bills ORDER BY bill_id ASC";

    private static final String SELECT_BILL_BY_ID_SQL =
            "SELECT " + BASE_SELECT_COLUMNS + " FROM bills WHERE bill_id = ?";

    private static final String SELECT_BILLS_BY_PATIENT_SQL =
            "SELECT " + BASE_SELECT_COLUMNS + " FROM bills WHERE patient_id = ? ORDER BY bill_date DESC, bill_id DESC";

    private static final String SELECT_BILLS_BY_APPOINTMENT_SQL =
            "SELECT " + BASE_SELECT_COLUMNS + " FROM bills WHERE appointment_id = ? ORDER BY bill_id ASC";

    private static final String SELECT_BILL_DATE_SQL =
            "SELECT bill_date FROM bills WHERE bill_id = ?";

    private static final String UPDATE_BILL_SQL =
            "UPDATE bills SET patient_id = ?, appointment_id = ?, consultation_fee = ?, "
            + "additional_charges = ?, discount = ?, tax_amount = ?, total_amount = ?, "
            + "paid_amount = ?, balance_amount = ?, payment_status = ?, payment_method = ? "
            + "WHERE bill_id = ?";

    private static final String DELETE_BILL_SQL =
            "DELETE FROM bills WHERE bill_id = ?";

    private static final String COUNT_BILLS_SQL =
            "SELECT COUNT(*) FROM bills";

    private static final String PATIENT_EXISTS_SQL =
            "SELECT 1 FROM patients WHERE patient_id = ? LIMIT 1";

    private static final String APPOINTMENT_DETAILS_SQL =
            "SELECT a.appointment_id, a.patient_id, a.status, d.consultation_fee "
            + "FROM appointments a "
            + "JOIN doctors d ON a.doctor_id = d.doctor_id "
            + "WHERE a.appointment_id = ? LIMIT 1";

    private static final String BILL_EXISTS_FOR_APPOINTMENT_SQL =
            "SELECT bill_id FROM bills WHERE appointment_id = ? LIMIT 1";

    private static final String UPDATE_PAYMENT_SQL =
            "UPDATE bills SET paid_amount = ?, balance_amount = ?, payment_status = ?, "
            + "payment_method = ? WHERE bill_id = ?";

    private static final String UPDATE_PAYMENT_STATUS_SQL =
            "UPDATE bills SET balance_amount = ?, payment_status = ? WHERE bill_id = ?";

    /**
     * Generates and persists a new bill using real patient and appointment data from MySQL.
     *
     * <p>When {@code appointmentId > 0} and {@code consultationFeeOverride} is {@code null},
     * the doctor's actual {@code consultation_fee} is retrieved from the {@code appointments}
     * and {@code doctors} tables. Tax percentage defaults to {@code 0.00%} if {@code null}
     * (or configured via {@code BILLING_TAX_RATE} if omitted by caller), avoiding arbitrary
     * hardcoded tax assumptions.</p>
     *
     * @param patientId               patient identifier
     * @param appointmentId           linked appointment ID ({@code 0} for walk-in / unlinked bill)
     * @param consultationFeeOverride optional explicit consultation fee; if {@code null}, fetched from appointment's doctor
     * @param additionalCharges       additional service charges (defaults to {@code 0.00} if {@code null})
     * @param discount                discount amount (defaults to {@code 0.00} if {@code null})
     * @param taxPercentage           tax rate percentage (defaults to configurable {@link #getDefaultTaxPercentage()} if {@code null})
     * @return generated {@link Bill} persisted in MySQL with its generated {@code billId}
     * @throws SQLException if a database error occurs
     */
    public Bill generateBill(int patientId, int appointmentId,
                             BigDecimal consultationFeeOverride,
                             BigDecimal additionalCharges,
                             BigDecimal discount,
                             BigDecimal taxPercentage) throws SQLException {
        BillingValidator.validatePatientId(patientId);
        BillingValidator.validateAppointmentId(appointmentId, false);

        BigDecimal safeExtra = additionalCharges != null
                ? BillingValidator.validateAdditionalCharges(additionalCharges)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal safeTaxRate = taxPercentage != null
                ? BillingValidator.validateTaxPercentage(taxPercentage)
                : getDefaultTaxPercentage();

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = DBConnection.getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            final Connection txConn = conn;
            BillingValidator.validatePatientExists(patientId, id -> checkPatientExists(txConn, id));

            BigDecimal resolvedConsultationFee;
            if (appointmentId > 0) {
                AppointmentBillingContext appt = fetchAppointmentContext(conn, appointmentId);
                if (appt == null) {
                    throw new HospitalException(
                            "Validation Error: Appointment ID " + appointmentId + " does not exist.");
                }
                if (appt.patientId != patientId) {
                    throw new HospitalException(
                            "Validation Error: Appointment #" + appointmentId
                            + " belongs to Patient #" + appt.patientId + ", not Patient #" + patientId + ".");
                }
                if ("Cancelled".equalsIgnoreCase(appt.status)) {
                    throw new HospitalException(
                            "Validation Error: Cannot generate a bill for cancelled Appointment #" + appointmentId + ".");
                }
                if (hasBillForAppointment(conn, appointmentId)) {
                    throw new HospitalException(
                            "Duplicate Bill Prevented: A bill already exists for Appointment #" + appointmentId + ".");
                }
                resolvedConsultationFee = consultationFeeOverride != null
                        ? BillingValidator.validateConsultationFee(consultationFeeOverride)
                        : BillingValidator.validateConsultationFee(appt.consultationFee);
            } else {
                if (consultationFeeOverride == null) {
                    throw new HospitalException(
                            "Validation Error: Consultation fee is required when no Appointment ID is linked.");
                }
                resolvedConsultationFee = BillingValidator.validateConsultationFee(consultationFeeOverride);
            }

            BigDecimal subtotal = resolvedConsultationFee.add(safeExtra);
            BigDecimal safeDiscount = discount != null
                    ? BillingValidator.validateDiscount(discount, subtotal)
                    : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

            Bill bill = new Bill(patientId, appointmentId, resolvedConsultationFee,
                    safeExtra, safeDiscount, safeTaxRate);
            BillingValidator.validateBill(bill);

            insertBillWithConnection(conn, bill);
            conn.commit();
            return bill;
        } catch (SQLException | RuntimeException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    /**
     * Validates and generates a pre-constructed {@link Bill} entity in MySQL.
     *
     * @param bill bill entity to validate and persist
     * @return persisted {@link Bill} with generated {@code billId} and {@code billDate}
     * @throws SQLException if a database error occurs
     */
    public Bill generateBill(Bill bill) throws SQLException {
        BillingValidator.validateBill(bill);

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = DBConnection.getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            final Connection txConn = conn;
            BillingValidator.validatePatientExists(bill.getPatientId(), id -> checkPatientExists(txConn, id));
            if (bill.hasAppointment()) {
                AppointmentBillingContext appt = fetchAppointmentContext(conn, bill.getAppointmentId());
                if (appt == null) {
                    throw new HospitalException(
                            "Validation Error: Appointment ID " + bill.getAppointmentId() + " does not exist.");
                }
                if (appt.patientId != bill.getPatientId()) {
                    throw new HospitalException(
                            "Validation Error: Appointment #" + bill.getAppointmentId()
                            + " does not belong to Patient #" + bill.getPatientId() + ".");
                }
                if ("Cancelled".equalsIgnoreCase(appt.status)) {
                    throw new HospitalException(
                            "Validation Error: Cannot generate a bill for cancelled Appointment #"
                            + bill.getAppointmentId() + ".");
                }
                if (hasBillForAppointment(conn, bill.getAppointmentId())) {
                    throw new HospitalException(
                            "Duplicate Bill Prevented: A bill already exists for Appointment #"
                            + bill.getAppointmentId() + ".");
                }
            }

            insertBillWithConnection(conn, bill);
            conn.commit();
            return bill;
        } catch (SQLException | RuntimeException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    /**
     * Resolves the configurable default tax rate from {@code BILLING_TAX_RATE}
     * environment variable, defaulting to {@code 0.00} when not configured.
     *
     * @return default tax percentage
     */
    public static BigDecimal getDefaultTaxPercentage() {
        String configured = System.getenv("BILLING_TAX_RATE");
        if (configured == null || configured.trim().isEmpty()) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        try {
            return BillingValidator.validateTaxPercentage(new BigDecimal(configured.trim()));
        } catch (RuntimeException ex) {
            LOGGER.log(Level.WARNING, "Ignoring invalid BILLING_TAX_RATE environment value: " + configured, ex);
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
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
        try (Connection conn = DBConnection.getConnection()) {
            return checkPatientExists(conn, patientId);
        }
    }

    /**
     * Checks whether an appointment record exists in MySQL.
     *
     * @param appointmentId appointment identifier
     * @return {@code true} if present
     * @throws SQLException if query fails
     */
    public boolean appointmentExists(int appointmentId) throws SQLException {
        if (appointmentId <= 0) {
            return false;
        }
        try (Connection conn = DBConnection.getConnection()) {
            return fetchAppointmentContext(conn, appointmentId) != null;
        }
    }

    /**
     * Looks up the doctor's consultation fee associated with an appointment.
     *
     * @param appointmentId appointment identifier
     * @return consultation fee or {@code null} if appointment does not exist
     * @throws SQLException if query fails
     */
    public BigDecimal lookupAppointmentConsultationFee(int appointmentId) throws SQLException {
        if (appointmentId <= 0) {
            return null;
        }
        try (Connection conn = DBConnection.getConnection()) {
            AppointmentBillingContext appt = fetchAppointmentContext(conn, appointmentId);
            return appt != null ? appt.consultationFee : null;
        }
    }

    private static final class AppointmentBillingContext {
        private final int patientId;
        private final String status;
        private final BigDecimal consultationFee;

        private AppointmentBillingContext(int patientId, String status, BigDecimal consultationFee) {
            this.patientId = patientId;
            this.status = status;
            this.consultationFee = consultationFee;
        }
    }

    private boolean checkPatientExists(Connection conn, int patientId) {
        try (PreparedStatement ps = conn.prepareStatement(PATIENT_EXISTS_SQL)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException ex) {
            throw new HospitalException("Failed to verify patient existence: " + ex.getMessage());
        }
    }

    private AppointmentBillingContext fetchAppointmentContext(Connection conn, int appointmentId)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(APPOINTMENT_DETAILS_SQL)) {
            ps.setInt(1, appointmentId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return new AppointmentBillingContext(
                        rs.getInt("patient_id"),
                        rs.getString("status"),
                        rs.getBigDecimal("consultation_fee")
                );
            }
        }
    }

    private boolean hasBillForAppointment(Connection conn, int appointmentId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(BILL_EXISTS_FOR_APPOINTMENT_SQL)) {
            ps.setInt(1, appointmentId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private void insertBillWithConnection(Connection conn, Bill bill) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(INSERT_BILL_SQL, Statement.RETURN_GENERATED_KEYS)) {
            bindBillParameters(ps, bill);
            int affected = ps.executeUpdate();
            if (affected == 0) {
                throw new SQLException("Creating bill failed; no rows were inserted.");
            }
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    bill.setBillId(keys.getInt(1));
                } else {
                    throw new SQLException("Creating bill failed; no generated bill_id returned.");
                }
            }
        }

        try (PreparedStatement datePs = conn.prepareStatement(SELECT_BILL_DATE_SQL)) {
            datePs.setInt(1, bill.getBillId());
            try (ResultSet rs = datePs.executeQuery()) {
                if (rs.next()) {
                    Timestamp ts = rs.getTimestamp("bill_date");
                    if (ts != null) {
                        bill.setBillDate(ts.toLocalDateTime());
                    }
                }
            }
        }
    }

    // ==================== HospitalRepository<Bill> IMPLEMENTATION ====================

    @Override
    public boolean save(Bill entity) {
        try {
            Bill saved = generateBill(entity);
            return saved != null && saved.getBillId() > 0;
        } catch (SQLException ex) {
            LOGGER.log(Level.SEVERE, "Repository save(Bill) failed", ex);
            throw new HospitalException("Failed to save bill: " + ex.getMessage());
        }
    }

    @Override
    public List<Bill> findAll() {
        try {
            return getAllBills();
        } catch (SQLException ex) {
            LOGGER.log(Level.SEVERE, "Repository findAll() failed", ex);
            throw new HospitalException("Failed to retrieve bills: " + ex.getMessage());
        }
    }

    @Override
    public Optional<Bill> findById(int id) {
        if (id <= 0) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(getBillById(id));
        } catch (SQLException ex) {
            LOGGER.log(Level.SEVERE, "Repository findById(" + id + ") failed", ex);
            throw new HospitalException("Failed to search bill #" + id + ": " + ex.getMessage());
        }
    }

    @Override
    public boolean update(Bill entity) {
        try {
            BillingValidator.validateBill(entity);
            return updateBill(entity);
        } catch (SQLException ex) {
            LOGGER.log(Level.SEVERE, "Repository update(Bill) failed", ex);
            throw new HospitalException("Failed to update bill: " + ex.getMessage());
        }
    }

    @Override
    public boolean delete(int id) {
        if (id <= 0) {
            return false;
        }
        try {
            return deleteBill(id);
        } catch (SQLException ex) {
            LOGGER.log(Level.SEVERE, "Repository delete(" + id + ") failed", ex);
            throw new HospitalException("Failed to delete bill #" + id + ": " + ex.getMessage());
        }
    }

    @Override
    public long count() {
        try {
            return getBillCount();
        } catch (SQLException ex) {
            LOGGER.log(Level.SEVERE, "Repository count() failed", ex);
            throw new HospitalException("Failed to count bills: " + ex.getMessage());
        }
    }

    /**
     * Inserts a new {@link Bill} record into the MySQL {@code bills} table.
     *
     * @param bill bill entity to persist
     * @return the persisted {@link Bill} populated with its generated {@code billId} and {@code billDate}
     * @throws SQLException if a database error occurs
     */
    public Bill insertBill(Bill bill) throws SQLException {
        if (bill == null) {
            throw new IllegalArgumentException("Bill cannot be null.");
        }

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = DBConnection.getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            insertBillWithConnection(conn, bill);

            conn.commit();
            return bill;
        } catch (SQLException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    /**
     * Retrieves all bills stored in the database ordered by {@code bill_id}.
     *
     * @return list of all {@link Bill} records (empty list if none exist)
     * @throws SQLException if a database query error occurs
     */
    public List<Bill> getAllBills() throws SQLException {
        List<Bill> bills = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_ALL_BILLS_SQL);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                bills.add(mapResultSetToBill(rs));
            }
        }
        return bills;
    }

    /**
     * Searches for a single bill by its primary key.
     *
     * @param billId unique bill identifier
     * @return matching {@link Bill}, or {@code null} if not found
     * @throws SQLException if a database query error occurs
     */
    public Bill getBillById(int billId) throws SQLException {
        if (billId <= 0) {
            throw new IllegalArgumentException("Bill ID must be a positive integer.");
        }
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_BILL_BY_ID_SQL)) {
            ps.setInt(1, billId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapResultSetToBill(rs) : null;
            }
        }
    }

    /**
     * Retrieves all bills associated with a given patient.
     *
     * @param patientId patient identifier
     * @return list of bills belonging to the patient
     * @throws SQLException if a database query error occurs
     */
    public List<Bill> getBillsByPatientId(int patientId) throws SQLException {
        if (patientId <= 0) {
            throw new IllegalArgumentException("Patient ID must be a positive integer.");
        }
        List<Bill> bills = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_BILLS_BY_PATIENT_SQL)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    bills.add(mapResultSetToBill(rs));
                }
            }
        }
        return bills;
    }

    /**
     * Retrieves bills linked to a specific appointment.
     *
     * @param appointmentId appointment identifier
     * @return list of matching bills (typically 0 or 1)
     * @throws SQLException if a database query error occurs
     */
    public List<Bill> getBillsByAppointmentId(int appointmentId) throws SQLException {
        if (appointmentId <= 0) {
            throw new IllegalArgumentException("Appointment ID must be a positive integer.");
        }
        List<Bill> bills = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_BILLS_BY_APPOINTMENT_SQL)) {
            ps.setInt(1, appointmentId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    bills.add(mapResultSetToBill(rs));
                }
            }
        }
        return bills;
    }

    /**
     * Updates an existing bill record in MySQL within a transaction.
     *
     * @param bill updated bill entity (must contain a positive {@code billId})
     * @return {@code true} if the bill existed and was updated
     * @throws SQLException if a database error occurs
     */
    public boolean updateBill(Bill bill) throws SQLException {
        if (bill == null || bill.getBillId() <= 0) {
            throw new IllegalArgumentException("A valid Bill with positive billId is required for update.");
        }

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = DBConnection.getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            try (PreparedStatement ps = conn.prepareStatement(UPDATE_BILL_SQL)) {
                bindBillParameters(ps, bill);
                ps.setInt(12, bill.getBillId());
                int affected = ps.executeUpdate();
                conn.commit();
                return affected > 0;
            }
        } catch (SQLException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    /**
     * Deletes an unpaid bill record by ID.
     *
     * <p>To protect financial audit integrity, bills that are {@code PAID} or
     * {@code PARTIALLY_PAID} (having {@code paid_amount > 0}) cannot be deleted.</p>
     *
     * @param billId bill identifier to delete
     * @return {@code true} if the bill was deleted
     * @throws SQLException if a database error occurs
     */
    public boolean deleteBill(int billId) throws SQLException {
        if (billId <= 0) {
            throw new IllegalArgumentException("Bill ID must be a positive integer.");
        }

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = DBConnection.getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            Bill existing = findBillForUpdate(conn, billId);
            if (existing == null) {
                conn.rollback();
                return false;
            }
            if (existing.getPaidAmount().compareTo(BigDecimal.ZERO) > 0
                    || Bill.STATUS_PAID.equalsIgnoreCase(existing.getPaymentStatus())
                    || Bill.STATUS_PARTIALLY_PAID.equalsIgnoreCase(existing.getPaymentStatus())) {
                throw new HospitalException(
                        "Financial record protection: Cannot delete Bill #" + billId
                        + " because payment(s) totaling " + existing.getPaidAmount() + " have been recorded.");
            }

            try (PreparedStatement ps = conn.prepareStatement(DELETE_BILL_SQL)) {
                ps.setInt(1, billId);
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
     * Records a full or partial payment against an existing bill inside a MySQL transaction.
     *
     * <p>Uses {@code SELECT ... FOR UPDATE} row locking to prevent concurrent lost updates,
     * accumulates {@code paid_amount} rather than overwriting previous payments, recalculates
     * {@code balance_amount}, and transitions {@code payment_status} to {@code PARTIALLY_PAID}
     * or {@code PAID}.</p>
     *
     * <p><strong>Schema Note:</strong> Because the agreed 5-table schema stores cumulative
     * {@code paid_amount} and the latest {@code payment_method} directly on {@code bills}
     * without a separate {@code payment_transactions} ledger table, individual installment
     * timestamps are not stored separately; cumulative paid totals are preserved.</p>
     *
     * @param billId        target bill identifier
     * @param paymentAmount positive payment amount not exceeding the remaining balance
     * @param paymentMethod payment method ({@code CASH}, {@code CARD}, {@code UPI}, {@code BANK_TRANSFER})
     * @return updated {@link Bill} after committing the payment
     * @throws SQLException if a database error occurs
     */
    public Bill recordPayment(int billId, BigDecimal paymentAmount, String paymentMethod) throws SQLException {
        if (billId <= 0) {
            throw new HospitalException("Validation Error: Bill ID must be a positive integer.");
        }
        String validatedMethod = BillingValidator.validatePaymentMethod(paymentMethod);

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = DBConnection.getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            Bill existing = findBillForUpdate(conn, billId);
            if (existing == null) {
                throw new HospitalException("Bill #" + billId + " was not found.");
            }
            if (Bill.STATUS_PAID.equalsIgnoreCase(existing.getPaymentStatus())
                    || existing.getBalanceAmount().compareTo(BigDecimal.ZERO) <= 0) {
                throw new HospitalException("Bill #" + billId + " is already fully PAID.");
            }

            BigDecimal validPayment = BillingValidator.validatePaymentAmount(
                    paymentAmount, existing.getBalanceAmount());

            BigDecimal newPaid = existing.getPaidAmount().add(validPayment)
                    .setScale(2, RoundingMode.HALF_UP);
            BigDecimal newBalance = existing.getTotalAmount().subtract(newPaid)
                    .setScale(2, RoundingMode.HALF_UP);
            String newStatus = Bill.deriveStatus(existing.getTotalAmount(), newPaid, newBalance);

            try (PreparedStatement ps = conn.prepareStatement(UPDATE_PAYMENT_SQL)) {
                ps.setBigDecimal(1, newPaid);
                ps.setBigDecimal(2, newBalance);
                ps.setString(3, newStatus);
                ps.setString(4, validatedMethod);
                ps.setInt(5, billId);

                int updated = ps.executeUpdate();
                if (updated == 0) {
                    throw new SQLException("Payment update failed; Bill #" + billId + " was not modified.");
                }
            }

            conn.commit();

            existing.setPaidAmount(newPaid);
            existing.setBalanceAmount(newBalance);
            existing.setPaymentStatus(newStatus);
            existing.setPaymentMethod(validatedMethod);
            return existing;
        } catch (SQLException | RuntimeException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    /**
     * Synchronizes and updates the payment status of a bill based on its verified
     * payment totals, preventing inconsistent manual overrides (such as marking an
     * unpaid bill as {@code PAID} when an outstanding balance remains).
     *
     * @param billId          target bill identifier
     * @param requestedStatus desired status ({@code UNPAID}, {@code PARTIALLY_PAID}, or {@code PAID})
     * @return updated {@link Bill}
     * @throws SQLException if a database error occurs
     */
    public Bill updatePaymentStatus(int billId, String requestedStatus) throws SQLException {
        if (billId <= 0) {
            throw new HospitalException("Validation Error: Bill ID must be a positive integer.");
        }
        String validatedTarget = BillingValidator.validatePaymentStatus(requestedStatus);

        Connection conn = null;
        boolean originalAutoCommit = true;
        try {
            conn = DBConnection.getConnection();
            originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            Bill existing = findBillForUpdate(conn, billId);
            if (existing == null) {
                throw new HospitalException("Bill #" + billId + " was not found.");
            }

            BigDecimal recalculatedBalance = existing.getTotalAmount()
                    .subtract(existing.getPaidAmount())
                    .setScale(2, RoundingMode.HALF_UP);
            String derivedStatus = Bill.deriveStatus(
                    existing.getTotalAmount(), existing.getPaidAmount(), recalculatedBalance);

            if (!derivedStatus.equals(validatedTarget)) {
                throw new HospitalException(
                        "Invalid Status Transition: Bill #" + billId + " has Total="
                        + existing.getTotalAmount() + ", Paid=" + existing.getPaidAmount()
                        + ", Balance=" + recalculatedBalance
                        + ". Computed status is '" + derivedStatus + "', so it cannot be marked '"
                        + validatedTarget + "' without recording an appropriate payment.");
            }

            try (PreparedStatement ps = conn.prepareStatement(UPDATE_PAYMENT_STATUS_SQL)) {
                ps.setBigDecimal(1, recalculatedBalance);
                ps.setString(2, derivedStatus);
                ps.setInt(3, billId);
                ps.executeUpdate();
            }

            conn.commit();

            existing.setBalanceAmount(recalculatedBalance);
            existing.setPaymentStatus(derivedStatus);
            return existing;
        } catch (SQLException | RuntimeException ex) {
            rollbackQuietly(conn);
            throw ex;
        } finally {
            restoreAndClose(conn, originalAutoCommit);
        }
    }

    /**
     * Formats payment summary details for console display.
     *
     * @param bill bill entity to summarize
     * @return formatted payment information string
     */
    public String formatPaymentDetails(Bill bill) {
        if (bill == null) {
            return "No bill information available.";
        }
        String method = bill.getPaymentMethod() != null ? bill.getPaymentMethod() : "N/A";
        return String.format(
                "Bill ID: %d | Patient ID: %d | Total: %s | Paid: %s | Outstanding: %s | Method: %s | Status: %s",
                bill.getBillId(),
                bill.getPatientId(),
                bill.getTotalAmount().toPlainString(),
                bill.getPaidAmount().toPlainString(),
                bill.getBalanceAmount().toPlainString(),
                method,
                bill.getPaymentStatus());
    }

    /**
     * Returns the total number of bills stored in the database.
     *
     * @return total bill count
     * @throws SQLException if a database query error occurs
     */
    public int getBillCount() throws SQLException {
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(COUNT_BILLS_SQL);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    protected Bill findBillForUpdate(Connection conn, int billId) throws SQLException {
        String sql = "SELECT " + BASE_SELECT_COLUMNS + " FROM bills WHERE bill_id = ? FOR UPDATE";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, billId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapResultSetToBill(rs) : null;
            }
        }
    }

    protected void bindBillParameters(PreparedStatement ps, Bill bill) throws SQLException {
        ps.setInt(1, bill.getPatientId());
        if (bill.hasAppointment()) {
            ps.setInt(2, bill.getAppointmentId());
        } else {
            ps.setNull(2, Types.INTEGER);
        }
        ps.setBigDecimal(3, bill.getConsultationFee());
        ps.setBigDecimal(4, bill.getAdditionalCharges());
        ps.setBigDecimal(5, bill.getDiscount());
        ps.setBigDecimal(6, bill.getTaxAmount());
        ps.setBigDecimal(7, bill.getTotalAmount());
        ps.setBigDecimal(8, bill.getPaidAmount());
        ps.setBigDecimal(9, bill.getBalanceAmount());
        ps.setString(10, bill.getPaymentStatus());
        if (bill.getPaymentMethod() != null && !bill.getPaymentMethod().trim().isEmpty()) {
            ps.setString(11, bill.getPaymentMethod().trim().toUpperCase());
        } else {
            ps.setNull(11, Types.VARCHAR);
        }
    }

    protected Bill mapResultSetToBill(ResultSet rs) throws SQLException {
        int appointmentVal = rs.getInt("appointment_id");
        if (rs.wasNull()) {
            appointmentVal = 0;
        }
        Timestamp ts = rs.getTimestamp("bill_date");
        LocalDateTime billDate = ts != null ? ts.toLocalDateTime() : null;

        return new Bill(
                rs.getInt("bill_id"),
                rs.getInt("patient_id"),
                appointmentVal,
                rs.getBigDecimal("consultation_fee"),
                rs.getBigDecimal("additional_charges"),
                rs.getBigDecimal("discount"),
                rs.getBigDecimal("tax_amount"),
                rs.getBigDecimal("total_amount"),
                rs.getBigDecimal("paid_amount"),
                rs.getBigDecimal("balance_amount"),
                rs.getString("payment_status"),
                rs.getString("payment_method"),
                billDate
        );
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
                LOGGER.log(Level.WARNING, "Failed to restore autoCommit state", ex);
            }
            DBConnection.closeQuietly(conn);
        }
    }
}
