package utility;

import dao.AppointmentDAO;
import dao.BillingDAO;
import dao.DoctorDAO;
import dao.PatientDAO;
import exception.HospitalException;
import model.Appointment;
import model.Bill;
import model.Doctor;
import model.Patient;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Scanner;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Centralized CSV import and export manager for the integrated MediCare system.
 *
 * <p>Delegates all persistence and validation strictly through the existing
 * module DAOs ({@link PatientDAO}, {@link DoctorDAO}, {@link AppointmentDAO},
 * {@link BillingDAO}), implements RFC-4180 CSV escaping/parsing for quoted commas
 * and embedded quotes, and uses UTF-8 encoding via {@link Files}.</p>
 */
public class CSVManager {

    private static final Logger LOGGER = Logger.getLogger(CSVManager.class.getName());

    private static final List<String> PATIENT_EXPORT_HEADERS = Arrays.asList(
            "patient_id", "full_name", "age", "gender", "blood_group",
            "contact_number", "email", "address", "emergency_contact",
            "medical_history", "registration_date");

    private static final List<String> PATIENT_IMPORT_HEADERS = Arrays.asList(
            "full_name", "age", "gender", "blood_group",
            "contact_number", "email", "address", "emergency_contact", "medical_history");

    private static final List<String> DOCTOR_EXPORT_HEADERS = Arrays.asList(
            "doctor_id", "doctor_name", "specialization", "qualification",
            "experience", "contact_number", "email", "department",
            "consultation_fee", "availability_status");

    private static final List<String> DOCTOR_IMPORT_HEADERS = Arrays.asList(
            "doctor_name", "specialization", "qualification", "experience",
            "contact_number", "email", "department", "consultation_fee");

    private static final List<String> APPOINTMENT_EXPORT_HEADERS = Arrays.asList(
            "appointment_id", "patient_id", "doctor_id", "appointment_date",
            "appointment_time", "appointment_reason", "appointment_status",
            "notes", "booking_date");

    private static final List<String> BILL_EXPORT_HEADERS = Arrays.asList(
            "bill_id", "patient_id", "appointment_id", "total_amount",
            "paid_amount", "balance_amount", "payment_status",
            "payment_method", "bill_date");

    private final PatientDAO patientDAO;
    private final DoctorDAO doctorDAO;
    private final AppointmentDAO appointmentDAO;
    private final BillingDAO billingDAO;

    /**
     * Immutable import outcome summary reporting successes, failures, and row errors.
     */
    public static final class ImportSummary {
        private final int totalRows;
        private final int importedCount;
        private final int failedCount;
        private final List<String> errors;

        public ImportSummary(int totalRows, int importedCount, int failedCount, List<String> errors) {
            this.totalRows = totalRows;
            this.importedCount = importedCount;
            this.failedCount = failedCount;
            this.errors = Collections.unmodifiableList(new ArrayList<>(errors));
        }

        public int getTotalRows() {
            return this.totalRows;
        }

        public int getImportedCount() {
            return this.importedCount;
        }

        public int getFailedCount() {
            return this.failedCount;
        }

        public List<String> getErrors() {
            return this.errors;
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append("Import Summary -> Total Rows: ").append(this.totalRows)
              .append(", Imported: ").append(this.importedCount)
              .append(", Failed/Skipped: ").append(this.failedCount);
            if (!this.errors.isEmpty()) {
                for (String err : this.errors) {
                    sb.append("\n  - ").append(err);
                }
            }
            return sb.toString();
        }
    }

    public CSVManager() {
        this(new PatientDAO(), new DoctorDAO(), new AppointmentDAO(), new BillingDAO());
    }

    public CSVManager(PatientDAO patientDAO, DoctorDAO doctorDAO,
                      AppointmentDAO appointmentDAO, BillingDAO billingDAO) {
        this.patientDAO = patientDAO != null ? patientDAO : new PatientDAO();
        this.doctorDAO = doctorDAO != null ? doctorDAO : new DoctorDAO();
        this.appointmentDAO = appointmentDAO != null ? appointmentDAO : new AppointmentDAO(this.doctorDAO);
        this.billingDAO = billingDAO != null ? billingDAO : new BillingDAO();
    }

    // ==================== CSV EXPORTS ====================

    public int exportPatients(Path outputPath) throws IOException, SQLException {
        List<Patient> patients = this.patientDAO.getAllPatients();
        prepareParentDirectory(outputPath);
        try (BufferedWriter writer = Files.newBufferedWriter(outputPath, StandardCharsets.UTF_8)) {
            writeCsvRow(writer, PATIENT_EXPORT_HEADERS);
            for (Patient p : patients) {
                writeCsvRow(writer, Arrays.asList(
                        String.valueOf(p.getPatientId()),
                        p.getFullName(),
                        String.valueOf(p.getAge()),
                        p.getGender(),
                        p.getBloodGroup(),
                        p.getContactNumber(),
                        p.getEmail(),
                        p.getAddress(),
                        p.getEmergencyContact(),
                        p.getMedicalHistory(),
                        p.getRegistrationDate()
                ));
            }
        }
        return patients.size();
    }

