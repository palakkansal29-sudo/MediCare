package model;

import java.util.Objects;

/**
 * Domain entity representing a hospital doctor in the MediCare system.
 *
 * <p>Encapsulates professional credentials, contact information, consultation fee,
 * and availability status persisted in the MySQL {@code doctors} table, while
 * preserving backward-compatible accessors for existing service classes.</p>
 */
public class Doctor {

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_INACTIVE = "INACTIVE";
    public static final String STATUS_ON_LEAVE = "ON_LEAVE";

    private int doctorId;
    private String doctorName;
    private String specialization;
    private String qualification;
    private int experience;
    private String contactNumber;
    private String email;
    private String department;
    private double consultationFee;
    private String availabilityStatus;

    /**
     * Default constructor initializing safe defaults.
     */
    public Doctor() {
        this.doctorId = 0;
        this.doctorName = "";
        this.specialization = "";
        this.qualification = "";
        this.experience = 0;
        this.contactNumber = "";
        this.email = "";
        this.department = "";
        this.consultationFee = 0.0;
        this.availabilityStatus = STATUS_ACTIVE;
    }

    /**
     * Backward-compatible constructor used by existing Phase 1 modules
     * ({@code DoctorService}, {@code Main}).
     *
     * @param doctorId        doctor identifier
     * @param name            doctor full name
     * @param specialization  medical specialization
     * @param phone           contact phone number
     * @param consultationFee consultation fee
     */
    public Doctor(int doctorId, String name, String specialization,
                  String phone, double consultationFee) {
        this(doctorId, name, specialization, "", 0, phone, "",
                specialization, consultationFee, STATUS_ACTIVE);
    }

    /**
     * Registration constructor for creating a new doctor before MySQL assigns an ID.
     *
     * @param doctorName      doctor full name
     * @param specialization  medical specialization
     * @param qualification   academic/medical qualification (e.g., MBBS, MD)
     * @param experience      years of clinical experience
     * @param contactNumber   primary contact number
     * @param email           professional email address
     * @param department      hospital department
     * @param consultationFee consultation fee
     */
    public Doctor(String doctorName, String specialization, String qualification,
                  int experience, String contactNumber, String email,
                  String department, double consultationFee) {
        this(0, doctorName, specialization, qualification, experience,
                contactNumber, email, department, consultationFee, STATUS_ACTIVE);
    }

    /**
     * Full parameterized constructor initializing all doctor attributes.
     *
     * @param doctorId           unique doctor identifier
     * @param doctorName         doctor full name
     * @param specialization     medical specialization
     * @param qualification      academic/medical qualification
     * @param experience         years of experience
     * @param contactNumber      contact phone number
     * @param email              email address
     * @param department         hospital department
     * @param consultationFee    consultation fee
     * @param availabilityStatus status ({@code ACTIVE}, {@code INACTIVE}, {@code ON_LEAVE})
     */
    public Doctor(int doctorId, String doctorName, String specialization,
                  String qualification, int experience, String contactNumber,
                  String email, String department, double consultationFee,
                  String availabilityStatus) {
        this.doctorId = doctorId;
        this.doctorName = safeTrim(doctorName);
        this.specialization = safeTrim(specialization);
        this.qualification = safeTrim(qualification);
        this.experience = Math.max(0, experience);
        this.contactNumber = safeTrim(contactNumber);
        this.email = safeTrim(email);
        this.department = safeTrim(department);
        this.consultationFee = consultationFee;
        this.availabilityStatus = (availabilityStatus == null || availabilityStatus.trim().isEmpty())
                ? STATUS_ACTIVE
                : availabilityStatus.trim().toUpperCase();
    }

    public int getDoctorId() {
        return this.doctorId;
    }

    public void setDoctorId(int doctorId) {
        this.doctorId = doctorId;
    }

    public String getDoctorName() {
        return this.doctorName;
    }

    public void setDoctorName(String doctorName) {
        this.doctorName = safeTrim(doctorName);
    }

    /**
     * Backward-compatible alias for {@link #getDoctorName()}.
     *
     * @return doctor's name
     */
    public String getName() {
        return this.doctorName;
    }

    /**
     * Backward-compatible alias for {@link #setDoctorName(String)}.
     *
     * @param name doctor's name
     */
    public void setName(String name) {
        setDoctorName(name);
    }

    public String getSpecialization() {
        return this.specialization;
    }

