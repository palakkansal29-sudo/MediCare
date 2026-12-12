import application.HospitalApplication;
import dao.AppointmentDAO;
import dao.BillingDAO;
import dao.DoctorDAO;
import dao.PatientDAO;
import database.DBConnection;
import database.DatabaseInitializer;
import exception.HospitalException;
import model.Appointment;
import model.Bill;
import model.Doctor;
import model.Patient;
import queue.AppointmentProcessor;
import queue.AppointmentQueue;
import utility.CSVManager;
import utility.ReportGenerator;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Scanner;

/**
 * End-to-end integration test suite verifying Member 1, Member 2, Member 3,
 * and Member 4 components together against live MySQL.
 */
public class IntegrationTests {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        System.out.println("=== MEDICARE 4-MODULE INTEGRATION TEST SUITE ===");
        cleanDatabase();

        // TEST 1: APPLICATION STARTUP
        HospitalApplication startupApp = new HospitalApplication(new Scanner("8\n"));
        boolean initOk = startupApp.initializeSystem();
        List<String> schemaIssues = DatabaseInitializer.verifySchema();
        boolean dbConnected = DBConnection.testConnection();
        startupApp.runApplicationLoop();
        startupApp.shutdown();
        record("TEST-01", "Application startup, DB init & main menu exit",
                "initOk=true, dbConnected=true, schemaIssues=0, workerStopped=true",
                "initOk=" + initOk + ", dbConnected=" + dbConnected + ", issues=" + schemaIssues.size()
                + ", workerAlive=" + startupApp.getAppointmentProcessor().isAlive(),
                initOk && dbConnected && schemaIssues.isEmpty() && !startupApp.getAppointmentProcessor().isAlive());

        PatientDAO patientDAO = new PatientDAO();
        DoctorDAO doctorDAO = new DoctorDAO();
        AppointmentDAO appointmentDAO = new AppointmentDAO(doctorDAO);
        BillingDAO billingDAO = new BillingDAO();

        // TEST 2: PATIENT MANAGEMENT (Member 1)
        Patient p1 = patientDAO.registerPatient(new Patient(
                "Kabir Malhotra", 31, "Male", "A+", "9810011223",
                "kabir@medicare.local", "14 Nehru Place, Delhi", "9810099887", "Mild Allergy"));
        Patient p1Loaded = patientDAO.getPatientById(p1.getPatientId());
        record("TEST-02", "Patient registration, retrieval & MySQL persistence",
                "p1 saved and retrieved by ID",
                "id=" + p1.getPatientId() + ", loaded=" + (p1Loaded != null ? p1Loaded.getFullName() : "null"),
                p1.getPatientId() > 0 && p1Loaded != null && "Kabir Malhotra".equals(p1Loaded.getFullName()));

        // TEST 3: DOCTOR MANAGEMENT (Member 2)
        Doctor d1 = doctorDAO.registerDoctor(new Doctor(
                "Dr. Sunita Rao", "Cardiologist", "DM Cardiology", 15,
                "9820011223", "sunita.rao@medicare.local", "Cardiology", 1000.0));
        LocalDate apptDate = LocalDate.now().plusDays(2);
        DoctorDAO.AvailabilitySlot slot = doctorDAO.addAvailability(
                d1.getDoctorId(), apptDate, LocalTime.of(9, 0), LocalTime.of(13, 0), true);
        Doctor d1Loaded = doctorDAO.getDoctorById(d1.getDoctorId());
        record("TEST-03", "Doctor registration, availability schedule & retrieval",
                "doctorId>0, slotId>0, available at 10:00",
                "docId=" + d1.getDoctorId() + ", slotId=" + slot.getAvailabilityId()
                + ", avail=" + doctorDAO.isDoctorAvailable(d1.getDoctorId(), apptDate, LocalTime.of(10, 0)),
                d1Loaded != null && slot.getAvailabilityId() > 0
                && doctorDAO.isDoctorAvailable(d1.getDoctorId(), apptDate, LocalTime.of(10, 0)));

