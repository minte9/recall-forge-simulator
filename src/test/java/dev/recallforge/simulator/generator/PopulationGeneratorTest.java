package dev.recallforge.simulator.generator;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import dev.recallforge.simulator.dto.PopulationRequest;
import dev.recallforge.simulator.model.LearnerProfile;
import dev.recallforge.simulator.model.ProfileDistribution;
import dev.recallforge.simulator.model.VirtualUserProfile;

import static org.junit.jupiter.api.Assertions.*;

class PopulationGeneratorTest {

    private final PopulationGenerator generator =
        new PopulationGenerator();

    private PopulationRequest createRequest(int userCount) {

        return new PopulationRequest(
            userCount,
            1000,
            List.of("Java", "Spring", "SQL", "Docker"),
            2,
            ProfileDistribution.defaults()
        );
    }

    @Test
    void shouldGenerateRequestedNumberOfUsers() {

        var users = generator.generate(createRequest(100));

        assertEquals(100, users.size());
    }

    @Test
    void shouldGenerateUniqueUserIds() {

        var users = generator.generate(createRequest(100));

        long uniqueIds = users.stream()
            .map(VirtualUserProfile::virtualUserId)
            .distinct()
            .count();

        assertEquals(100, uniqueIds);
    }

    @Test
    void shouldGenerateCorrectUserIdRange() {

        var users = generator.generate(createRequest(100));

        assertEquals(
            "virtual-user-1000",
            users.getFirst().virtualUserId()
        );

        assertEquals(
            "virtual-user-1099",
            users.getLast().virtualUserId()
        );
    }

    @Test
    void shouldRespectProfileDistribution() {

        var users = generator.generate(createRequest(100));

        Map<LearnerProfile, Long> counts = users.stream()
            .collect(Collectors.groupingBy(
                VirtualUserProfile::learnerProfile,
                Collectors.counting()
            ));

        assertEquals(10L, counts.get(LearnerProfile.EXPERT));
        assertEquals(40L, counts.get(LearnerProfile.REGULAR));
        assertEquals(20L, counts.get(LearnerProfile.BEGINNER));
        assertEquals(30L, counts.get(LearnerProfile.TYPICAL));
    }

    @Test
    void shouldAssignRequestedNumberOfCategories() {

        var users = generator.generate(createRequest(100));

        assertTrue(users.stream().allMatch(
            user -> user.categories().size() == 2
        ));
    }

    @Test
    void shouldAssignUniqueCategoriesToEachUser() {

        var users = generator.generate(createRequest(100));

        assertTrue(users.stream().allMatch(
            user -> user.categories().stream()
                .distinct()
                .count() == 2
        ));
    }

    @Test
    void shouldOnlyAssignAvailableCategories() {

        var request = createRequest(100);
        var users = generator.generate(request);

        assertTrue(users.stream().allMatch(
            user -> request.categories()
                .containsAll(user.categories())
        ));
    }

    @Test
    void shouldHandleSmallPopulations() {

        for (int count = 1; count <= 20; count++) {

            var users = generator.generate(
                createRequest(count)
            );

            assertEquals(count, users.size());
        }
    }

    @Test
    void shouldSupportSingleProfilePopulation() {

        var request = new PopulationRequest(
            100,
            1000,
            List.of("Java"),
            1,
            new ProfileDistribution(0, 0, 100, 0)
        );

        var users = generator.generate(request);

        assertTrue(users.stream().allMatch(
            user -> user.learnerProfile()
                == LearnerProfile.BEGINNER
        ));
    }

    @Test
    void shouldReturnImmutablePopulation() {

        var users = generator.generate(createRequest(10));

        assertThrows(
            UnsupportedOperationException.class,
            () -> users.clear()
        );
    }

    @Test
    void shouldRepeatASeededPopulationOnOtherUserIds() {

        var users = generator.generate(seeded(1000, 42L));
        var again = generator.generate(seeded(1000, 42L));
        var fresh = generator.generate(seeded(5000, 42L));

        assertEquals(users, again);

        assertEquals("virtual-user-5000", fresh.getFirst().virtualUserId());
        assertEquals(withoutIds(users), withoutIds(fresh));
    }

    @Test
    void shouldGenerateAnotherPopulationForAnotherSeed() {

        assertNotEquals(
            withoutIds(generator.generate(seeded(1000, 42L))),
            withoutIds(generator.generate(seeded(1000, 43L)))
        );
    }

    private PopulationRequest seeded(int startUserId, Long seed) {

        return new PopulationRequest(
            100,
            startUserId,
            List.of("Java", "Spring", "SQL", "Docker"),
            2,
            ProfileDistribution.defaults(),
            null,
            seed
        );
    }

    private static List<String> withoutIds(List<VirtualUserProfile> users) {

        return users.stream()
            .map(user -> user.learnerProfile() + " " + user.categories())
            .toList();
    }
}