    public void setSpecialization(String specialization) {
        this.specialization = safeTrim(specialization);
    }

    public String getQualification() {
        return this.qualification;
    }

    public void setQualification(String qualification) {
        this.qualification = safeTrim(qualification);
    }

    public int getExperience() {
        return this.experience;
    }

    public void setExperience(int experience) {
        this.experience = Math.max(0, experience);
    }

    public String getContactNumber() {
        return this.contactNumber;
    }

    public void setContactNumber(String contactNumber) {
        this.contactNumber = safeTrim(contactNumber);
    }

    /**
     * Backward-compatible alias for {@link #getContactNumber()}.
     *
     * @return contact phone number
     */
    public String getPhone() {
        return this.contactNumber;
    }

    /**
     * Backward-compatible alias for {@link #setContactNumber(String)}.
     *
     * @param phone contact phone number
     */
    public void setPhone(String phone) {
        setContactNumber(phone);
    }

    public String getEmail() {
        return this.email;
    }

    public void setEmail(String email) {
        this.email = safeTrim(email);
    }

    public String getDepartment() {
        return this.department;
    }

    public void setDepartment(String department) {
        this.department = safeTrim(department);
    }

    public double getConsultationFee() {
        return this.consultationFee;
    }

    public void setConsultationFee(double consultationFee) {
        this.consultationFee = consultationFee;
    }

    public String getAvailabilityStatus() {
        return this.availabilityStatus;
    }

    public void setAvailabilityStatus(String availabilityStatus) {
        this.availabilityStatus = (availabilityStatus == null || availabilityStatus.trim().isEmpty())
                ? STATUS_ACTIVE
                : availabilityStatus.trim().toUpperCase();
    }

    /**
     * Formats complete doctor details for single-record console inspection.
     *
     * @return formatted multi-line profile string
     */
    public String toDetailedProfile() {
        StringBuilder sb = new StringBuilder();
        sb.append("--------------------------------------------------\n");
        sb.append("Doctor ID           : ").append(this.doctorId).append('\n');
        sb.append("Doctor Name         : ").append(displayOrNA(this.doctorName)).append('\n');
        sb.append("Specialization      : ").append(displayOrNA(this.specialization)).append('\n');
        sb.append("Qualification       : ").append(displayOrNA(this.qualification)).append('\n');
        sb.append("Experience          : ").append(this.experience).append(" year(s)\n");
        sb.append("Contact Number      : ").append(displayOrNA(this.contactNumber)).append('\n');
        sb.append("Email               : ").append(displayOrNA(this.email)).append('\n');
        sb.append("Department          : ").append(displayOrNA(this.department)).append('\n');
        sb.append(String.format("Consultation Fee    : %.2f%n", this.consultationFee));
        sb.append("Availability Status : ").append(displayOrNA(this.availabilityStatus)).append('\n');
        sb.append("--------------------------------------------------");
        return sb.toString();
    }

    private static String safeTrim(String value) {
        return value == null ? "" : value.trim();
    }

    private static String displayOrNA(String value) {
        return (value == null || value.trim().isEmpty()) ? "N/A" : value.trim();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof Doctor)) {
            return false;
        }
        Doctor other = (Doctor) obj;
        if (this.doctorId > 0 && other.doctorId > 0) {
            return this.doctorId == other.doctorId;
        }
        return this.doctorId == other.doctorId
                && Objects.equals(this.doctorName.toLowerCase(), other.doctorName.toLowerCase())
                && Objects.equals(this.contactNumber, other.contactNumber)
                && Objects.equals(this.email.toLowerCase(), other.email.toLowerCase());
    }

    @Override
    public int hashCode() {
        if (this.doctorId > 0) {
            return Objects.hash(this.doctorId);
        }
        return Objects.hash(this.doctorName.toLowerCase(), this.contactNumber, this.email.toLowerCase());
    }

    @Override
    public String toString() {
        return "Doctor{"
                + "doctorId=" + this.doctorId
                + ", doctorName='" + this.doctorName + '\''
                + ", specialization='" + this.specialization + '\''
                + ", qualification='" + this.qualification + '\''
                + ", experience=" + this.experience
                + ", contactNumber='" + this.contactNumber + '\''
                + ", email='" + this.email + '\''
                + ", department='" + this.department + '\''
                + ", consultationFee=" + String.format("%.2f", this.consultationFee)
                + ", availabilityStatus='" + this.availabilityStatus + '\''
                + '}';
    }
}
