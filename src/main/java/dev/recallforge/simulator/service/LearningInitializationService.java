package dev.recallforge.simulator.service;

import java.util.List;
import java.util.Map;
import java.util.ArrayList;

import dev.recallforge.simulator.client.RecallForgeClient;
import dev.recallforge.simulator.client.VirtualUserSession;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class LearningInitializationService {

    private final RecallForgeClient recallForgeClient;

    public LearningInitializationService(
            RecallForgeClient recallForgeClient) {

        this.recallForgeClient = recallForgeClient;
    }

    public Map<String, Object> initialize(
            String virtualUserId,
            List<String> categories) {

        Map<?, ?> user =
            recallForgeClient.createUser(virtualUserId);

        VirtualUserSession session =
            recallForgeClient.login(virtualUserId);

        try {

            List<String> availableCategories =
                recallForgeClient.getStarterPackCategories(session);

            Map<String, Long> topicCounts =
                recallForgeClient.getStarterPackTopicCounts(session);

            // Validate all requested categories before importing
            for (String category : categories) {

                if (!availableCategories.contains(category)
                        || topicCounts.getOrDefault(category, 0L) == 0) {

                    throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Unavailable or empty starter pack: " + category
                    );
                }
            }

            Map<?, ?> dashboardBefore =
                recallForgeClient.getDashboard(session);

            List<String> importedCategories = new ArrayList<>();

            for (String category : categories) {

                recallForgeClient.importStarterPack(
                    session, category
                );

                importedCategories.add(category);
            }

            Map<?, ?> dashboardAfter =
                recallForgeClient.getDashboard(session);

            return Map.of(
                "user", user,
                "availableCategories", availableCategories,
                "importedCategories", importedCategories,
                "dashboardBefore", dashboardBefore,
                "dashboardAfter", dashboardAfter
            );

        } finally {
            recallForgeClient.logout(session);
        }
    }
}