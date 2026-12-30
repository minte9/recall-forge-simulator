package dev.recallforge.simulator.model;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;

public record ProfileDistribution(

    @Min(0) @Max(100)
    int expert,

    @Min(0) @Max(100)
    int regular,

    @Min(0) @Max(100)
    int beginner,

    @Min(0) @Max(100)
    int typical

) {

    @AssertTrue(message = "Profile percentages must sum to 100")
    public boolean isValidDistribution() {
        return expert + regular + beginner + typical == 100;
    }

    public static ProfileDistribution defaults() {
        return new ProfileDistribution(10, 40, 20, 30);
    }

    public int percentage(LearnerProfile profile) {

        return switch (profile) {
            case EXPERT -> expert;
            case REGULAR -> regular;
            case BEGINNER -> beginner;
            case TYPICAL -> typical;
        };
    }
}