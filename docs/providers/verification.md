# StreamFlix and KidFlix provider verification

Reviewed December 13–14, 2026. Both TV variants use the shared code at `90490ec39b19302d603ab033f538bcfafadb9084`. The starting revision was `6ca03a14e56cf56c55cadbe82eb1538cf3f4a833`. The historical `kidflix` branch stays at `a80ddce4f0a3674f977e932c0af1b299b0fa0eeb`. Its extractor directory differed in StreamWish, and its provider directory differed in AniWorld, AnimeWorld, SerienStream and Provider. Neither edition is built from that historical branch. The December 13 scope supersedes earlier requests for presentation work and separate branch builds.

## Reading the register

[register.tsv](register.tsv) has 230 rows. Run `python docs/providers/check_register.py` from the repository root. It checks all 85 provider and 89 extractor Kotlin files, all 68 static catalog registrations (63 classes) and 100 extractor registrations, including nested adapters. TMDb is instantiated by locale outside the static catalog map. KidFlix starts with English TMDb. The registry includes 39 general catalog classes, 18 anime classes and 15 live classes. Additional rows separate APIs, aliases, transport adapters, helpers and title maps. A row does not imply a new source.

* Paths are relative to `app/src/main/java/com/streamflixreborn/streamflix` unless they start with `app/`. Revision identifies the last file commit. ContractEdit is a code-history lead from request annotations, model fields, routing or matching changes, supplemented by the reviewed fixes. For unverified services the last meaningful remote API change is unknown. Dates and git matches do not establish currency.
* Upstream compares whole files to [BLACKBOXandroid/streamflix at cd9c98c9](https://github.com/BLACKBOXandroid/streamflix/tree/cd9c98c9fc5e9045fb70df78a0cccf0f6378cb07) under Apache 2.0. At baseline 62 extractor files were identical, 23 differed and four were local. No upstream extractor file was absent. No outside implementation was imported. The blocked upstream described in the assignment was excluded.
* S and K denote editions. K fallback means eligible for the shared search by media type, subject to policy, availability and interaction guards. Consumers are static references, including imports and registry edges. Direct means no separate registry entry was found. No reference found means no other main Kotlin class named the class. This does not rule out reflection. Formats and track terms are source indicators. Locale describes a catalog, never proof of an audio track. A dash indicates no local evidence. Failure entries describe risks, not measured live incidents.
* The eight VERIFIED entries cover internal contracts only. 179 entries lack sufficient end-to-end evidence, 36 are outside VOD scope, four need configuration and three historical media maps lack authorized test media. NOT VERIFIED retains the existing integration pending supported documentation or fixtures. No external service is certified working from these tests. The register does not establish an exhaustive external API change history.

## Findings and decisions

Doramasflix commits 451e170e, 82ef90db, b6361988 and 31ba6a20 and the identity, paging, model and filmography tests distinguish native records from metadata IDs, stop repeated pages, and reconcile rather than guess. The provider uses structured GraphQL responses and retains separate localized metadata helpers. The same design informs the following changes.

* Shared lookup now passes native IDs in both the method argument and the nested media model. Cuevana, Pelisplusto, Doramasflix and Ridomovies read nested IDs. Search deduplicates native records, rejects ties and declines more than two distinct same-title candidates. A valid match beyond this bound can be missed. Spanish aggregation uses the same checks and retains resolver ownership. Server deduplication includes the source and owner label. Primary and fallback failures remain separate from successful validation.
* TMDb normalization preserves non-Latin letters. A year is inferred from a trailing bracketed year, so a title such as 1984 still works. Exact normalized ties, shorts, positive partial word scores and conflicting years cannot win by list order. Rating caches keep up to 512 positive results per media type and retry unresolved ratings. Movie and series Wikidata IDs are cached separately. Seasons reject duplicate identities and cross-season rows. Season zero is covered. KidFlix shares cancellable HTTP handling for TMDb and TVmaze. Missing or mismatched pages cannot silently advance the cursor. Eligibility, networks, shelves and artwork presentation were left in place.
* Ridomovies propagates cancellation, authorization and throttling through optional metadata paths, recognizes HTTP-date cooldowns and rejects conflicting TMDb IDs during slug reconciliation. Linked archive metadata ignores deprecated statements and repeats, caps lookups at five distinct items and rejects conflicting episode codes. A matching metadata identifier grants no playback rights.
* Dispatch checks parsed hosts, alias ownership and path boundaries. Explicit rotating patterns inspect the host only. Unique server labels still support mirrors. This can reject previously guessed mirrors. 2Embed favors an explicit player frame and rejects conflicting IDs or ambiguous frames. No required 2Embed API key was identified in the checked-in request path. No public contract was confirmed. VixSrc now uses exact language tags for HLS forced selection, preserves quoted attributes, avoids logging source paths and only retries an actual 410 in that branch. Existing interactive restrictions remain.
* StreamFlix keeps the original language before English on TMDb. KidFlix reverses that preference. The HLS helper preserves other audio choices and prefers ordinary renditions over audio description where available. Saved server subtitle choices are applied to copies. Explicit off, forced and ambiguous label cases have fixtures. Existing Media3 series overrides remain untouched. Provider language is still used as a request preference on some paths. Actual track availability requires player inspection.
* SubDL sends IMDb when available, otherwise title and available year, requests single episodes and checks result identity and ranges. OpenSubtitles checks returned identifiers and coordinates. Archives use isolated temporary files and bounded, cancellable transfers. Ambiguous packs are rejected. SDH and FPS fields are retained where provided. The application has no reliable release hash or timeline for every source. The tests check preserved text and timecodes, not release synchronization. Sparse or ambiguous responses may yield fewer choices.
* Public file adapters now validate inputs. Pixeldrain no longer labels every file MP4. pCloud supports explicit folder file IDs, checks API results and retains up to three returned hosts. Do not use download-link resolution for bulk crawling. The legacy Drive player request contained a hard-coded key. It was replaced with Drive v3 metadata, canDownload and a video MIME check. The optional API key is read from the app-private no-backup file `drive-api-key` in each installation. No key ships for this adapter. Only the metadata call receives the key. Browser confirmation pages cannot be assumed to be playable streams. No account flow was added.
* TMDb continues to support an application key or user override. An embedded client configuration is recoverable from a debug APK. Keep builds private and restrict keys at the service. SubDL uses the existing user setting. The Rabbitstream base endpoint and optional native Uprot configuration were absent. No keys were recovered or borrowed. Existing unrelated adapters have not undergone a comprehensive security review.

## Coverage decisions and references

The reference codes below apply to the register, reviewed December 13–14. Unmarked hosts have no independently established supported contract in this review. Existing aliases, the five subclasses of GenericPackedSourceExtractor, live TV, anime APIs and bundled title maps are not additional general movie catalogs. No new service was enabled. Existing public file adapters fill file transport gaps without solving title identity by themselves.

| Code | Interface evidence and limit |
|---|---|
| D | Repository Doramasflix GraphQL models, pagination and provider tests. Live schema unverified. |
| T | [TMDb application authentication](https://developer.themoviedb.org/docs/authentication-application), [multi-search](https://developer.themoviedb.org/reference/search-multi), [season details](https://developer.themoviedb.org/reference/tv-season-details), [discovery](https://developer.themoviedb.org/reference/discover-movie), [watch providers](https://developer.themoviedb.org/reference/movie-watch-providers), [limits](https://developer.themoviedb.org/docs/rate-limiting). Catalog and regional availability do not assert playback. |
| V | [TVmaze lookup and episode list](https://www.tvmaze.com/api). Existing artwork client uses external show IDs and episode coordinates. |
| W / IA | [Wikidata P724](https://www.wikidata.org/wiki/Property:P724) and [Archive metadata](https://archive.org/developers/md-read.html). Metadata only. |
| H / R | [HLS rendition flags](https://www.rfc-editor.org/rfc/rfc8216#section-4.3.4.1) and [Retry-After](https://www.rfc-editor.org/rfc/rfc9110#name-retry-after). These standards do not verify a host contract. |
| S | [SubDL search](https://subdl.com/api-doc). Account key required. OpenSubtitles uses a separate legacy contract whose currency remains unverified. |
| G | [Drive downloads](https://developers.google.com/workspace/drive/api/guides/manage-downloads), [public access](https://developers.google.com/workspace/guides/create-credentials), [key handling](https://cloud.google.com/docs/authentication/api-keys-best-practices). No configured test account. |
| P / X | [pCloud public download](https://docs.pcloud.com/methods/public_links/getpublinkdownload.html) and [Pixeldrain API](https://pixeldrain.com/api). Only synthetic identities and JSON were tested. |
| Candidate | [Jellyfin](https://jellyfin.org/docs/general/clients/codec-support/) can serve user-managed titles and multiple tracks. No authorized server, library mapping, privacy configuration or token lifecycle was supplied. Device support and transcoding cost depend on that server. Adding account setup was outside scope. |
| Candidate | Amazon Drive and Dailymotion legacy adapters lack a verified supported replacement here. A public player page or an undocumented host alias did not justify adding a direct transport. No alternate access path was used. |

## Reproduction and evidence

Use an offline Gradle 8.14 cache, JDK 17, Android SDK 36, build tools 35.0.0, and a private local.properties with APP_LAYOUT=tv and the approved application configuration. Supply the existing debug signer through local Gradle signing properties. Run the following tasks without CI.

```sh
gradle --offline --max-workers=2 -Pkotlin.compiler.execution.strategy=in-process \
  :app:testStreamflixDebugUnitTest :app:testKidflixDebugUnitTest \
  :app:assembleStreamflixDebug :app:assembleKidflixDebug
python docs/providers/check_register.py
python docs/providers/media_fixture.py
```

This run used Linux, OpenJDK 17.0.21.1, Gradle in-process Kotlin compilation, 3900 MiB heap and FFmpeg 7.1.6. The initial wrapper download was unavailable. The local SDK and cache worked without dependency changes. Unit test counts are per edition and include shared cases twice. The original 116 and 136 tests were restored from cache, then rerun with the benchmark added. A build in progress during test edits reproduced three failures against older compiled classes for HTTP categories, native IDs and duplicate titles. A separate fixture initially referenced an unavailable HTTP server module. The committed loopback ServerSocket version compiles on this classpath.

| Fixture or check | Evidence and boundary |
|---|---|
| CatalogContractTest, MetadataPolicyTest, KidMetadataTest | Synthetic seasons, season zero, malformed and duplicate coordinates, missing credentials, retry dates, interrupted lookups, Unicode collisions, title years, bounded rating cache and page cursors. No production dataset. |
| MatchedSourcesTest, ExtractorDispatchTest, PlayerFrameTest | Proxy providers receive native IDs. Duplicate titles, misleading hosts, ambiguous aliases, placeholder frames and conflicting IDs are rejected. |
| FileContractTest, SubtitleContractTest | Synthetic Drive, Pixeldrain, pCloud and SubDL records. A loopback 302 returns ZIP bytes with Korean text and timecodes. A second endpoint holds a response while cancellation runs. No online account used. |
| HlsAudioPreferenceTest, FailureTest, MetadataPolicyTest | Mixed languages, missing language, AD, SDH, quoted attributes, forced flags, saved selection, off and edition order. HTTP 401/403, 404/410, 429, 500, timeout, transport, metadata and cancellation classifications. |
| FlightTest, DiscoveryReuseTest, PlaybackRequestSessionGateTest, PlaybackConfirmationTrackerTest | 32 overlapping refresh callers share one provider call. A subsequent empty-result lookup makes a new call. Rapid changes reject stale publications. Continuous play, pause and discontinuity use simulated time. |
| Existing Doramasflix, KidPolicy, channel, carousel and other suites | Existing policies and model tests reran. Source comparison found no edits to resources, manifests, navigation, layouts, focus, splash, visual components, provider registry or KidPolicy. PlayerViewModel changes carry subtitle identity and preferences only. No physical TV, emulator or screenshot comparison was available. |

The incident labels Hexed, Dead-End Job, Numberblocks, Sonic X and Spider-Man guided checks of remake years, exact episodes, mapped series IDs, conflicting codes and shorts. Prior reported HTTP failures did not include sufficient response evidence to identify a single cause. Live title access, dub availability, real provider success rates, first-frame display and sustained device playback remain unverified. A server passing Media3 TRACKS_SELECTED remains a prepared candidate. The existing first-frame and ten-second confirmation paths are separate.

## Measurements

Values are median / nearest-rank p95 in milliseconds. The benchmark uses the lower central sample for even counts. Reproduce the baseline with the same ProviderBenchmarkTest and CatalogProbeTest copied into the test source set at 6ca03a14. CatalogProbeTest uses reflection to accommodate changed visibility. The first baseline probe used the class name CatalogProbe with the same method body. Timings include JVM scheduling noise and have no Internet component.

| Operation | Baseline | Final |
|---|---:|---:|
| Score 20 catalog candidates, StreamFlix | 0.378 / 0.875 | 0.238 / 0.373 |
| Score 20 catalog candidates, KidFlix | shared baseline only | 0.166 / 0.365 |
| Native search and server lookup, StreamFlix | 2.123 / 2.177 | 2.110 / 2.176 |
| Native search and server lookup, KidFlix | 2.114 / 3.267 | 2.129 / 2.214 |
| Discovery with 16 consumers, StreamFlix | 2.845 / 4.622 | 2.694 / 3.086 |
| Discovery with 16 consumers, KidFlix | 2.708 / 3.590 | 2.886 / 4.435 |
| Invalidate to completion, StreamFlix | 0.430 / 3.105 | 0.291 / 2.841 |
| Invalidate to completion, KidFlix | 0.295 / 3.362 | 0.511 / 3.346 |

Catalog scoring used 20 warm-ups and 200 measured pages with no HTTP calls. The intermediate Unicode matcher at 29bce361 took 0.487 / 1.047 ms. Reusing patterns brought the measured cost below the baseline while the shorts and wrong-year candidates both scored zero. No server response time is inferred.

The other operations used five warm-ups and 50 measurements each. A proxy provider slept 2 ms in getServers. Each run made 55 searches, 55 lookup calls and 55 discovery batches. Additional calls came from invalidation racing with provider startup. Total server calls including those races were 130 to 118 for StreamFlix and 123 to 125 for KidFlix. The separate 32-consumer test recorded zero duplicate calls. Empty batches produced zero false playable results in 50 measured batches per edition per build. This measures empty-list handling only. Positive playback cache hits and live false-positive rates were not measured. Rating cache tests cover a missed read, a successful hit and eviction. KidFlix median discovery and invalidation were slower in this run. No overall playback speedup is claimed.

The independent [media fixture](media_fixture.py) serves a generated two-second 320×180 H.264 test pattern via loopback HTTP redirects. Two warm-ups and 20 measured runs per format in each pass decoded one full raw frame. These are host-process launch through first decoded frame, not Android preparation or display times. The same FFmpeg path ran twice, with no application code involved.

| Format | Pass 1 | Pass 2 |
|---|---:|---:|
| MP4 | 100.97 / 142.62 | 75.92 / 90.16 |
| HLS | 109.72 / 133.79 | 74.06 / 80.45 |
| DASH | 97.34 / 120.71 | 81.52 / 98.89 |

## Build and delivery

Both test tasks actually ran in the final local build, which took 2m 40s. StreamFlix passed 138 tests and KidFlix passed 160. There were zero failures, errors or skips. The Android SDK lacked platform-tools. No GitHub Actions or device installations were used. Debug signatures verified with apksigner and matched the recorded previous certificate SHA-256 `4e9d809f8db327d2b1c4753ac9757527b8361c77edc7bb6ea8facad797a0dc59`. AAPT confirmed Leanback launchers MainTvActivity and KidFlixActivity. Both APKs are delivered privately in the accompanying response, outside source control.

| APK | Package and version code | SHA-256 |
|---|---|---|
| StreamFlix-TV-Debug-90490ec3.apk | com.streamflixreborn.streamflix.debug (160) | `9d38260fcca107a22689f3d6e9427ab4748eef3adae84012943a9c81cb29dcae` |
| KidFlix-TV-Debug-90490ec3.apk | com.streamflixreborn.streamflix.kidflix.debug (161) | `ccd1ee99d5b90f2ba1829aed5802435a8671068f0f5ca85026adba4130d3aff7` |

## Published revisions through the build

- `f800f63b4746da763eb5d5df801e02269ecef305` Inventory provider and extractor paths and establish repeatable discovery measurements
- `d749eb07a16b3144da66fc7ed3b4f4d7604bc6db` Resolve extractor hosts, alias families and rotating names without first-match ambiguity
- `51fcbd03250778b3e728a5039c128e1366a854bf` Carry native movie, series and episode identities through fallback and retain typed discovery failures
- `59ca0bd68c9c181bbf95fbd74e43d3ae46de93be` Validate TMDb season responses, qualify archive episodes and respect Ridomovies cooldowns
- `db4fbc73378703f54f513553458a9872a0f3f204` Normalize track preferences and select forced HLS subtitles by group and declared language
- `2a0b041fc1960371c7b5ef47275593d68b6d0fc3` Constrain subtitle searches to media identities and cancel bounded, isolated subtitle transfers
- `29d088c3b774592587aab5e97345b7471cdb2c6d` Run subtitle redirect and cancellation fixtures on a portable loopback socket
- `8516cd68b2637b9cae962fe0e61a0df60324897a` Use permission-checked Drive metadata, typed pCloud links and format-neutral Pixeldrain files
- `6d1a952bd160a30a17fedb43ae6adc6fd2ff2bee` Reject ambiguous localized TMDb metadata and isolate disabled subtitle choices and rating caches
- `29bce361269de53ffc73246a1ef875e6aed85593` Reject conflicting 2Embed frames and reuse validated TMDb entity IDs in linked metadata lookups
- `7d44c531ec7d841af39c4d786a1a48fe4228a8d6` Cancel KidFlix metadata calls and require complete TMDb pages before advancing refresh cursors
- `90490ec39b19302d603ab033f538bcfafadb9084` Reuse Unicode title patterns across candidates and benchmark catalog scoring against remakes
