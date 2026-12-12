# MediCare Hospital Management System — Member 3 (Billing & Database Management) Documentation

## 1. Introduction
MediCare is a console-based Hospital Management System written in Java using JDBC and MySQL 8.0 for permanent relational storage. Member 3 is responsible for the shared database connectivity/initialization layer and the complete Billing & Payment Management module, while maintaining strict compatibility with Member 1 (`PatientDAO`), Member 2 (`Doctor` & `Appointment` schema), and Member 4 (`Main`).

## 2. Database Module Objectives
- Provide a single, centralized, credential-safe MySQL JDBC connection point (`database.DBConnection`).
- Automate creation and structural verification of the `hospital_management` database, 5 core tables, primary keys, foreign keys, check constraints, unique constraints, and indexes (`database.DatabaseInitializer` and `database/hospital_management.sql`).
- Eliminate duplicate connection logic and prevent hardcoding database passwords in source control.

## 3. Billing Module Objectives
- Represent hospital bills accurately using `BigDecimal` (`model.Bill`).
- Automate bill generation from live `patients`, `appointments`, and `doctors` records while preventing duplicate bills per appointment (`dao.BillingDAO`).
- Support partial and full payments, prevent overpayment and invalid status transitions, and protect financial records from casual deletion.
- Separate business validation from SQL persistence (`validation.BillingValidator`).
- Implement a reusable generic repository abstraction (`repository.HospitalRepository<T>`).
- Deliver SQL aggregate and Java Stream billing reports plus CSV/text report export.

## 4. `DBConnection` Explanation
File: `src/database/DBConnection.java` (`package database`)
- Exposes `public static Connection getConnection() throws SQLException`, matching both Member 3 requirements and Member 1's reflection lookup (`Class.forName("database.DBConnection").getMethod("getConnection")`).
- Also provides `getServerConnection()`, `testConnection()`, `configure(...)`, `resetConfiguration()`, `getDatabaseName()`, `getMaskedConnectionInfo()`, and `closeQuietly(AutoCloseable)`.
- Loads `com.mysql.cj.jdbc.Driver` once and sets `DriverManager.setLoginTimeout(10)`.
- Resolves configuration without hardcoded passwords in priority order:
  1. In-memory test override (`DBConnection.configure(...)`)
  2. Environment variables (`DB_URL` / `HMS_DB_URL`, `DB_USERNAME` / `DB_USER` / `HMS_DB_USERNAME` / `HMS_DB_USER`, `DB_PASSWORD` / `HMS_DB_PASSWORD`)
  3. Gitignored properties file (`config/db.properties` or `db.properties`, templated by `config/db.properties.example`)
- Translates MySQL SQLState/error codes (`1045`, `1049`, `08S01`, `08001`) into clear non-credential-exposing `SQLException` messages.

## 5. `DatabaseInitializer` Explanation
File: `src/database/DatabaseInitializer.java` (`package database`)
- Connects to MySQL server via `DBConnection.getServerConnection()` and executes `CREATE DATABASE IF NOT EXISTS hospital_management`.
- Connects to `hospital_management` via `DBConnection.getConnection()` and creates all 5 tables (`patients`, `doctors`, `doctor_availability`, `appointments`, `bills`) if absent.
- Queries `INFORMATION_SCHEMA.TABLES`, `INFORMATION_SCHEMA.TABLE_CONSTRAINTS`, `INFORMATION_SCHEMA.KEY_COLUMN_USAGE`, and `INFORMATION_SCHEMA.STATISTICS` to verify every table, primary key, foreign key, and index.
- Creates any missing indexes cleanly without failing if they already exist.

## 6. MySQL Schema and Relationships
Script: `database/hospital_management.sql` (`hospital_management` database, `InnoDB`, `utf8mb4`)

| Table | Owner | Primary Key | Foreign Keys / Key Constraints |
|---|---|---|---|
| `patients` | Member 1 | `patient_id` | `UNIQUE (contact_number)` — matches `dao.PatientDAO` columns (`full_name`, `age`, `gender`, `blood_group`, `contact_number`, `email`, `address`, `emergency_contact`, `medical_history`, `registration_date`) |
| `doctors` | Member 2 | `doctor_id` | `consultation_fee DECIMAL(10,2)` |
| `doctor_availability` | Member 2 | `availability_id` | `doctor_id -> doctors(doctor_id)` (`ON DELETE CASCADE`) |
| `appointments` | Member 2 | `appointment_id` | `patient_id -> patients(patient_id)`, `doctor_id -> doctors(doctor_id)` (`ON DELETE RESTRICT`) |
| `bills` | Member 3 | `bill_id` | `patient_id -> patients(patient_id)`, `appointment_id -> appointments(appointment_id)` (`ON DELETE RESTRICT`), `UNIQUE (appointment_id)` preventing duplicate appointment billing, `CHECK` constraints ensuring non-negative `DECIMAL(10,2)` amounts |