    public int exportDoctors(Path outputPath) throws IOException, SQLException {
        List<Doctor> doctors = this.doctorDAO.getAllDoctors();
        prepareParentDirectory(outputPath);
        try (BufferedWriter writer = Files.newBufferedWriter(outputPath, StandardCharsets.UTF_8)) {
            writeCsvRow(writer, DOCTOR_EXPORT_HEADERS);
            for (Doctor d : doctors) {
                writeCsvRow(writer, Arrays.asList(
                        String.valueOf(d.getDoctorId()),
                        d.getDoctorName(),
                        d.getSpecialization(),
                        d.getQualification(),
                        String.valueOf(d.getExperience()),
                        d.getContactNumber(),
                        d.getEmail(),
                        d.getDepartment(),
                        String.format("%.2f", d.getConsultationFee()),
                        d.getAvailabilityStatus()
                ));
            }
        }
        return doctors.size();
    }

    public int exportAppointments(Path outputPath) throws IOException, SQLException {
        List<Appointment> appointments = this.appointmentDAO.getAllAppointments();
        prepareParentDirectory(outputPath);
        try (BufferedWriter writer = Files.newBufferedWriter(outputPath, StandardCharsets.UTF_8)) {
            writeCsvRow(writer, APPOINTMENT_EXPORT_HEADERS);
            for (Appointment a : appointments) {
                writeCsvRow(writer, Arrays.asList(
                        String.valueOf(a.getAppointmentId()),
                        String.valueOf(a.getPatientId()),
                        String.valueOf(a.getDoctorId()),
                        a.getAppointmentDate() != null ? a.getAppointmentDate().toString() : "",
                        a.getAppointmentTime() != null ? a.getAppointmentTime().toString() : "",
                        a.getAppointmentReason(),
                        a.getAppointmentStatus(),
                        a.getNotes(),
                        a.getBookingDate() != null ? a.getBookingDate().toString() : ""
                ));
            }
        }
        return appointments.size();
    }

    public int exportBills(Path outputPath) throws IOException, SQLException {
        List<Bill> bills = this.billingDAO.getAllBills();
        prepareParentDirectory(outputPath);
        try (BufferedWriter writer = Files.newBufferedWriter(outputPath, StandardCharsets.UTF_8)) {
            writeCsvRow(writer, BILL_EXPORT_HEADERS);
            for (Bill b : bills) {
                writeCsvRow(writer, Arrays.asList(
                        String.valueOf(b.getBillId()),
                        String.valueOf(b.getPatientId()),
                        b.hasAppointment() ? String.valueOf(b.getAppointmentId()) : "",
                        b.getTotalAmount().toPlainString(),
                        b.getPaidAmount().toPlainString(),
                        b.getBalanceAmount().toPlainString(),
                        b.getPaymentStatus(),
                        b.getPaymentMethod() != null ? b.getPaymentMethod() : "",
                        b.getBillDate() != null ? b.getBillDate().toString() : ""
                ));
            }
        }
        return bills.size();
    }

    // ==================== CSV IMPORTS ====================

