package dev.recallforge.simulator.model;

public enum SnapshotStatus {

    /** Every simulated user is in it. */
    COMPLETE,

    /** Every user was tried, but some failed. */
    PARTIAL,

    /** Every user was tried and all failed. */
    FAILED,

    /** The run stopped before every user was tried. */
    INTERRUPTED

}
