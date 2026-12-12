# MediCare Hospital Management System — Member 4 (Main System & Advanced Java) Documentation

## 1. Introduction
MediCare is a console-based, MySQL-backed Hospital Management System divided across four team members. Member 4 owns the **Main System & Advanced Java** integration layer, uniting Member 1 (`PatientDAO`), Member 2 (`DoctorDAO` & `AppointmentDAO`), and Member 3 (`DBConnection`, `DatabaseInitializer`, `BillingDAO`) under a cohesive entry point with multithreaded queue processing, CSV import/export, Stream-based reporting, and end-to-end integration tests.

## 2. Main Application Architecture
```text
                 HospitalApplication
                         |
        -------------------------------------
        |          |          |             |
      Patient    Doctor    Appointment    Billing
      Module     Module      Module        Module
        |          |          |             |
        -------------------------------------
                         |
                  Shared MySQL DB
```

## 3. `HospitalApplication` Explanation
File: `src/application/HospitalApplication.java` (`package application`)
- Implements `public static void main(String[] args)`.
- Initializes MySQL connectivity and schema via `DatabaseInitializer.initializeDatabase()` and `DBConnection.testConnection()`.
- Starts the background `AppointmentProcessor` daemon/worker lifecycle and registers a JVM shutdown hook.
- Routes all 8 main menu options, handles invalid numeric input cleanly, provides DB connection retry if MySQL was down at startup, and shuts down background threads idempotently on exit.

## 4. Menu Navigation
1. **Patient Management** -> `PatientDAO.showPatientMenu(scanner)`
2. **Doctor Management** -> `DoctorDAO.showDoctorMenu(scanner)`
3. **Appointment Management** -> `AppointmentDAO.showAppointmentMenu(scanner)` + automatic submission of newly booked appointments to `AppointmentQueue`
4. **Billing Management** -> `BillingDAO.showBillingMenu(scanner)`
5. **Hospital Reports** -> `ReportGenerator.showReportsMenu(scanner)`
6. **Import / Export Data** -> `CSVManager.showCsvMenu(scanner)`
7. **Appointment Processing Status** -> live view of pending queue, currently processing item, processed/failed lists, thread health, and manual enqueue
8. **Exit** -> graceful worker shutdown and resource cleanup

## 5. Integration with All Four Members
- **Member 1**: Reuses `Patient`, `PatientDAO`, `PatientValidator`.
- **Member 2**: Reuses `Doctor`, `Appointment`, `DoctorDAO`, `AppointmentDAO`, `DoctorValidator`, `AppointmentValidator`.
- **Member 3**: Reuses `DBConnection`, `DatabaseInitializer`, `Bill`, `BillingDAO`, `HospitalRepository`, `BillingValidator`, and `hospital_management.sql`.
- **Coordinated Schema Compatibility**: `appointments` includes a `status` virtual generated column mirroring `appointment_status` so Member 2's `AppointmentDAO` and Member 3's `BillingDAO` run simultaneously without altering either member's DAO queries.

## 6. `AppointmentQueue` Explanation
File: `src/queue/AppointmentQueue.java` (`package queue`)
- Thread-safe FIFO `Queue<Appointment>` backed by `LinkedList<Appointment>`.
- Rejects `null` appointments, exposes defensive snapshots (`getPendingAppointments()`), blocks consumers with `while (queue.isEmpty() && !shutdownRequested) { wait(); }`, wakes consumers via `notifyAll()`, and signals shutdown cleanly.

## 7. `AppointmentProcessor` Explanation
File: `src/queue/AppointmentProcessor.java` (`package queue`)
- Implements `Runnable`, runs on dedicated thread `MediCare-AppointmentProcessor`.
- Retrieves appointments via `queue.removeAppointment()` (outside queue lock during DB work), verifies patient, doctor, and appointment existence via Member 1/2 DAOs, appends `[Queue-Processed]` verification note without overwriting scheduling status (`SCHEDULED`/`CONFIRMED`/`RESCHEDULED`), and records processed/failed outcomes.

