# MediCare — Hospital Management System

Console-based Java Hospital Management System backed by MySQL 8.0 and JDBC, developed collaboratively across four modules.

## Team Modules & Architecture

- **Member 1 (`Avi_Goel`) — Patient Management**:
  - `src/model/Patient.java`, `src/dao/PatientDAO.java`, `src/validation/PatientValidator.java`
  - Full MySQL CRUD, duplicate contact/email prevention, privacy-masked summaries, Stream filters/sorting.
- **Member 2 (`divyanshi`) — Doctor & Appointment Management**:
  - `src/model/Doctor.java`, `src/model/Appointment.java`, `src/dao/DoctorDAO.java`, `src/dao/AppointmentDAO.java`, `src/validation/DoctorValidator.java`, `src/validation/AppointmentValidator.java`
  - Doctor profiles, date/time availability scheduling, conflict-free appointment booking (`FOR UPDATE` locking + MySQL active-slot unique guard), cancellation, rescheduling, and Stream filtering/sorting.
- **Member 3 (`Divyanshi_Goyal`) — Billing & Database Management**:
  - `src/database/DBConnection.java`, `src/database/DatabaseInitializer.java`, `src/model/Bill.java`, `src/dao/BillingDAO.java`, `src/repository/HospitalRepository.java`, `src/validation/BillingValidator.java`, `database/hospital_management.sql`
  - Centralized MySQL connectivity, 5-table schema initialization & verification, `BigDecimal` bill calculation, partial/full payments, generic repository abstraction, revenue/pending reports, and CSV export.
- **Member 4 (`palak`) — Main System & Advanced Java**:
  - `src/application/HospitalApplication.java`, `src/queue/AppointmentQueue.java`, `src/queue/AppointmentProcessor.java`, `src/utility/CSVManager.java`, `src/utility/ReportGenerator.java`, `test/IntegrationTests.java`
  - Unified 8-option console menu, `wait()`/`notifyAll()` multithreaded appointment queue processor, RFC-4180 CSV import/export, Stream-based cross-module reporting, and end-to-end integration tests.

## Prerequisites

- **Java JDK** (Java 17+ / verified on Java 26.0.1)
- **MySQL Server 8.0** running locally on port `3306`
- **MySQL Connector/J** JAR placed in `lib/` (e.g., `lib/mysql-connector-j-26.10.0.jar`)

## Database Configuration

Configure credentials using **either** environment variables:

```powershell
$env:DB_URL="jdbc:mysql://localhost:3306/hospital_management?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC"
$env:DB_USERNAME="root"
$env:DB_PASSWORD="your_mysql_password"
```

**Or** copy `config/db.properties.example` to `config/db.properties` (gitignored) and set `db.password`.

On startup, `HospitalApplication` automatically runs `DatabaseInitializer.initializeDatabase()` to create and verify the `hospital_management` database and all 5 tables (`patients`, `doctors`, `doctor_availability`, `appointments`, `bills`).

## Compile & Run (Windows PowerShell)

```powershell
cd "D:\JAVA projects\MediCaree\MediCare"

# Compile all Java sources
$files = Get-ChildItem -Path src -Filter *.java -Recurse | ForEach-Object { $_.FullName }
javac -d out -cp "lib\*;src" $files

# Run the integrated MediCare application
java -cp "out;lib\*" application.HospitalApplication
# (Or run root Main launcher: java -cp "out;lib\*" Main)
```

## Run Integration Tests

```powershell
javac -d out-test -cp "out;lib\*" test\IntegrationTests.java
java -cp "out-test;out;lib\*" IntegrationTests
```

## Documentation

- [Member 1 — Patient Management](docs/Member1_Patient_Documentation.md)
- [Member 2 — Doctor & Appointment Management](docs/Member2_Doctor_Appointment_Documentation.md)
- [Member 3 — Billing & Database Management](docs/Member3_Billing_Database_Documentation.md)
- [Member 4 — Main System & Advanced Java](docs/Member4_MainSystem_Documentation.md)