## 7. `Bill` Model Explanation
File: `src/model/Bill.java` (`package model`)
- Encapsulates `billId`, `patientId`, `appointmentId`, `consultationFee`, `additionalCharges`, `discount`, `taxAmount`, `totalAmount`, `paidAmount`, `balanceAmount`, `paymentStatus`, `paymentMethod`, and `billDate` (`LocalDateTime`).
- Uses `BigDecimal` normalized to scale 2 with `RoundingMode.HALF_UP`.
- Provides default, creation, and full parameterized constructors, getters/setters using `this`, `calculateSubtotal()`, `calculateDiscountedSubtotal()`, `recalculateTotals(taxPercentage)`, `recalculateBalanceAndStatus()`, `deriveStatus(...)`, `toFormattedReceipt()`, `equals()`, `hashCode()`, and `toString()`.

## 8. `BillingDAO` Explanation
File: `src/dao/BillingDAO.java` (`package dao`)
- Implements `HospitalRepository<Bill>` and provides all JDBC operations: `generateBill(...)`, `insertBill(...)`, `getAllBills()`, `getBillById(...)`, `getBillsByPatientId(...)`, `getBillsByAppointmentId(...)`, `updateBill(...)`, `deleteBill(...)`, `recordPayment(...)`, `updatePaymentStatus(...)`, `getBillCount()`, reporting aggregates, Streams analytics, CSV export, and the 14-option console menu (`showBillingMenu()` / `showBillingMenu(Scanner)` / `launchBillingMenu(Scanner)`).

## 9. `BillingValidator` Explanation
File: `src/validation/BillingValidator.java` (`package validation`)
- Centralizes validation separately from JDBC (`java.sql.*` is never imported):
  - Positive `patientId`, non-negative `appointmentId` (required when linked), positive `billAmount`, non-negative `consultationFee` & `additionalCharges`.
  - `discount` in `[0, subtotal]`, `taxPercentage` in `[0, 100]`.
  - `paymentAmount` in `(0, outstandingBalance]`.
  - Allowed payment methods: `CASH`, `CARD`, `UPI`, `BANK_TRANSFER`.
  - Allowed payment statuses: `UNPAID`, `PARTIALLY_PAID`, `PAID`.
  - Entity existence verification via `IntPredicate` callbacks (`validatePatientExists`, `validateAppointmentExists`).
  - Safe console input readers rejecting invalid numeric/date inputs without `InputMismatchException`.

## 10. `HospitalRepository<T>` Explanation
File: `src/repository/HospitalRepository.java` (`package repository`)
- Generic interface defining `save(T)`, `findAll()`, `findById(int)`, `update(T)`, `delete(int)`, default `existsById(int)` and `count()`, plus a type-safe static generic helper `filterBy(List<E>, Predicate<? super E>)`.
- `BillingDAO` implements `HospitalRepository<Bill>` with zero raw types or unsafe casts.

## 11. JDBC Architecture
```text
Java Application (Main / BillingDAO / PatientDAO)
    ↓
DBConnection (database.DBConnection.getConnection())
    ↓
JDBC DriverManager (com.mysql.cj.jdbc.Driver)
    ↓
MySQL Server 8.0 (localhost:3306)
    ↓
hospital_management (patients, doctors, doctor_availability, appointments, bills)
```

## 12. `PreparedStatement` Implementation
All queries and DML statements use parameterized `PreparedStatement` placeholders (`?`) with typed binding (`setInt`, `setBigDecimal`, `setString`, `setTimestamp`, `setNull`), eliminating SQL injection and improving statement reuse.

## 13. `ResultSet` Processing
`SELECT` queries use `executeQuery()` inside `try-with-resources` and map rows deterministically via `mapResultSetToBill(ResultSet)`, explicitly handling nullable `appointment_id` (`rs.wasNull()`), `DECIMAL` columns (`rs.getBigDecimal`), and `TIMESTAMP` (`rs.getTimestamp`).

## 14. Transaction Management
Critical write paths (`generateBill`, `insertBill`, `updateBill`, `deleteBill`, `recordPayment`, `updatePaymentStatus`) disable `autoCommit`, acquire row locks (`SELECT ... FOR UPDATE`) where needed, validate invariants, commit atomically, call `rollbackQuietly(conn)` on any `SQLException` or `RuntimeException`, and restore `autoCommit` before closing in `finally`.

