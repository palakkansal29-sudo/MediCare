# MediCare Hospital Management System — Member 1 (Patient Management) Documentation

## 1. Module Introduction
MediCare is a console-based Hospital Management System developed in Java with JDBC and MySQL 8.0 persistent storage. Member 1 owns the **Patient Management Module**, responsible for patient modeling, validation, MySQL CRUD persistence, Stream-based filtering/sorting, and menu integration with Member 4 (`Main`).

## 2. Purpose of Patient Management
- Permanently register, retrieve, search, update, and delete hospital patient records in MySQL.
- Prevent duplicate patient registrations by contact number and email.
- Validate all inputs safely before hitting the database.
- Protect sensitive patient information in summary outputs (`Patient.maskContact`, `Patient.maskEmail`) while providing detailed profile views on authorized single-patient lookup.

## 3. Class Descriptions
1. `src/model/Patient.java` (`package model`): Domain entity extending `Person` and implementing `Comparable<Patient>`.
2. `src/dao/PatientDAO.java` (`package dao`): JDBC Data Access Object handling MySQL CRUD, transactions, Stream analytics, and the console menu (`showPatientMenu(Scanner)`).
3. `src/validation/PatientValidator.java` (`package validation`): Centralized validation and bounded-retry console input parser decoupled from JDBC.

## 4. `Patient` Class Attributes
- `patientId` (inherited `id` from `Person`): Auto-increment primary key (`INT`)
- `fullName` (inherited `name` from `Person`): Patient's full name
- `age`, `gender`, `contactNumber` (inherited `phone` from `Person`)
- `bloodGroup`: Accepted values `A+`, `A-`, `B+`, `B-`, `AB+`, `AB-`, `O+`, `O-`
- `email`, `address`, `emergencyContact`, `medicalHistory`, `registrationDate`
- Preserves `disease` alias and Phase 1 constructors for backward compatibility with existing modules.

## 5. `PatientDAO` Responsibilities
- `getConnection()`: Delegates to Member 3's `database.DBConnection#getConnection()` via reflection, falling back to `config/db.properties` or `DB_*` / `HMS_DB_*` environment variables when `DBConnection` is not yet on the classpath.
- `registerPatient(Patient)`: Transactional insert with duplicate contact/email check and generated `patient_id` & `registration_date` retrieval.
- `getAllPatients()`, `getPatientById(int)`, `updatePatient(Patient)`, `deletePatient(int)`, `isPatientIdExists(int)`, `getPatientCount()`.
- Stream analytics: `filterPatientsByBloodGroup`, `filterPatientsByAgeRange`, `filterPatientsByGender`, `sortPatientsByName`, `sortPatientsByAge`, `countPatientsByBloodGroup`.
- Console integration entry point: `PatientDAO.showPatientMenu()` / `PatientDAO.showPatientMenu(Scanner)` (9 menu options).

## 6. `PatientValidator` Responsibilities
- Validates required fields, name regex, age (`1-120`), gender (`Male`, `Female`, `Other`), blood group, 10–15 digit contact & emergency phone numbers, email format, and address (`5-255` chars).
- Provides safe bounded-retry console readers (`readIntInRange`, `readPositiveInt`, `readValidatedAge`, `readValidatedField`, `readOptionalValidatedField`) to prevent `InputMismatchException` and infinite loops.

## 7. MySQL Database Design
Table `patients` in `hospital_management`:
```sql
CREATE TABLE IF NOT EXISTS patients (
    patient_id INT PRIMARY KEY AUTO_INCREMENT,
    full_name VARCHAR(120) NOT NULL,
    age INT NOT NULL,
    gender VARCHAR(20) NOT NULL,
    blood_group VARCHAR(10),
    contact_number VARCHAR(20) NOT NULL,
    email VARCHAR(120),
    address VARCHAR(255),
    emergency_contact VARCHAR(20),
    medical_history TEXT,
    registration_date TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_patients_contact (contact_number),
    INDEX idx_patients_full_name (full_name),
    INDEX idx_patients_blood_group (blood_group)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

## 8. JDBC Workflow & Data Flow
```text
User Input
    ↓
Patient Management (PatientDAO.launchPatientMenu)
    ↓
PatientValidator
    ↓
PatientDAO
    ↓
DBConnection (database.DBConnection.getConnection)
    ↓
MySQL Database (hospital_management.patients)
    ↓
ResultSet
    ↓
Patient Objects
    ↓
