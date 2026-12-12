package application;

import dao.AppointmentDAO;
import dao.BillingDAO;
import dao.DoctorDAO;
import dao.PatientDAO;
import database.DBConnection;
import database.DatabaseInitializer;
import exception.HospitalException;
import model.Appointment;
import queue.AppointmentProcessor;
import queue.AppointmentQueue;
import utility.CSVManager;
import utility.ReportGenerator;

import java.io.IOException;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTimeoutException;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Scanner;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Main application entry point for the integrated MediCare Hospital Management System.
 *
 * <p>Coordinates startup database initialization, shared DAO lifecycle, module navigation
 * across all four team members (Patient, Doctor/Appointment, Billing/Database, and
 * Main System/Advanced Java), and graceful shutdown.</p>
 */
public class HospitalApplication {

    private static final Logger LOGGER = Logger.getLogger(HospitalApplication.class.getName());

    private final PatientDAO patientDAO;
    private final DoctorDAO doctorDAO;
    private final AppointmentDAO appointmentDAO;
    private final BillingDAO billingDAO;
    private final AppointmentQueue appointmentQueue;
    private final AppointmentProcessor appointmentProcessor;
    private final CSVManager csvManager;
    private final ReportGenerator reportGenerator;
    private final Scanner scanner;
    private final AtomicBoolean shutdownDone = new AtomicBoolean(false);
    private volatile boolean databaseReady;

    /**
     * Constructs the application using a shared {@link Scanner} and module DAOs.
     *
     * @param scanner console input scanner
     */
    public HospitalApplication(Scanner scanner) {
        this.scanner = scanner != null ? scanner : new Scanner(System.in);
        this.patientDAO = new PatientDAO();
        this.doctorDAO = new DoctorDAO();
        this.appointmentDAO = new AppointmentDAO(this.doctorDAO);
        this.billingDAO = new BillingDAO();
        this.appointmentQueue = new AppointmentQueue();
        this.appointmentProcessor = new AppointmentProcessor(
                this.appointmentQueue, this.appointmentDAO, this.patientDAO, this.doctorDAO);
        this.csvManager = new CSVManager(
                this.patientDAO, this.doctorDAO, this.appointmentDAO, this.billingDAO);
        this.reportGenerator = new ReportGenerator(
                this.patientDAO, this.doctorDAO, this.appointmentDAO, this.billingDAO);
        this.databaseReady = false;
    }

    /**
     * Main entry point for the MediCare console application.
     *
     * @param args optional command-line arguments
     */
    public static void main(String[] args) {
        Scanner consoleScanner = new Scanner(System.in);
        HospitalApplication app = new HospitalApplication(consoleScanner);
        Runtime.getRuntime().addShutdownHook(new Thread(app::shutdownResources, "MediCare-ShutdownHook"));

        try {
            app.initializeSystem();
            app.runApplicationLoop();
        } catch (Exception ex) {
            LOGGER.log(Level.SEVERE, "Fatal error in HospitalApplication", ex);
            System.out.println("Unexpected system error: " + ex.getMessage());
        } finally {
            app.shutdown();
            consoleScanner.close();
        }
    }

    /**
     * Verifies MySQL connectivity and initializes the shared {@code hospital_management} schema.
     *
     * @return {@code true} if database initialization succeeded
     */
    public boolean initializeSystem() {
        System.out.println("========================================");
        System.out.println("  MEDICARE HOSPITAL MANAGEMENT SYSTEM   ");
        System.out.println("========================================");
        System.out.println("Initializing database connectivity and schema...");

        try {
            this.databaseReady = DatabaseInitializer.initializeDatabase() && DBConnection.testConnection();
            if (this.databaseReady) {
                System.out.println("Database connected and verified (" + DBConnection.getMaskedConnectionInfo() + ").");
            }
        } catch (SQLException ex) {
            this.databaseReady = false;
            LOGGER.log(Level.WARNING, "Database initialization failed on startup", ex);
            System.out.println("Warning: Database initialization failed (" + ex.getMessage() + ").");
            System.out.println("Verify MySQL Server is running and DB credentials are configured before using DB modules.");
        }
        startBackgroundWorkers();
        return this.databaseReady;
    }

    /**
     * Starts the background {@link AppointmentProcessor} thread if not already active.
     */
    public void startBackgroundWorkers() {
        this.appointmentProcessor.start();
        seedExistingAppointmentIds();
    }

    private void seedExistingAppointmentIds() {
        if (!this.databaseReady) {
            return;
        }
        try {
            for (Appointment existing : this.appointmentDAO.getAllAppointments()) {
                this.appointmentProcessor.recordEnqueuedId(existing.getAppointmentId());
            }
        } catch (SQLException ex) {
            LOGGER.log(Level.FINE, "Could not seed existing appointment IDs", ex);
        }
    }