## 15. Bill Generation Calculations & Data Flow
```text
Console Input
    ↓
BillingValidator
    ↓
BillingDAO
    ↓
DBConnection
    ↓
MySQL patients / appointments
    ↓
Bill Calculation
    ↓
MySQL bills
    ↓
Generated Receipt
```
Formulas (computed in `BigDecimal` scale 2, `HALF_UP`):
- `Subtotal = Consultation Fee + Additional Charges`
- `Discounted Subtotal = Subtotal - Discount`
- `Tax Amount = (Discounted Subtotal * Tax Percentage) / 100`
- `Total Amount = Discounted Subtotal + Tax Amount`
- `Balance Amount = Total Amount - Paid Amount`
- Tax rate defaults to `0.00%` unless provided by the user or configured via `BILLING_TAX_RATE` (no arbitrary hidden tax rate is assumed).
- Duplicate bill generation for the same `appointment_id` is blocked at both application validation and MySQL `UNIQUE (appointment_id)` constraint levels.

## 16. Payment Processing & Data Flow
```text
Payment Input
    ↓
BillingValidator
    ↓
BillingDAO
    ↓
MySQL Transaction
    ↓
Update Paid Amount
    ↓
Recalculate Balance
    ↓
Update Payment Status
    ↓
Confirmation
```
- Partial payments keep status `PARTIALLY_PAID`; full payoff sets `balance_amount = 0.00` and status `PAID`.
- Payments on `PAID` bills or payments exceeding `balance_amount` are rejected.
- `updatePaymentStatus` blocks manually marking an unpaid/partially paid bill as `PAID` without recorded payment data.
- **Schema Limitation Note**: The agreed 5-table schema stores cumulative `paid_amount`, `balance_amount`, `payment_status`, and latest `payment_method` on `bills` without a separate `payment_transactions` ledger table; therefore, cumulative totals are preserved without overwrites, while itemized per-installment history would require adding a child `payments` table in a future version.

## 17. Billing Reports
SQL aggregate queries (`SUM`, `COUNT`, `GROUP BY`, `WHERE`) provide:
- **Total Collected Revenue**: `SUM(paid_amount)` (strictly distinguishes received cashflow from unpaid bills).
- **Total Billed Amount**: `SUM(total_amount)`.
- **Total Pending Payments**: `SUM(balance_amount)` where status is `UNPAID` or `PARTIALLY_PAID`.
- **Unpaid & Partially Paid Bills**, **Patient Billing History**, **Date-wise Billing Reports**, **Payment Method Breakdown**, and **CSV Report Export** (`exportBillingReport` using `BufferedWriter`/`FileWriter`).

## 18. Collections & Streams Usage
`BillingDAO` utilizes `ArrayList`, `LinkedHashMap`, `HashMap`, `HashSet`, `Iterator`, `Comparator`, `Collections.sort`, and Stream pipelines (`filter`, `map`, `sorted`, `distinct`, `collect(Collectors.groupingBy)`, `Collectors.counting`, `Collectors.reducing`) for filtering, sorting, patient deduplication, and payment aggregation.

## 19. Exception Handling
Handles MySQL server unavailability (`08S01`/`08001`), bad credentials (`1045`), missing schema (`1049`), constraint violations (`SQLIntegrityConstraintViolationException`), timeouts (`SQLTimeoutException`), domain/validation failures (`HospitalException`), and file I/O errors (`IOException`), presenting user-friendly messages while logging technical SQLState/error codes without exposing passwords.

## 20. Testing Evidence (Live MySQL 8.0 Execution)
Executed against live `MySQL80` (`Ver 8.0.46`) using `mysql-connector-j-26.10.0.jar` and `Java 26.0.1` (`26/26 PASSED`):

