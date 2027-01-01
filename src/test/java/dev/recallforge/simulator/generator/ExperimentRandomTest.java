package dev.recallforge.simulator.generator;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import dev.recallforge.simulator.model.LearnerProfile;
import dev.recallforge.simulator.model.VirtualUserProfile;

class ExperimentRandomTest {

    private final ExperimentRandom random = ExperimentRandom.of(42L);

    @Test
    void repeatsEveryStreamWithTheSameSeed() {

        var again = ExperimentRandom.of(42L);

        assertThat(draw(random.profiles())).isEqualTo(draw(again.profiles()));
        assertThat(draw(random.userCategories(3)))
            .isEqualTo(draw(again.userCategories(3)));
        assertThat(draw(random.session(3, 2).category()))
            .isEqualTo(draw(again.session(3, 2).category()));
        assertThat(draw(random.session(3, 2).answers()))
            .isEqualTo(draw(again.session(3, 2).answers()));
    }

    @Test
    void givesEverySeedPurposeUserAndDayItsOwnStream() {

        Set<List<Integer>> streams = new HashSet<>();
        int expected = 0;

        for (long seed = -2; seed <= 2; seed++) {

            var experiment = ExperimentRandom.of(seed);

            streams.add(draw(experiment.profiles()));
            expected++;

            for (int user = 0; user < 20; user++) {

                streams.add(draw(experiment.userCategories(user)));
                expected++;

                for (int day = 1; day <= 20; day++) {
                    var session = experiment.session(user, day);
                    streams.add(draw(session.category()));
                    streams.add(draw(session.answers()));
                    expected += 2;
                }
            }
        }

        assertThat(streams).hasSize(expected);
    }

    /** Whatever ran before, and however much it drew. */
    @Test
    void doesNotDependOnTheOrderOfUse() {

        List<Integer> expected = draw(random.session(1, 1).answers());

        var other = ExperimentRandom.of(42L);
        draw(other.session(7, 3).answers());
        var session = other.session(1, 1);
        draw(session.category());

        assertThat(draw(session.answers())).isEqualTo(expected);
    }

    @Test
    void tellsUsersApartByPositionAndNotById() {

        var sessions = random.sessionsOf(population(1000));
        var fresh = random.sessionsOf(population(5000));

        for (int i = 0; i < 3; i++) {
            assertThat(draw(sessions.of(population(1000).get(i), 2).answers()))
                .isEqualTo(draw(
                    fresh.of(population(5000).get(i), 2).answers()))
                .isEqualTo(draw(random.session(i, 2).answers()));
        }
    }

    /**
     * Calculated outside of Java. If this fails, seeds used before give
     * other experiments now.
     */
    @Test
    void keepsTheStreamsOfPublishedSeeds() {

        assertThat(random.profiles().nextInt()).isEqualTo(-1975970421);
        assertThat(random.userCategories(3).nextInt()).isEqualTo(-75483832);
        assertThat(random.session(3, 2).category().nextInt())
            .isEqualTo(-2141536041);
        assertThat(random.session(3, 2).answers().nextInt())
            .isEqualTo(-727907178);
        assertThat(ExperimentRandom.of(-1L).session(0, 1).answers().nextInt())
            .isEqualTo(817793383);
    }

    @Test
    void usesOrdinaryRandomnessWithoutASeed() {

        var unseeded = ExperimentRandom.of(null);

        assertThat(unseeded.profiles())
            .isSameAs(ThreadLocalRandom.current());
        assertThat(unseeded.userCategories(0))
            .isSameAs(ThreadLocalRandom.current());
        assertThat(unseeded.session(0, 1).category())
            .isSameAs(ThreadLocalRandom.current());
        assertThat(unseeded.session(0, 1).answers())
            .isSameAs(ThreadLocalRandom.current());
    }

    private static List<Integer> draw(Random random) {
        return IntStream.range(0, 5).mapToObj(i -> random.nextInt()).toList();
    }

    private static List<VirtualUserProfile> population(int firstId) {
        return IntStream.range(0, 3)
            .mapToObj(i -> new VirtualUserProfile(
                "virtual-user-" + (firstId + i),
                LearnerProfile.TYPICAL,
                List.of("Java")))
            .toList();
    }
}