    /**
     * Core application lifecycle loop with full 8-option navigation across all four
     * MediCare modules and advanced Java subsystems.
     */
    public void runApplicationLoop() {
        boolean running = true;
        while (running) {
            displayMainMenu();
            Integer choice = readMenuChoice(1, 8);
            if (choice == null) {
                System.out.println("\nInput stream closed. Shutting down safely...");
                break;
            }

            try {
                if (choice >= 1 && choice <= 6 && !this.databaseReady) {
                    System.out.println("Database is not yet connected. Retrying initialization...");
                    if (!initializeSystem()) {
                        System.out.println("Database still unavailable. Returning to main menu.");
                        continue;
                    }
                }
                switch (choice) {
                    case 1:
                        openPatientManagement();
                        break;
                    case 2:
                        openDoctorManagement();
                        break;
                    case 3:
                        openAppointmentManagement();
                        break;
                    case 4:
                        openBillingManagement();
                        break;
                    case 5:
                        openHospitalReports();
                        break;
                    case 6:
                        openImportExportMenu();
                        break;
                    case 7:
                        openProcessingStatusMenu();
                        break;
                    case 8:
                        running = false;
                        break;
                    default:
                        System.out.println("Invalid choice. Please enter a number between 1 and 8.");
                }
            } catch (Exception ex) {
                handleApplicationException(choice, ex);
            }
        }
    }

    protected void openPatientManagement() {
        PatientDAO.showPatientMenu(this.scanner);
    }

    protected void openDoctorManagement() {
        DoctorDAO.showDoctorMenu(this.scanner);
    }

    protected void openAppointmentManagement() {
        AppointmentDAO.showAppointmentMenu(this.scanner);
        enqueueNewlyBookedAppointments();
    }

    private void enqueueNewlyBookedAppointments() {
        try {
            List<Appointment> all = this.appointmentDAO.getAllAppointments();
            int queued = 0;
            for (Appointment appt : all) {
                if (appt.isActiveSlot() && !this.appointmentProcessor.hasSeenAppointmentId(appt.getAppointmentId())) {
                    this.appointmentProcessor.recordEnqueuedId(appt.getAppointmentId());
                    this.appointmentQueue.addAppointment(appt);
                    queued++;
                }
            }
            if (queued > 0) {
                System.out.println("[Queue] Submitted " + queued + " newly booked appointment(s) for background processing.");
            }
        } catch (SQLException ex) {
            LOGGER.log(Level.WARNING, "Failed to sync newly booked appointments to queue", ex);
        }
    }

    protected void openBillingManagement() {
        BillingDAO.showBillingMenu(this.scanner);
    }

    protected void openHospitalReports() {
        this.reportGenerator.showReportsMenu(this.scanner);
    }

    protected void openImportExportMenu() {
        this.csvManager.showCsvMenu(this.scanner);
    }

    protected void openProcessingStatusMenu() {
        while (true) {
            System.out.println("\n========== APPOINTMENT PROCESSING STATUS ==========");
            System.out.println("Processor Thread Active : " + this.appointmentProcessor.isAlive());
            System.out.println("Pending in Queue        : " + this.appointmentQueue.getQueueSize());

            Appointment active = this.appointmentProcessor.getCurrentlyProcessing();
            System.out.println("Currently Processing    : " + (active != null
                    ? "Appointment #" + active.getAppointmentId() + " (Patient #" + active.getPatientId() + ")"
                    : "None (Idle / Waiting)"));

            List<Appointment> pending = this.appointmentQueue.getPendingAppointments();
            if (!pending.isEmpty()) {
                System.out.println("\n--- Pending Queue ---");
                for (Appointment a : pending) {
                    System.out.println("  " + a);
                }
            }

            List<String> processed = this.appointmentProcessor.getProcessedRecords();
            System.out.println("\nSuccessfully Processed (" + processed.size() + "):");
            if (processed.isEmpty()) {
                System.out.println("  None yet.");
            } else {
                for (String item : processed) {
                    System.out.println("  [OK] " + item);
                }
            }

            List<String> failed = this.appointmentProcessor.getFailedRecords();
            System.out.println("\nFailed Processing Operations (" + failed.size() + "):");
            if (failed.isEmpty()) {
                System.out.println("  None.");
            } else {
                for (String err : failed) {
                    System.out.println("  [ERR] " + err);
                }
            }

            System.out.println("\n1. Enqueue Appointment by ID for Processing");
            System.out.println("2. Refresh Status");
            System.out.println("3. Return to Main Menu");
            System.out.print("Enter choice: ");
            Integer sub = readMenuChoice(1, 3);
            if (sub == null || sub == 3) {
                return;
            }
            if (sub == 1) {
                System.out.print("Enter Appointment ID to enqueue: ");
                Integer id = readMenuChoice(1, Integer.MAX_VALUE);
                if (id == null) {
                    return;
                }
                try {
                    Appointment appt = this.appointmentDAO.getAppointmentById(id);
                    if (appt == null) {
                        System.out.println("Appointment #" + id + " does not exist.");
                    } else {
                        this.appointmentQueue.addAppointment(appt);
                        System.out.println("Appointment #" + id + " added to FIFO queue and processor notified.");
                        try {
                            Thread.sleep(150);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                        }
                    }
                } catch (SQLException ex) {
                    System.out.println("Database error while loading appointment #" + id + ": " + ex.getMessage());
                }
            }
        }
    }

