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

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Generates Stream- and Collections-based analytical reports across all four
 * MediCare modules by reusing existing DAOs without duplicating database logic.
 */
public class ReportGenerator {

    private static final Logger LOGGER = Logger.getLogger(ReportGenerator.class.getName());

    private final PatientDAO patientDAO;
    private final DoctorDAO doctorDAO;
    private final AppointmentDAO appointmentDAO;
    private final BillingDAO billingDAO;

    public ReportGenerator() {
        this(new PatientDAO(), new DoctorDAO(), new AppointmentDAO(), new BillingDAO());
    }

    public ReportGenerator(PatientDAO patientDAO, DoctorDAO doctorDAO,
                           AppointmentDAO appointmentDAO, BillingDAO billingDAO) {
        this.patientDAO = patientDAO != null ? patientDAO : new PatientDAO();
        this.doctorDAO = doctorDAO != null ? doctorDAO : new DoctorDAO();
        this.appointmentDAO = appointmentDAO != null ? appointmentDAO : new AppointmentDAO(this.doctorDAO);
        this.billingDAO = billingDAO != null ? billingDAO : new BillingDAO();
    }

    // ==================== PATIENT REPORTS ====================

    public Map<Integer, Long> getPatientWiseAppointmentCounts() throws SQLException {
        return this.appointmentDAO.getAllAppointments().stream()
                .collect(Collectors.groupingBy(Appointment::getPatientId, Collectors.counting()));
    }

    public void displayPatientReport() throws SQLException {
        List<Patient> patients = this.patientDAO.getAllPatients();
        Map<Integer, Long> apptCounts = getPatientWiseAppointmentCounts();
        Map<String, Long> bloodSummary = this.patientDAO.countPatientsByBloodGroup();

        System.out.println("\n========== PATIENT SUMMARY REPORT ==========");
        System.out.println("Total Registered Patients : " + patients.size());
        System.out.println("Blood Group Distribution  : " + bloodSummary);

        if (patients.isEmpty()) {
            System.out.println("No patients registered in MySQL.");
            return;
        }

        System.out.println("\nPatient-wise Appointment Counts:");
        patients.stream()
                .sorted(Comparator.comparing(Patient::getFullName, String.CASE_INSENSITIVE_ORDER))
                .forEach(p -> System.out.printf("  Patient #%d (%s) | Blood: %s | Appointments: %d%n",
                        p.getPatientId(),
                        p.getFullName(),
                        p.getBloodGroup(),
                        apptCounts.getOrDefault(p.getPatientId(), 0L)));
    }

    // ==================== DOCTOR REPORTS ====================

    public Map<String, List<Doctor>> groupDoctorsBySpecialization() throws SQLException {
        return this.doctorDAO.getAllDoctors().stream()
                .collect(Collectors.groupingBy(
                        d -> d.getSpecialization().isEmpty() ? "General" : d.getSpecialization(),
                        LinkedHashMap::new,
                        Collectors.toList()));
    }

    public Map<Integer, Long> getDoctorWiseAppointmentCounts() throws SQLException {
        return this.appointmentDAO.getAllAppointments().stream()
                .collect(Collectors.groupingBy(Appointment::getDoctorId, Collectors.counting()));
    }

    public List<Map.Entry<Doctor, Long>> getTopDoctorsByAppointments(int limit) throws SQLException {
        List<Doctor> doctors = this.doctorDAO.getAllDoctors();
        Map<Integer, Long> counts = getDoctorWiseAppointmentCounts();

        return doctors.stream()
                .map(d -> new HashMap.SimpleEntry<>(d, counts.getOrDefault(d.getDoctorId(), 0L)))
                .sorted(Map.Entry.<Doctor, Long>comparingByValue().reversed()
                        .thenComparing(e -> e.getKey().getDoctorName(), String.CASE_INSENSITIVE_ORDER))
                .limit(Math.max(1, limit))
                .collect(Collectors.toList());
    }

