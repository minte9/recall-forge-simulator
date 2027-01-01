package dev.recallforge.simulator.generator;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

import dev.recallforge.simulator.model.VirtualUserProfile;

/**
 * The random choices of one population run. With a seed, every purpose, user
 * and day has a stream of its own, so the choices don't depend on the order
 * users run in, nor on how much another stream was used.
 *
 * Users are told apart by their position in the generated population, not by
 * their ID: the same experiment on fresh IDs makes the same choices.
 *
 * Without a seed every stream is the calling thread's
 * {@link ThreadLocalRandom}: get it on the thread that uses it.
 */
public final class ExperimentRandom {

    // Changing an ID or the mixing below changes every seeded experiment.
    private static final int PROFILES = 1;
    private static final int USER_CATEGORIES = 2;
    private static final int DAILY_CATEGORY = 3;
    private static final int ANSWERS = 4;

    private final Long seed;

    private ExperimentRandom(Long seed) {
        this.seed = seed;
    }

    /** A null seed gives ordinary, unrepeatable randomness. */
    public static ExperimentRandom of(Long seed) {
        return new ExperimentRandom(seed);
    }

    /** What one session draws from. */
    public record SessionRandom(Random category, Random answers) {}

    /** Which learner profile each position gets. */
    Random profiles() {
        return stream(PROFILES, 0, 0);
    }

    /** The categories a user studies. */
    Random userCategories(int position) {
        return stream(USER_CATEGORIES, position, 0);
    }

    SessionRandom session(int position, int day) {
        return new SessionRandom(
            stream(DAILY_CATEGORY, position, day),
            stream(ANSWERS, position, day)
        );
    }

    /**
     * @param population everyone generated, also those that fail to
     *     initialize later, so that a failure doesn't shift the others
     */
    public Sessions sessionsOf(List<VirtualUserProfile> population) {

        Map<String, Integer> positions = new HashMap<>();

        for (int i = 0; i < population.size(); i++) {
            positions.put(population.get(i).virtualUserId(), i);
        }

        return new Sessions(this, Map.copyOf(positions));
    }

    /** Immutable, so it can be shared between threads. */
    public static final class Sessions {

        private final ExperimentRandom random;
        private final Map<String, Integer> positions;

        private Sessions(
                ExperimentRandom random,
                Map<String, Integer> positions) {

            this.random = random;
            this.positions = positions;
        }

        /** Days count from 1; a single-day run is day 1. */
        public SessionRandom of(VirtualUserProfile user, int day) {
            return random.session(positions.get(user.virtualUserId()), day);
        }
    }

    // java.util.Random because its algorithm is specified, and so the same
    // in every Java version.
    private Random stream(int purpose, int position, int day) {

        if (seed == null) {
            return ThreadLocalRandom.current();
        }

        long mixed = mix(seed);
        mixed = mix(mixed + purpose);
        mixed = mix(mixed + position);
        mixed = mix(mixed + day);

        return new Random(mixed);
    }

    // The SplitMix64 finalizer. Without it, nearby seeds, users and days
    // would start with similar numbers.
    private static long mix(long value) {

        value += 0x9E3779B97F4A7C15L;
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL;

        return value ^ (value >>> 31);
    }
}
