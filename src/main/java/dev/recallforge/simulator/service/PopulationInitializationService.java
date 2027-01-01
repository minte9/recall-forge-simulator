package dev.recallforge.simulator.service;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import dev.recallforge.simulator.dto.PopulationInitializationResult;
import dev.recallforge.simulator.dto.UserInitializationResult;
import dev.recallforge.simulator.model.InitializationStatus;
import dev.recallforge.simulator.model.VirtualUserProfile;
import dev.recallforge.simulator.service.PopulationTaskRunner.TaskResult;

@Service
public class PopulationInitializationService {

    private static final Logger log =
        LoggerFactory.getLogger(
            PopulationInitializationService.class
        );

    private final LearningInitializationService
        learningInitializationService;

    private final PopulationTaskRunner taskRunner;

    public PopulationInitializationService(
            LearningInitializationService
                learningInitializationService,
            PopulationTaskRunner taskRunner) {

        this.learningInitializationService =
            learningInitializationService;

        this.taskRunner = taskRunner;
    }

    /** One user after the other. */
    public PopulationInitializationResult initialize(
            List<VirtualUserProfile> population) {

        return initialize(population, 1);
    }

    /**
     * Returns when every user was tried. A user that fails doesn't stop the
     * others; the results are in the order of the population.
     */
    public PopulationInitializationResult initialize(
            List<VirtualUserProfile> population,
            int concurrency) {

        long startedAt = System.nanoTime();

        log.info(
            "Initializing population of {} virtual users",
            population.size()
        );

        AtomicInteger completed = new AtomicInteger();

        List<UserInitializationResult> results = taskRunner.run(
            population,
            concurrency,
            this::initializeUser,
            result -> log.info(
                "Initialization progress: {}/{} User={} Status={}",
                completed.incrementAndGet(),
                population.size(),
                population.get(result.index()).virtualUserId(),
                result.value().status()
            )
        ).stream().map(TaskResult::value).toList();

        int initializedUsers = (int) results.stream()
            .filter(UserInitializationResult::isSuccessful)
            .count();

        int failedUsers =
            results.size() - initializedUsers;

        long durationMs = elapsedMs(startedAt);

        log.info(
            "Population initialization finished: " +
            "Initialized={} Failed={} Duration={}ms",
            initializedUsers,
            failedUsers,
            durationMs
        );

        return new PopulationInitializationResult(
            population.size(),
            initializedUsers,
            failedUsers,
            durationMs,
            results
        );
    }

    // Turns every exception into a result, so its task never fails.
    private UserInitializationResult initializeUser(
            VirtualUserProfile user) {

        long startedAt = System.nanoTime();

        try {

            learningInitializationService.initialize(
                user.virtualUserId(),
                user.categories()
            );

            return new UserInitializationResult(
                user,
                InitializationStatus.COMPLETED,
                elapsedMs(startedAt),
                "User initialized successfully"
            );

        } catch (Exception exception) {

            log.error(
                "Initialization failed for user {}",
                user.virtualUserId(),
                exception
            );

            return new UserInitializationResult(
                user,
                InitializationStatus.FAILED,
                elapsedMs(startedAt),
                "Initialization failed: " +
                    exception.getClass().getSimpleName()
            );
        }
    }

    private long elapsedMs(long startedAt) {

        return TimeUnit.NANOSECONDS.toMillis(
            System.nanoTime() - startedAt
        );
    }
}