    public void displayDoctorReport() throws SQLException {
        List<Doctor> doctors = this.doctorDAO.getAllDoctors();
        Map<String, List<Doctor>> bySpec = groupDoctorsBySpecialization();
        List<Map.Entry<Doctor, Long>> topDoctors = getTopDoctorsByAppointments(5);

        System.out.println("\n========== DOCTOR SUMMARY REPORT ==========");
        System.out.println("Total Registered Doctors : " + doctors.size());
        System.out.println("Doctors by Specialization:");
        bySpec.forEach((spec, list) ->
                System.out.printf("  %-20s : %d doctor(s)%n", spec, list.size()));

        System.out.println("\nTop Doctors by Appointment Count:");
        if (topDoctors.isEmpty()) {
            System.out.println("  No doctors found.");
        } else {
            topDoctors.forEach(entry -> System.out.printf("  Dr. %s (%s) -> %d appointment(s)%n",
                    entry.getKey().getDoctorName(),
                    entry.getKey().getSpecialization(),
                    entry.getValue()));
        }
    }

    // ==================== APPOINTMENT REPORTS ====================

    public Map<String, Long> getAppointmentCountsByStatus() throws SQLException {
        return this.appointmentDAO.getAllAppointments().stream()
                .collect(Collectors.groupingBy(Appointment::getAppointmentStatus,
                        LinkedHashMap::new, Collectors.counting()));
    }

    public Map<Boolean, List<Appointment>> partitionActiveVsInactiveAppointments() throws SQLException {
        return this.appointmentDAO.getAllAppointments().stream()
                .collect(Collectors.partitioningBy(Appointment::isActiveSlot));
    }

    public void displayAppointmentReport() throws SQLException {
        List<Appointment> all = this.appointmentDAO.getAllAppointments();
        Map<String, Long> byStatus = getAppointmentCountsByStatus();
        Map<Boolean, List<Appointment>> partitioned = partitionActiveVsInactiveAppointments();

        long scheduled = byStatus.getOrDefault(Appointment.STATUS_SCHEDULED, 0L);
        long confirmed = byStatus.getOrDefault(Appointment.STATUS_CONFIRMED, 0L);
        long completed = byStatus.getOrDefault(Appointment.STATUS_COMPLETED, 0L);
        long cancelled = byStatus.getOrDefault(Appointment.STATUS_CANCELLED, 0L);
        long rescheduled = byStatus.getOrDefault(Appointment.STATUS_RESCHEDULED, 0L);

        Set<Integer> uniquePatients = all.stream()
                .map(Appointment::getPatientId)
                .collect(Collectors.toCollection(HashSet::new));

        List<String> distinctStatuses = all.stream()
                .map(Appointment::getAppointmentStatus)
                .distinct()
                .sorted()
                .collect(Collectors.toList());

        System.out.println("\n========== APPOINTMENT SUMMARY REPORT ==========");
        System.out.println("Total Appointments      : " + all.size());
        System.out.println("Distinct Patients Seen  : " + uniquePatients.size());
        System.out.println("Statuses Present        : " + distinctStatuses);
        System.out.printf("Counts -> SCHEDULED=%d, CONFIRMED=%d, RESCHEDULED=%d, COMPLETED=%d, CANCELLED=%d%n",
                scheduled, confirmed, rescheduled, completed, cancelled);
        System.out.println("Active Slots Count      : " + partitioned.get(true).size());
        System.out.println("Closed/Cancelled Count  : " + partitioned.get(false).size());

        List<Appointment> completedList = all.stream()
                .filter(a -> Appointment.STATUS_COMPLETED.equalsIgnoreCase(a.getAppointmentStatus()))
                .sorted(Comparator.comparing(Appointment::getAppointmentDate)
                        .thenComparing(Appointment::getAppointmentTime))
                .collect(Collectors.toList());
        System.out.println("\nCompleted Appointments (" + completedList.size() + "):");
        completedList.forEach(a -> System.out.println("  " + a));
    }

    // ==================== BILLING REPORTS ====================

    public void displayBillingReport() throws SQLException {
        BigDecimal totalBilled = this.billingDAO.getTotalBilledAmount();
        BigDecimal totalReceived = this.billingDAO.getTotalRevenue();
        BigDecimal totalPending = this.billingDAO.getTotalPendingAmount();
        List<Bill> allBills = this.billingDAO.getAllBills();

        Map<Boolean, List<Bill>> paidPartition = allBills.stream()
                .collect(Collectors.partitioningBy(b -> Bill.STATUS_PAID.equalsIgnoreCase(b.getPaymentStatus())));

        System.out.println("\n========== BILLING & REVENUE REPORT ==========");
        System.out.println("Total Bills Generated   : " + allBills.size());
        System.out.println("Total Billed Amount     : " + totalBilled.toPlainString());
        System.out.println("Total Amount Received   : " + totalReceived.toPlainString());
        System.out.println("Total Pending Payments  : " + totalPending.toPlainString());
        System.out.println("Fully Paid Bills        : " + paidPartition.get(true).size());
        System.out.println("Unpaid/Partial Bills    : " + paidPartition.get(false).size());
    }

