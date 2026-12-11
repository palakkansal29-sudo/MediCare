# MediCare Hospital Management System — Member 2 (Doctor & Appointment Management) Documentation

## 1. Introduction
MediCare is a console-based Hospital Management System developed in Java with JDBC and MySQL 8.0 persistence. Member 2 owns the **Doctor & Appointment Management** module, managing doctor registration, availability scheduling, conflict-free appointment booking, cancellation, rescheduling, and Stream-based filtering/sorting, integrated with Member 1 (`patients`), Member 3 (`DBConnection` & `hospital_management` schema), and Member 4 (`Main`).

## 2. Module Objectives
- Persist doctor profiles, availability schedules, and appointments permanently in MySQL.
- Guarantee that appointments are only booked for existing patients and active doctors within verified availability windows.
- Prevent overlapping or simultaneous conflicting appointments using both Java transaction locking and MySQL constraints.
- Keep validation strictly separated from JDBC operations (`DoctorValidator` and `AppointmentValidator`).
- Support Java 8+ Stream API filtering/sorting and provide clean console menus for Member 4 integration.

## 3. Doctor Management Functionality
- Register doctors with validated demographics, specialization, qualification, experience, contact, email, department, consultation fee, and `ACTIVE` status.
- View all registered doctors in tabular console output.
- Search doctors by `doctor_id` or case-insensitive specialization.
- Update doctor profiles and availability status (`ACTIVE`, `INACTIVE`, `ON_LEAVE`).
- Manage date-specific `doctor_availability` windows while rejecting past dates, invalid time ranges (`end <= start`), and overlapping windows.
- Compute discrete 30-minute bookable time slots (`getAvailableTimeSlots`) and list doctors available for a specific date/time (`getAvailableDoctors`).

## 4. Appointment Management Functionality
- Book appointments (`SCHEDULED`) after verifying patient existence, doctor `ACTIVE` status, matching `doctor_availability` window, and absence of slot conflicts.
- View all appointments with SQL `JOIN` on `patients` and `doctors` to display patient and doctor names alongside IDs.
- Search appointment by ID and view appointments by patient ID or doctor ID.
- Cancel active appointments (`CANCELLED`) while preserving records in MySQL and blocking cancellation of `COMPLETED` appointments.
- Reschedule active appointments (`RESCHEDULED`) with full availability and conflict re-validation.
- Filter and sort appointments using Streams and Lambda Expressions.

## 5. `Doctor.java` Explanation
File: `src/model/Doctor.java` (`package model`)
- Encapsulates `doctorId`, `doctorName`, `specialization`, `qualification`, `experience`, `contactNumber`, `email`, `department`, `consultationFee`, and `availabilityStatus`.
- Provides default, registration, full parameterized, and backward-compatible Phase 1 constructors (`getName()`/`setName()`, `getPhone()`/`setPhone()`), plus `toDetailedProfile()`, `equals()`, `hashCode()`, and `toString()`.

## 6. `Appointment.java` Explanation
File: `src/model/Appointment.java` (`package model`)
- Encapsulates `appointmentId`, `patientId`, `doctorId`, `appointmentDate` (`LocalDate`), `appointmentTime` (`LocalTime`), `appointmentReason`, `appointmentStatus` (`SCHEDULED`, `CONFIRMED`, `COMPLETED`, `CANCELLED`, `RESCHEDULED`), `notes`, `bookingDate` (`LocalDateTime`), plus transient `patientName` and `doctorName` populated by `JOIN` queries.
- Preserves backward-compatible accessors (`getStatus()`/`setStatus()`) for Phase 1 modules.

## 7. `DoctorDAO.java` Explanation
File: `src/dao/DoctorDAO.java` (`package dao`)
- Delegates `getConnection()` to Member 3's `database.DBConnection.getConnection()` via reflection, falling back to `config/db.properties` or environment variables (`DB_URL`/`DB_USERNAME`/`DB_PASSWORD` or `HMS_DB_*`) if `DBConnection` is not yet on the classpath.
- Implements doctor CRUD, duplicate contact/email checks, schedule slot management (`AvailabilitySlot` nested class), availability verification, and the 8-option Doctor Management console menu (`DoctorDAO.showDoctorMenu(Scanner)`).

## 8. `AppointmentDAO.java` Explanation
File: `src/dao/AppointmentDAO.java` (`package dao`)
- Reuses `DoctorDAO.getConnection()`.
- Implements transactional `bookAppointment`, `cancelAppointment`, `rescheduleAppointment`, `updateAppointment`, `updateAppointmentStatus`, `JOIN`-based retrieval (`getAllAppointments`, `getAppointmentById`, `getAppointmentsByPatientId`, `getAppointmentsByDoctorId`), Stream filtering/sorting/pagination, and the 10-option Appointment Management console menu (`AppointmentDAO.showAppointmentMenu(Scanner)`).

