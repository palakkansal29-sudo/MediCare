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
     * Core application lifecycle loop.
     */
    public void runApplicationLoop() {
        boolean running = true;
        while (running) {
            displayBanner();
            System.out.println("1. Patient Management (Member 1)");
            System.out.println("2. Doctor Management (Member 2)");
            System.out.println("3. Appointment Management (Member 2)");
            System.out.println("4. Billing Management (Member 3)");
            System.out.println("0. Exit");
            System.out.print("Enter your choice: ");

            if (!this.scanner.hasNextLine()) {
                System.out.println("\nInput stream closed. Shutting down...");
                break;
            }
            String raw = this.scanner.nextLine().trim();
            int choice;
            try {
                choice = Integer.parseInt(raw);
            } catch (NumberFormatException ex) {
                System.out.println("Invalid input '" + raw + "'. Please enter a valid menu number.");
                continue;
            }

            try {
                switch (choice) {
                    case 1:
                        PatientDAO.showPatientMenu(this.scanner);
                        break;
                    case 2:
                        DoctorDAO.showDoctorMenu(this.scanner);
                        break;
                    case 3:
                        AppointmentDAO.showAppointmentMenu(this.scanner);
                        break;
                    case 4:
                        BillingDAO.showBillingMenu(this.scanner);
                        break;
                    case 0:
                        running = false;
                        break;
                    default:
                        System.out.println("Invalid choice. Please select a valid option.");
                }
            } catch (HospitalException | IllegalArgumentException ex) {
                System.out.println("Operation Error: " + ex.getMessage());
            } catch (Exception ex) {
                LOGGER.log(Level.WARNING, "Unhandled module exception", ex);
                System.out.println("Module error: " + ex.getMessage());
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