Display Results
```

## 9. CRUD Implementation Explanation
- **Create**: `registerPatient` disables `autoCommit`, checks duplicate contact/email (`CHECK_DUPLICATE_SQL`), inserts via `PreparedStatement` with `RETURN_GENERATED_KEYS`, reads back `registration_date`, and commits.
- **Read**: `getAllPatients` and `getPatientById` use `PreparedStatement.executeQuery()` inside `try-with-resources` and map columns via `mapResultSetToPatient`.
- **Update**: `updatePatient` verifies existence (`EXISTS_BY_ID_SQL`), checks duplicate conflict excluding `patient_id`, updates only `WHERE patient_id = ?`, and commits.
- **Delete**: `deletePatient` verifies existence, executes `DELETE FROM patients WHERE patient_id = ?` inside a transaction, and catches `SQLIntegrityConstraintViolationException` if appointments or bills reference the patient.

## 10. Exception Handling
Handles `SQLTimeoutException`, `SQLNonTransientConnectionException`, `SQLRecoverableException`, `SQLIntegrityConstraintViolationException`, general `SQLException`, `HospitalException`, `IllegalArgumentException`, and `NoSuchElementException`, rolling back failed transactions and restoring `autoCommit` in `finally`.

## 11. Collections and Stream API Usage
- Uses `ArrayList<Patient>`, `Collections.sort` with `Patient.compareTo`, `Iterator<Patient>` in `displayPatientsTable`, `Set<String>` for accepted enums, and Java Stream pipelines (`filter`, `sorted`, `Collectors.groupingBy`, `Collectors.counting`, `Collectors.toList`).

## 12. Testing Evidence (Live MySQL 8.0 Execution)
Executed against live `MySQL80` (`Ver 8.0.46`) + `mysql-connector-j-26.10.0.jar` + `Java 26.0.1` (**15/15 PASSED**):

| TC# | Test Case | Input | Expected Output | Actual Output | Result |
|---|---|---|---|---|---|
| TC-01 | Successful patient registration | `Rohan Mehta`, `Ananya Gupta` | `patientId > 0`, `registrationDate` set | `id1=5, id2=6, regDate=2026-12-13 00:51:30` | PASS |
| TC-02 | Missing name | `fullName = "   "` | `IllegalArgumentException` | `Patient full name is required and cannot be blank.` | PASS |
| TC-03 | Invalid age | `age = 150` | `IllegalArgumentException` | `Age must be between 1 and 120 years.` | PASS |
| TC-04 | Invalid email | `email = "bad-email"` | `IllegalArgumentException` | `Invalid email format: bad-email` | PASS |
| TC-05 | Invalid phone | `contactNumber = "12345"` | `IllegalArgumentException` | `Contact number must be a valid phone number (10-15 digits...)` | PASS |
| TC-06 | View all patients | `getAllPatients()` | 2 patients retrieved | `count=2` | PASS |
| TC-07 | Search existing patient | `patientId = 5` | `Rohan Mehta` found | `Rohan Mehta` | PASS |
| TC-08 | Search nonexistent patient | `patientId = 999999` | `null` | `null` | PASS |
| TC-09 | Update existing patient | Patient #5 age `35`, new address | `updated=true`, fields persisted | `updated=true, age=35, address=88 Sector 18, Gurugram` | PASS |
| TC-10 | Update nonexistent patient | Patient #999999 | `false` | `false` | PASS |
| TC-11 | Delete existing patient | `deletePatient(6)` | `deleted=true, exists=false` | `deleted=true, exists=false` | PASS |
| TC-12 | Delete nonexistent patient | `deletePatient(999999)` | `false` | `false` | PASS |
| TC-13 | Database connection failure | Port `3399` | `SQLException` thrown | `Communications link failure` | PASS |
| TC-14 | Empty database | Empty `patients` table | `0` patients returned | `count=0` | PASS |
| TC-15 | Duplicate contact rejection | Duplicate phone `9876501122` | `HospitalException` | `A patient with this contact number or email is already registered.` | PASS |

## 13. GitHub Commit History (Branch `Avi_Goel`)
1. `065a545` — `feat: create Patient model class`
2. `a573164` — `feat: add patient attributes and constructors`
3. `eccb47d` — `feat: implement patient registration with JDBC`
4. `523d605` — `feat: implement view all patients`
5. `855c455` — `feat: implement search patient by ID`
6. `d013711` — `feat: implement patient update functionality`
7. `5fe7cf8` — `feat: implement patient deletion functionality`
8. `5ca3d36` — `feat: add patient validation and exception handling`
9. Documentation, `.gitignore` safety, and `DB_*` env fallback update.

## 14. Integration Requirements
- **Member 3**: Reuses `database.DBConnection.getConnection()` and matches the `patients` table in `hospital_management.sql`.
- **Member 4**: Main menu can invoke `PatientDAO.showPatientMenu(sc)` without modifying Member 1's files.

## 15. Limitations and Future Improvements
- Search currently supports exact ID lookup plus Stream filters on blood group, age range, and gender; a future improvement could add SQL `LIKE` name search directly in `PatientDAO` for very large patient tables.
- Hard deletion (`DELETE FROM patients`) is blocked when appointments or bills exist; adding an `is_active` soft-archive flag could preserve historical records while hiding inactive patients.