## 9. `DoctorValidator.java` Explanation
File: `src/validation/DoctorValidator.java` (`package validation`)
- Zero `java.sql.*` imports; validates doctor names, specializations, qualifications, experience (`0..70`), contact numbers (7–15 digits), email regex, departments, non-negative consultation fees (`0..100000`), availability statuses, future/today schedule dates, `endTime > startTime`, interval overlap detection (`schedulesOverlap`), and safe console `Scanner` readers.

## 10. `AppointmentValidator.java` Explanation
File: `src/validation/AppointmentValidator.java` (`package validation`)
- Zero `java.sql.*` imports; validates IDs, prevents past dates/times, validates appointment reason (`3..255` chars) and status enum, verifies patient/doctor existence and schedule availability via `IntPredicate`/`BooleanSupplier` callbacks, checks 30-minute overlap intervals (`timesOverlap`), and provides safe console readers.

## 11. MySQL Database Relationships & Coordinated Schema Definitions
Coordinated DDL for Member 3's shared `database/hospital_management.sql`:

```sql
CREATE TABLE IF NOT EXISTS doctors (
    doctor_id INT PRIMARY KEY AUTO_INCREMENT,
    doctor_name VARCHAR(100) NOT NULL,
    specialization VARCHAR(100) NOT NULL,
    qualification VARCHAR(100),
    experience INT NOT NULL DEFAULT 0,
    contact_number VARCHAR(20) NOT NULL,
    email VARCHAR(100),
    department VARCHAR(100),
    consultation_fee DECIMAL(10,2) NOT NULL DEFAULT 0.00,
    availability_status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_doctors_contact (contact_number),
    UNIQUE KEY uk_doctors_email (email),
    INDEX idx_doctors_specialization (specialization),
    INDEX idx_doctors_department (department)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS doctor_availability (
    availability_id INT PRIMARY KEY AUTO_INCREMENT,
    doctor_id INT NOT NULL,
    available_date DATE NOT NULL,
    start_time TIME NOT NULL,
    end_time TIME NOT NULL,
    is_available BOOLEAN NOT NULL DEFAULT TRUE,
    CONSTRAINT fk_availability_doctor
        FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id)
        ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT chk_availability_time CHECK (end_time > start_time),
    INDEX idx_availability_doctor_date (doctor_id, available_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS appointments (
    appointment_id INT PRIMARY KEY AUTO_INCREMENT,
    patient_id INT NOT NULL,
    doctor_id INT NOT NULL,
    appointment_date DATE NOT NULL,
    appointment_time TIME NOT NULL,
    appointment_reason VARCHAR(255) NOT NULL,
    appointment_status VARCHAR(30) NOT NULL DEFAULT 'SCHEDULED',
    notes TEXT,
    booking_date TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    active_slot_doctor_id INT GENERATED ALWAYS AS (
        CASE WHEN appointment_status IN ('SCHEDULED', 'CONFIRMED', 'RESCHEDULED') THEN doctor_id ELSE NULL END
    ) STORED,
    active_slot_date DATE GENERATED ALWAYS AS (
        CASE WHEN appointment_status IN ('SCHEDULED', 'CONFIRMED', 'RESCHEDULED') THEN appointment_date ELSE NULL END
    ) STORED,
    active_slot_time TIME GENERATED ALWAYS AS (
        CASE WHEN appointment_status IN ('SCHEDULED', 'CONFIRMED', 'RESCHEDULED') THEN appointment_time ELSE NULL END
    ) STORED,
    CONSTRAINT fk_appointments_patient
        FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE RESTRICT,
    CONSTRAINT fk_appointments_doctor
        FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE RESTRICT,
    UNIQUE KEY uk_appointments_active_slot (active_slot_doctor_id, active_slot_date, active_slot_time),
    INDEX idx_appointments_patient (patient_id),
    INDEX idx_appointments_doctor_date (doctor_id, appointment_date),
    INDEX idx_appointments_status (appointment_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

## 12. JDBC Architecture & Data Flow Diagrams
### Doctor Management Data Flow
```text
Console Input
    ↓
DoctorValidator
    ↓
DoctorDAO
    ↓
DBConnection
    ↓
MySQL doctors / doctor_availability
    ↓
Doctor Objects
    ↓
Console Output
```

### Appointment Management Data Flow
```text
Console Input
    ↓
AppointmentValidator
    ↓
Doctor Availability Check
    ↓
AppointmentDAO
    ↓
DBConnection
    ↓
MySQL appointments
    ↓
ResultSet
    ↓
Appointment Objects
    ↓
Streams / Filtering / Sorting
    ↓
