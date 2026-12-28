package dev.recallforge.simulator.engine;

import java.util.concurrent.ThreadLocalRandom;

import org.springframework.stereotype.Component;

import dev.recallforge.simulator.model.AnswerStrategy;
import dev.recallforge.simulator.model.SimulatedAnswer;

@Component
public class AnswerGenerator {

    public SimulatedAnswer generate(AnswerStrategy strategy) {

        return switch (strategy) {

            case PERFECT -> SimulatedAnswer.PERFECT;

            case GOOD -> SimulatedAnswer.GOOD;

            case POOR -> SimulatedAnswer.POOR;

            case MIXED -> generateMixedAnswer();
        };
    }

    private SimulatedAnswer generateMixedAnswer() {

        double random = ThreadLocalRandom.current()
            .nextDouble();

        if (random < 0.20) {
            return SimulatedAnswer.PERFECT;
        }

        if (random < 0.70) {
            return SimulatedAnswer.GOOD;
        }

        return SimulatedAnswer.POOR;
    }
}