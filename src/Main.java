import application.HospitalApplication;

/**
 * Convenience root launcher delegating to {@link application.HospitalApplication}.
 * Ensures running either {@code Main} or {@code application.HospitalApplication}
 * starts the complete JDBC/MySQL-integrated MediCare Hospital Management System.
 */
public class Main {

    public static void main(String[] args) {
        HospitalApplication.main(args);
    }
}
