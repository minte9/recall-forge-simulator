package dev.recallforge.simulator.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import dev.recallforge.simulator.model.ProfileDistribution;

public record PopulationRequest(

    @Min(1)
    @Max(10000)
    int userCount,

    @Min(1)
    int startUserId,

    @NotEmpty
    List<@NotBlank String> categories,

    @Min(1)
    int categoriesPerUser,

    @NotNull
    @Valid
    ProfileDistribution distribution,

    /** Users simulated at the same time; 1 is one after the other. */
    @Min(1)
    Integer concurrency,

    /** Repeats the random choices of another run; null for new ones. */
    Long seed

) {

    /** Sequential and unseeded. */
    public PopulationRequest(
            int userCount,
            int startUserId,
            List<String> categories,
            int categoriesPerUser,
            ProfileDistribution distribution) {

        this(
            userCount,
            startUserId,
            categories,
            categoriesPerUser,
            distribution,
            null,
            null
        );
    }

    public PopulationRequest {

        if (categories != null) {
            categories = List.copyOf(categories);
        }

        if (distribution == null) {
            distribution = ProfileDistribution.defaults();
        }

        if (concurrency == null) {
            concurrency = 1;
        }
    }

    @AssertTrue(
        message = "Categories per user cannot exceed available categories"
    )
    public boolean isValidCategoryCount() {

        return categories != null
            && categoriesPerUser <= categories.size();
    }

    @AssertTrue(message = "Categories must be unique")
    public boolean isUniqueCategories() {

        return categories != null
            && categories.stream().distinct().count()
                == categories.size();
    }

    @AssertTrue(message = "User ID range exceeds supported integer range")
    public boolean isValidUserIdRange() {

        return (long) startUserId + userCount - 1
            <= Integer.MAX_VALUE;
    }
}