        // TEST 4: APPOINTMENT BOOKING (Member 2)
        Appointment a1 = appointmentDAO.bookAppointment(
                p1.getPatientId(), d1.getDoctorId(), apptDate, LocalTime.of(10, 0), "Annual Heart Check", "");
        Appointment a2 = appointmentDAO.bookAppointment(
                p1.getPatientId(), d1.getDoctorId(), apptDate, LocalTime.of(11, 0), "ECG Follow-up", "");
        Appointment a1Loaded = appointmentDAO.getAppointmentById(a1.getAppointmentId());
        record("TEST-04", "Appointment booking & MySQL persistence",
                "a1 and a2 saved with SCHEDULED status",
                "a1Id=" + a1.getAppointmentId() + ", status=" + (a1Loaded != null ? a1Loaded.getAppointmentStatus() : "null"),
                a1Loaded != null && Appointment.STATUS_SCHEDULED.equals(a1Loaded.getAppointmentStatus()));

        // TEST 5: APPOINTMENT QUEUE (FIFO + Processor wakeup + status preservation)
        AppointmentQueue queue = new AppointmentQueue();
        queue.addAppointment(a1);
        queue.addAppointment(a2);
        List<Appointment> pendingSnapshot = queue.getPendingAppointments();
        boolean fifoOrder = pendingSnapshot.size() == 2
                && pendingSnapshot.get(0).getAppointmentId() == a1.getAppointmentId()
                && pendingSnapshot.get(1).getAppointmentId() == a2.getAppointmentId();

        AppointmentProcessor processor = new AppointmentProcessor(queue, appointmentDAO, patientDAO, doctorDAO);
        processor.start();
        waitUntilProcessedCount(processor, 2, 3000L);
        Appointment a1AfterQueue = appointmentDAO.getAppointmentById(a1.getAppointmentId());
        boolean statusPreserved = Appointment.STATUS_SCHEDULED.equals(a1AfterQueue.getAppointmentStatus())
                && a1AfterQueue.getNotes().contains("[Queue-Processed]");
        record("TEST-05", "AppointmentQueue FIFO order & processor verification",
                "FIFO verified, 2 processed, SCHEDULED status preserved",
                "fifo=" + fifoOrder + ", processed=" + processor.getProcessedCount()
                + ", status=" + a1AfterQueue.getAppointmentStatus(),
                fifoOrder && processor.getProcessedCount() == 2 && statusPreserved);

        // TEST 6: MULTITHREADING (wait when empty, notify on arrival, concurrent enqueue, interrupt & graceful shutdown)
        boolean emptyWaitConfirmed = queue.isEmpty() && processor.isAlive();
        Appointment a3 = appointmentDAO.bookAppointment(
                p1.getPatientId(), d1.getDoctorId(), apptDate, LocalTime.of(12, 0), "Stress Test", "");
        queue.addAppointment(a3); // notifies waiting processor
        waitUntilProcessedCount(processor, 3, 3000L);

        // Also verify InterruptedException handling on a dedicated waiting consumer thread
        AppointmentQueue interruptQueue = new AppointmentQueue();
        final boolean[] interruptedCaught = {false};
        Thread waiter = new Thread(() -> {
            try {
                interruptQueue.removeAppointment();
            } catch (InterruptedException ex) {
                interruptedCaught[0] = true;
                Thread.currentThread().interrupt();
            }
        });
        waiter.start();
        Thread.sleep(100L);
        waiter.interrupt();
        waiter.join(1500L);

        processor.awaitShutdown(3000L);
        record("TEST-06", "Multithreading wait/notify, interrupt & graceful shutdown",
                "woke on notify, interruptedCaught=true, thread terminated cleanly",
                "emptyWait=" + emptyWaitConfirmed + ", processed=" + processor.getProcessedCount()
                + ", interrupted=" + interruptedCaught[0] + ", aliveAfterShutdown=" + processor.isAlive(),
                emptyWaitConfirmed && processor.getProcessedCount() == 3 && interruptedCaught[0] && !processor.isAlive());

