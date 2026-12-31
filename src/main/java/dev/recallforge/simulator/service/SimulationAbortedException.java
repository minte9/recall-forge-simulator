package dev.recallforge.simulator.service;

import dev.recallforge.simulator.model.AbortReason;

/** The whole simulation has to stop, not just one user's session. */
public class SimulationAbortedException extends RuntimeException {

    private final AbortReason reason;

    public SimulationAbortedException(
            AbortReason reason,
            String message,
            Throwable cause) {

        super(message, cause);
        this.reason = reason;
    }

    public SimulationAbortedException(
            AbortReason reason,
            String message) {

        this(reason, message, null);
    }

    public AbortReason getReason() {
        return reason;
    }
}
