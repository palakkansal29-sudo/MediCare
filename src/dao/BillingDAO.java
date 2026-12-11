package dao;

import database.DBConnection;
import exception.HospitalException;
import model.Bill;

import java.math.BigDecimal;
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
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Data Access Object (DAO) handling all MySQL JDBC persistence operations
 * for Member 3's Billing Management module.
 *
 * <p>Uses {@link DBConnection#getConnection()} exclusively for database connectivity
 * and {@link PreparedStatement} with parameter binding for all SQL operations.</p>
 */
public class BillingDAO {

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