## 8. Multithreading Architecture & Appointment Processing Flow
```text
Appointment Booking
        |
        v
AppointmentDAO
        |
        v
AppointmentQueue
        |
        v
AppointmentProcessor
        |
        v
wait() / notify()
        |
        v
Appointment Processing
        |
        v
Database Update
```

## 9. `wait()` and `notify()` Explanation
- `AppointmentQueue.removeAppointment()` uses `wait()` inside a `while` loop (`while (this.queue.isEmpty() && !this.shutdownRequested)`) to guard against spurious wakeups and avoid busy waiting.
- `AppointmentQueue.addAppointment()` and `AppointmentQueue.shutdown()` invoke `notifyAll()` while holding the queue monitor so the sleeping `AppointmentProcessor` wakes immediately when new work arrives or shutdown begins.

## 10. Synchronization and Thread Safety
- Queue mutations and snapshots are synchronized on `AppointmentQueue` (`this`).
- Processor state (`currentlyProcessing`, `successfullyProcessed`, `failedProcessing`, `seenAppointmentIds`) is guarded by a dedicated `stateLock` object so JDBC calls never block queue producers.
- `awaitShutdown(long)` triggers queue shutdown and calls `Thread.join(...)` before falling back to `Thread.interrupt()`.

## 11. `CSVManager` Explanation & Workflow
File: `src/utility/CSVManager.java` (`package utility`)
```text
Database / DAO
      |
      v
CSVManager
      |
      v
CSV File
      |
      v
Import / Export
```
- Exports Patients, Doctors, Appointments, and Bills in UTF-8 CSV format using RFC-4180 field escaping (`escapeCsvField`).
- Imports Patients and Doctors through `PatientDAO.registerPatient` and `DoctorDAO.registerDoctor` using a full state-machine parser (`parseCsvLine`) that handles quoted commas and escaped double quotes, validates headers, skips malformed/duplicate rows, and returns an `ImportSummary`.

## 12. File Handling
Uses `java.nio.file.Path`, `Paths`, `Files.newBufferedReader` / `Files.newBufferedWriter` with `StandardCharsets.UTF_8`, `try-with-resources`, UTF-8 BOM stripping, directory checks, readability checks, and `IOException` / `AccessDeniedException` handling.

## 13. `ReportGenerator` Explanation & Workflow
File: `src/utility/ReportGenerator.java` (`package utility`)
```text
MySQL Database
      |
      v
Existing DAOs
      |
      v
Collections
      |
      v
Stream API
      |
      v
ReportGenerator
      |
      v
Console Report
```
Generates Patient, Doctor, Appointment, Billing, and Date-Range reports directly from live DAO data without duplicating SQL logic.

## 14. Stream API
Demonstrates `filter()`, `map()`, `sorted()`, `distinct()`, `limit()`, `count()`, `collect()`, `forEach()`, `Collectors.groupingBy()`, `Collectors.partitioningBy()`, `reduce()`, Lambda Expressions, and method references (`Appointment::getPatientId`, `Appointment::getDoctorId`, `Appointment::isActiveSlot`, `Bill::getPaidAmount`).

## 15. Collections Framework
Uses `ArrayList`, `LinkedList`, `Queue`, `HashMap`, `LinkedHashMap`, `HashSet`, `Collections.unmodifiableList`, and `Comparator`.

## 16. Exception Handling
Centralizes error handling in `HospitalApplication.handleApplicationException(...)` across `SQLTimeoutException`, `SQLNonTransientConnectionException`, `SQLRecoverableException`, `SQLIntegrityConstraintViolationException`, `SQLException`, `IOException`, `HospitalException`, `IllegalArgumentException`, `InterruptedException`, and `NoSuchElementException`.

