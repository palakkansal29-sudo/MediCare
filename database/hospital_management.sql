-- ============================================================================
-- MediCare Hospital Management System - Integrated MySQL Database Schema
-- Coordinated across Member 1 (patients), Member 2 (doctors/appointments),
-- and Member 3 (DBConnection/bills).
-- ============================================================================

CREATE DATABASE IF NOT EXISTS hospital_management
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

USE hospital_management;

-- ----------------------------------------------------------------------------
-- A. patients (Owned by Member 1 - Patient Management)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS patients (
    patient_id INT PRIMARY KEY AUTO_INCREMENT,
    full_name VARCHAR(120) NOT NULL,
    age INT NOT NULL,
    gender VARCHAR(20) NOT NULL,
    blood_group VARCHAR(10),
    contact_number VARCHAR(20) NOT NULL,
    email VARCHAR(120),
    address VARCHAR(255),
    emergency_contact VARCHAR(20),
    medical_history TEXT,
    registration_date TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_patients_contact (contact_number),
    INDEX idx_patients_full_name (full_name),
    INDEX idx_patients_blood_group (blood_group)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ----------------------------------------------------------------------------
-- B. doctors (Owned by Member 2 - Doctor Management)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS doctors (
    doctor_id INT PRIMARY KEY AUTO_INCREMENT,
    doctor_name VARCHAR(100) NOT NULL,
    specialization VARCHAR(100) NOT NULL,
    qualification VARCHAR(100),
    experience INT NOT NULL DEFAULT 0,
    contact_number VARCHAR(20) NOT NULL,
    email VARCHAR(100),
    department VARCHAR(100),
    consultation_fee DECIMAL(10,2) NOT NULL DEFAULT 0.00,
    availability_status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_doctors_contact (contact_number),
    UNIQUE KEY uk_doctors_email (email),
    INDEX idx_doctors_specialization (specialization),
    INDEX idx_doctors_department (department)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ----------------------------------------------------------------------------
-- C. doctor_availability (Owned by Member 2 - Doctor Availability)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS doctor_availability (
    availability_id INT PRIMARY KEY AUTO_INCREMENT,
    doctor_id INT NOT NULL,
    available_date DATE NOT NULL,
    start_time TIME NOT NULL,
    end_time TIME NOT NULL,
    is_available BOOLEAN NOT NULL DEFAULT TRUE,
    CONSTRAINT fk_availability_doctor
        FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id)
        ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT chk_availability_time CHECK (end_time > start_time),
    INDEX idx_availability_doctor_date (doctor_id, available_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ----------------------------------------------------------------------------
-- D. appointments (Owned by Member 2 - Appointment Management)
-- Includes virtual alias column `status` for BillingDAO compatibility
-- and stored active-slot unique key preventing concurrent duplicate bookings.
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS appointments (
    appointment_id INT PRIMARY KEY AUTO_INCREMENT,
    patient_id INT NOT NULL,
    doctor_id INT NOT NULL,
    appointment_date DATE NOT NULL,
    appointment_time TIME NOT NULL,
    appointment_reason VARCHAR(255) NOT NULL,
    appointment_status VARCHAR(30) NOT NULL DEFAULT 'SCHEDULED',
    status VARCHAR(30) GENERATED ALWAYS AS (appointment_status) VIRTUAL,
    notes TEXT,
    booking_date TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    active_slot_doctor_id INT GENERATED ALWAYS AS (
        CASE WHEN appointment_status IN ('SCHEDULED', 'CONFIRMED', 'RESCHEDULED') THEN doctor_id ELSE NULL END
    ) STORED,
    active_slot_date DATE GENERATED ALWAYS AS (
        CASE WHEN appointment_status IN ('SCHEDULED', 'CONFIRMED', 'RESCHEDULED') THEN appointment_date ELSE NULL END
    ) STORED,
    active_slot_time TIME GENERATED ALWAYS AS (
        CASE WHEN appointment_status IN ('SCHEDULED', 'CONFIRMED', 'RESCHEDULED') THEN appointment_time ELSE NULL END
    ) STORED,
    CONSTRAINT fk_appointments_patient
        FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE RESTRICT,
    CONSTRAINT fk_appointments_doctor
        FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE RESTRICT,
    UNIQUE KEY uk_appointments_active_slot (active_slot_doctor_id, active_slot_date, active_slot_time),
    INDEX idx_appointments_patient (patient_id),
    INDEX idx_appointments_doctor_date (doctor_id, appointment_date),
    INDEX idx_appointments_status (appointment_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ----------------------------------------------------------------------------
-- E. bills (Owned by Member 3 - Billing & Database Management)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS bills (
    bill_id INT PRIMARY KEY AUTO_INCREMENT,
    patient_id INT NOT NULL,
    appointment_id INT NULL,
    consultation_fee DECIMAL(10,2) NOT NULL,
    additional_charges DECIMAL(10,2) NOT NULL DEFAULT 0.00,
    discount DECIMAL(10,2) NOT NULL DEFAULT 0.00,
    tax_amount DECIMAL(10,2) NOT NULL DEFAULT 0.00,
    total_amount DECIMAL(10,2) NOT NULL,
    paid_amount DECIMAL(10,2) NOT NULL DEFAULT 0.00,
    balance_amount DECIMAL(10,2) NOT NULL,
    payment_status VARCHAR(30) NOT NULL DEFAULT 'UNPAID',
    payment_method VARCHAR(30) NULL,
    bill_date TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_bills_patient
        FOREIGN KEY (patient_id) REFERENCES patients(patient_id)
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT fk_bills_appointment
        FOREIGN KEY (appointment_id) REFERENCES appointments(appointment_id)
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT uq_bills_appointment UNIQUE (appointment_id),
    CONSTRAINT chk_bills_amounts CHECK (
        consultation_fee >= 0 AND
        additional_charges >= 0 AND
        discount >= 0 AND
        tax_amount >= 0 AND
        total_amount >= 0 AND
        paid_amount >= 0 AND
        balance_amount >= 0
    ),
    INDEX idx_bills_patient (patient_id),
    INDEX idx_bills_status (payment_status),
    INDEX idx_bills_date (bill_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
