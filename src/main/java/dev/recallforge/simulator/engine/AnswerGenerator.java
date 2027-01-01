package dev.recallforge.simulator.engine;

import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.stereotype.Component;

import dev.recallforge.simulator.model.AnswerStrategy;
import dev.recallforge.simulator.model.SimulatedAnswer;

@Component
public class AnswerGenerator {

    public SimulatedAnswer generate(AnswerStrategy strategy) {
        return generate(strategy, ThreadLocalRandom.current());
    }

    /** Only MIXED draws from the random numbers, one per answer. */
    public SimulatedAnswer generate(
            AnswerStrategy strategy,
            Random random) {

        return switch (strategy) {

            case PERFECT -> SimulatedAnswer.PERFECT;

            case GOOD -> SimulatedAnswer.GOOD;

            case POOR -> SimulatedAnswer.POOR;

            case MIXED -> generateMixedAnswer(random);
        };
    }

    private SimulatedAnswer generateMixedAnswer(Random random) {

        double value = random.nextDouble();

        if (value < 0.20) {
            return SimulatedAnswer.PERFECT;
        }

        if (value < 0.70) {
            return SimulatedAnswer.GOOD;
        }

        return SimulatedAnswer.POOR;
    }
}