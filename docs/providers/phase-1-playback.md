# English TMDb automatic playback

The implementation starts at develop 99ec46347a73ca4649f2f6468dea04d49f6a8504. It includes the TV transport-control commit following the bf7c87d0 investigation. Both editions use the same player code.

## Changes

| Package | Finding | Implementation |
|---|---|---|
| A | P1-03 | PlayerTvFragment and PlayerMobileFragment use PlaybackBinding.attach, replaceSubtitles and clear. PlayerViewModel.beginAttempt and AttemptOwner use object identity for every preparation. Progress handlers, asynchronous autoplay and listener callbacks check ownership. releasePlayer detaches before releasing a nullable session and the player. |
| B | P1-04 | PlaybackConfirmationTracker.sample requires a rendered frame, ten seconds of eligible observations and at least 2.5 seconds of advancing media position. Stopped or nonadvancing samples and discontinuities break the window. PlayerViewModel.completed distinguishes natural rendered completion from sustained confirmation. Logging does not drive outcomes. |
| B | P1-01 | Video.Server carries a transient PlaybackCandidate. ServerAvailability.outcome evicts the exact failed resolution from active and completed results. Session.prune and PlayerViewModel.getVideo check a 60-second age from resolution, independent of discovery finish time. Cancellation retires the attempt without poisoning its siblings. |
| C | P1-02 | PlaybackWatchdog.poll runs every 250 ms for active attempts. Provisional startup and no-progress deadlines are 30 and 20 seconds. Intentional pause, lifecycle suspension, ads, playback suppression and explicit seeks interrupt monitoring. Media3 errors and typed timeouts enter reportPlaybackFailure and recover. |
| D | P1-05 | ServerAvailability.prefetch uses a 90-second overall deadline including queues. Semaphore.measure splits queue and execution times. Three discovery slots, three resolution slots and one preliminary Media3 preparation slot remain shared. A deadline publishes a terminal result even if a blocking provider has yet to return its permit. |
| D | P1-06 | ServerAvailability.playback acquires demand before collection. Unobserved speculative requests have a 12-second grace period. Promoted requests have a two-second transfer window after the last collector leaves. KidFlixFragment.play acquires demand before navigation. A matching player reuses the flight. |
| E | P1-07 | Opaque selectionId values distinguish source descriptors and representations in the settings callbacks, media metadata and failure set. The first eligible result starts progressively. Already prepared options are ordered by enumeration then variant. The previous server name remains a preference. Distinct alternate URLs, types or headers get independent preparation and recovery, with a single validation slot. |
| E | P1-08 | Result.availability separates cancellation, transient failure, empty enumeration, preparation, playback failure and authoritative absence. No current media lookup supplies catalog authority. KidFlixViewModel.recordAvailability ignores legacy missing-source records and never aggregates failed episodes into series absence. |
| F | Verification | PlaybackFixtureActivity supplies PlaybackHost to the real TV fragment and ViewModel in both debug editions. FixtureServer serves generated loopback assets, supports byte ranges and arms faults only at actual player preparation. The synthetic JVM validator is separate from the Android fixture, which uses Media3. |

## Regression evidence

JVM checks run in both editions. Every Android scenario below requires runtime verification, including physical TV timing and decoder use. No live service was tested.

| ID | JVM evidence | Android fixture or remaining device observation |
|---|---|---|
| T01 | Frame and progression gate | mp4 and dash movie confirmation |
| T02 | Episode isolation and progression | episode HLS with series and episode assertions |
| T03 | Failed validation and typed failure | missing returns HTTP 404 before preparation |
| T04 | Advancing without video rejected | audio produces no frame and recovers |
| T05 | Startup expiry | startup blocks the actual MP4 request |
| T06 | Post-progress freeze and buffering | stall withholds HLS segment 8 after 16 seconds of available media |
| T07 | Single timeout and ownership | error injects one actual-player 404 then recovers |
| T08 | Failed resolution eviction, sibling reuse and age | error reacquires the same coordinator key |
| T09 | Ineligible samples | pause exceeds fixture deadlines |
| T10 | Discontinuity resets confirmation | pause seeks before resuming |
| T11 | Stale tokens and request generations | repeat switches media rapidly |
| T12 | Twenty generations | repeat counts active listeners and players |
| T13 | Lease release and idle cancellation | discover pops during enumeration |
| T14 | Suspended validation cleanup | back pops during actual player startup |
| T15 | Interrupted clocks | pause caps host lifecycle then resumes |
| T16 | FlightTest shares one call across 32 consumers, handoff retains work | Coordinator test |
| T17 | Same ID across episodes and languages | Coordinator test |
| T18 | Invalidation while preparing, new enumeration required | Coordinator test |
| T19 | Missing resource, empty result and cancellation lack catalog authority | missing and error exercise loopback resource failures |
| T20 | Sustained gate cannot pass in five seconds | short checks completed without confirmed |
| T21 | All rejected and queued deadline | exhaust checks one failure and no backup |
| T22 | Equal media with distinct tokens | repeat re-prepares the same server on its final switch |
| T23 | Edition audio order and existing subtitle tests | Both runners assert the injected provider and preferred audio order |
| T24 | Reversed completion and alternate representations | repeat uses duplicate labels and IDs |

## Reproduction

Use JDK 17, SDK 36, Gradle 8.14 and APP_LAYOUT=tv. Run both testStreamflixDebugUnitTest and testKidflixDebugUnitTest. For the baseline comparison, copy PlaybackQueueBenchmarkTest.kt and ProviderBenchmarkTest.kt to the same test paths at 99ec4634. An initial baseline repeat failed at ProviderBenchmarkTest line 43 because a two-millisecond response could complete before all callers joined. Both benchmark versions now hold each fake flight open until all intended consumers join. This avoids interpreting a legitimate new request after completion as duplicated in-flight work. Read the JUnit XML system-out entries for BENCH, QUEUE and STAGE.