    /**
     * Imports patient rows from a UTF-8 CSV file through {@link PatientDAO#registerPatient(Patient)},
     * validating headers and skipping invalid/duplicate rows without overwriting existing data.
     *
     * @param inputPath source CSV path
     * @return {@link ImportSummary}
     * @throws IOException if file cannot be opened or header is invalid
     */
    public ImportSummary importPatients(Path inputPath) throws IOException {
        validateReadableFile(inputPath);

        int totalRows = 0;
        int imported = 0;
        int failed = 0;
        List<String> errors = new ArrayList<>();

        try (BufferedReader reader = Files.newBufferedReader(inputPath, StandardCharsets.UTF_8)) {
            String headerLine = reader.readLine();
            if (headerLine == null || headerLine.trim().isEmpty()) {
                throw new HospitalException("CSV file is empty or missing headers.");
            }
            List<String> headers = parseCsvLine(stripUtf8Bom(headerLine));
            validateHeaders(headers, PATIENT_IMPORT_HEADERS);

            String line;
            int lineNumber = 1;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.trim().isEmpty()) {
                    continue;
                }
                totalRows++;
                try {
                    List<String> cols = parseCsvLine(line);
                    if (cols.size() != PATIENT_IMPORT_HEADERS.size()) {
                        throw new HospitalException(
                                "Expected " + PATIENT_IMPORT_HEADERS.size() + " columns, found " + cols.size());
                    }
                    int age = Integer.parseInt(cols.get(1).trim());
                    Patient patient = new Patient(
                            cols.get(0),
                            age,
                            cols.get(2),
                            cols.get(3),
                            cols.get(4),
                            cols.get(5),
                            cols.get(6),
                            cols.get(7),
                            cols.get(8)
                    );
                    this.patientDAO.registerPatient(patient);
                    imported++;
                } catch (NumberFormatException ex) {
                    failed++;
                    errors.add("Line " + lineNumber + ": Invalid numeric age value.");
                } catch (SQLException | RuntimeException ex) {
                    failed++;
                    errors.add("Line " + lineNumber + ": " + ex.getMessage());
                }
            }
        }
        return new ImportSummary(totalRows, imported, failed, errors);
    }

    /**
     * Imports doctor rows from a UTF-8 CSV file through {@link DoctorDAO#registerDoctor(Doctor)}.
     *
     * @param inputPath source CSV path
     * @return {@link ImportSummary}
     * @throws IOException if file cannot be opened or header is invalid
     */
    public ImportSummary importDoctors(Path inputPath) throws IOException {
        validateReadableFile(inputPath);

        int totalRows = 0;
        int imported = 0;
        int failed = 0;
        List<String> errors = new ArrayList<>();

        try (BufferedReader reader = Files.newBufferedReader(inputPath, StandardCharsets.UTF_8)) {
            String headerLine = reader.readLine();
            if (headerLine == null || headerLine.trim().isEmpty()) {
                throw new HospitalException("CSV file is empty or missing headers.");
            }
            List<String> headers = parseCsvLine(stripUtf8Bom(headerLine));
            validateHeaders(headers, DOCTOR_IMPORT_HEADERS);

            String line;
            int lineNumber = 1;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.trim().isEmpty()) {
                    continue;
                }
                totalRows++;
                try {
                    List<String> cols = parseCsvLine(line);
                    if (cols.size() != DOCTOR_IMPORT_HEADERS.size()) {
                        throw new HospitalException(
                                "Expected " + DOCTOR_IMPORT_HEADERS.size() + " columns, found " + cols.size());
                    }
                    int experience = Integer.parseInt(cols.get(3).trim());
                    double fee = Double.parseDouble(cols.get(7).trim());
                    Doctor doctor = new Doctor(
                            cols.get(0),
                            cols.get(1),
                            cols.get(2),
                            experience,
                            cols.get(4),
                            cols.get(5),
                            cols.get(6),
                            fee
                    );
                    this.doctorDAO.registerDoctor(doctor);
                    imported++;
                } catch (NumberFormatException ex) {
                    failed++;
                    errors.add("Line " + lineNumber + ": Invalid numeric experience or consultation fee.");
                } catch (SQLException | RuntimeException ex) {
                    failed++;
                    errors.add("Line " + lineNumber + ": " + ex.getMessage());
                }
            }
        }
        return new ImportSummary(totalRows, imported, failed, errors);
    }

    // ==================== RFC-4180 CSV PARSING & ESCAPING ====================

    /**
     * Parses a single CSV line handling quoted fields, embedded commas, and escaped double quotes.
     *
     * @param line raw CSV line
     * @return list of parsed field values
     */
    public static List<String> parseCsvLine(String line) {
        if (line == null) {
            return Collections.emptyList();
        }
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    current.append(ch);
                }
            } else {
                if (ch == '"') {
                    if (current.length() > 0) {
                        throw new HospitalException("Malformed CSV: unexpected quote inside unquoted field.");
                    }
                    inQuotes = true;
                } else if (ch == ',') {
                    fields.add(current.toString());
                    current.setLength(0);
                } else {
                    current.append(ch);
                }
            }
        }
        if (inQuotes) {
            throw new HospitalException("Malformed CSV: unclosed quotation mark.");
        }
        fields.add(current.toString());
        return fields;
    }

    public static String escapeCsvField(String value) {
        if (value == null) {
            return "";
        }
        boolean needsQuotes = value.contains(",") || value.contains("\"")
                || value.contains("\n") || value.contains("\r");
        if (!needsQuotes) {
            return value;
        }
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private static void writeCsvRow(BufferedWriter writer, List<String> columns) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(escapeCsvField(columns.get(i)));
        }
        writer.write(sb.toString());
        writer.newLine();
    }

    private static void validateHeaders(List<String> actual, List<String> expected) {
        if (actual.size() != expected.size()) {
            throw new HospitalException("Invalid CSV header count. Expected headers: " + expected);
        }
        for (int i = 0; i < expected.size(); i++) {
            if (!expected.get(i).equalsIgnoreCase(actual.get(i).trim())) {
                throw new HospitalException(
                        "Invalid CSV header at column " + (i + 1) + ": expected '"
                        + expected.get(i) + "' but found '" + actual.get(i) + "'.");
            }
        }
    }

    private static void validateReadableFile(Path path) throws IOException {
        if (path == null) {
            throw new HospitalException("File path cannot be null.");
        }
        if (!Files.exists(path)) {
            throw new IOException("CSV file does not exist: " + path.toAbsolutePath());
        }
        if (Files.isDirectory(path)) {
            throw new IOException("Path points to a directory rather than a CSV file: " + path.toAbsolutePath());
        }
        if (!Files.isReadable(path)) {
            throw new AccessDeniedException("CSV file is not readable: " + path.toAbsolutePath());
        }
    }

    private static void prepareParentDirectory(Path outputPath) throws IOException {
        if (outputPath == null) {
            throw new HospitalException("Output file path cannot be null.");
        }
        if (Files.exists(outputPath) && Files.isDirectory(outputPath)) {
            throw new IOException("Output path is a directory: " + outputPath.toAbsolutePath());
        }
        Path parent = outputPath.toAbsolutePath().getParent();
        if (parent != null && !Files.exists(parent)) {
            Files.createDirectories(parent);
        }
    }

    private static String stripUtf8Bom(String line) {
        if (line != null && !line.isEmpty() && line.charAt(0) == '\uFEFF') {
            return line.substring(1);
        }
        return line;
    }

    // ==================== CONSOLE MENU ====================

    /**
     * Interactive CSV Import/Export menu invoked from {@code HospitalApplication}.
     *
     * @param scanner shared console scanner
     */
    public void showCsvMenu(Scanner scanner) {
        Scanner active = scanner != null ? scanner : new Scanner(System.in);
        while (true) {
            System.out.println("\n========== IMPORT / EXPORT DATA (CSV) ==========");
            System.out.println("1. Export Patients to CSV");
            System.out.println("2. Export Doctors to CSV");
            System.out.println("3. Export Appointments to CSV");
            System.out.println("4. Export Bills to CSV");
            System.out.println("5. Import Patients from CSV");
            System.out.println("6. Import Doctors from CSV");
            System.out.println("7. Return to Main Menu");
            System.out.print("Enter your choice (1-7): ");

            if (!active.hasNextLine()) {
                return;
            }
            String raw = active.nextLine().trim();
            int choice;
            try {
                choice = Integer.parseInt(raw);
            } catch (NumberFormatException ex) {
                System.out.println("Invalid numeric input. Please choose 1-7.");
                continue;
            }
            if (choice == 7) {
                return;
            }
            if (choice < 1 || choice > 7) {
                System.out.println("Invalid choice. Please select 1-7.");
                continue;
            }

            try {
                switch (choice) {
                    case 1: {
                        Path p = promptPath(active, "exports/patients_export.csv");
                        int count = exportPatients(p);
                        System.out.println("Exported " + count + " patient(s) to " + p.toAbsolutePath());
                        break;
                    }
                    case 2: {
                        Path p = promptPath(active, "exports/doctors_export.csv");
                        int count = exportDoctors(p);
                        System.out.println("Exported " + count + " doctor(s) to " + p.toAbsolutePath());
                        break;
                    }
                    case 3: {
                        Path p = promptPath(active, "exports/appointments_export.csv");
                        int count = exportAppointments(p);
                        System.out.println("Exported " + count + " appointment(s) to " + p.toAbsolutePath());
                        break;
                    }
                    case 4: {
                        Path p = promptPath(active, "exports/bills_export.csv");
                        int count = exportBills(p);
                        System.out.println("Exported " + count + " bill(s) to " + p.toAbsolutePath());
                        break;
                    }
                    case 5: {
                        Path p = promptPath(active, "imports/patients_import.csv");
                        System.out.println(importPatients(p));
                        break;
                    }
                    case 6: {
                        Path p = promptPath(active, "imports/doctors_import.csv");
                        System.out.println(importDoctors(p));
                        break;
                    }
                    default:
                        break;
                }
            } catch (InvalidPathException ex) {
                System.out.println("Invalid file path: " + ex.getMessage());
            } catch (IOException ex) {
                LOGGER.log(Level.WARNING, "CSV I/O error", ex);
                System.out.println("File operation error: " + ex.getMessage());
            } catch (SQLException ex) {
                LOGGER.log(Level.WARNING, "Database error during CSV operation", ex);
                System.out.println("Database error: " + ex.getMessage());
            } catch (HospitalException | IllegalArgumentException ex) {
                System.out.println("Validation Error: " + ex.getMessage());
            }
        }
    }

    private static Path promptPath(Scanner scanner, String defaultPath) {
        System.out.print("Enter CSV file path (Enter for " + defaultPath + "): ");
        String input = scanner.hasNextLine() ? scanner.nextLine().trim() : "";
        return Paths.get(input.isEmpty() ? defaultPath : input);
    }
}
