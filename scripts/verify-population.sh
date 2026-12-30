#!/usr/bin/env bash

set -euo pipefail

FILE="${1:?Usage: verify-population.sh result.json}"

jq -e '

    . as $root |

    .statistics as $stats |

    [.simulations[].simulation] as $sessions |

    [
        {
            test: "Initialization accounting",
            passed: (
                $stats.requestedUsers ==
                ($stats.initializedUsers +
                 $stats.failedInitializations)
            )
        },
        {
            test: "Simulated users",
            passed: (
                $stats.simulatedUsers ==
                ($sessions | length)
            )
        },
        {
            test: "Requested reviews",
            passed: (
                $stats.requestedReviews ==
                ([$sessions[].requestedReviews] | add // 0)
            )
        },
        {
            test: "Completed reviews",
            passed: (
                $stats.completedReviews ==
                ([$sessions[].completedReviews] | add // 0)
            )
        },
        {
            test: "XP aggregation",
            passed: (
                $stats.xpEarned ==
                ([$sessions[].xpEarned] | add // 0)
            )
        },
        {
            test: "Session status accounting",
            passed: (
                $stats.simulatedUsers ==
                ($stats.completedSessions +
                 $stats.failedSessions +
                 $stats.stoppedSessions)
            )
        },
        {
            test: "Unique user identities",
            passed: (
                ($root.simulations |
                    map(.user.virtualUserId) |
                    unique | length)
                ==
                ($sessions | length)
            )
        },
        {
            test: "Expected AI scores",
            passed: (
                [
                    $sessions[].reviews[] |
                    select(
                        ((.actualScore - .expectedScore)
                        | fabs) > 0.000001
                    )
                ] | length == 0
            )
        },
        {
            test: "Profile review accounting",
            passed: (
                $stats.completedReviews ==
                ([
                    $stats.profileStatistics[] |
                    .completedReviews
                ] | add // 0)
            )
        },
        {
            test: "Only initialized users simulated",
            passed: (
                ([
                    $root.initialization.users[] |
                    select(.status == "COMPLETED") |
                    .user.virtualUserId
                ] | sort)
                ==
                ([
                    $root.simulations[].user.virtualUserId
                ] | sort)
            )
        }
    ] as $checks |

    {
        checks: $checks,
        passed: ($checks | all(.passed))
    }

' "$FILE" | tee /dev/stderr | jq -e '.passed' > /dev/null