    private void displayMainMenu() {
        displayBanner();
        System.out.println("1. Patient Management");
        System.out.println("2. Doctor Management");
        System.out.println("3. Appointment Management");
        System.out.println("4. Billing Management");
        System.out.println("5. Hospital Reports");
        System.out.println("6. Import / Export Data");
        System.out.println("7. Appointment Processing Status");
        System.out.println("8. Exit");
        System.out.print("\nEnter your choice: ");
    }

    protected Integer readMenuChoice(int min, int max) {
        while (true) {
            if (!this.scanner.hasNextLine()) {
                return null;
            }
            String raw = this.scanner.nextLine().trim();
            if (raw.isEmpty()) {
                System.out.print("Input cannot be blank. Enter choice (" + min + "-" + max + "): ");
                continue;
            }
            try {
                int parsed = Integer.parseInt(raw);
                if (parsed < min || parsed > max) {
                    System.out.print("Choice out of range. Enter choice (" + min + "-" + max + "): ");
                    continue;
                }
                return parsed;
            } catch (NumberFormatException ex) {
                System.out.print("Invalid numeric input '" + raw + "'. Enter choice (" + min + "-" + max + "): ");
            }
        }
    }

    public boolean isDatabaseReady() {
        return this.databaseReady;
    }

    public PatientDAO getPatientDAO() {
        return this.patientDAO;
    }

    public DoctorDAO getDoctorDAO() {
        return this.doctorDAO;
    }

    public AppointmentDAO getAppointmentDAO() {
        return this.appointmentDAO;
    }

    public BillingDAO getBillingDAO() {
        return this.billingDAO;
    }

    public AppointmentQueue getAppointmentQueue() {
        return this.appointmentQueue;
    }

    public AppointmentProcessor getAppointmentProcessor() {
        return this.appointmentProcessor;
    }

    public CSVManager getCsvManager() {
        return this.csvManager;
    }

    public ReportGenerator getReportGenerator() {
        return this.reportGenerator;
    }

    /**
     * Performs idempotent interactive application shutdown, stopping background
     * threads cleanly before exiting.
     */
    public void shutdown() {
        if (this.shutdownDone.compareAndSet(false, true)) {
            shutdownResources();
            System.out.println("MediCare Hospital Management System shut down cleanly. Goodbye!");
        }
    }

    private void shutdownResources() {
        this.appointmentProcessor.awaitShutdown(3000L);
    }

    /**
     * Centralized application-level exception handler translating database, file I/O,
     * validation, and unexpected runtime errors into understandable console feedback
     * while preserving technical details in application logs.
     */
    protected void handleApplicationException(int menuChoice, Exception ex) {
        Throwable root = ex;
        while (root.getCause() != null && !(root instanceof SQLException) && !(root instanceof IOException)) {
            root = root.getCause();
        }
        if (root instanceof SQLTimeoutException
                || root instanceof SQLNonTransientConnectionException
                || root instanceof SQLRecoverableException) {
            LOGGER.log(Level.WARNING, "Database connectivity error in menu option " + menuChoice, ex);
            System.out.println("Database connectivity error: MySQL server unreachable or timed out.");
        } else if (root instanceof SQLIntegrityConstraintViolationException) {
            LOGGER.log(Level.WARNING, "Database constraint violation in menu option " + menuChoice, ex);
            System.out.println("Data integrity error: Operation violates database uniqueness or foreign key rules.");
        } else if (root instanceof SQLException) {
            LOGGER.log(Level.WARNING, "SQL failure in menu option " + menuChoice, ex);
            System.out.println("Database error: " + root.getMessage());
        } else if (root instanceof IOException) {
            LOGGER.log(Level.WARNING, "File I/O error in menu option " + menuChoice, ex);
            System.out.println("File handling error: " + root.getMessage());
        } else if (ex instanceof HospitalException || ex instanceof IllegalArgumentException) {
            System.out.println("Operation Error: " + ex.getMessage());
        } else if (ex instanceof NoSuchElementException) {
            System.out.println("Console input interrupted. Returning to main menu.");
        } else {
            LOGGER.log(Level.SEVERE, "Unexpected error in menu option " + menuChoice, ex);
            System.out.println("Unexpected module error: " + ex.getMessage());
        }
    }

    private void displayBanner() {
        System.out.println("\n========================================");
        System.out.println("          MEDICARE HOSPITAL SYSTEM      ");
        System.out.println("========================================");
    }
}