Console Output
```

## 13. `PreparedStatement` Usage
All SQL statements bind parameters via `PreparedStatement` (`setInt`, `setString`, `setBigDecimal`, `setDate`, `setTime`, `setBoolean`), preventing SQL injection and ensuring safe type mapping.

## 14. `ResultSet` Processing
`SELECT` queries execute via `executeQuery()` inside `try-with-resources` and map rows through `mapResultSetToDoctor` and `mapResultSetToAppointment`, converting SQL `DATE`, `TIME`, and `TIMESTAMP` into `LocalDate`, `LocalTime`, and `LocalDateTime`.

## 15. Appointment Scheduling Logic
1. Fixed slot duration assumption: **30 minutes** (`SLOT_DURATION_MINUTES = 30`).
2. A booking at time `T` requires the doctor's `availability_status` to be `ACTIVE` and an `is_available = TRUE` record in `doctor_availability` covering `[T, T + 30 min]`.
3. Only active statuses (`SCHEDULED`, `CONFIRMED`, `RESCHEDULED`) occupy slots; `CANCELLED` and `COMPLETED` records are preserved for history without blocking future bookings.

## 16. Conflict Prevention
- **Transaction Row Locking**: `bookAppointment` and `rescheduleAppointment` acquire `SELECT availability_status FROM doctors WHERE doctor_id = ? FOR UPDATE` so concurrent requests for the same doctor are serialized at the database engine level.
- **Overlap Check**: Every active appointment on that doctor/date is locked (`FOR UPDATE`) and checked for 30-minute interval overlap (`AppointmentValidator.timesOverlap`).
- **Database Unique Guard**: MySQL generated columns (`active_slot_doctor_id`, `active_slot_date`, `active_slot_time`) backed by `UNIQUE KEY uk_appointments_active_slot` reject duplicate active slots even under concurrent transactions, while allowing rebooking after cancellation (`NULL` in generated columns).

## 17. Collections and Stream API
`AppointmentDAO` uses `ArrayList`, `HashMap`, `HashSet`, `Comparator`, and Stream pipelines (`filter()`, `map()`, `sorted()`, `distinct()`, `limit()`, `skip()`, `count()`, `Collectors.toList()`, method references such as `Appointment::getAppointmentDate`, `Appointment::getAppointmentTime`, `Appointment::getAppointmentStatus`).

## 18. Exception Handling
Handles `SQLTimeoutException`, `SQLNonTransientConnectionException`, `SQLRecoverableException`, `SQLIntegrityConstraintViolationException`, general `SQLException`, `HospitalException`, `IllegalArgumentException`, and `NoSuchElementException`, rolling back failed transactions and restoring `autoCommit` in `finally`.

## 19. Test Cases and Evidence (Live MySQL 8.0 Execution)
Executed against live `MySQL80` (`Ver 8.0.46`) + `mysql-connector-j-26.10.0.jar` + `Java 26.0.1` (**30/30 PASSED**):

| TC# | Test Case | Input | Expected Output | Actual Output | Result |
|---|---|---|---|---|---|
| TC-01 | Successful doctor registration | Valid Doctor (`Dr. Rajesh Khanna`, `Cardiologist`) | `doctorId > 0` | `doctorId=1, name=Dr. Rajesh Khanna` | PASS |
| TC-02 | Missing doctor info | Blank `doctorName = "   "` | `HospitalException` | `Doctor name is required and cannot be blank.` | PASS |
| TC-03 | Invalid email | `email = "invalid-email"` | `HospitalException` | `Invalid email format 'invalid-email'.` | PASS |
| TC-04 | Invalid contact number | `contact = "123"` | `HospitalException` | `Contact number must contain 7 to 15 digits.` | PASS |
| TC-05 | Invalid consultation fee | `fee = -250.0` | `HospitalException` | `Consultation fee must be between 0.00 and 100000.0.` | PASS |
| TC-06 | View all doctors | `getAllDoctors()` | 2 doctors retrieved | `count=2` | PASS |
| TC-07 | Search existing doctor | `doctorId = 1` | `Dr. Rajesh Khanna` | `Dr. Rajesh Khanna` | PASS |
| TC-08 | Search nonexistent doctor | `doctorId = 999999` | `null` | `null` | PASS |
| TC-09 | Update doctor | Fee `900.00`, Exp `14` | `updated=true, fee=900.00` | `updated=true, fee=900.0` | PASS |
| TC-10 | Add availability | `futureDate1 09:00-12:00`, `futureDate2 14:00-17:00` | `availabilityId > 0` | `slot1Id=1, slot2Id=2` | PASS |
| TC-11 | Invalid availability | `15:00 - 14:00` (`end <= start`) | `HospitalException` | `End time (14:00) must be strictly after start time (15:00).` | PASS |
| TC-12 | Overlapping availability | `11:00-13:00` on `09:00-12:00` | `HospitalException` | `Schedule Conflict: Time window 11:00-13:00 overlaps...` | PASS |
| TC-13 | Successful booking | Patient #3, Doctor #1, `09:30` | `id>0, SCHEDULED`, joined names | `id=1, status=SCHEDULED, patient=Aarav Sharma` | PASS |
| TC-14 | Invalid patient ID | `patientId = 999999` | `HospitalException` | `Patient ID 999999 does not exist.` | PASS |
| TC-15 | Invalid doctor ID | `doctorId = 999999` | `HospitalException` | `Doctor ID 999999 does not exist.` | PASS |
| TC-16 | Outside availability | `16:00` (`09:00-12:00` window) | `HospitalException` | `Doctor #1 is not available on 2026-12-13 at 16:00` | PASS |
| TC-17 | Overlapping occupied slot | `09:45` overlapping `09:30` | `HospitalException` | `Slot Conflict: Doctor #1 already has an active appointment overlapping...` | PASS |
| TC-18 | View all appointments | `getAllAppointments()` | 2 appointments with JOIN names | `count=2, firstPatient=Aarav Sharma` | PASS |
| TC-19 | Search appointment | `appointmentId = 1` | Appointment #1 found | `id=1` | PASS |
| TC-20 | View by patient | `patientId = 3` | 1 appointment | `count=1` | PASS |
| TC-21 | View by doctor | `doctorId = 1` | 1 appointment | `count=1` | PASS |
| TC-22 | Cancel appointment | `cancelAppointment(2)` | `CANCELLED`, record preserved | `status=CANCELLED, preserved=true` | PASS |
| TC-23 | Cancel completed appointment | `cancelAppointment(3)` (`COMPLETED`) | `HospitalException` | `Cannot cancel Appointment #3 because it is already COMPLETED.` | PASS |
| TC-24 | Reschedule appointment | Move #1 to `futureDate2 14:30` | `RESCHEDULED` | `status=RESCHEDULED, date=2026-12-14, time=14:30` | PASS |
| TC-25 | Reschedule into occupied slot | Move #4 into `14:30` | `HospitalException` | `Slot Conflict: Doctor #1 already has an active appointment overlapping...` | PASS |
| TC-26 | Filter appointments (Streams) | By date, status, doctor | `byDate=2, cancelled=1, doc1=3` | `byDate=2, cancelled=1, doc1=3` | PASS |
| TC-27 | Sort appointments (Streams) | `getAppointmentsSortedByDateAndTime()` | Chronologically ordered | `count=4, ordered=true` | PASS |
| TC-28 | MySQL connection failure | Unreachable port `3399` | `SQLException` | `Communications link failure` | PASS |
| TC-29 | Empty appointment DB | Query empty `appointments` table | `0` appointments | `count=0` | PASS |
| TC-30 | Simultaneous booking race | 2 threads book `16:00` concurrently | Exactly 1 booked, 1 rejected | `T1=[BOOKED:5], T2=[REJECTED:Slot Conflict...]` | PASS |