| TC# | Test Case | Input | Expected Output | Actual Output | Result |
|---|---|---|---|---|---|
| TC-01 | Successful MySQL connection + Member 1 reflection contract | Valid config (`hospital_management`, `root`) | Valid connection from `getConnection()` and reflection | `directValid=true`, `reflectionValid=true` | PASS |
| TC-02 | Invalid credentials | `invalid_user_xyz` / `wrong_pass_xyz` | `SQLException` auth failure | `MySQL authentication failed (access denied)...` | PASS |
| TC-03 | Database server unavailable | Port `3399` | `SQLException` connection failure | `Unable to connect to MySQL server at jdbc:mysql://localhost:3399/hospital_management...` | PASS |
| TC-04 | Missing tables detection | Empty temp schema `medicare_missing_table_test` | 5 missing tables reported | 5 missing tables + PK/FK/index issues detected | PASS |
| TC-05 | Database initialization | `DatabaseInitializer.initializeDatabase()` | Schema created & 0 verification issues | `initOk=true, issues=0` | PASS |
| TC-06 | Foreign key constraint enforcement | Insert bill with `patient_id=999999` | `SQLIntegrityConstraintViolationException` | `fk_bills_patient` foreign key violation thrown | PASS |
| TC-07 | Successful bill generation | Patient #1, Appt #1 (`fee=500`), extra `200`, discount `50`, tax `10%` | `billId>0`, `total=715.00`, `UNPAID` | `billId=2`, `total=715.00`, `status=UNPAID` | PASS |
| TC-08 | Invalid patient ID | `patientId=999999` | `HospitalException` | `Patient ID 999999 does not exist in the system.` | PASS |
| TC-09 | Invalid/mismatched appointment ID | `otherPatientId=2` with `appt1` (Patient #1) | `HospitalException` | `Appointment #1 belongs to Patient #1, not Patient #2.` | PASS |
| TC-10 | Negative billing amount | `consultationFee=-100.00` | `HospitalException` | `Consultation fee cannot be negative.` | PASS |
| TC-11 | Invalid discount | `discount=600.00` on `subtotal=500.00` | `HospitalException` | `Discount (600.00) cannot exceed subtotal (500.00).` | PASS |
| TC-12 | View all bills | `getAllBills()` | `>= 3` bills returned | `count=3` | PASS |
| TC-13 | Search bill by ID | `billId=2` | Bill #2 (`total=715.00`) | `billId=2, total=715.00` | PASS |
| TC-14 | Retrieve patient billing history | `patientId=1` | 2 bills returned | `count=2` | PASS |
| TC-15 | Record full payment | Bill #2, `715.00`, `UPI` | `PAID`, `balance=0.00` | `status=PAID, balance=0.00` | PASS |
| TC-16 | Record partial payment | Bill #3, `200.00`, `CARD` | `PARTIALLY_PAID`, `paid=200.00`, `balance=300.00` | `status=PARTIALLY_PAID, paid=200.00, balance=300.00` | PASS |
| TC-17 | Payment exceeding balance | Bill #3, `400.00` (`balance=300.00`) | Rejected & balance remains `300.00` | Rejected; `balance=300.00` | PASS |
| TC-18 | Payment on already paid bill | Bill #2 (`PAID`), `10.00` | `HospitalException` | `Bill #2 is already fully PAID.` | PASS |
| TC-19 | Update payment status | Try `PAID` on unpaid Bill #4; sync Bill #3 | Reject invalid override; sync valid | `blockedInvalid=true, syncedStatus=PARTIALLY_PAID` | PASS |
| TC-20 | Retrieve unpaid bills | `getUnpaidBills()` | Contains Bill #4, excludes Bill #2 | `unpaidCount=1` | PASS |
| TC-21 | Calculate total revenue | `getTotalRevenue()` vs `getTotalBilledAmount()` | `revenue=915.00`, `billed=1515.00` | `revenue=915.00, billed=1515.00` | PASS |
| TC-22 | Calculate pending payments | `getTotalPendingAmount()` | `600.00` (`300 + 300`) | `pending=600.00` | PASS |
| TC-23 | Date-wise report & CSV export | Today's range + `exportBillingReport` | `>=3` bills, method breakdown, CSV created | `todayBills=3`, `{UPI=715.00, CARD=200.00}`, `exported=true` | PASS |
| TC-24 | Generic `HospitalRepository<Bill>` | `save`, `findById`, `update`, `filterBy`, `delete` | All 5 operations succeed | `saved=true, present=true, updated=true, deleted=true, gone=true` | PASS |
| TC-25 | Transaction rollback & financial preservation | Invalid method `CRYPTO`; delete paid Bill #2 | Paid balance unchanged; paid bill preserved | `beforePaid=200.00, afterPaid=200.00, bill1Preserved=true, deleteBlocked=true` | PASS |
| TC-26 | Persistence across JVM restart | Second `java` process queries Bill #2 | Bill #2 found with `total=715.00`, `PAID` | `total=715.00, status=PAID` | PASS |

## 21. GitHub Commit History (Branch `Divyanshi_Goyal`)
1. `feat: implement centralized MySQL database connection`
2. `feat: create hospital database and relational tables`
3. `feat: add Bill model class`
4. `feat: implement BillingDAO with JDBC operations`
5. `feat: implement automated bill generation`
6. `feat: add payment processing and status management`
7. `feat: implement generic HospitalRepository`
8. `feat: add billing reports and database error handling`

## 22. Integration with Other Team Members
- **Member 1 (`PatientDAO`)**: Calls `database.DBConnection.getConnection()` via reflection and operates on the exact `patients` schema created by `DatabaseInitializer`.
- **Member 2 (`Doctor` / `Appointment`)**: `doctors`, `doctor_availability`, and `appointments` tables are provisioned in `hospital_management`, and `BillingDAO` joins `appointments` and `doctors` to fetch consultation fees.
- **Member 4 (`Main`)**: Can invoke `DatabaseInitializer.initializeDatabase()` at startup and `BillingDAO.showBillingMenu(sc)` from the Billing Management menu option without modifying `Main.java` directly in Member 3's module.