## 17. Integration Testing
Test suite in `test/IntegrationTests.java` exercises all 11 end-to-end scenarios against live MySQL 8.0 (`hospital_management`).

## 18. Test Evidence (Live MySQL 8.0 Execution)
Executed against live `MySQL80` (`Ver 8.0.46`) + `mysql-connector-j-26.10.0.jar` + `Java 26.0.1` (**11/11 PASSED**):

| Test ID | Scope | Input | Expected Output | Actual Output | Result |
|---|---|---|---|---|---|
| TEST-01 | Application startup & exit | `initializeSystem()`, `"8\n"` | DB ready, 0 schema issues, clean exit | `initOk=true, dbConnected=true, issues=0, workerAlive=false` | PASS |
| TEST-02 | Patient management | Register `Kabir Malhotra` + fetch by ID | Persisted and retrieved | `id=10, loaded=Kabir Malhotra` | PASS |
| TEST-03 | Doctor management | Register `Dr. Sunita Rao` + slot `09:00-13:00` | `doctorId>0`, `avail=true` | `docId=4, slotId=5, avail=true` | PASS |
| TEST-04 | Appointment booking | Book 2 slots (`10:00`, `11:00`) | Saved with `SCHEDULED` | `a1Id=9, status=SCHEDULED` | PASS |
| TEST-05 | Appointment queue | Enqueue `a1`, `a2`, run processor | FIFO order, 2 verified, status preserved | `fifo=true, processed=2, status=SCHEDULED` | PASS |
| TEST-06 | Multithreading | Empty wait, notify on `a3`, interrupt, shutdown | Woke on notify, interrupted caught, thread exited | `emptyWait=true, processed=3, interrupted=true, aliveAfterShutdown=false` | PASS |
| TEST-07 | Billing workflow | Generate bill on `a1` + partial & full pay | `total=1320.00`, `PARTIALLY_PAID` -> `PAID` | `total=1320.00, partialStatus=PARTIALLY_PAID, finalStatus=PAID` | PASS |
| TEST-08 | CSV export/import | Export all 4 + import quoted/malformed/dup rows | 4 exports, `imported=1, failed=2` | `exp=(1,1,3,1), imported=1, failed=2` | PASS |
| TEST-09 | Stream reports | Generate all 5 report views | Accurate doctor/status counts & `1320.00` revenue | `docAppts=3, scheduled=3, revenueInOutput=true` | PASS |
| TEST-10 | Complete integration | Interactive navigation (invalid input, Reports, CSV, Queue, Exit) | Safe navigation, CSV written, clean shutdown | `fullInit=true, navExportOk=true, workerAlive=false` | PASS |
| TEST-11 | Error handling | Missing CSV, unclosed quote, port 3399, bad ID `-5`, null queue | All 5 caught gracefully | `missingCsv=true, badQuote=true, dbDown=true, badId=true, nullQueue=true` | PASS |

## 19. GitHub Commit History (Branch `palak`)
1. `feat: create HospitalApplication main entry point`
2. `feat: implement main menu and module navigation`
3. `feat: implement thread-safe AppointmentQueue`
4. `feat: add AppointmentProcessor with wait and notify`
5. `feat: implement CSV import and export`
6. `feat: add Stream-based hospital reports`
7. `test: add complete system integration tests`
8. `fix: improve application exception handling and final integration`

## 20. Final Application Workflow
1. Launch `application.HospitalApplication`.
2. `DatabaseInitializer` verifies/creates `hospital_management` tables & constraints.
3. `AppointmentProcessor` starts in the background and waits on `AppointmentQueue`.
4. Staff manage Patients (Member 1), Doctors & Appointments (Member 2 — auto-enqueued on booking), Billing & Payments (Member 3), Stream Reports (`ReportGenerator`), CSV Import/Export (`CSVManager`), and Queue Monitoring.
5. Selecting `8. Exit` drains/stops `AppointmentProcessor` gracefully and closes console resources.
