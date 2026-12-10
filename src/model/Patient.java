package model;

/**
 * Domain model class representing a hospital patient.
 * Extends {@link Person} to inherit core identity fields while maintaining
 * backward compatibility with existing team services.
 */
public class Patient extends Person implements Comparable<Patient> {

    private String disease;

    /**
     * Default constructor initializing an empty Patient record.
     */
    public Patient() {
        super(0, "", 0, "", "");
        this.disease = "";
    }

    /**
     * Backward-compatible parameterized constructor used by existing team modules.
     *
     * @param id      unique patient identifier
     * @param name    patient's full name
     * @param age     patient's age in years
     * @param gender  patient's gender
     * @param phone   patient's primary contact number
     * @param disease primary diagnosis or medical condition
     */
    public Patient(int id, String name, int age,
                   String gender, String phone,
                   String disease) {
        super(id, name, age, gender, phone);
        this.disease = disease;
    }

    public int getPatientId() {
        return this.id;
    }

    public void setPatientId(int patientId) {
        this.id = patientId;
    }

    public String getFullName() {
        return this.name;
    }

    public void setFullName(String fullName) {
        this.name = fullName;
    }

    public String getContactNumber() {
        return this.phone;
    }

    public void setContactNumber(String contactNumber) {
        this.phone = contactNumber;
    }

    public String getDisease() {
        return this.disease;
    }

    public void setDisease(String disease) {
        this.disease = disease;
    }

    @Override
    public int compareTo(Patient other) {
        if (other == null) {
            return 1;
        }
        String left = this.name != null ? this.name : "";
        String right = other.name != null ? other.name : "";
        int nameComparison = left.compareToIgnoreCase(right);
        return nameComparison != 0 ? nameComparison : Integer.compare(this.id, other.id);
    }

    @Override
    public String toString() {
        return "Patient{" +
               "patientId=" + this.id +
               ", fullName='" + (this.name != null ? this.name : "N/A") + '\'' +
               ", age=" + this.age +
               ", gender='" + (this.gender != null ? this.gender : "N/A") + '\'' +
               '}';
    }
}