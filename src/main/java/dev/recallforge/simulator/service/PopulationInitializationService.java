package dev.recallforge.simulator.service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import dev.recallforge.simulator.dto.PopulationInitializationResult;
import dev.recallforge.simulator.dto.UserInitializationResult;
import dev.recallforge.simulator.model.InitializationStatus;
import dev.recallforge.simulator.model.VirtualUserProfile;

@Service
public class PopulationInitializationService {

    private static final Logger log =
        LoggerFactory.getLogger(
            PopulationInitializationService.class
        );

    private final LearningInitializationService
        learningInitializationService;

    public PopulationInitializationService(
            LearningInitializationService
                learningInitializationService) {

        this.learningInitializationService =
            learningInitializationService;
    }

    public PopulationInitializationResult initialize(
            List<VirtualUserProfile> population) {

        long startedAt = System.nanoTime();

        List<UserInitializationResult> results =
            new ArrayList<>(population.size());

        log.info(
            "Initializing population of {} virtual users",
            population.size()
        );

        for (VirtualUserProfile user : population) {

            UserInitializationResult result =
                initializeUser(user);

            results.add(result);

            log.info(
                "Initialization progress: {}/{} User={} Status={}",
                results.size(),
                population.size(),
                user.virtualUserId(),
                result.status()
            );
        }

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