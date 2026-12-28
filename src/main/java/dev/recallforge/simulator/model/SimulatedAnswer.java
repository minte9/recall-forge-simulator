package dev.recallforge.simulator.model;

public enum SimulatedAnswer {

    PERFECT("SIMULATED_PERFECT", 1.0),
    GOOD("SIMULATED_GOOD", 0.8),
    POOR("SIMULATED_POOR", 0.3);

    private final String marker;
    private final double expectedScore;

    SimulatedAnswer(String marker, double expectedScore) {
        this.marker = marker;
        this.expectedScore = expectedScore;
    }

    public String getMarker() {
        return marker;
    }

    public double getExpectedScore() {
        return expectedScore;
    }
}