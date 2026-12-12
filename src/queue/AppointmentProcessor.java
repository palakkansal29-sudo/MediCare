package queue;

import dao.AppointmentDAO;
import dao.DoctorDAO;
import dao.PatientDAO;
import exception.HospitalException;
import model.Appointment;
import validation.AppointmentValidator;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Background worker thread that processes queued {@link Appointment} records
 * retrieved from {@link AppointmentQueue} using {@code wait()}/{@code notifyAll()}.
 *
 * <p>Reuses Member 1's {@link PatientDAO} and Member 2's {@link DoctorDAO} /
 * {@link AppointmentDAO} without holding queue locks during database calls, and
 * tracks processing outcomes separately so scheduling statuses are preserved.</p>
 */
public class AppointmentProcessor implements Runnable {

    private static final Logger LOGGER = Logger.getLogger(AppointmentProcessor.class.getName());
    private static final String VERIFIED_NOTE_TAG = "[Queue-Processed]";

    private final AppointmentQueue queue;
    private final AppointmentDAO appointmentDAO;
    private final PatientDAO patientDAO;
    private final DoctorDAO doctorDAO;

    private final Object stateLock = new Object();
    private final List<String> successfullyProcessed = new ArrayList<>();
    private final List<String> failedProcessing = new ArrayList<>();
    private final Set<Integer> seenAppointmentIds = new HashSet<>();

    private Appointment currentlyProcessing;
    private Thread workerThread;
    private volatile boolean stopRequested = false;

    /**
     * Constructs a processor bound to the given queue and module DAOs.
     *
     * @param queue          thread-safe FIFO queue
     * @param appointmentDAO Member 2 appointment DAO
     * @param patientDAO     Member 1 patient DAO
     * @param doctorDAO      Member 2 doctor DAO
     */
    public AppointmentProcessor(AppointmentQueue queue,
                                AppointmentDAO appointmentDAO,
                                PatientDAO patientDAO,
                                DoctorDAO doctorDAO) {
        if (queue == null) {
            throw new IllegalArgumentException("AppointmentQueue cannot be null.");
        }
        this.queue = queue;
        this.appointmentDAO = appointmentDAO != null ? appointmentDAO : new AppointmentDAO();
        this.patientDAO = patientDAO != null ? patientDAO : new PatientDAO();
        this.doctorDAO = doctorDAO != null ? doctorDAO : new DoctorDAO();
    }

    /**
     * Starts the background processor thread if not already running.
     */
    public synchronized void start() {
        if (this.workerThread != null && this.workerThread.isAlive()) {
            return;
        }
        this.stopRequested = false;
        this.workerThread = new Thread(this, "MediCare-AppointmentProcessor");
        this.workerThread.setDaemon(false);
        this.workerThread.start();
    }

    /**
     * Marks an appointment ID as seen by the queue pipeline to prevent duplicate auto-enqueues.
     *
     * @param appointmentId appointment identifier
     */
    public void recordEnqueuedId(int appointmentId) {
        if (appointmentId > 0) {
            synchronized (this.stateLock) {
                this.seenAppointmentIds.add(appointmentId);
            }
        }
    }

    public boolean hasSeenAppointmentId(int appointmentId) {
        synchronized (this.stateLock) {
            return this.seenAppointmentIds.contains(appointmentId);
        }
    }

    @Override
    public void run() {
        while (!this.stopRequested && !Thread.currentThread().isInterrupted()) {
            Appointment next;
            try {
                next = this.queue.removeAppointment();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                LOGGER.log(Level.INFO, "AppointmentProcessor interrupted while waiting for work.");
                break;
            }

            if (next == null) {
                // Queue has been shut down and completely drained.
                break;
            }

            synchronized (this.stateLock) {
                this.currentlyProcessing = next;
            }

            try {
                processAppointment(next);
            } finally {
                synchronized (this.stateLock) {
                    this.currentlyProcessing = null;
                }
            }
        }
    }

