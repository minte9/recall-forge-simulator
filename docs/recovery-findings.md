# Clock recovery findings

From the [clock recovery tests](../README.md#clock-recovery-tests), rehearsed
on a development machine with RecallForge 2.2.0 and Simulator 0.6.0. Nothing
has been changed because of them.

## Results

| Test | Simulation | Observed |
|------|------------|----------|
| 07A | - | A lost clock is refused with 409 until it is restored to a time not before the latest record. History is unchanged and learning continues |
| 07B live | `SAFE_ABORT` | Aborted with `INFRASTRUCTURE_FAILURE` after 6 of 20 days, 1 failed session, no clock recovery |
| 07B paused | `RECOVERED` | Completed 8 of 8 days, 4 clock recoveries, 1 failed session |

## 1. A live restart is not survived

- **Observed:** RecallForge was unavailable for about 14 seconds. The
  simulation stopped at its first clock request in that time.
- **Cause:** `SimulationClockService` restores a clock when RecallForge answers
  that it is missing. A refused connection aborts the run instead, and nothing
  waits for RecallForge to return.
- **Consequence:** clock recovery only happens if no request of the simulator
  falls into the outage. As it sends requests all the time, that is unlikely.
  This is the intended policy, not a defect: the run stops without wrong dates.
- **Paused mode** separates losing the clocks from the outage. It shows that the
  restoring works, not that a live outage is survived.

## 2. An aborted run can't be continued

There is no way to resume at the day it stopped, and its users are no longer
fresh, so another run excludes them. Start again with new user IDs.

## 3. An interrupted answer may be saved but not reported

- **Observed:** in the live run one review was saved whose response was lost.
  The simulator's review count was one lower than the database's.
- The session is reported as `FAILED` and not repeated. It could also leave a
  question without an answer; that did not occur in these runs.

## 4. RecallForge isn't shut down cleanly

- **Observed:** after `docker restart` it kept serving for 10 seconds, Docker's
  default limit before it kills a container.
- **Likely cause:** the image starts Java through `sh -c`, and the shell doesn't
  pass on the stop signal.
- **Consequence:** requests in progress are cut off. The checks found no
  half-saved review.

## 5. The answer endpoint accepts a repeated answer

RecallForge never offers a topic twice on one day, but `/api/reviews/answer`
doesn't check that (from reading `ReviewService`, not tested). A client that
sends an answer again after a lost response would save it twice. The simulator
doesn't; keep it in mind if retries are ever added.