    // ==================== DATE-WISE REPORT ====================

    public void displayDateRangeReport(LocalDate startDate, LocalDate endDate) throws SQLException {
        if (startDate == null || endDate == null) {
            throw new HospitalException("Start date and end date are required.");
        }
        if (endDate.isBefore(startDate)) {
            throw new HospitalException("End date cannot be earlier than start date.");
        }

        List<Appointment> rangeAppointments = this.appointmentDAO.getAllAppointments().stream()
                .filter(a -> a.getAppointmentDate() != null
                        && !a.getAppointmentDate().isBefore(startDate)
                        && !a.getAppointmentDate().isAfter(endDate))
                .sorted(Comparator.comparing(Appointment::getAppointmentDate)
                        .thenComparing(Appointment::getAppointmentTime))
                .collect(Collectors.toList());

        List<Bill> rangeBills = this.billingDAO.getBillsByDateRange(startDate, endDate);
        BigDecimal rangeCollected = rangeBills.stream()
                .map(Bill::getPaidAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        System.out.println("\n========== DATE-WISE REPORT (" + startDate + " to " + endDate + ") ==========");
        System.out.println("Appointments in Range : " + rangeAppointments.size());
        rangeAppointments.forEach(a -> System.out.println("  " + a));
        System.out.println("Bills in Range        : " + rangeBills.size()
                + " | Revenue Collected: " + rangeCollected.toPlainString());
        rangeBills.forEach(b -> System.out.println("  " + b));
    }

    // ==================== CONSOLE REPORTS MENU ====================

    /**
     * Interactive Stream-based reporting menu invoked from {@code HospitalApplication}.
     *
     * @param scanner shared console scanner
     */
    public void showReportsMenu(Scanner scanner) {
        Scanner active = scanner != null ? scanner : new Scanner(System.in);
        while (true) {
            System.out.println("\n========== HOSPITAL REPORTS (STREAMS) ==========");
            System.out.println("1. Patient Summary Report");
            System.out.println("2. Doctor Summary & Top Doctors Report");
            System.out.println("3. Appointment Status & Partition Report");
            System.out.println("4. Billing & Revenue Summary Report");
            System.out.println("5. Date-wise Appointment & Billing Report");
            System.out.println("6. Complete Executive Overview (All Modules)");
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
                System.out.println("Invalid numeric input. Please enter 1-7.");
                continue;
            }
            if (choice == 7) {
                return;
            }
            if (choice < 1 || choice > 7) {
                System.out.println("Invalid choice. Please enter 1-7.");
                continue;
            }

            try {
                switch (choice) {
                    case 1:
                        displayPatientReport();
                        break;
                    case 2:
                        displayDoctorReport();
                        break;
                    case 3:
                        displayAppointmentReport();
                        break;
                    case 4:
                        displayBillingReport();
                        break;
                    case 5:
                        LocalDate start = readDate(active, "Start Date (YYYY-MM-DD): ");
                        LocalDate end = readDate(active, "End Date (YYYY-MM-DD): ");
                        displayDateRangeReport(start, end);
                        break;
                    case 6:
                        displayPatientReport();
                        displayDoctorReport();
                        displayAppointmentReport();
                        displayBillingReport();
                        break;
                    default:
                        break;
                }
            } catch (SQLException ex) {
                LOGGER.log(Level.WARNING, "Database error generating report", ex);
                System.out.println("Database error generating report: " + ex.getMessage());
            } catch (HospitalException | IllegalArgumentException ex) {
                System.out.println("Report Error: " + ex.getMessage());
            }
        }
    }

    private static LocalDate readDate(Scanner scanner, String prompt) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                throw new HospitalException("Input stream closed.");
            }
            String input = scanner.nextLine().trim();
            try {
                return LocalDate.parse(input);
            } catch (DateTimeParseException ex) {
                System.out.println("Invalid date format. Please use YYYY-MM-DD.");
            }
        }
    }
}