    private void processAppointment(Appointment queuedAppointment) {
        int id = queuedAppointment.getAppointmentId();
        try {
            AppointmentValidator.validateAppointmentId(id);
            AppointmentValidator.validatePatientId(queuedAppointment.getPatientId());
            AppointmentValidator.validateDoctorId(queuedAppointment.getDoctorId());

            if (!this.patientDAO.isPatientIdExists(queuedAppointment.getPatientId())) {
                throw new HospitalException("Patient #" + queuedAppointment.getPatientId() + " no longer exists.");
            }
            if (!this.doctorDAO.doctorExists(queuedAppointment.getDoctorId())) {
                throw new HospitalException("Doctor #" + queuedAppointment.getDoctorId() + " no longer exists.");
            }

            Appointment dbAppointment = this.appointmentDAO.getAppointmentById(id);
            if (dbAppointment == null) {
                throw new HospitalException("Appointment #" + id + " was not found in MySQL.");
            }
            if (Appointment.STATUS_CANCELLED.equalsIgnoreCase(dbAppointment.getAppointmentStatus())) {
                throw new HospitalException("Appointment #" + id + " is CANCELLED; skipped queue verification.");
            }

            String existingNotes = dbAppointment.getNotes() != null ? dbAppointment.getNotes() : "";
            if (!existingNotes.contains(VERIFIED_NOTE_TAG)) {
                String updatedNotes = existingNotes.isEmpty()
                        ? VERIFIED_NOTE_TAG
                        : existingNotes + " " + VERIFIED_NOTE_TAG;
                dbAppointment.setNotes(updatedNotes);
                this.appointmentDAO.updateAppointment(dbAppointment);
            }

            String summary = String.format("Appointment #%d (Patient #%d, Doctor #%d, %s %s, Status=%s) -> VERIFIED",
                    dbAppointment.getAppointmentId(),
                    dbAppointment.getPatientId(),
                    dbAppointment.getDoctorId(),
                    dbAppointment.getAppointmentDate(),
                    dbAppointment.getAppointmentTime(),
                    dbAppointment.getAppointmentStatus());

            synchronized (this.stateLock) {
                this.successfullyProcessed.add(summary);
                this.seenAppointmentIds.add(id);
            }
        } catch (SQLException | RuntimeException ex) {
            String failure = String.format("Appointment #%d -> FAILED: %s", id, ex.getMessage());
            LOGGER.log(Level.WARNING, "Background processing failed for appointment #" + id, ex);
            synchronized (this.stateLock) {
                this.failedProcessing.add(failure);
            }
        }
    }

    /**
     * Initiates graceful shutdown, draining queued work and interrupting only if necessary.
     */
    public void shutdown() {
        this.stopRequested = true;
        this.queue.shutdown();
    }

    /**
     * Waits for the processor thread to finish cleanly up to {@code timeoutMillis}.
     *
     * @param timeoutMillis maximum wait time in milliseconds
     */
    public void awaitShutdown(long timeoutMillis) {
        shutdown();
        Thread thread = this.workerThread;
        if (thread != null && thread.isAlive()) {
            try {
                thread.join(Math.max(100L, timeoutMillis));
                if (thread.isAlive()) {
                    thread.interrupt();
                    thread.join(500L);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                thread.interrupt();
            }
        }
    }

    public boolean isAlive() {
        Thread thread = this.workerThread;
        return thread != null && thread.isAlive();
    }

    public Appointment getCurrentlyProcessing() {
        synchronized (this.stateLock) {
            return this.currentlyProcessing;
        }
    }

    public List<String> getProcessedRecords() {
        synchronized (this.stateLock) {
            return Collections.unmodifiableList(new ArrayList<>(this.successfullyProcessed));
        }
    }

    public List<String> getFailedRecords() {
        synchronized (this.stateLock) {
            return Collections.unmodifiableList(new ArrayList<>(this.failedProcessing));
        }
    }

    public int getProcessedCount() {
        synchronized (this.stateLock) {
            return this.successfullyProcessed.size();
        }
    }

    public int getFailedCount() {
        synchronized (this.stateLock) {
            return this.failedProcessing.size();
        }
    }
}