        // TEST 7: BILLING (Member 3)
        Bill bill = billingDAO.generateBill(
                p1.getPatientId(), a1.getAppointmentId(), null,
                new BigDecimal("250.00"), new BigDecimal("50.00"), new BigDecimal("10.00"));
        Bill partial = billingDAO.recordPayment(bill.getBillId(), new BigDecimal("500.00"), "CARD");
        Bill paid = billingDAO.recordPayment(bill.getBillId(), partial.getBalanceAmount(), "UPI");
        record("TEST-07", "Billing generation & payment workflow for appointment",
                "total=1320.00, partial->PARTIALLY_PAID, final->PAID",
                "total=" + bill.getTotalAmount() + ", partialStatus=" + partial.getPaymentStatus()
                + ", finalStatus=" + paid.getPaymentStatus(),
                bill.getTotalAmount().compareTo(new BigDecimal("1320.00")) == 0
                && Bill.STATUS_PARTIALLY_PAID.equals(partial.getPaymentStatus())
                && Bill.STATUS_PAID.equals(paid.getPaymentStatus()));

        // TEST 8: CSV IMPORT & EXPORT
        CSVManager csv = new CSVManager(patientDAO, doctorDAO, appointmentDAO, billingDAO);
        Path tempDir = Files.createTempDirectory("medicare_csv_test");
        Path pExport = tempDir.resolve("patients.csv");
        Path dExport = tempDir.resolve("doctors.csv");
        Path aExport = tempDir.resolve("appointments.csv");
        Path bExport = tempDir.resolve("bills.csv");
        int pExp = csv.exportPatients(pExport);
        int dExp = csv.exportDoctors(dExport);
        int aExp = csv.exportAppointments(aExport);
        int bExp = csv.exportBills(bExport);

        Path importCsv = tempDir.resolve("patients_import.csv");
        String csvContent = "full_name,age,gender,blood_group,contact_number,email,address,emergency_contact,medical_history\n"
                + "Neha Kapoor,28,Female,B+,9830011223,neha@medicare.local,\"22 Park Lane, Apt 4, Mumbai\",9830099887,None\n"
                + "Invalid Age User,abc,Male,O+,9830011224,bad@medicare.local,Delhi,9830099888,None\n"
                + "Duplicate Contact,30,Male,A+,9810011223,dup@medicare.local,\"10 MG Road, Delhi\",9830099889,None\n";
        Files.writeString(importCsv, csvContent, StandardCharsets.UTF_8);
        CSVManager.ImportSummary importSummary = csv.importPatients(importCsv);

        record("TEST-08", "CSV export (all 4 modules) & quoted/malformed CSV import",
                "exported>=1 each, imported=1, failed=2",
                "exp=(" + pExp + "," + dExp + "," + aExp + "," + bExp + "), imported="
                + importSummary.getImportedCount() + ", failed=" + importSummary.getFailedCount()
                + ", errors=" + importSummary.getErrors(),
                pExp >= 1 && dExp >= 1 && aExp >= 2 && bExp >= 1
                && importSummary.getImportedCount() == 1 && importSummary.getFailedCount() == 2);

        // TEST 9: STREAM-BASED REPORTS
        ReportGenerator reports = new ReportGenerator(patientDAO, doctorDAO, appointmentDAO, billingDAO);
        Map<Integer, Long> docCounts = reports.getDoctorWiseAppointmentCounts();
        Map<String, Long> statusCounts = reports.getAppointmentCountsByStatus();
        ByteArrayOutputStream reportCapture = new ByteArrayOutputStream();
        PrintStream oldOut = System.out;
        try {
            System.setOut(new PrintStream(reportCapture, true, StandardCharsets.UTF_8));
            reports.displayPatientReport();
            reports.displayDoctorReport();
            reports.displayAppointmentReport();
            reports.displayBillingReport();
            reports.displayDateRangeReport(LocalDate.now(), LocalDate.now().plusDays(5));
        } finally {
            System.setOut(oldOut);
        }
        String reportText = reportCapture.toString(StandardCharsets.UTF_8);
        record("TEST-09", "Stream-based hospital reports & billing aggregation",
                "docCounts=3, status SCHEDULED=3, report sections rendered",
                "docAppts=" + docCounts.get(d1.getDoctorId()) + ", scheduled=" + statusCounts.get("SCHEDULED")
                + ", revenueInOutput=" + reportText.contains("1320.00"),
                Long.valueOf(3L).equals(docCounts.get(d1.getDoctorId()))
                && Long.valueOf(3L).equals(statusCounts.get("SCHEDULED"))
                && reportText.contains("1320.00"));

