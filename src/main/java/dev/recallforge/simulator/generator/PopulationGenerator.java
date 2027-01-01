package dev.recallforge.simulator.generator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import org.springframework.stereotype.Component;

import dev.recallforge.simulator.dto.PopulationRequest;
import dev.recallforge.simulator.model.LearnerProfile;
import dev.recallforge.simulator.model.VirtualUserProfile;

@Component
public class PopulationGenerator {

    public List<VirtualUserProfile> generate(
            PopulationRequest request) {

        ExperimentRandom random =
            ExperimentRandom.of(request.seed());

        List<LearnerProfile> learnerProfiles =
            generateLearnerProfiles(request);

        Collections.shuffle(
            learnerProfiles,
            random.profiles()
        );

        List<VirtualUserProfile> users =
            new ArrayList<>(request.userCount());

        for (int i = 0; i < request.userCount(); i++) {

            String virtualUserId = String.format(
                Locale.ROOT,
                "virtual-user-%04d",
                request.startUserId() + i
            );

            List<String> categories = selectCategories(
                request.categories(),
                request.categoriesPerUser(),
                random.userCategories(i)
            );

            VirtualUserProfile user = new VirtualUserProfile(
                virtualUserId,
                learnerProfiles.get(i),
                categories
            );

            users.add(user);
        }

        return List.copyOf(users);
    }

    private List<LearnerProfile> generateLearnerProfiles(
            PopulationRequest request) {

        List<LearnerProfile> profiles =
            new ArrayList<>(request.userCount());

        int cumulativePercentage = 0;
        int allocatedUsers = 0;

        for (LearnerProfile profile : LearnerProfile.values()) {

            cumulativePercentage +=
                request.distribution().percentage(profile);

            int targetUsers =
                request.userCount() * cumulativePercentage / 100;

            int profileCount = targetUsers - allocatedUsers;

            for (int i = 0; i < profileCount; i++) {
                profiles.add(profile);
            }

            allocatedUsers = targetUsers;
        }

        return profiles;
    }

    private List<String> selectCategories(
            List<String> availableCategories,
            int categoriesPerUser,
            Random random) {

        List<String> shuffledCategories =
            new ArrayList<>(availableCategories);

        Collections.shuffle(
            shuffledCategories,
            random
        );

        return List.copyOf(
            shuffledCategories.subList(0, categoriesPerUser)
        );
    }
}