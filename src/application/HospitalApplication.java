package application;

import dao.AppointmentDAO;
import dao.BillingDAO;
import dao.DoctorDAO;
import dao.PatientDAO;
import database.DBConnection;
import database.DatabaseInitializer;
import exception.HospitalException;

import java.sql.SQLException;
import java.util.Scanner;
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
    private final Scanner scanner;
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
        return this.databaseReady;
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
            } catch (HospitalException | IllegalArgumentException ex) {
                System.out.println("Operation Error: " + ex.getMessage());
            } catch (Exception ex) {
                LOGGER.log(Level.WARNING, "Unhandled module exception", ex);
                System.out.println("Module error: " + ex.getMessage());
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
    }

    protected void openBillingManagement() {
        BillingDAO.showBillingMenu(this.scanner);
    }

    protected void openHospitalReports() {
        System.out.println("Hospital Reports subsystem will be available once ReportGenerator is attached.");
    }

    protected void openImportExportMenu() {
        System.out.println("CSV Import/Export subsystem will be available once CSVManager is attached.");
    }

    protected void openProcessingStatusMenu() {
        System.out.println("Appointment Processing Queue subsystem will be available once AppointmentQueue is attached.");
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

    /**
     * Performs clean interactive application shutdown.
     */
    public void shutdown() {
        shutdownResources();
        System.out.println("MediCare Hospital Management System shut down cleanly. Goodbye!");
    }

    private void shutdownResources() {
        // Background worker and resource cleanup hooks are invoked here on exit.
    }

    private void displayBanner() {
        System.out.println("\n========================================");
        System.out.println("          MEDICARE HOSPITAL SYSTEM      ");
        System.out.println("========================================");
    }
}
