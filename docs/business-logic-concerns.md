# RecallForge business logic concerns

Observed in the [20-user, 30-day run](../reports/phase-06/20-users-30-days.md)
(129 Java topics per user). They come from RecallForge's rules, not from the
simulator. Nothing has been changed; these are open questions for a later
investigation. Class names refer to RecallForge.

## 1. Expert mastery is delayed by long intervals

- **Observed:** 0 of 645 topics mastered after 30 days, against 350 for
  `REGULAR`, although experts answer everything perfectly. All 645 are almost
  mastered.
- **Cause:** mastery takes three good reviews (`RewardService`). After perfect
  answers they are 14 and 25 days apart (`RepetitionService`), so the third is
  on day 40 at the earliest. With scores of 0.8 the gaps are 7 and 13 days.
- **Question:** should better answers make mastery take longer?

## 2. Experts lose their streak when nothing is due

- **Observed:** the average streak was 7 days on day 7, 0 on day 14, 7 on day 21
  and 0 on days 28 and 30.
- **Cause:** a streak needs a review today or yesterday
  (`RewardService.categoryStreakDays`). Experts finished all their topics in
  days, and then had nothing to review.
- **Question:** should a day without due topics break a streak?

## 3. Beginners never get to new topics

- **Observed:** each beginner reviewed the same 5 topics 30 times. The other
  124 were never offered.
- **Cause:** a score below 0.4 makes a topic due the next day, and reviewed
  topics come before new ones (`TopicService.selectNextTopic`). Five weak topics
  fill the beginner's five daily reviews.
- **Question:** should some of each day be kept for new topics?
- **Limit of the simulation:** simulated beginners always score 0.3 and never
  improve. Real learners probably would, so the effect is at its strongest here.

## 4. Beginners earn no XP for regular work

- **Observed:** 750 reviews and a 30-day streak, but 0 XP.
- **Cause:** only answers scoring 0.7 or more earn XP (`RewardService`).
- **Question:** should effort or consistency earn something?
- **Limit of the simulation:** the same as for concern 3.
