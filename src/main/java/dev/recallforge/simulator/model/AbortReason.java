package dev.recallforge.simulator.model;

public enum AbortReason {

    /** No user could be initialized with a fresh clock. */
    NO_USERS_AVAILABLE,

    /** RecallForge is unreachable or refuses the simulator's requests. */
    INFRASTRUCTURE_FAILURE,

    /** A clock doesn't match the expected timeline. */
    CLOCK_INCONSISTENT

}
