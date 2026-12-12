package queue;

import exception.HospitalException;
import model.Appointment;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Queue;

/**
 * Thread-safe FIFO queue storing booked {@link Appointment} objects awaiting
 * background processing by {@link AppointmentProcessor}.
 *
 * <p>Uses intrinsic synchronization ({@code synchronized}), {@link Object#wait()},
 * and {@link Object#notifyAll()} to coordinate producer threads and the background
 * consumer thread without busy waiting or holding locks during database I/O.</p>
 */
public class AppointmentQueue {

    private final Queue<Appointment> queue;
    private boolean shutdownRequested;

    /**
     * Constructs an empty FIFO appointment processing queue.
     */
    public AppointmentQueue() {
        this.queue = new LinkedList<>();
        this.shutdownRequested = false;
    }

    /**
     * Adds an appointment to the tail of the FIFO queue and wakes waiting consumers.
     *
     * @param appointment booked appointment to enqueue (must not be {@code null})
     */
    public synchronized void addAppointment(Appointment appointment) {
        if (appointment == null) {
            throw new IllegalArgumentException("Cannot enqueue a null appointment.");
        }
        if (this.shutdownRequested) {
            throw new HospitalException("AppointmentQueue is shutting down; cannot accept new appointments.");
        }
        this.queue.offer(appointment);
        notifyAll();
    }

    /**
     * Waits until an appointment is available or shutdown is triggered, then
     * removes and returns the head of the FIFO queue.
     *
     * @return next {@link Appointment} to process, or {@code null} when shutdown and empty
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public synchronized Appointment removeAppointment() throws InterruptedException {
        while (this.queue.isEmpty() && !this.shutdownRequested) {
            wait();
        }
        if (this.queue.isEmpty()) {
            return null;
        }
        return this.queue.poll();
    }

    /**
     * Returns the current number of pending appointments in the queue.
     *
     * @return pending queue size
     */
    public synchronized int getQueueSize() {
        return this.queue.size();
    }

    /**
     * Checks whether the queue currently contains no pending appointments.
     *
     * @return {@code true} if empty
     */
    public synchronized boolean isEmpty() {
        return this.queue.isEmpty();
    }

    /**
     * Returns an unmodifiable snapshot of pending appointments in FIFO order
     * without exposing internal queue state or causing concurrent modification.
     *
     * @return snapshot list of pending appointments
     */
    public synchronized List<Appointment> getPendingAppointments() {
        return Collections.unmodifiableList(new ArrayList<>(this.queue));
    }

    /**
     * Signals shutdown and wakes all waiting consumer threads so they can drain
     * remaining items or exit cleanly.
     */
    public synchronized void shutdown() {
        this.shutdownRequested = true;
        notifyAll();
    }

    /**
     * Returns whether shutdown has been requested on this queue.
     *
     * @return {@code true} if shutdown has been initiated
     */
    public synchronized boolean isShutdown() {
        return this.shutdownRequested;
    }
}
