# StreamFlix Unified milestone 1

## Baseline

GitHub develop 635fa55f and read-only kidflix 06e4e97d were verified with git ls-remote. November 15 revision 415b4a68 selects a descriptor before resolving media. The December queue discarded a successful result at 62,509 ms after five slow validations. The standalone StreamFlix build retains its existing application ID, Debug suffix, Streamflix task names and signing configuration. The prior local combined APK is not a signed baseline for this milestone.

The read-only reference contributes focus restoration, an artwork-first hero, readable title fallbacks and horizontal browsing. Do not import its catalog, age policy, process, preferences or app identity. The old KidFlix source set remains dormant on develop. Its independent branch is unchanged.

The inventory contains 63 registered provider classes, 68 catalog registrations, 87 provider files and 91 extractor files including helper files. See providers/register.tsv for per-integration evidence. Counts are structural, not live playback results. Start with TMDb metadata, the existing provider interface and controlled sources. No provider-wide rewrite or cloud schema changes before physical proof.

42 main source files referenced currentProvider at baseline. Keep legacy databases accessible until a verified mapping exists. Do not migrate user data or change sync writes during playback proof. No physical startup or recovery timings are available on this machine.

## Candidate and verification

The catalog helper brings the provider directory to 88 files. Run
`python3 docs/providers/check_register.py` and
`bash gradlew :app:testStreamflixDebugUnitTest :app:compileStreamflixDebugAndroidTestKotlin`.
The JVM tests cover descriptor identity, late publication, expiration, recovery and matching.
Compilation of the instrumentation runner alone provides no playback evidence.

Use the exact candidate commit in the private builder once. Configure its existing
local.properties with APP_LAYOUT=tv and a valid TMDB_API_KEY. Preserve the existing
Debug signing identity. Run `sh docs/providers/dual_audio_fixtures.sh` then
`bash gradlew :app:assembleStreamflixDebug :app:assembleStreamflixDebugAndroidTest`.
Verify the Debug APK with `apksigner verify --print-certs` and compare the signer
SHA-256 with the installed Debug baseline before upgrading. Stop on mismatch.
Record the commit, APK SHA-256, public certificate digest and device OS.
Install the matching test package and run

    adb shell am instrument -w -e modes directMovie,directEpisode com.streamflixreborn.streamflix.debug.test/com.streamflixreborn.streamflix.kids.PlaybackTest

Both loopback cases should recover from an HTTP error, render frames, advance
position and select English. These fixtures do not prove live provider coverage.

## Physical TV acceptance (pending)

1. On the same TV, time cold launch, Play to first frame and recovery on the known-good build. Repeat on the candidate with the same network and titles. Record seconds and failures separately.
2. Launch directly into StreamFlix Home. Expect no provider prompt. Navigate the hero, shelves, Movies, TV Shows and Search with the remote. Focus stays visible and Back restores the prior item.
3. Check More Info, Watchlist and Play. Verify the exact movie and series, season, episode and title against two authorized sources each. A conflicting episode must never play automatically.
4. Play each case without selecting a provider. Check fullscreen video, audible preferred audio, subtitles, seek, pause and resume. Confirm the player surface survives background and foreground transitions.
5. Delay one source, expire a URL and interrupt playback separately. Check that a working source starts without waiting for the slow one, stale media refreshes and compatible fallback resumes the same title near the prior position.
6. Open manual source and track dialogs. Check focus, dismiss overlays with Back, then leave playback. Expect no lingering sound or duplicate player.

## Mobile acceptance (pending)

On a mobile installation check touch navigation, search, title selection, player controls,
rotation, background resume and Back independently. Record the device and Android version.
Keep provider expansion and library migration gated on physical TV proof.

## English catalog and TV navigation revision

The TV rail is adapted from the read-only KidFlix revision above. Verify that it expands over the page without moving it. Right returns to the previous card, and selecting a section moves focus into the new section. Check the landscape shelves, missing artwork fallback and mint focus border. Details and fullscreen playback must use the entire screen.

StreamFlix now browses and searches TMDb English on TV and mobile, including international titles. Explicit parental settings still apply. Legacy provider databases stay on disk. Their items are not imported into the English catalog. A TMDb key must be supplied through build configuration or Settings. Check that saved legacy catalog selections cannot change the active catalog.

Play runs the TMDb English server list and compatible registered English on-demand providers concurrently. The registered candidates are SFlix, StreamingCommunity English, MKissa, Ridomovies, Anikoto and, for series, AnimePahe. Each needs separate live verification. IPTV and unregistered adapters are excluded. English catalog language does not guarantee an English audio track.

Use the two approved movie and episode cases above. Confirm that a failed lookup leaves other providers available, a later match does not interrupt playback, and a manual choice is honored. Confirm the selected episode title and season before recording a pass. The TV acceptance gate remains open.

## Audio language acceptance

After generating the dual-audio fixtures, include `audioFallback` in the instrumentation
modes. The first episode source has only Italian. The second has Italian marked
default plus English. Expect one language rejection, two playback attempts, and
confirmed playback on the English track of the second source.

For a live Teen Titans episode, set English as the preferred series audio. Check
that Italian-only sources do not start sustained playback. Verify that a source
with both languages selects English, and that an English commentary track alone
cannot qualify Italian dialogue. If no match is found, expect a manual list with
reported languages. Unknown tags are unverified. Confirm a manual choice plays.
Repeat on a non-English original to check that original dialogue is accepted.

## Source recovery acceptance

1. Play an episode with matching preferred dialogue for at least ten seconds of sustained progress. Reopen the app and select another episode of that series. Expect the last confirmed provider and server to get priority if available. Changing the preferred language or series must use a separate preference. Only opaque identifiers are stored.
2. Delay the preferred lookup. Automatic resolution gives it 1.5 seconds before starting one backup and caps each cooperative lookup at eight seconds. A successful fast lookup should avoid the second request. Manual server choices remain exclusive.
3. With two compatible sources, play past one minute, rewind and interrupt the source. Check that TV and mobile resume near the new position even when a replacement fails before its first frame. Verify the next episode starts with its own progress.
4. Simulate a source with no first frame and one with stalled progress. Provisional automatic watchdog thresholds are 15 seconds and 12 seconds respectively, excluding pauses and background time. Record physical timings before tuning.
