# 20 users, 30 days

Run on 2026-12-31 with simulator 0.6.0 (Phase 06, Step 08) against a local
RecallForge 2.1.0 with mock AI. Users `virtual-user-30000` to `30019`, Java only,
five per profile. Full result: [20-users-30-days.json](20-users-30-days.json).

The JSON is the original output, from before the retention metrics were renamed:
its `retentionRate` is now `reviewedTopicRetentionRate`.
`overallTopicRetentionRate` below was calculated from it, as `retainedTopics` /
`totalTopics`. No session failed and every unobserved topic was still due, so the
review history counts as complete.

- 600 sessions, 0 failed; 5,035 reviews.
- 120 of 120 user snapshots collected.
- Learning 307.0 s, snapshots 8.2 s (2.7% of learning), wall clock
  327.2 s.
- No AI usage was recorded for virtual users.

## Day 30

| | EXPERT | REGULAR | TYPICAL | BEGINNER |
|---|---|---|---|---|
| Users | 5 | 5 | 5 | 5 |
| Total topics | 645 | 645 | 645 | 645 |
| Observed reviewed topics | 645 | 645 | 460 | 25 |
| Topic coverage | 100.0% | 100.0% | 71.3% | 3.9% |
| Mastered | 0 (0.0%) | 350 (54.3%) | 84 (13.0%) | 0 (0.0%) |
| Almost mastered | 645 (100.0%) | 150 (23.3%) | 225 (34.9%) | 0 (0.0%) |
| Retained topics | 645 | 500 | 390 | 0 |
| Overall topic retention | 100.0% | 77.5% | 60.5% | 0.0% |
| Reviewed topic retention | 100.0% | 77.5% | 84.8% | 0.0% |
| Memory score, all topics | 0.964 | 0.779 | 0.743 | 0.588 |
| Memory score, observed topics | 0.964 | 0.779 | 0.800 | 0.300 |
| Due topics | 0 | 145 | 190 | 620 |
| Completed reviews | 1290 | 1495 | 1500 | 750 |
| Reviews per observed topic | 2.0 | 2.3 | 3.3 | 30.0 |
| Average streak, days | 0 | 30 | 30 | 30 |
| XP gained | 6,450 | 5,980 | 4,517 | 0 |

## Mastered topics over time

| Day | EXPERT | REGULAR | TYPICAL | BEGINNER |
|---|---|---|---|---|
| 0 | 0 | 0 | 0 | 0 |
| 7 | 0 | 0 | 0 | 0 |
| 14 | 0 | 0 | 0 | 0 |
| 21 | 0 | 50 | 7 | 0 |
| 28 | 0 | 350 | 64 | 0 |
| 30 | 0 | 350 | 84 | 0 |

See [Business logic concerns](../../docs/business-logic-concerns.md) for what these
figures raise about RecallForge's rules.