        // TEST 10: COMPLETE SYSTEM INTEGRATION (HospitalApplication interactive navigation)
        String navInput = "xyz\n99\n5\n6\n7\n6\n1\n" + tempDir.resolve("nav_patients.csv") + "\n7\n7\n3\n8\n";
        HospitalApplication fullApp = new HospitalApplication(new Scanner(navInput));
        boolean fullInit = fullApp.initializeSystem();
        fullApp.runApplicationLoop();
        fullApp.shutdown();
        boolean navExportOk = Files.exists(tempDir.resolve("nav_patients.csv"));
        record("TEST-10", "Complete interactive HospitalApplication workflow & safe exit",
                "Full startup, Reports, CSV export, Queue Status & clean Exit",
                "fullInit=" + fullInit + ", navExportOk=" + navExportOk
                + ", workerAlive=" + fullApp.getAppointmentProcessor().isAlive(),
                fullInit && navExportOk && !fullApp.getAppointmentProcessor().isAlive());

        // TEST 11: ERROR HANDLING BOUNDARIES
        boolean missingFileCaught = false;
        try {
            csv.importPatients(Paths.get("nonexistent_dir_xyz", "missing.csv"));
        } catch (Exception ex) {
            missingFileCaught = true;
        }

        boolean malformedQuoteCaught = false;
        try {
            CSVManager.parseCsvLine("\"unclosed quote,field2");
        } catch (HospitalException ex) {
            malformedQuoteCaught = true;
        }

        boolean brokenDbCaught = false;
        try {
            new DoctorDAO("jdbc:mysql://localhost:3399/hospital_management?connectTimeout=1500", "root", "dbms")
                    .getAllDoctors();
        } catch (SQLException ex) {
            brokenDbCaught = true;
        }

        boolean invalidApptIdCaught = false;
        try {
            appointmentDAO.getAppointmentById(-5);
        } catch (HospitalException ex) {
            invalidApptIdCaught = true;
        }

        boolean nullQueueRejected = false;
        try {
            new AppointmentQueue().addAppointment(null);
        } catch (IllegalArgumentException ex) {
            nullQueueRejected = true;
        }

        record("TEST-11", "Error handling (missing CSV, malformed CSV, DB down, invalid ID, null queue)",
                "All 5 error boundaries caught gracefully",
                "missingCsv=" + missingFileCaught + ", badQuote=" + malformedQuoteCaught
                + ", dbDown=" + brokenDbCaught + ", badId=" + invalidApptIdCaught
                + ", nullQueue=" + nullQueueRejected,
                missingFileCaught && malformedQuoteCaught && brokenDbCaught
                && invalidApptIdCaught && nullQueueRejected);

        // Cleanup temporary files and DB rows
        deleteDirectoryQuietly(tempDir);
        cleanDatabase();
        System.out.println("INTEGRATION_SUMMARY: PASSED=" + passed + ", FAILED=" + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void waitUntilProcessedCount(AppointmentProcessor processor, int expected, long maxWaitMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + maxWaitMs;
        while (processor.getProcessedCount() < expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(50L);
        }
    }

    private static void record(String id, String name, String expected, String actual, boolean pass) {
        if (pass) {
            passed++;
        } else {
            failed++;
        }
        System.out.printf("%s | %-5s | %s | Expected: %s | Actual: %s%n",
                id, pass ? "PASS" : "FAIL", name, expected, actual);
    }

    private static void cleanDatabase() throws SQLException {
        try (Connection conn = DBConnection.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("DELETE FROM bills");
            stmt.executeUpdate("DELETE FROM appointments");
            stmt.executeUpdate("DELETE FROM doctor_availability");
            stmt.executeUpdate("DELETE FROM doctors");
            stmt.executeUpdate("DELETE FROM patients");
        }
    }

    private static void deleteDirectoryQuietly(Path dir) {
        try {
            if (Files.exists(dir)) {
                Files.walk(dir)
                        .sorted((a, b) -> b.compareTo(a))
                        .forEach(p -> {
                            try {
                                Files.deleteIfExists(p);
                            } catch (Exception ignored) {
                            }
                        });
            }
        } catch (Exception ignored) {
        }
    }
}
