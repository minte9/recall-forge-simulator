package dev.recallforge.simulator.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import dev.recallforge.simulator.model.AnswerStrategy;
import dev.recallforge.simulator.model.SimulatedAnswer;

class AnswerGeneratorTests {

    private final AnswerGenerator answerGenerator = new AnswerGenerator();

    @ParameterizedTest
    @CsvSource({"PERFECT,PERFECT", "GOOD,GOOD", "POOR,POOR"})
    void fixedStrategyAlwaysGivesItsOwnAnswer(
            AnswerStrategy strategy, SimulatedAnswer expected) {

        for (int i = 0; i < 100; i++) {
            assertThat(answerGenerator.generate(strategy)).isEqualTo(expected);
        }
    }

    /** The tolerance is over 12 standard deviations, so chance cannot fail it. */
    @Test
    void mixedStrategyGivesTwentyFiftyThirtyDistribution() {

        int samples = 100_000;
        Map<SimulatedAnswer, Integer> counts =
            new EnumMap<>(SimulatedAnswer.class);

        for (int i = 0; i < samples; i++) {
            counts.merge(
                answerGenerator.generate(AnswerStrategy.MIXED), 1, Integer::sum);
        }

        assertShare(counts, SimulatedAnswer.PERFECT, samples, 0.20);
        assertShare(counts, SimulatedAnswer.GOOD, samples, 0.50);
        assertShare(counts, SimulatedAnswer.POOR, samples, 0.30);
    }

    @Test
    void mixedStrategyRepeatsWithTheSameRandomNumbers() {

        assertThat(mixed(new Random(7))).isEqualTo(mixed(new Random(7)))
            .isNotEqualTo(mixed(new Random(8)))
            .contains(
                SimulatedAnswer.PERFECT,
                SimulatedAnswer.GOOD,
                SimulatedAnswer.POOR);
    }

    private List<SimulatedAnswer> mixed(Random random) {
        return IntStream.range(0, 50)
            .mapToObj(i ->
                answerGenerator.generate(AnswerStrategy.MIXED, random))
            .toList();
    }

    private static void assertShare(
            Map<SimulatedAnswer, Integer> counts,
            SimulatedAnswer answer,
            int samples,
            double expectedShare) {

        double share = counts.getOrDefault(answer, 0) / (double) samples;

        assertThat(share).as(answer.name())
            .isCloseTo(expectedShare, within(0.02));
    }
}