## 20. GitHub Commit History (Branch `divyanshi`)
1. `feat: create Doctor model class`
2. `feat: create Appointment model class`
3. `feat: implement DoctorDAO with JDBC`
4. `feat: add doctor availability management`
5. `feat: implement AppointmentDAO`
6. `feat: implement appointment booking and viewing`
7. `feat: add appointment cancellation and rescheduling`
8. `feat: implement appointment filtering and sorting using streams`

## 21. Integration with Other Modules
- **Member 1 (`patients`)**: Reuses existing `patients` table via `patient_id` FK and preserves `Patient.java` / `PatientDAO.java` untouched.
- **Member 3 (`DBConnection` / `hospital_management.sql`)**: Reuses `database.DBConnection.getConnection()` and coordinates the `doctors`, `doctor_availability`, and `appointments` schema definitions (note for Member 3: align `BillingDAO`'s `a.status` reference to `a.appointment_status` once merged).
- **Member 4 (`Main`)**: Exposes `DoctorDAO.showDoctorMenu(Scanner)` and `AppointmentDAO.showAppointmentMenu(Scanner)` as public entry points without overwriting `Main.java`.

## 22. Design Decisions & Limitations
- Uses a consistent 30-minute appointment slot duration (`SLOT_DURATION_MINUTES = 30`). Variable-duration appointments would require adding a `duration_minutes` column to `appointments`.
- Rescheduling updates the existing `appointments` row (`appointment_date`, `appointment_time`, `appointment_status = 'RESCHEDULED'`) to preserve `appointment_id` and foreign-key references from `bills`; previous slot timestamps would require an `appointment_audit_log` table if full history tracking is needed later.