Use isolated debug app data on a TV test device because the actual player writes fixture watch history. Regenerate assets from the repository root with `sh docs/providers/playback_fixtures.sh`. The original five-second playback.mp4 remains bundled. Install the debug target and matching Android test package locally, then run the custom runner for each edition.

```sh
adb shell am instrument -w com.streamflixreborn.streamflix.debug.test/com.streamflixreborn.streamflix.kids.PlaybackTest
adb shell am instrument -w com.streamflixreborn.streamflix.kidflix.debug.test/com.streamflixreborn.streamflix.kids.PlaybackTest
```

Require a successful result code, no failure field and all scenario reports. Each report records elapsed milliseconds from navigation, request counts, and peak player and listener counts. Compare the first frame to play and the first replacement frame to the failure event. Collect repeated cold and warm runs separately. The fixture watchdog uses 6 seconds for startup and 3.5 seconds for stalls to keep tests bounded. Successful independent decoding only checks the assets.

## Local verification

Both TV debug app variants compiled with the project dependencies, including their shared mobile player code. StreamFlix ran 156 JVM tests and KidFlix ran 178, with zero failures, errors or skips. Shared tests count once per variant. The original baseline had 138 and 160 tests. Adding the same queue benchmark to the baseline produced 139 and 161. The provider register still passes with 230 rows, 68 catalog registrations and 100 dispatch entries. Production layouts, navigation resources, providers, extractors, parental filters and branding have no diff.

Both instrumentation source sets compiled directly with Kotlin 2.2.10 against the corresponding debug app output, SDK 36 and app compile classpath. Both Gradle Android test Kotlin compilation tasks also succeeded using a local init script to reuse cached dependencies and the app classpaths, excluding only Android test KSP. The unmodified offline Android test dependency graph lacked artifacts including navigation-common 2.8.8 and dynamicanimation 1.0.0. No dependency version override was committed. The merged test manifests name the new runner in both packages.

No instrumentation, emulator or physical Android TV session ran. The SDK contains build tools and platforms but no adb, emulator or system image. The host has no KVM device. Play-to-first-frame, decoder resource use, actual listener and player counts, playback reliability rates, and time to recover to a rendered replacement remain unmeasured. FFprobe read 288 frames per long MP4, HLS and DASH fixture and 50 frames in the short clip. No conclusions about live extractors or Android performance follow from these checks.

## Synthetic measurements

All times are median / nearest-rank p95 in milliseconds. Baseline is 99ec4634. The final comparison uses one Gradle worker with the build cache disabled, executing baseline then implementation. Queue dispatch spans submission to provider entry and includes coordinator overhead. The three stage queue rows isolate semaphore waits. Invalidation measures time to a terminal flow result, which can precede the return of a blocking provider. A dash means that stage had no corresponding baseline measurement.

| Operation | StreamFlix before | StreamFlix after | KidFlix before | KidFlix after |
|---|---:|---:|---:|---:|
| Discovery with 16 consumers, n=50 | 2.567 / 3.174 | 2.463 / 2.891 | 2.548 / 3.082 | 2.438 / 2.635 |
| Dispatch in batches of six, n=120 | 1.174 / 13.308 | 2.274 / 13.144 | 1.064 / 13.188 | 0.981 / 13.059 |
| Invalidate to terminal, n=50 | 2.609 / 3.210 | 0.091 / 0.188 | 0.748 / 2.926 | 0.067 / 0.129 |
| Cold positive discovery, n=30 | — | 5.087 / 5.303 | — | 5.067 / 5.603 |
| Warm positive hit, n=30 | — | 0.095 / 0.243 | — | 0.059 / 0.135 |
| Evict and obtain sibling, n=30 | — | 0.081 / 0.137 | — | 0.066 / 0.155 |
| Discovery slot wait, n=30 | — | 0.000 / 0.000 | — | 0.000 / 0.000 |
| Resolution slot wait, n=60 | — | 0.002 / 0.003 | — | 0.002 / 0.004 |
| Synthetic resolution, n=60 | — | 0.016 / 0.045 | — | 0.017 / 0.050 |
| Validation slot wait, n=60 | — | 0.001 / 2.247 | — | 0.067 / 2.362 |
| Synthetic validation, n=60 | — | 2.165 / 2.244 | — | 2.168 / 2.272 |

Each queue run made 150 enumerations for 150 identities with four acquisitions each, including warmup. There were no duplicate enumerations. The positive-cache fixture ran 35 sessions including warmup, with 70 resolutions and 70 validations. Every warm hit used the same object and every failed resolution left its sibling available without another provider call. Validation deliberately waited two milliseconds. Eviction-to-sibling measures only the coordinator operation. Timing distributions can vary with host scheduling.

StreamFlix median dispatch rose by 1.100 ms in the six-request burst. This test straddles two batches of three permits, making the central sample sensitive to scheduling. Both editions had dispatch p95 near 13 ms. These runs do not establish a real playback speedup or regression.

## GitHub implementation history

| Commit | Scope |
|---|---|
| 647e3219 | Listener ownership and teardown |
| 7b964b7d | Playback outcomes, progression and candidate expiry |
| 2e4160c7 | Startup and progress watchdogs |
| 05e134a6 | Session deadlines, queue accounting and demand |
| 941c9cd6 | Selection identity, variants and catalog absence |
| 21154694 | Production player fixture injection, Android assets and JVM tests |
| 7e1c3a51 | Asynchronous navigation, generation cleanup, audio-only and cache reopen tests |
| a285a88b | Deterministic benchmark overlap and blocked-provider deadline regression |
