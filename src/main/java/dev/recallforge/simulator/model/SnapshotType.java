package dev.recallforge.simulator.model;

public enum SnapshotType {

    /** Before the first session. */
    INITIAL,

    PERIODIC,

    /** After the last requested day; an aborted run doesn't have one. */
    FINAL

}
