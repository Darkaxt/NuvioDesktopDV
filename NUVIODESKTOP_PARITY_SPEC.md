# NuvioDesktop Personal Fork Parity Specification


## 2026-12-29 Anime reviews, own score labels, scores server, version numbers without a word -> 0.1.45.64
- #151 (docs/ANIME_REVIEWS_SPEC.md): reviews from AniList and MyAnimeList beside Trakt's comments. The numbers come from a public list kept on the device (#184), as the lookup service answered every question with one title.
- #153 (docs/POSTER_SCORES_SPEC.md, stages 1 to 3): score labels drawn by the app, one store for all scores, the shared scores server. #152: outdated rating posters are fetched again.
- #166: versions are <upstream>.<n>; the release title keeps the old form `0.1.45-nuviodv.64` for installed apps up to .63. #167: no line between the player's labels. #185 and the first part of #187: an idle sign-out forgets all settings and keys, also the second time; the case of a sync running meanwhile follows in the next version.
- Tests: GitHub run 52624803775 at 4ce39c29c 3386/0 (20 skipped); live anime run 52611107318 (Frieren 31 reviews by IMDb and by TMDB number). Keys in the diff: 0. No app run.
- Audited by Astra at 4ce39c29c: AUTHORIZE after six rounds (26 findings fixed, 0 declined, deferred #187 #188 to the next version).
- Bump b476e3051 (0.1.45.64, VERSION_CODE 114). Publish run 52626609296 (Windows only) success, upgrade test passed; normal Latest release and first in the list, targeting b476e3051; ProductVersion 1.2.114; MSI sha256 fc59e8415e44973b96c4c26042410dadd3e07e723c2c3e7bb5684d42da9e89f5 matches SHA256SUMS. Packaged AppVersionConfig 0.1.45.64, five config classes present, updater references NuvioDesktopDV.

## 2026-12-28 Media labels larger, at the top left of the player -> 0.1.45-nuviodv.63
- The labels are in the header, level with the buttons, at 30 px art at 1080p and 40 px at 1440p (22 px before) times the badge size setting. Those that do not fit beside the buttons get lines of their own; lines that would reach the Skip button or the title are left out. Hidden with the controls, the info panel, errors, picture in picture and the parental guide.
- Below 1400 px the party pill starts at the left, clear of the buttons (older bug). The player page tests now run in the Desktop test workflow.
- Tests: 19 of 19 player page tests at 9f5ff0824; GitHub run 52217614009 at 8ccc37ff9 passed (host suite and page job), no Kotlin changed after it. TMDB key count 0. Pictures inspected at five window sizes, with party, guide and picture in picture. No app run.
- Audited by Astra at 9f5ff0824: AUTHORIZE after four rounds (7 findings fixed, 0 declined).
- Bump 035a30911 (0.1.45-nuviodv.63, VERSION_CODE 113). Publish run 52218249325 (Windows only) success, upgrade test passed; normal Latest release targeting 035a30911; ProductVersion 1.2.113; MSI sha256 85dedf82dc29b33125420ce0d0f9f5a267a2e39f2cd72d4ac5884253191f07b4 matches SHA256SUMS. Packaged AppVersionConfig 0.1.45-nuviodv.63, five config classes present, updater references NuvioDesktopDV.

## 2026-12-28 Release count past 99, restarted per upstream version -> 0.1.45-nuviodv.62
- The installer version is 1.2.<VERSION_CODE> instead of the count packed into two digits (release 100 could not be built). check_nuviodv_release_version.py holds the name and code against the published tags; the workflow passes the checked code to the MSI build (#139, #140, #142, #143). #141 declined: an unpublished attempt is no upgrade baseline.
- Tests: GitHub run 52204148694 at a59718039: contracts and updater tests passed; 18 contract tests OK locally. The complete host suite was not repeated: no shipped Kotlin changed since run 52189160098. TMDB key count 0. No app run.
- Audited by Astra at a59718039: AUTHORIZE after three rounds (4 findings fixed, 1 declined).
- Bump ebe753a67 (0.1.45-nuviodv.62, VERSION_CODE 112). Publish run 52204532110 (Windows only) success, upgrade test from 1.1.1 and 1.1.4451 passed; normal Latest release targeting ebe753a67; ProductVersion 1.2.112; MSI sha256 c459fcd22901e2fa6b41f70d27099485289c1d0ab845c92bfbbfe34f5cbd15e2 matches SHA256SUMS. Packaged AppVersionConfig 0.1.45-nuviodv.62, five config classes present, updater references NuvioDesktopDV.

## 2026-12-28 Fork code moved out of upstream's files -> 0.1.45-nuviodv.61
- No change in behaviour intended. Own texts, player badge helpers and the own parts of the player screen and main screen are in their own files (NUVIODV_MAINTENANCE.md, "Where our code goes"); SVP status text comes from SvpFacts only (#68). Lines differing from upstream: strings.xml 139 -> 9, MainAppContent.kt 83 -> 33, PlayerScreenRuntimeUi.kt 118 -> 72, controls.js 288 -> 239.
- a5c82db27 (#138): a contract test checks that every file the player page loads is exported.
- Tests: GitHub run 52189160098 at c7297b09d 3119/0 (17 skipped); after it only documentation and contract tests changed; 13 contract tests OK. TMDB key count 0. No app run.
- Audited by Fable at 4bd559a76: AUTHORIZE (1 maintenance finding fixed, 0 declined).
- Bump ee4e93265 (0.1.45-nuviodv.61, VERSION_CODE 111). Publish run 52190375577 (Windows only) success; normal Latest release targeting ee4e93265; MSI sha256 68bb8ec4eb72d5d15ceb89d33a8359eba422e227c7fdb3311d8a531fe1453d38 matches SHA256SUMS. Packaged AppVersionConfig 0.1.45-nuviodv.61, five config classes present, updater references NuvioDesktopDV.

## 2026-12-27 Trakt comments translated on the computer -> 0.1.45-nuviodv.60
- #108 (docs/COMMENT_TRANSLATION_SPEC.md): comments in other languages are translated in the title page's row and in the sheet with translateLocally and Mozilla's packs; the text never leaves the computer. Paragraphs of a comment are kept.
- Tests: GitHub run 52157361441 at e3cc70676 3117/0 (16 skipped) with the live translator (Malayalam to English, a mixed comment, Portuguese to German); 12 contract tests OK. TMDB key count 0. No app run with real comments.
- Two host tests failed now and then and were corrected, no shipped code involved: animated pictures need not show their first frame at the same moment, and a wheel step the other way is sent only after the row has stopped.
- Audited by Astra at e3cc70676: AUTHORIZE after three rounds (9 findings fixed, 0 declined).
- Bump 1c3e16c06 (0.1.45-nuviodv.60, VERSION_CODE 110). Publish run 52158485818 (Windows only) success; normal Latest release targeting 1c3e16c06; MSI sha256 bbb578cb4338f30bd84b9de7a4e33530e319b5e6c91fcd2541c76769f35f34b2 matches SHA256SUMS. Packaged AppVersionConfig 0.1.45-nuviodv.60, five config classes present, updater references NuvioDesktopDV.

## 2026-12-27 Enhancements menu with a choice per feature -> 0.1.45-nuviodv.59
- #109, #110, #111 (docs/ENHANCEMENTS_MENU_SPEC.md): Auto / Off / On for each feature while watching, SVP Off with FSRCNNX On, advice from live performance inside the column only, target frame rate, Show original.
- Tests: GitHub run 52150235540 at 5f95420f4 3098/0 (16 skipped); page tests 16/16 (no page file changed after them); 12 contract tests OK at 5f95420f4. TMDB key count 0. The retry of a partly removed RTX filter was only read. No app run.
- Matching frames, shrunk to 56% and enlarged by the shipped player library: FSRCNNX keeps the most detail, EWA Lanczos Sharp with anti-ringing the fewest halos (figures in the menu's specification).
- Audited by Astra at 5f95420f4: AUTHORIZE after three rounds (16 findings fixed, 0 declined).
- Bump 8ff83f5b1 (0.1.45-nuviodv.59, VERSION_CODE 109). Publish run 52151650077 (Windows only) success; normal Latest release targeting 8ff83f5b1; MSI sha256 e2e21f2faee1f94f9f488b711e0a283659aa9b5aafa6f7972185af10cd59a51b matches SHA256SUMS. Packaged AppVersionConfig 0.1.45-nuviodv.59, five config classes present, updater references NuvioDesktopDV.

## 2026-12-27 Upstream Dev 56d73f7df, chosen app icon kept after updating -> 0.1.45-nuviodv.58
- Merge ae0d0162a of upstream 56d73f7df: 5777d3455 keeps the chosen icon on the Windows shortcuts after an update; 56d73f7df is macOS only.
- db5d5615c (#112): each shortcut gets its own icon back, if that icon file still exists.
- Tests: GitHub run 52132301858 at ae0d0162a 3076/0 (16 skipped); 12 contract tests OK at db5d5615c. TMDB key count 0. No app run.
- Audited by Astra at db5d5615c: AUTHORIZE (1 finding fixed, 0 declined).
- Bump d3d9f4209 (0.1.45-nuviodv.58, VERSION_CODE 108). Publish run 52141507137 (Windows only) success; normal Latest release targeting d3d9f4209; MSI sha256 c2e79773f1f30c1a531e71b8b1b9a3b39668c15b9d47d52ac86a0f001cc05b73 matches SHA256SUMS. Packaged AppVersionConfig 0.1.45-nuviodv.58, five config classes present, updater references NuvioDesktopDV.

## 2026-12-27 Trakt sign-in and torrent retry follow-up -> 0.1.45-nuviodv.57
- 5db938417: an accepted Trakt sign-in stays busy after a profile switch until its account is loaded; a sign-out ends here before Trakt answers; Retry on a torrent no longer opens the stopped stream (shared part of NuvioMobileDV #91, #94 to #97). 4bcb6f65e: a missing status text cannot leave a sign-in or sign-out unfinished (#106).
- Tests: GitHub run 52035647163 at 4bcb6f65e 3076/0 (16 skipped); the contract tests were not run again, no script changed since .56. TMDB key count 0. No app run.
- Audited by Astra at 4bcb6f65e: AUTHORIZE (1 finding fixed, 0 declined).
- Bump 872256a34 (0.1.45-nuviodv.57, VERSION_CODE 107). Publish run 52036689194 (Windows only) success; normal Latest release targeting 872256a34; MSI sha256 381c5e6774c13ce563c7a776fb048a64d3bab3aea93adcc3baf2d9e88607234b matches SHA256SUMS. Packaged AppVersionConfig 0.1.45-nuviodv.57, five config classes present, updater references NuvioDesktopDV.

## 2026-12-27 Upstream Dev 1dc9690ce, Trakt sign-in and torrent retry -> 0.1.45-nuviodv.56
- Merge e04da89b7 of upstream 1dc9690ce: subtitle fonts are loaded again when switching between imported ones.
- 8200b10e8 (#96), e74ece3ec (#97) and 91033c19e (#98 to #105): one Trakt sign-in is in charge at a time, late answers stay with the profile that asked, and a failed torrent can be tried again.
- Tests: GitHub run 52032709363 at 91033c19e 3074/0 (16 skipped); 12 contract tests OK. TMDB key count 0. No app run.
- Audited by Astra at 91033c19e: AUTHORIZE (8 findings fixed, 0 declined).
- Bump 97b5217a4 (0.1.45-nuviodv.56, VERSION_CODE 106). Publish run 52033555687 (Windows only) success; normal release targeting 97b5217a4; MSI sha256 5fb8a0a5a3b7be875c89cd6566666a3c0758904af6139ed74625e8856f1d7c7b matches SHA256SUMS. Packaged AppVersionConfig 0.1.45-nuviodv.56, five config classes present, updater references NuvioDesktopDV.

## 2026-12-26 Accounts, lists and add-ons stay with their profile -> 0.1.45-nuviodv.55
- Ported from NuvioMobileDV and extended by the audit (#83 to #94): debrid accounts, Trakt changes, library changes, add-on and plugin syncs stay with the profile they started on; deleting a profile removes its stored accounts.
- Trakt lists: TraktLibraryLedger.kt holds what Trakt confirmed, which lists it really sent, and the changes on their way. An unread list is never taken for an empty one. A list picker sends only what was changed, and sends a list again after its save failed.
- Tests: GitHub run 51875673910 at 0b11e6087 3054/0 (16 skipped); 12 contract tests OK at bb0759fc1, no script changed since. The picker wiring, the click-time profile token and #87, #89, #93 were only read. No app run.
- Audited by Astra at 0b11e6087: AUTHORIZE after four rounds (12 findings fixed, 0 declined).
- Bump e97361404 (0.1.45-nuviodv.55, VERSION_CODE 105). Publish run 51876427845 (Windows only) success; normal Latest release targeting e97361404; MSI sha256 5edf76f17258ce6f8126d87d85acd0f21717b9319a9c9e972edd118113a7d1ff matches SHA256SUMS. Packaged AppVersionConfig 0.1.45-nuviodv.55, five config classes present, updater references NuvioDesktopDV.

## 2026-12-26 Next-episode card and filter-row drags -> 0.1.45-nuviodv.54
- c312ca951 and 344b03f9f: one press owns a drag; a cancelled, secondary or unrelated contact does nothing; a release beyond the tap slop counts as a drag (#80, #81, #82). The gesture code is in player-ui/pointer-gestures.js.
- Tests: 19 gesture tests at 344b03f9f; GitHub run 51864131612 at c312ca951 3036/0 (16 skipped), and only the gesture code and its tests changed after it. No app run.
- Audited by Astra at 344b03f9f: AUTHORIZE (3 findings fixed, 0 declined). This also covers the audit deferred for .53.
- Bump 699adc51f (0.1.45-nuviodv.54, VERSION_CODE 104). Publish run 51866165183 (Windows only) success; normal Latest release targeting 699adc51f; MSI sha256 28d3bad0343dbecf64063b694177e0a12932a4b7c91fe5cd65256f47d7a5b869 matches SHA256SUMS. Packaged AppVersionConfig 0.1.45-nuviodv.54, five config classes present, updater references NuvioDesktopDV.

## 2026-12-25 Upstream Dev 92357078f -> 0.1.45-nuviodv.53
- Clean merges 44d73e500 (503703ab5) and ea100d8ac (92357078f): AutoSync passes the add-on's HTTP headers to its libmpv reader, touch dragging of the player's filter rows and next-episode card, subtitle outline width in the player, native crash reports on the next launch.
- The crash reports stay off in this fork: no SENTRY_DESKTOP_DSN, so no session file is written and nothing is sent. The packaged SentryConfig holds no address.
- Ours: bd58fe6b8 (a known IMDb number survives a failed later request; a timed-out poster lookup does not hold a card again on each return; same code as NuvioMobileDV e2acb52a5).
- Tests: GitHub run 51857035679 at ea100d8ac 3036/0 (16 skipped); 12 contract tests OK. TMDB key count 0. No local install, no app run.
- Audit deferred to 20261226T225125Z: quota (range 818ff2f67..86a0e45c1). Points for that audit: idle=once in LibmpvSpotReader still ends after one file or a failed load; the drag code with mouse, touch and pen; headers reach mpv unchanged; no crash data leaves the fork; the RPDB lookup rules above.
- Bump 86a0e45c1 (0.1.45-nuviodv.53, VERSION_CODE 103). Publish run 51857745521 (Windows only) success; normal Latest release targeting 86a0e45c1; MSI sha256 2ae5c68cbcde864d1d11932c2255cbb86d14769eabdee84fcae2c41b219a2fca matches SHA256SUMS. Packaged AppVersionConfig 0.1.45-nuviodv.53, five config classes present, updater references NuvioDesktopDV.

## 2026-12-23 Upstream Dev 1d282e566, safe Windows upgrades -> 0.1.45-nuviodv.52
- Merge e2298b269 of upstream 1d282e566. jpackage's MSI registered the install folder for recursive deletion, so an upgrade or uninstall also deleted unrelated files in it; every NuvioDV release up to .51 had this. The MSI is now changed after packaging (native/windows/installer/prepare-msi.ps1) and upgrade.dll removes the old registration before the old product goes; setup stops if it cannot. The install folder must be named NuvioDV.
- Fork differences to keep on later merges: upgrade code, registry key SOFTWARE\Darkaxt\NuvioDV, file names NuvioDV-*, and WixCA stays in the MSI because the "Launch NuvioDV" checkbox uses it (upstream deletes it).
- 347397fff: REINSTALLMODE=amus. The old product is now removed after costing, so a bundled file with a lower version than the installed one would have gone missing (#79).
- test-upgrade.ps1 runs in every Windows release build before the upload. Our shortcuts write to HKCU, so the HKLM key is gone after an upgrade (818ff2f67; publish run 51358007324 stopped on that wrong test assumption, nothing published).
- Tests: GitHub run 51236119752 at e2298b269 3007/0 (16 skipped); the later commits touch no Kotlin. Upgrade test from 1.1.1 and 1.1.4451 passed in runs 51359594324 and 51360668289: jpackage fixtures, not the published .51 MSI. TMDB key count 0. No local install, no app run.
- Audited by fable at 818ff2f67: AUTHORIZE (1 finding fixed, 1 nit declined).
- Bump dbbfec5de (0.1.45-nuviodv.52, VERSION_CODE 102). Publish run 51360668289 (Windows only) success; normal release targeting dbbfec5de; MSI sha256 b612b3f91ba105de07480a074cb915611053f439a00486ce5f2cf959b74596fc matches SHA256SUMS. Packaged AppVersionConfig 0.1.45-nuviodv.52, five config classes present, updater references NuvioDesktopDV.

## 2026-12-22 RPDB posters by IMDb number -> 0.1.44-nuviodv.51
- Owner report: the anime Red River showed another show's cover. RPDB matches some new TMDB titles to another show (tmdb/poster-default/series-314054 is a Greek series); asked with the IMDb number from TMDB external_ids it is right. Measured: 5 of 40 anime of the season wrong, 1 of 40 new movies, 0 of 40 popular series (#76).
- 4eddf9d55 + 63fe89856: RpdbImdbIds looks the number up first (8 requests at once, a card waits 3 s at most, no-number answers kept 5 minutes); without a number the TMDB address as before. Landscape cards send no request (#77, #78).
- Accepted for a later version of both apps: a failed second request can replace a known number for up to 5 minutes (RpdbImdbIds.find); a card waits 3 s again on each return while TMDB hangs.
- Tests: GitHub run 51103493272 at 63fe89856 3004/0 (16 skipped). The run before it failed only in ShelfRowTest (vertical wheel), which now waits for the page to move. TMDB key count 0. No app run.
- Audited by fable at 63fe89856: AUTHORIZE (3 findings fixed, 4 nits accepted).
- Bump 831c863c7 (0.1.44-nuviodv.51, VERSION_CODE 100). Publish run 51105481746 (Windows only) success; normal release targeting 831c863c7; MSI sha256 bfb1d81131542c837de102e3306cbc316decde4772a9a354dbdb1ad7922de8bf matches SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.51, five config classes present, updater references NuvioDesktopDV.

## 2026-12-22 Upstream Dev 7ecfd69ec -> 0.1.44-nuviodv.50
- Merge 6a3a4e784 of upstream 7ecfd69ec (234 commits): Trakt sync engine, Simkl rewatch tracking, library statuses, subtitle sync panel, chapter skip titles, MDBList v2 scrobbles, usenet formatting, Slovenian, NuvioDesktop user agent. Three hand-resolved files, both sides kept: strings.xml, MainAppContent.kt, SubtitleModal.kt.
- f00668be3: late MDBList scores no longer lift the catalog loading pause. f11ea1ccc: no link to copy on media server streams (Android #41); "Ending Credits" keeps the feature-length limit; new workflow nuviodv-desktop-tests.yml.
- The merged module no longer compiles within the 3 GB local Kotlin limit (GC overhead, twice). Run the host suite with `gh workflow run nuviodv-desktop-tests.yml -R Darkaxt/NuvioDesktopDV --ref Dev`; it takes about 7 minutes and keeps the results as an artifact.
- Tests: local desktopTest at the merge 2999/0; GitHub run 51055479922 at f11ea1ccc 3000/0 (16 skipped). TMDB key count 0. No app run, no live Trakt/Simkl/MDBList writes.
- Audited by fable at f11ea1ccc: AUTHORIZE (0 findings, 2 nits accepted).
- Bump f413add2c (0.1.44-nuviodv.50, VERSION_CODE 99). Publish run 51058309566 (Windows only) success; normal release targeting f413add2c; MSI sha256 641e5c88f4e06f808134c8b88a55b358f84503e75afaa4d79007b8ada0c4a30d matches SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.50, five config classes present, updater references NuvioDesktopDV.

## 2026-12-22 Catalog filter and sort bar -> 0.1.44-nuviodv.49
- Owner request: filter catalog pages by score and other metadata. Specification, rulings and ledger: docs/CATALOG_FILTERS_SPEC.md (stage S1).
- 4df6b6d66: genre, year range, age rating, minimum score by rating site, hide watched, sort; remembered per list and profile; MDBList batches for site scores and missing age ratings; a failed page can be retried instead of ending the list.
- 334c3317f: scrollbar and stick scrolls keep their place and lift the loading pause (#74); footer action reachable with the controller (#75).
- Tests: gated desktopTest catalog, mdblist, settings, library, core.ui, profiles 473/0 (1 skipped) at 334c3317f. TMDB key count 0. Seen as a rendered image only; not run in the app or with a controller.
- Audited by fable at 334c3317f: AUTHORIZE (4 findings fixed, 4 nits accepted).
- Bump d69af4a50 (0.1.44-nuviodv.49, VERSION_CODE 98). Publish run 51048978750 (Windows only) success; normal release targeting d69af4a50; MSI sha256 c4bfb6bb2e6bf35a47ef5271f31fdaef36700b8f101b8a69bbbda52e3bc7b392 matches SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.49, five config classes present, updater references NuvioDesktopDV.

## 2026-12-21 RTX super resolution fits the display -> 0.1.44-nuviodv.48
- Owner report after .47: Resident Evil 2026 trailers play audio while the video desyncs and stutters; another title's trailer is fine. Owner has RTX Super Resolution and RTX HDR on.
- Cause (by reading): rtxVideoFilter always used d3d11vpp scale=2, so 4K sources became 8K x2bgr10 + true-HDR frames; the HDR decision read video-params (filter output) and could flip-flop.
- 281de25e2 + 1ca9085b1: no RTX vf at create; at video reconfig the filter comes from video-dec-params with display size: factor = min(display h / source h, display w / source w), none below 1.1, clamp 4, 2x for <=1080p when the display size is unknown (#73).
- Tests: gated build compiled player_bridge.cpp; desktopTest 616/0 at 281de25e2 (up to date at 1ca9085b1). TMDB key count 0. No live run; display-height in physical pixels not yet observed live.
- Audited by fable at 1ca9085b1: AUTHORIZE (1 finding fixed, 0 declined).
- Bump b9dab4115 (0.1.44-nuviodv.48, VERSION_CODE 97). Publish run 50773272632 (Windows only) success; normal release targeting b9dab4115; MSI sha256 5f6d857cd44458ecf42523fdac638949366e7b633c428b420bc2efec753e96b7 matches SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.48, five config classes present, updater references NuvioDesktopDV.

## 2026-12-21 Trailer stutter and duplicate trailer buttons -> 0.1.44-nuviodv.47
- Owner report: a lot of stuttering in the detail-page trailer (4K) and two fullscreen/close button pairs in the trailer sheet.
- Cause: YouTube throttles one open-ended request to about real time. Pinned libmpv (libcurl backend), itag 313 2160p: 1.0 MB/s by default (cache 22 s after 10 s); with curl-max-request-size=10MiB 25.7 MB/s, the whole 112 s trailer cached in 2 s.
- 541434416: trailer player (useYoutubeChunkedPlayback, Windows) and hero trailer set curl-max-request-size=10MiB; desktop sheet drops its own header buttons while the player controls are mounted.
- 775e87ac7: header buttons return while the trailer resolves, loads or failed (#71); expanded trailer shows Exit and handles Escape itself via PlayerControlsState.presentationFullscreen (#72).
- Tests: gated desktopTest playback.* + player.* + core.window.* + settings.* 616/0. TMDB key count 0. No live UI run.
- Audited by gpt-6.3-astra at 775e87ac7: AUTHORIZE (2 findings fixed, 0 declined).
- Bump 5fe0c2313 (0.1.44-nuviodv.47, VERSION_CODE 96). Publish run 50723039328 (Windows only) success; normal release targeting 5fe0c2313; MSI sha256 bd0b3c7d9eb5c180038cc1a36700c157e3a30092805553ef8549f0e719dae891 matches SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.47, five config classes present, updater references NuvioDesktopDV.

## 2026-12-20 Audit fixes: presentation-aware budgets, single instance -> 0.1.44-nuviodv.46
- 947152f4d: #65 forget learned limits + no repeated breach once the estimate drops, #66 switch/toggle status composed in showSwitchState(), #67 single instance (later start hands its arguments to the running one).
- e448add85: DesktopPresentation.hostPresenting() (main window shown and not minimised, session not locked via user32 OpenInputDesktop/SwitchDesktop) gates SVP and AnimeJaNai budget judgments; mpv's vsync estimate stays a backstop (#65). Instance lock in %LOCALAPPDATA%/NuvioDV/instance, outside the folder sign-out wipes (#67); icon-change restart releases the lock first (#69). Same-stream restart after a failure retries interpolation; failure text survives the switch.
- 4873d2f79: picture-in-picture counts as presenting (#70); lock retry 300 ms.
- Tests: gated desktopTest playback.* + player.* + core.window.* + settings.* 616/0. TMDB key count 0. No live UI run; lock probe not run on a locked session.
- Audited by gpt-6.3-astra at 4873d2f79: AUTHORIZE (6 findings fixed, 1 declined: A12 icon-restart launch failure, rare).
- Bump 68b092901 (0.1.44-nuviodv.46, VERSION_CODE 95). Publish run 50686090289 (Windows only) success; normal release targeting 68b092901; MSI sha256 5c532eb21c264209ff11dab0deff639aeb29ab337063fb62b608d82fc88ec513 matches SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.46, five config classes present, updater references NuvioDesktopDV.

## 2026-12-20 Upstream system tray, Gradle 9.9.4 -> 0.1.44-nuviodv.45
- Upstream NuvioMedia/NuvioDesktop Dev 1e3982b6a (Windows close-to-tray, off by default) merged as 08ed3c3bd; fork tweak: tray tooltip "NuvioDV". No fork file touched by the merge; player_bridge.cpp unchanged.
- Gradle wrapper 9.9.4 (5b31798d4; official distributionSha256Sum b2e94884...33de9f9b, official 9.9.x wrapper jar 621008af...), toolchain request weekly-20261219-nuvio-gradle.
- Tests: gated desktopTest playback.* + player.* + core.window.* + settings.* 615/0 on Gradle 9.9.4. TMDB key count 0.
- Audited by Fable at 08ed3c3bd (covering .42-.44 and this release): AUTHORIZE (0 blockers; shoulds #65, #66, #67 and nits fixed in the next release).
- Bump ab2c81475 (0.1.44-nuviodv.45, VERSION_CODE 94). Publish run 50681834442 (Windows only) success; normal release targeting ab2c81475; MSI sha256 db3e2e26646ca8a9090063b864432b2bf4c3642f3c731d2392cad51cc4d81237 matches SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.45, five config classes present, updater references NuvioDesktopDV.

## 2026-12-19 SVP crash on filter re-initialisation -> 0.1.44-nuviodv.44
- Owner report: another crash while loading (no manual seek), with SVP updated. Dumps NuvioDV.exe.47036/52660 fault at the same place, svpflow2_vs.dll 4.7.0.325 +0x3a1e1 (the plugin files were not changed by the update). Disassembly: GetEnvironmentVariableA("__SVP_BINARY_CACHE") -> strtoull -> dereference. svpflow2 stores its GPU kernel-cache address in that process variable at SmoothFps creation; mpv tears the script and plugin down on every vf_vapoursynth re-initialisation, so the address dangles and the next creation reads freed memory (intermittent). Smoke test in SVP's own VapourSynth: the variable is set (13-digit address) at each creation; clearing it first works.
- 0b4b822a2: the generated script clears __SVP_BINARY_CACHE (ctypes SetEnvironmentVariableW) before loading the plugins. #64 commented with the root cause.
- Tests: gated desktopTest playback.* 78/0. TMDB key count 0. Audit pending (deferred task 20261220T080500Z covers this range).
- Bump bf70215b7 (0.1.44-nuviodv.44, VERSION_CODE 93). Publish run 50445171102 (Windows only) success; normal release targeting bf70215b7; MSI sha256 fe19bd9a7dcc61db7e020f5c78f3b776ab364010f3f1b6d75ac88c6a77b04ba1 matches SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.44, five config classes present, updater references NuvioDesktopDV.

## 2026-12-19 Per-video interpolation switch, advisory warning, 4K pel 1 -> 0.1.44-nuviodv.43
- Owner request: never decide on his behalf that interpolation is "not sustainable"; give an in-video toggle, or a warning with the latest evaluation suggesting turning it off. 758bb0994: learned breaches only lower the target (no Skip at the lowest divisor); the Enhancements panel has an Interpolation switch for the current video (off removes the filter, on re-evaluates and retries after a failure; a same-stream retry keeps the choice, a new stream starts on); at or above the learned breach the panel shows "Fell behind at N fps (latest breach). Turn Interpolation off for this video if motion stutters." A breach at the lowest target keeps the status Active and does not reinsert. SVP above 1080p uses {pel:1,gpu:1} (1080 keeps pel:2); SvpCapability environment carries SCRIPT_GENERATION script-2, dropping old learned limits.
- Tests: gated desktopTest playback.* + player.* 576/0. TMDB key count 0.
- Audit pending: the deferred "Audit NuvioDesktopDV" task (20261220T080500Z, quota; Astra 22% and Fable 2% weekly) covers this range.
- Bump 5d831d415 (0.1.44-nuviodv.43, VERSION_CODE 92). Publish run 50442647910 (Windows only) success; normal release targeting 5d831d415; MSI sha256 48702e613d84be862972888bd56a65d0ea348c788603855eeeac8ea0e4a81015 matches SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.43, five config classes present, updater references NuvioDesktopDV.

## 2026-12-19 Interpolation budget counts late frames -> 0.1.44-nuviodv.42
- Owner report: loss of fluidity with SVP on 4K Dolby Vision P8 (23.976 -> 41.2 fps). Its metrics record: 259 presentation drops but 4,697 late (vo-delayed) and 1,866 mistimed frames in 534 s; the drop-only live budget never reacted. 0ce4f883d adds a second live monitor (SvpPlanner.lateFrameMonitor): over 5% of frames shown late in two consecutive 3 s windows is a budget breach like a drop breach (lower divisor or skip for that class). Both monitors advance every steady tick and reset together.
- Tests: gated desktopTest playback.* 78/0 (new SvpPlannerTest.sustainedLateFramesBreachButOccasionalOnesDoNot). TMDB key count 0.
- Audit deferred to 20261220T080500Z: quota (request through request_audit, base e0afd5492, head 0ce4f883d; Astra 24% and Fable 3% weekly, both below the floor).
- Bump 2ab972cc4 (0.1.44-nuviodv.42, VERSION_CODE 91). Publish run 50438894268 (Windows only) success; normal release targeting 2ab972cc4, Latest; MSI sha256 fb5c21d36950bc0576e2a30fa518bc760df26aefbbdc830344d3a36e32328fad matches SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.42; the late-frame monitor packaged; Supabase, MDBList, SIMKL, TMDB and Trakt configs populated (values not printed); updater targets Darkaxt/NuvioDesktopDV.
- Open: #64 SVP svpflow2_vs 4.7.0.325 access violation while the VapourSynth script is re-initialised (crash on .41; the owner's SVP was outdated; re-test after the SVP update).
- Not installed locally.

## 2026-12-19 AnimeJaNai prepares during playback, subtitle labels -> 0.1.44-nuviodv.41
- Owner report (the panel asked to close the video for AnimeJaNai): 5e2c298d0 builds a playing stream's missing engine during playback and inserts the filter live when ready (no reload). A running preparation no longer keeps a stream off AnimeJaNai; advance shapes still build only with no video playing. Panel note: "It is prepared now and starts in this video as soon as it is ready."
- Owner report (two identical "English" built-in subtitles): built-in tracks carry mpv's hearing-impaired flag (SDH tag beside Forced). Rows that would read the same (displayed title plus flags, per language) show "Track N". Both pickers (Compose modal and the Windows native picker) share one projection. Cause on the owner's file is unconfirmed (no live track dump).
- Owner report (an AIOStreams "error.[...] TMDB Collections" entry shown as an Unknown subtitle): add-on subtitle parsing skips entries whose id starts with "error.".
- Audit fixes (eaed1b8f5, e0afd5492): a stream owns a LiveRequest for its engine, built ahead of other work during playback, settled once (a failure is shown, not retried or re-queued), published under the native lock, withdrawn on detach or Animation Off, with admission and withdrawal serialized. Builds count as attempted only once started; a closed playback's engine is tried per key and source; success settles pending by key. Budget breaches during a build protect playback but are not learned, and the monitor restarts when the build ends.
- Audited by gpt-6.3-astra at e0afd5492: AUTHORIZE (request nuviodesktopdv-1797647933663, 3 rounds; #56-#63 fixed; maintenance #11, #12, #54 unchanged).
- Tests: gated desktopTest playback.* + player.* 575/0 at e0afd5492 (574/0 at 5e2c298d0). TMDB key count 0 in every staged diff.
- Bump 04d0820dd (0.1.44-nuviodv.41, VERSION_CODE 90). Publish run 50434856527 (Windows only) success; normal release targeting 04d0820dd, Latest; MSI sha256 5442dbd327d5a5087c99715e4e2afec5e81d8a5e19f3ae531fd01ecdb0fe0336 matches SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.41; LiveRequest and the SDH string packaged; Supabase, MDBList, SIMKL, TMDB and Trakt configs populated (values not printed); updater targets Darkaxt/NuvioDesktopDV.
- Long-term goal filed: #55 (fruc_vulkan scene-change and confidence fallback).
- Not installed locally.

## 2026-12-17 Durable store writes, Usenet engine MSI check -> 0.1.44-nuviodv.40
- #26 (e3d5a6517): a DesktopStorage store whose last write failed writes again with its next change, even an identical value; Store.commitString acknowledges a write or throws and restores the old in-memory value, and Usenet source saves use it. #50, #52 (7f7eb6967): Usenet delete sheets close only on a saved removal; window geometry is one store write.
- #27 (0fc9b2e6f): the Windows MSI check requires native/windows/nuvio-usenet.exe in the app jar and compares its SHA-256 to the windows-x64 pin in composeApp/build.gradle.kts (exercised by this publish); the release contract test no longer pins 0.1.42. The fruc_vulkan -15 fallback reason no longer repeats "video output".
- #25 withdrawn: the slot-reconciliation commit 7dcfbda26 (branch nuviodv-25-profile-identity-wip) was taken out after the audit showed slot reuse needs a profile-identity redesign (requirements in #25; #47, #48, #49, #51 deferred with it; #44-#46, #53 closed as not shipped).
- Audited by gpt-6.3-astra at ca1958814: AUTHORIZE (request nuviodesktopdv-1797523560002; #26, #27, #50, #52 fixed; #25 withdrawn and deferred). Nit left: a failed Usenet delete shows the field-validation text instead of usenet_sources_save_error.
- Tests: gated desktopTest full suite 2691, 16 skipped, 0 failures (head with the withdrawn commit); focused 294/0, 64/0 and 199/0 at the release sources; contract tests 12/12; the MSI-check PowerShell run locally on match and mismatch. TMDB key count 0 in every staged diff.
- Bump ca1958814 (0.1.44-nuviodv.40, VERSION_CODE 89). Publish run 50099986463 (Windows only) success; normal release targeting ca1958814; MSI sha256 c199c5c5345e4308ac605f409b3302a99f3a9a912a1b3f21b52fc4901c3f50a1 matches SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.40; DesktopStorage.Store.commitString packaged; nuvio-usenet.exe matches the Windows pin; Supabase, MDBList, SIMKL, TMDB and Trakt configs populated (values not printed); updater targets Darkaxt/NuvioDesktopDV.
- Not installed locally.

## 2026-12-17 Template labels in the Windows player's stream rows (#2) -> 0.1.44-nuviodv.39
- #2: the native Sources and episode stream rows select the active pack's badge template themselves (PlayerControlBadges.kt) and draw "Big file" and the Usenet labels in its look (badge-template.js, fonts exported with the player page); Usenet labels were previously dropped from these rows. A template is used only for the pack URL it was selected for (BadgePackSelection): plain chips until it arrives. A filled badge with a fully transparent fill keeps the theme text colour. Commit f6175aab0.
- Audit (Astra 6.3 on a reset credit, request nuviodesktopdv-1797521212330, range 574794163..1c5b75d73): BLOCK, then #43 fixed in b699583be (rows remeasured after a late badge font changes them). A1 declined and accepted by the auditor: the native rows keep the addon's description text, so the card's generated fallback chips are not projected. A3 test nit fixed in a test-only commit.
- Audited by gpt-6.3-astra at 1c5b75d73: AUTHORIZE (1 finding fixed, 1 declined). Shipped head f212e8c9d differs only by controls.test.cjs. Not checked in-app with a live pack.
- Tests: player-ui controls.test.cjs in headless Edge 12/12 (the late-font test fails with the listener disabled); gated desktopTest PlayerControlBadgesTest 2/0 and BadgeTemplatesTest 8/0, desktop module compiled. TMDB key count 0 in every staged diff.
- Bump f212e8c9d (0.1.44-nuviodv.39, VERSION_CODE 88). Publish run 50091396133 (Windows only) success; normal release targeting f212e8c9d; MSI sha256 5056d4e05b2e3f8d1b6126967af9a2b5bea89a952889d17b68f6ddabc51e9d4d matches SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.39; badge-template.js, its controls.html include and all 18 badge fonts are packaged; nuvio-usenet.exe matches the Windows pin; Supabase, MDBList, SIMKL, TMDB and Trakt configs populated (values not printed); updater targets Darkaxt/NuvioDesktopDV.
- Not installed locally.

## 2026-12-17 Interpolation metrics (#15) -> 0.1.44-nuviodv.38
- Owner request #15: passive per-stream metrics for SVP and fruc_vulkan and a comparison report. 011e55038 adds the record, the bounded JSONL log (%APPDATA%/NuvioDV/interpolation-metrics/streams.jsonl, 4 MiB then streams.1.jsonl), SvpSession hooks on its worker, the machine-local switch Settings > Playback > Interpolation metrics (on by default, not synced) and scripts/interpolation_metrics_report.py; details in docs/WINDOWS_PLAYBACK_ENHANCEMENTS_SPEC.md P5.
- Audit (Astra 6.3 on a reset credit, request nuviodesktopdv-1797518252896, range 4ee68c4dd..574794163): BLOCK, fixes a5870246b and 8cfbcd3af (#31-#40: one record per playback across retries, active-only time and counter deltas, paired output/target means, request-timed seeks, latched opt-out, any failure is a fallback, Manager released before the record is written with a bounded GPU lookup, record written at exit, bit depth, time-to-target label; #41, #42: .audit-size.toml excludes documents from the size ratchet).
- Audited by gpt-6.3-astra at 574794163: AUTHORIZE (12 findings fixed over 3 rounds, 0 declined). Unverified: in-app records and the on/off playback overhead comparison (owner's next films).
- Tests: gated desktopTest full suite 2679, 16 skipped, 0 failures at 011e55038 sources; focused runs 97/0 and 97/0 after the fixes (InterpolationMetricsTest 9, playback.svp.*, player.desktop.*). Report run on a synthetic file. TMDB key count 0 in every staged diff.
- Bump 574794163 (0.1.44-nuviodv.38, VERSION_CODE 87). Publish run 50083154101 (Windows only) success; normal release targeting 574794163; MSI sha256 626a258c28a600b5ac0b720069373d04e814cd67262dec8d17e2885b5b48b420 matches SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.38; InterpolationMetricsLog and the settings string are packaged; nuvio-usenet.exe matches the Windows pin; Supabase, MDBList, SIMKL, TMDB and Trakt configs populated (values not printed); updater targets Darkaxt/NuvioDesktopDV.
- Not installed locally.

## 2026-12-17 Upstream sync (built-in Usenet on desktop) and audit fixes -> 0.1.44-nuviodv.37
- Upstream NuvioMedia/NuvioDesktop Dev 5e5ed53cd merged at e81db227c without conflicts: built-in Usenet on desktop (NuvioMedia nuvio-usenet-engine usenet-desktop-7aa1cabcf859a259, Windows x64 binary pinned by sha256 5e475c32..., downloaded at build time and packaged in the desktop jar), pruning of stale content-addressed cache version directories, Turkish strings. Fork parts untouched: NuvioDV identity, RPDB, playback details, AnimeJaNai/SVP, runtime pins, SIMKL/MDBList config, updater to Darkaxt/NuvioDesktopDV.
- Audit (Astra 6.3 on a reset credit, request nuviodesktopdv-1797513705960, range 98b0048c8..4ee68c4dd covering .35, .36 and .37): BLOCK, then fixes in f7520e56d and 0c3dc23bc. Fixes #20 (fruc_vulkan skipped without the Vulkan loader; a refused native create or a video output initialization failure restarts the same stream once without interpolation, reason in its status), #21 (an "Audio codec" badge group is audio in the player), #23 (pruning only touches 24-hex version directories, never follows links, and needs a plain directory chain from the cache base).
- Audited by gpt-6.3-astra at 4ee68c4dd: AUTHORIZE (3 findings fixed over 3 rounds; declined #24, #28; OVERRULED #22, #29, #30; deferred #25, #26). Nit left: the -15 fallback reason says "video output" twice. Maintenance #27: the release workflow does not yet check the packaged Usenet engine (checked by hand below).
- Tests: gated desktopTest full suite 2672, 16 skipped, 0 failures after the merge (DesktopUsenetEngineHostTest started the real engine); focused audit-fix runs 96/0 and 95/0 (DesktopCachePruneTest with Windows junction cases, PlayerBadgeOrderTest, playback.svp.*, player.desktop.*). TMDB key count 0 in every staged diff.
- Bump 4ee68c4dd (0.1.44-nuviodv.37, VERSION_CODE 86). Publish run 50067801632 (Windows only) success; normal release targeting 4ee68c4dd; MSI sha256 8254b7c128fbe795431a1c2ec9d06d8d8882efd28df7b5d73c5c9f76887b6ce1 matches SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.37; native/windows/nuvio-usenet.exe in the jar matches the Windows pin; controls.js has the badge divider; DesktopCache carries the version-name guard; Supabase, MDBList, SIMKL, TMDB and Trakt configs populated (values not printed); updater targets Darkaxt/NuvioDesktopDV.
- Not installed locally.

## 2026-12-17 Player badges sized and grouped like the cards -> 0.1.44-nuviodv.36
- Owner report: the Windows player overlay badges ignored the agreed badge size, ran in a long unordered strip under the title, and showed categories that make no sense under the video. Owner chose "Media only": resolution, HDR/DV, video codec, source/edition, audio codec, channels, audio language; delivery (cached, Usenet, debrid), tracker/indexer, network/studio, container and misc flags stay on the stream cards.
- Cause: the overlay hardcoded 22 px art while the owner's Badge size is Medium (26 px), and passed every matched badge in match order.
- 535e69f71: orderPlayerBadges keeps RESOLUTION, VISUAL, SOURCE, CODEC, EDITION (video) then AUDIO, CHANNELS, LANG (audio), stable within a slot; the state JSON carries badgeImageHeight from Settings > Streams > Badge size and each badge's section; controls.js puts a divider between video and audio, sizes art from --player-badge-height (min/max widths scaled like the cards) and the row wraps; a removed badge leaves no stray divider. Stream cards unchanged.
- Check: controls.html served locally with test badges through window.playerControls at 26 px: four video badges, divider, three audio badges, wrapping. Not verified in-app.
- Deferred audit criteria: .35 R1 eligible title interpolates at the planned target with status/rates; R2 SDR/HDR10/DV keep colour and depth; R3 seek, pause, next episode, stream switch, Animation toggle and exit behave as with SVP, filter removed cleanly, no other filter touched; R4 unsupported machine or refused setting plays normally with a visible reason; R5 breaches learned apart from SVP; R6 settings text and spec describe both backends. .36 R7 overlay badge art height equals Settings > Streams > Badge size; R8 only the media categories show, video before audio with a divider; R9 a badge whose art fails shows its name or is removed without a stray divider; stream cards unchanged.
- Audit deferred to 20261220T080500Z: quota (pending deferred audit covers .35 and .36).
- Tests: gated desktopTest full suite 2667, 16 skipped, 0 failures (new PlayerBadgeOrderTest). TMDB key count 0 in the staged diff.
- Bump 5157d0c1e (0.1.44-nuviodv.36, VERSION_CODE 85). Publish run 50032290650 (Windows only) success; normal release targeting 5157d0c1e; MSI sha256 d42c16f4fd6a6637304dc1be1cb2773ba394e9966720f1bfd39fca138c148a26 matches SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.36; controls.js contains the badge divider; Supabase, MDBList, SIMKL, TMDB and Trakt configs populated (values not printed); updater targets Darkaxt/NuvioDesktopDV.
- Not installed locally.

## 2026-12-17 fruc_vulkan as a second interpolation backend -> 0.1.44-nuviodv.35
- Issue #14 (owner-requested): 6fc2415a8 adds an Interpolation backend setting (SVP 4 or NVIDIA optical flow, machine-local). fruc_vulkan streams start with gpu-api=vulkan and hwdec=vulkan, reuse the SVP planner, live budget monitor, Animation rules and status, cap at 1080p 165 / 1440p 144 / 2160p 120, learn limits under fruc-<class>, insert `@nuviosvp:fruc_vulkan=fps=<target>:perf=fast:grid=4`, and never start SVP Manager. Software decoding skips it with a reason; a GPU or driver without VK_NV_optical_flow fails visibly and playback goes on. Panel headlines read "Interpolation".
- Check: mpv.exe of the pinned ajn.3 runtime with the app's runtime steps (vf add, display-resample, seek, vf remove) on generated 23.976 fps clips: 1080p SDR -> 165, 2160p HDR10 -> 82.5 and -> 120 fps, target reached, 0 drops, nv12/p010 Vulkan frames and PQ/BT.2020 kept, seek kept the target, removal restored the source rate.
- Not verified: in-app on the owner's machine, picture quality at grid=4, real film/DV/HLG files, a GPU without the extension.
- Audit deferred to 20261220T080500Z: quota (both seats below the weekly floor).
- Tests: gated desktopTest full suite 2666, 16 skipped, 0 failures at 6fc2415a8 sources. TMDB key count 0 in the staged diff.
- Bump 821cb3ecc (0.1.44-nuviodv.35, VERSION_CODE 84). Publish run 50026492486 (Windows only) success; normal release targeting 821cb3ecc; MSI sha256 2dcd8bde60c2481fd91281b0575e8b63c08b7da9d6680eebd35bc450c8daa9bf matches the asset digest and SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.35; SvpPlanner contains fruc_vulkan; Supabase, MDBList, SIMKL, TMDB and Trakt configs populated (values not printed); updater targets Darkaxt/NuvioDesktopDV.
- Not installed locally.

## 2026-12-17 SVP Manager kept running while SVP plays -> 0.1.44-nuviodv.34
- Owner report: a thin red border around the video while SVP ran. SVP's developer states (SVP forum topic 5344) that SVPflow draws it deliberately when SVP Manager is not running; the app loads SVP's plugins itself and never started Manager. Owner asked that the app launch what is needed when needed and close it after leaving the video.
- 4b1f3337f adds the Manager lifecycle; 162af83bd (Fixes #16, #17, #18) holds Manager per planned stream across native re-creations (retry, User-Agent retry, play without audio), ends the hold on a stream without SVP, a source change or leaving (with or without a native player), closes 5 s after the last release with a normal close request repeated every 2 s until the process exits (Windows refuses it in Manager's first seconds), never closes a Manager the user started, backs off a minute after a start that exits at once; lifecycle behind a host interface with unit tests. 799dce93e (Fixes #19) repeats the close at app exit for up to 6 s until Manager has exited.
- Not verified in-app: no border over a full film, cold start with Manager closed, next-episode switch, retry. Auditor nit: a Manager younger than about 5 s when the app quits can outlive it (logged). If a border shows at episode starts, lengthen the 5 s close delay.
- Audited by fable at 892740fb9: AUTHORIZE (6 findings fixed, 1 declined: B2 nit, taskkill inside the lifecycle lock).
- Tests: gated desktopTest svp.* + RtxHdrEnhancementTest + NativePlayerControllerTeardownTest 46/0 at 162af83bd; svp.* 22/0 at 799dce93e. TMDB key count 0 in the staged diffs.
- Bump 892740fb9 (0.1.44-nuviodv.34, VERSION_CODE 83). Publish run 49970683567 (Windows only) success; normal release targeting 892740fb9; MSI sha256 4e2eaec97ec19c655e5e08fc0580d78dfe0e1a7e4bff396af709c189afc6c65c matches the asset digest and SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.34; Supabase, MDBList, SIMKL, TMDB and Trakt configs populated (values not printed); updater targets Darkaxt/NuvioDesktopDV.
- Not installed locally.

## 2026-12-17 SVP on HDR10 and Dolby Vision -> 0.1.44-nuviodv.33
- Owner report: SVP showed "Skipped: HDR/Dolby Vision is not verified for SVP" and HDR had been excluded without a choice. The skip was an untested precaution.
- Check: mpv vf_vapoursynth with the app's SVP script on Chromium's DV Profile 5, Profile 8.1 and HDR10 (P8.1 with format=dolbyvision=no) fixtures. Colour matrix, transfer, primaries and peak survive the filter; screenshots match playback without SVP. The auditor repeated it on the pinned nuviodv-windows-ajn.3 runtime with the app's filter options.
- e09b675a0 removes the HDR skip. 49f7d3bbd (Fixes #8, #9, #10): the Automatic SVP description no longer says HDR is skipped; non-4:2:0 sources deeper than 8 bits convert to 4:2:0 10-bit rather than 8-bit; HDR frame-budget breaches are learned under <class>-hdr, apart from SDR.
- Not verified: HLG, 4K 23.976 performance, the app's own libmpv host through the bridge, Dolby Vision at scene cuts. Maintenance #11-#13 left for a later refactoring change.
- Audited by fable at 0bef87f8d: AUTHORIZE (3 findings fixed, 0 declined), deferred #2.
- Tests: gated desktopTest playback.svp.* 13/0 at 49f7d3bbd. TMDB key count 0 over 8cbb1a9bf..0bef87f8d.
- Bump 0bef87f8d (0.1.44-nuviodv.33, VERSION_CODE 82). Publish run 49960470627 (Windows only) success; normal release targeting 0bef87f8d; MSI sha256 43f5208cbdc32944801b96e14006457a55e3ce14e1752d3d7f8cb41e5eae44ba matches the asset digest and SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.33; Supabase, MDBList, SIMKL, TMDB and Trakt configs populated (values not printed); updater targets Darkaxt/NuvioDesktopDV; no HDR skip in SvpPlanner.
- Not installed locally.

## 2026-12-16 Stream card audit fixes ported from Android -> 0.1.44-nuviodv.32
- Port of the NuvioMobileDV v1.1.0-nuviodv.36 stream card audit fixes (Android #11-#19) to shared Desktop code: 47f767d01 (3-way apply; Desktop keeps its own BadgePackBrowser layout and desktop image parameters).
- Desktop audit: c0eb5b70a fixes #1 (choosing the pack a slot already shows keeps every stored pack), #4 (legacy rules cleared only after a durable save), #5 (sync restore is one atomic write), #3 (Windows player overlay shows text badges and Big file). 34e6ff57b fixes #3 remainder (badge text colour bridged to the overlay, readable fallback; only drawable size badges hide Big file), #6 (Big file flags weigh current badges against sizes of the same list), #7 (any durable rules write retires the legacy copy).
- Deferred #2 (Windows Sources does not apply the pack template; pre-existing) to the next Desktop release, plus the round-4 nit on transparent fills (comment on #2).
- Audited by gpt-6.3-astra at ba25d3035: AUTHORIZE (6 findings fixed, 0 declined), deferred #2.
- Tests: gated desktopTest 2655, 16 skipped, 0 failures at ba25d3035. TMDB key count 0 in the staged diffs.
- Bump ba25d3035 (VERSION_NAME 0.1.44-nuviodv.32, VERSION_CODE 81, last application commit). Publish run 49765443413 (Windows only) success; normal release targeting ba25d3035; MSI sha256 bb6e9c9230efb783a795bdb5950e06397ee318b392d3aa7cb6cc1e446473367e matches the asset digest and SHA256SUMS. Packaged AppVersionConfig 0.1.44-nuviodv.32; Supabase, MDBList, SIMKL, TMDB and Trakt configs populated (values not printed); updater targets Darkaxt/NuvioDesktopDV.
- Not installed locally.

## 2026-12-16 Upstream engine 0.1.9, installer and updater audit fixes -> 0.1.44-nuviodv.31
- Upstream: merge e23ef55e4 of 9419c682c (nuvio P2P engine 0.1.8 -> 0.1.9: jar, nuvio_engine.dll, test). Clean merge; runtime-pins are mpv-only.
- Audit (new pre-deployment rule): Astra 6.3 reviewed 148b5afa3..e23ef55e4 (includes the .30 installer). BLOCK with A1 (the launch checkbox also showed and fired in an administrative image, msiexec /a, since WiX shows ExitDialog in AdminUISequence) and A2 (pre-existing: a second Install click within the 500 ms before exit opened a second MSI wizard). Fixed in 2e9b38a81: the checkbox text is set by a type-51 action in InstallUISequence only (NOT Installed) and both Finish events require it; Windows installer dispatch is single-flight. Follow-up: AUTHORIZE.
- Audited by gpt-6.3-astra at 2e9b38a81: AUTHORIZE (2 findings fixed, 0 declined).
- Tests: gated desktopTest 2648, 16 skipped, 0 failures. Build-only run 49682873700 MSI tables: set-text action at InstallUISequence 1295, none in AdminUISequence; Finish events conditioned on the text.
- Bump 477335ad1; run 49684376607 success; MSI sha256 077cb80a010e535597956d99312ac55624b222e7e13983da3b0f0952f6bc648c; normal release; verifier exit 0; tables as in the build-only MSI.
- Not installed locally.

## 2026-12-16 Installer launch checkbox -> 0.1.44-nuviodv.30
- Request: the installer's final screen offers to start NuvioDV, checked by default.
- Change: `composeApp/packaging/windows/main.wxs` (jpackage jdk25u template plus WiX's exit-dialog optional checkbox, WixShellExec of `[INSTALLDIR]NuvioDV.exe`, only when not already installed), passed to jpackage with `--resource-dir` for the MSI/EXE tasks. The updater's full-UI `msiexec /i` also shows it, so an update relaunches the app.
- Commits: 9c1a9cd97 (installer), 0731cc93b (version bump).
- Tests: build-config-only change; local WiX candle/light stub link clean.
- Run 49670641286 success; MSI sha256 441e0a47efba08e4d33ed54d5195e57eabc4c219808a61aace44b2a286137d38; normal release.
- Verifier: workflow exit 0. MSI tables: checkbox property 1, text "Launch NuvioDV"; CustomAction NuvioDVLaunchApplication (WixCA/WixShellExec); ExitDialog Finish events 1 set target, 2 DoAction, 999 EndDialog; checkbox hidden when Installed; NuvioDV.exe in File table.
- Not installed locally.
## 2026-12-15 Upstream recent-search fix -> 0.1.44-nuviodv.29

- Conflict-free merge 9ae230b51 of upstream Dev 92092717d (#1456: a click removes or picks a recent search; recent rows and the remove button no longer take focus on desktop). One commonMain file; fork features untouched.
- Bump 148b5afa3: VERSION_NAME 0.1.44-nuviodv.29, VERSION_CODE 78 (last application commit). TMDB key count 0 in the diff since .28.
- desktopTest through the Gradle gate: 2648 tests, 16 skipped, 0 failures.
- Publish run 49662120338 (Windows only): non-draft, non-prerelease. MSI sha256 211efba6bb110ebbd28495d9425fc88e9f3ad13e0923f6fee40d4e3c9c5cbf13 matches the asset digest; MSI verifier passed (version 0.1.44-nuviodv.29, code 78, ProductVersion 1.1.4429). Not installed locally.

## 2026-12-15 Clapperboard stripes join their edges -> 0.1.44-nuviodv.28

- User report on .27: a glitch at the right corner of the BTM chip. The pack's edges start and end the stripes at their own phases (LANG's left edge even slants them the other way), so a strip with a fixed start and end broke at the seams; the template's stripH (87-89) was also smaller than the strip image's real 96 px, stretching the strip about 10% wider.
- badge-templates c7bd09caf, 5b2659971: for the 7 clapperboard plates the edges' stripe rows are rebuilt from the strip (each edge's own outline kept), the strip is trimmed to whole periods with the plate's plain middle column below the stripes, stripH is the real height, and `stripPeriod` (20 px) is added. The user's suggestion was to integrate the stripe into the end; rebuilding the edges' stripe rows from the strip does that while keeping the rounded corner.
- b6487496d: StreamTemplateChip widens a striped middle to a whole number of periods (centred), so the stripes run into the right edge; BadgeSlotTemplate reads stripPeriod and scales it. Two tests added (written first; their red run was not executed separately).
- Bump 787ab4905: VERSION_NAME 0.1.44-nuviodv.28, VERSION_CODE 77.
- desktopTest through the Gradle gate: 2648 tests, 16 skipped, 0 failures.
- Publish run 49659434006 (Windows only): non-draft, non-prerelease. MSI sha256 11896720a4e6b2560c667c651bd9c303bffedd872df3d1640af18c3759c209bb matches the asset digest; MSI verifier passed (version 0.1.44-nuviodv.28, code 77, ProductVersion 1.1.4428). Seams checked on rendered composites of the published templates; in-app rendering not visually checked; not installed locally.

## 2026-12-15 Patterned plates cut a long strip -> 0.1.44-nuviodv.27

- User report on .26 (clapperboard pack): the BTM label's striped header did not match the pack's badges; the template's 5 px middle column was stretched under the value. The user asked for a long strip cut to the needed width.
- badge-templates f03477c1a: a strip builder takes the pack's own badge (matched on the template's left edge) outside the lettering band, finds the pattern's period (a real repeat that drops below 0.2 self-match in between, period >= 10% of the height, variation >= 30), and tiles one period to 20 plate heights; the lettering band keeps the clean column. Only the 7 clapperboard plates qualify (period 20 px, seam <= 2.9); a first looser rule also passed 67 smooth or glossy plates (frost, glass, neon...), and the old-vs-new sheets showed those strips added lettering lines, so they were rejected. Templates gain `strip`, `stripW`, `stripH`; older apps ignore them.
- 8538864c7: BadgeSlotTemplate reads the strip and its aspect; StreamTemplateChip draws it at its own shape (so the badge loader does not shrink it to the label's width) and clips it to the label, over the stretched column.
- Bump bc756ce52: VERSION_NAME 0.1.44-nuviodv.27, VERSION_CODE 76 (last application commit).
- desktopTest through the Gradle gate: 2646 tests, 16 skipped, 0 failures (the new strip parsing test included; it was written before the parser change but not run red first).
- Publish run 49637012165 (Windows only): non-draft, non-prerelease. MSI sha256 6b2fc6d367e9323748694b4a96aa09858a8737fc256d389c961cef9610678e8f matches the asset digest; MSI verifier passed (version 0.1.44-nuviodv.27, code 76, ProductVersion 1.1.4427). In-app rendering not visually checked; not installed locally.

## 2026-12-15 Pack look on every label, release-group parsing -> 0.1.44-nuviodv.26

- User report on .25 (enamel-pins pack): the release group BTM still used the default chip; every unmanaged label, including the inner addon (Orion), should use the template; release groups showed parsed tag runs (dl.dual.ddp5.1.atmos, dl.hdr.h.265.master5.mkv).
- 2b44b7d01: BadgePackTemplate.lookFor gives a slot's own template or the pack's general look (edition, source, codec, audio, visual, channels, language, in that order). Release group, inner addon, service, a source's own labels (CACHED) and slot-less chips use it; container, indexer and network text chips carry their slots. A dotted run with any video/audio tag part is rejected as a release group; dotted names without tags (YTS.MX) stay.
- Bump 35334de9a: VERSION_NAME 0.1.44-nuviodv.26, VERSION_CODE 75 (last application commit).
- desktopTest through the Gradle gate: 2645 tests, 16 skipped, 0 failures, 0 errors (attempt 2; attempt 1 was the red run of the new release-group test before the fix).
- Publish run 49591841171 (Windows only): non-draft, non-prerelease. MSI sha256 afa9a20028111ae16152e2eaa5432919ba062dd938d4472a1588b9c1c07473e9; SHA256SUMS verified; MSI verifier passed (ProductVersion 1.1.4426, code 75, updater Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll). In-app rendering not visually checked; not installed locally.

## 2026-12-15 Fallback badges in the pack's look -> 0.1.44-nuviodv.25

- User request: values a badge pack has no badge for (DD+, 5.1, a language, HEVC) should show in the pack's own look instead of the plain chip: plate packs draw the value on the pack's plate in a matched font and colour, lettering-only packs use the matched font and colour; focus on the packs with 150+ badges.
- Templates for the 45 largest packs (of 47 with 150+ badges; community-shamil-badges has no usable template, shamil-svg has undecodable SVGs) built offline: GPT-edited blank plates, lettering detection, plate left/strip/right parts, best OFL font match (Inter ExtraBold below score 0.4), cap ratio and colour. Published on the orphan branch badge-templates (e0ddb99) of Darkaxt/NuvioDesktopDV; index.json maps the pack source URL to its template.
- 81ec969dd: CardItem.Text carries its slot; StreamFallbackChip draws the template (plate parts through BadgeImageLoader, text placed by cap top/height) or the plain chip when the pack has none or the download fails; BadgeTemplateRepository fetches the active pack's template once per session. 18 Latin-subset static fonts bundled (OFL, Roboto Apache 2.0). Stream card spec updated.
- Bump 028a2d9f2 + a71d74fde: VERSION_NAME 0.1.44-nuviodv.25, VERSION_CODE 74 (the code was missed in the first bump commit and fixed in a follow-up; last application commits).
- desktopTest through the Gradle gate: 2643 tests, 16 skipped, 0 failures, 0 errors (BadgeTemplatesTest 4/4).
- Publish run 49576449666 (Windows only): non-draft, non-prerelease. MSI sha256 f57b8c6b03c79ca6ef4cdbf0e7d696272a1b1a0ad35fd9cb0f84e92d0371da6b; SHA256SUMS verified; MSI verifier passed (ProductVersion 1.1.4425, code 74, updater Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll); jar holds the 18 badge fonts. In-app rendering of the fallback chips not visually checked; not installed locally.

## 2026-12-15 Browser width, pack focus, card rows -> 0.1.44-nuviodv.24

- User request after reviewing .23: the pack browser was still narrow; the pack in use should get the focus; AIOStreams trailer and ratings rows should get no badges; Subs on their own row instead of wrapping; then chose middle-aligned card cells over top-aligned after comparing renders.
- 0105019bc: DialogSurface uses a plain window Dialog when a dialog asks for more width (BasicAlertDialog caps content at 560dp), so the browser spans up to 1400dp. The browser opens scrolled to the pack in use, with an accent outline and focus on its All badges button. Cards with neither resolution nor quality (fallback cards) use no pack filters and show no badges. Subs have their own row; tile, stats and source columns are centred vertically. Renders of the browser at 1600 and 900 px and of both alignments were inspected (temporary test, not committed).
- Bump 8e7b8ce65: VERSION_NAME 0.1.44-nuviodv.24, VERSION_CODE 73 (last application commit).
- desktopTest through the Gradle gate: 2638 tests, 16 skipped, 0 failures, 0 errors on the final source.
- Publish run 49514613326 (Windows only): non-draft, non-prerelease. MSI sha256 32f3bf8acf8f90fb62e7aa2a7f0cbd35ec1075fe418a5640edf301c8f576fcb7; SHA256SUMS verified; MSI verifier passed (ProductVersion 1.1.4424, code 73, updater Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll). Not installed locally.

## 2026-12-15 Card and badge browser fixes -> 0.1.44-nuviodv.23

- User request after reviewing .22: badges pixelated at 22px and blurry at 32px; add a 26px step; redesign the pack browser (render badges well, sort by number of badges, site-like sorting, no narrow dialog); remove the 🧩 and " -" artifacts on the inner addon; fill missing info and subtitles; drop "DebridAccount|torbox" as indexer and "DV" as release group; keep audio values without a badge (DD, DD+, 2.0); real-data fixtures.
- fe08770b4: badges decode at full size, are trimmed, then downscaled once to the exact chip pixels (halving passes, then Mitchell); Badge size gains Medium 26px. The pack browser is a wide adaptive grid (up to 1400dp) sorted by Most badges, with Sort (Most badges / Most popular / Fewest badges / A-Z), Type and Category dropdowns, coverage line, category names, the site demo release and badges at a fixed 32dp. Cards: inner addon shows the plain name before " - " (no 🧩); indexers starting with DebridAccount are hidden; release groups made only of video tags (DV, HDR-DV, DL.2160p) are rejected; slot rows keep values without a badge as text, in order. Same-release enrichment fills empty languages, subtitles, duration, encode, audio, channels, group, network and bitrate from another stream with the same file name and size within 2%; copy facts (indexer, seeders, age, cache, service, addon) are never borrowed. Rulings: inner addon shows "Meteor"; enrichment on, conservative.
- Bump 2ee6d8830: VERSION_NAME 0.1.44-nuviodv.23, VERSION_CODE 72 (last application commit).
- desktopTest through the Gradle gate: 2637 tests, 16 skipped, 0 failures, 0 errors (attempt 2, after attempt 1 caught "dl.2160p" accepted as a release group).
- Publish run 49450501119 (Windows only): non-draft, non-prerelease. MSI sha256 0e0fc936358760b0b90c3c24cca3258c80cc71a238f8a2ae2c516ef4e449984b; SHA256SUMS verified; MSI verifier passed (ProductVersion 1.1.4423, code 72, updater Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll). Not installed locally.

## 2026-12-15 Badge pack browser -> 0.1.44-nuviodv.22

- User request: move badges away from the Fusion-URL-only manager to a menu linked to https://nuviobadges.com/ that still allows manual URLs; only two styles are needed (one for the stream list, one for the player); the previewer should show all badges.
- 471b1d8d1: Settings > Streams > Badges has Badge size, Stream list badges and Player badges (Off / Same as stream badges / a pack of its own). Both open a pack browser fed by nuviobadges.com data/packs.js (search; Images only / With text tags / Dark screens / Light screens / Animated filters; per-pack preview chips) with a manual URL field. "All badges" previews every filter of a pack, grouped, disabled ones dimmed. At most two packs are kept; stored setups with three are pruned to the active and the player's pack. Storage keys unchanged (other builds still read them). Rulings: a player pack chosen before any list pack becomes the list pack; removing the list pack clears both slots; the player row is hidden without a list pack; new strings are English only.
- Bump 85aa0f217: VERSION_NAME 0.1.44-nuviodv.22, VERSION_CODE 71 (last application commit).
- desktopTest through the Gradle gate: 2625 tests, 16 skipped, 0 failures, 0 errors (attempt 2, after attempt 1 failed to compile on removed delegate imports).
- Publish run 49441943823 (Windows only): non-draft, non-prerelease, Latest. MSI sha256 a905d17ecb8f5303239d4beb90f3b5d37f22194c05a62e28cc31a50fee1a3af3; SHA256SUMS verified; MSI verifier passed (ProductVersion 1.1.4422, code 71, updater Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll). Not installed locally.

## 2026-12-15 Structured stream card -> 0.1.44-nuviodv.21

- User request: replace the free-text stream card with the layout settled in the browser lab (spec NUVIODV_STREAM_CARD_SPEC.md); old features that conflict are rewired or removed.
- 621e6b7c3: stream cards show a resolution tile (pack badge or tier-coloured text + visual badges), the title line with season/episode and edition/container chips, Video / Audio (+ Subs) / Release rows, a stats column (Big file, size / folder, bitrate, duration, seeders, age) and a source column (addon logo + name, inner addon, stream type, delivery badges or Ready/Not ready pill, service short name). Below 700dp the source column joins the stats row. Fields come from the release facts plus the AIOStreams description; Settings > Streams > AIOStreams formatter: NuvioDV standard (default) / None, stored as stream_card_formatter. Pack badges carry their group and fill slots by keyword, one per fact per slot, with text chips where the pack has none; badge matching skips the formatter's stats lines. Badge art is trimmed of transparent padding on desktop (BadgeTrimInterceptor); player badges get the same per-slot dedupe. Removed from the page: Badge position and Size badges (stored values still feed the native player overlay); the " - RD Instant" name suffix is replaced by the source column. Untitled streams keep their description under the title.
- Bump 1381fcebc: VERSION_NAME 0.1.44-nuviodv.21, VERSION_CODE 70 (last application commit).
- desktopTest through the Gradle gate: 2611 tests, 16 skipped, 0 failures, 0 errors (attempt 2, after a render review fixed tile clipping and lost descriptions).
- Publish run 49433897910 (Windows only): non-draft, non-prerelease. MSI sha256 106a9a53bc1f5842589fb07f0dede2b94c4f2c7a2ec2c57566c94e936bd76e20; SHA256SUMS verified; MSI verifier passed (ProductVersion 1.1.4421, code 70, updater Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll). Not installed locally.

## 2026-12-15 Badge size setting -> 0.1.44-nuviodv.20

- User request: long labels in badge packs such as GMK Keycaps (300x96 art with small lettering) were hard to read at 22px; the user chose a Badge size setting.
- 0ce7721a6: Settings > Streams > Badge size offers Small 16px, Website 22px (default) and Large 32px. Stream image badges, label badges, the SIZE badge and the badge preview follow it; width follows each image's aspect ratio, capped at about 6.4x the height; text badge fonts scale with the height. The player overlay keeps its own size. Stored locally as stream_badge_size; not in the sync keys.
- Bump 9180b3102: VERSION_NAME 0.1.44-nuviodv.20, VERSION_CODE 69 (last application commit).
- desktopTest through the Gradle gate: 2585 tests, 16 skipped, 0 failures, 0 errors.
- Publish run 49415431967 (Windows only): non-draft, non-prerelease. MSI sha256 2fcfecccfddc37563c2593db9aeb849fc67635006c05a730b505febb206001be; SHA256SUMS verified; MSI verifier passed (ProductVersion 1.1.4420, code 69, updater Darkaxt/NuvioDesktopDV). Not installed locally.

## 2026-12-14 stream badge size -> 0.1.44-nuviodv.19

- ac9613855: stream-card Fusion badges use the nuviobadges.com size (22dp art, at most 140dp wide); the separate PREVIEW size is folded into STREAM.
- 27ba44ad0: label and SIZE text badges are 22dp tall, matching the visible badge art instead of the 28dp padded chip.
- Bump 94b391056: VERSION_NAME 0.1.44-nuviodv.19, VERSION_CODE 68 (last application commit).
- desktopTest (with ac9613855): 2585 tests, 16 skipped, 0 failures; compileKotlinDesktop after 27ba44ad0 passed.
- Publish run 49407813574 (Windows only): non-draft, non-prerelease. MSI sha256 21fef68718d638535210f5f44e4bcd2875089b9e8a15fcaaddb6fb913d838f45; SHA256SUMS verified; MSI verifier passed (ProductVersion 1.1.4419, code 68, updater Darkaxt/NuvioDesktopDV). Not installed locally.

## 2026-12-14 upstream sync e0625970 -> 0.1.44-nuviodv.18

- Merged upstream NuvioMedia/NuvioDesktop Dev e0625970a (merge 0d9e6a1e5, upstream 0.1.44-beta): Romanian and Russian desktop translations, Linux player control scaling fix (not built).
- Conflict: DesktopVersion.properties kept the fork's value in the merge; bump f9bb7160d sets VERSION_NAME 0.1.44-nuviodv.18, VERSION_CODE 67 (last application commit).
- Secret grep: 0 key-prefix hits; 5 "TMDB" matches are Russian UI strings only.
- desktopTest through the Gradle gate: 2585 tests, 16 skipped, 0 failures, 0 errors.
- Publish run 49395922829 (Windows only): release 0.1.44-nuviodv.18, non-draft, non-prerelease. MSI NuvioDV-Windows-x64-0.1.44-nuviodv.18.msi sha256 459bddcf74d09191b41b0919ac229f4c264ce04f547e2c63a9ed096091375814; SHA256SUMS verified; MSI verifier passed (ProductVersion 1.1.4418, code 67, updater Darkaxt/NuvioDesktopDV, SIMKL/MDBList config present). Not installed locally.

## 2026-12-14 upstream sync 60b6f60d -> 0.1.43-nuviodv.17

- Merged upstream NuvioMedia/NuvioDesktop Dev 60b6f60d5 (merge 809bff6c8): IntroDB timestamps in total minutes/seconds, Episodes list sorted by season/episode, torrent controllers matched to the logical source on resume, static focus-GIF tracking separate from the GIF codec cache, Linux overlay flicker fix (not built).
- Conflicts: PlayerScreenRuntimeUi.kt kept both the fork's active-title classification and upstream's controller source URL; CollectionCardRemoteImage.desktop.kt kept the fork's hover-only GIF loading (no visible-card prefetch) with upstream's static-image tracking.
- Bump bc47a68b7: VERSION_NAME 0.1.43-nuviodv.17, VERSION_CODE 66 (last application commit).
- desktopTest through the Gradle gate: 2585 tests, 16 skipped, 0 failures, 0 errors.
- Publish run 49372612996 (Windows only): release 0.1.43-nuviodv.17, non-draft, non-prerelease. MSI NuvioDV-Windows-x64-0.1.43-nuviodv.17.msi sha256 73ff105be2f090b3ee2952f5df4944d82519d263e40ed873a3680aa0779efda0; SHA256SUMS verified; MSI verifier passed (ProductVersion 1.1.4317, code 66, updater Darkaxt/NuvioDesktopDV, SIMKL/MDBList config present). Not installed locally.

## 2026-12-14 fix + upstream sync: Fusion badge rendering (0.1.43-nuviodv.16)

Fusion badges looked small and pixelated (e.g. the "Master VHS Tape" pack, 96px-tall WebP art).
Fix 11ebd38fd decodes badges at the drawn size with trilinear mipmaps (NuvioDesktopImageScaling
.Disabled lets Coil size from layout), samples the still first frame of animated badges with
mipmaps on heavy downscale, and sizes the preview dialog like nuviobadges.com (22dp, max 140dp).
Merge 103a62855 takes upstream 6f09938e8 (0.1.43-beta: README cleanup, Windows mpv error level);
the fork already defined MPV_LOG_LEVEL_ERROR, so upstream's duplicate was dropped and
player_bridge.cpp is byte-identical to .15. Bump ddff8812a (0.1.43-nuviodv.16, VERSION_CODE 65)
is the last application commit. desktopTest: 2583 passed, 0 failed, 16 skipped. Publish run
49185243779; MSI NuvioDV-Windows-x64-0.1.43-nuviodv.16.msi sha256
665c478e9ea36e6f4b0cfa998fb6fbcf2fbfc5eddfbfe94057e448f1bcc2624e matches SHA256SUMS.txt;
verifier passed (ProductVersion 1.1.4316, updater Darkaxt/NuvioDesktopDV, runtime pins present).

## 2026-12-14 fix: desktop updater never offered updates (0.1.42-nuviodv.15)

Root cause (client): desktop always uses ALL_RELEASES (hasSingleUpdateChannel), which checked
only the first entry of GitHub's release list. That list is not version-ordered (live order
.9, .8, .14, .13, .12, .11, .10, ...), so an installed .9 was compared with .9 and no update was
ever offered. Fix e8a81e6af picks the highest semantic version when the first release is
versioned (unversioned first release keeps upstream behaviour) and stops treating the
-nuviodv.N counter as a prerelease on STABLE. NuvioDvReleaseOrderTest covers .9 -> .14 and
.9 -> .10 on every channel. Builds .9-.14 cannot self-update; .15 must be installed manually
once. Version bump bc63807b2 (0.1.42-nuviodv.15, VERSION_CODE 64) is the last application
commit.

Verification: build ticket 1d4ad1e09ed8276d9ad7b4b51795a22f attempt 1
(`:composeApp:desktopTest`) passed: 2583 tests in 378 suites, 0 failures, 16 skipped, tree
exit verified; ticket closed.

Release: run 49180527785 (publish, windows) created normal release 0.1.42-nuviodv.15 at
bc63807b2. MSI sha256 93ccc28016eff68337c3ed5c24ed774feea2d3cfe9aaa7d6a73cbb3128a8a69e matches
SHA256SUMS.txt and the GitHub digest; verify_nuviodv_windows_msi.py: ProductVersion 1.1.4215,
0.1.42-nuviodv.15/64, SIMKL/MDBList/Trakt IDs present, Supabase configured, updater
Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll. Not installed locally.

## 2026-12-13 sync: upstream/Dev 3703e347 (0.1.42-nuviodv.14)

Merge 6ba30d9ff brings 9 upstream commits (player-selection) with no conflicts: desktop
videos can open in mpv, VLC, IINA (macOS) or a user-chosen custom player, installed players
are detected (Windows/Linux), an "open in external player" button joins the player header,
and mpv/VLC/IINA playback status feeds Continue Watching and scrobbling. Streams with
headers an external player cannot take stay in the built-in player. Desktop external-player
settings use new desktop_* keys and no longer sync. Fork features are unchanged
(identity/RPDB, playback details, AnimeJaNai/SVP + ledger, runtime pins, SIMKL/MDBList,
updater); PlayerEngine.desktop.kt, animejanai/*, svp/*, HomePrefetch.desktop.kt and
player_bridge.cpp were not touched by upstream (only the macOS player_bridge.mm). No
desktop-only API entered commonMain. Version bump e8b1b7872 (0.1.42-nuviodv.14,
VERSION_CODE 63) is the last application commit.

Verification: contract tests 11/11. Build ticket 04f92a6c5d5ddcf21c751490ae600000 attempt 1
(`:composeApp:desktopTest :composeApp:packageReleaseMsi`) passed: 2581 tests in 377 suites,
0 failures, 16 skipped, tree exit verified; ticket closed.

Release: run 49166023932 (publish, windows) created normal release 0.1.42-nuviodv.14 at
e8b1b7872. MSI sha256 d3fdf60882df7fb56405570d8bf80658f27f88e9ad2e3d8cee628a0c7bb17d78 matches
SHA256SUMS.txt and the GitHub digest; verify_nuviodv_windows_msi.py: ProductVersion 1.1.4214,
0.1.42-nuviodv.14/63, SIMKL/MDBList/Trakt IDs present, Supabase configured, updater
Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll. Not installed locally.

## 2026-12-13 sync: upstream/Dev 3767ba87e (0.1.42-nuviodv.13)

Merge a57ba451f brings 7 upstream commits with no conflicts: home keyboard scroll animation,
nearby catalog row prefetch, desktop cinematic details background, desktop background modes
with full-bleed hero, catalog title hover removal, and JDK 25 for desktop builds and tests.
JDK 25: adopted. Upstream sets a Gradle toolchain launcher for desktop compile, run, test and
jpackage. desktop-release.yml already installs Temurin 25, and the local gate resolves the
provisioned JBR 25 toolchain, so the workflow needed no change. Fork features are unchanged
(identity/RPDB, playback details, AnimeJaNai/SVP + ledger, runtime pins, SIMKL/MDBList,
updater, LFS-free runtime fetch); player_bridge.cpp was not touched by upstream.

Fix 245c50114: upstream's desktop row prefetch scheduler dropped a request after 24 deferred
frames when Compose's composition estimate stayed above its 4 ms budget (warm estimates from
heavier rows, slower machines). HomePrefetchTest failed this way in the full suite but passed
alone. A starved request now finishes once with a generous budget. Version bump a32666d70
(0.1.42-nuviodv.13, VERSION_CODE 62) is the last application commit.

Verification: contract tests 11/11. Build ticket 117ec547e37893b5ad52768c52ba5351 attempt 1
(`:composeApp:desktopTest :composeApp:packageReleaseMsi`) passed: 2543 tests in 368 suites,
0 failures, 15 skipped, tree exit verified; ticket closed.

Release: run 49153820722 (publish, windows) created normal release 0.1.42-nuviodv.13 at
a32666d70. MSI sha256 7ff4b7eeb04bbdcd7462269681ebe8173a64d200d562bd3731e80b046c71d0c6 matches
SHA256SUMS.txt and the GitHub digest; verify_nuviodv_windows_msi.py: ProductVersion 1.1.4213,
0.1.42-nuviodv.13/62, SIMKL/MDBList/Trakt IDs present, Supabase configured, updater
Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll. Not installed locally.

## 2026-12-13 fix: zero-touch AnimeJaNai with priority over RTX Video (0.1.42-nuviodv.12)

Owner complaints: RTX VSR made the panel skip AnimeJaNai and SVP, and AnimeJaNai needed
two switches, a runtime download, a manual "prepare" and replaying the video. d3670d15e:
AnimeJaNai/SVP no longer skip for RTX VSR/HDR; when either plans a stream, PlayerEngine
starts it with RTX VSR and RTX HDR off. Turning Automatic AnimeJaNai on installs the
runtime when missing and a finished install turns Automatic on.
AnimeJaNaiPreparationController.startAutomaticPreparation (Main, Windows) builds engines
in advance in the background, one at a time and never during playback, for 1920x1080
and 1280x720 at 24 and 30 fps (EngineKey rounds 23.976/29.97) from bundled H.264 samples
(`playback/animejanai-samples`, 287 KB total, extracted next to the runtime). Any other
shape a stream needed is built automatically 3 s after the player closes. Preparation
only builds the preferred profile's engine (no benchmark). The live frame-drop monitor
stays the safety net: it records the breach, drops to a prepared cheaper profile or turns
off for the stream and queues the cheaper profile. The prepare/cancel button is gone; the
settings row and player panel show the build progress. Playback classifies the title from
the player's metadata (waits up to 3 s for it), and rule set v3 adds localized/anime genre
aliases (Animación, Animação, Animazione, Anime, アニメーション, 16 and others). Version
bump c0489b79e (0.1.42-nuviodv.12, VERSION_CODE 61) is the last application commit.

Verification: build ticket 4366f39eb234b297472fc9a58d807c3b attempt 2
(`:composeApp:desktopTest --tests com.nuvio.app.features.playback.*`) passed 57/57 in 8
suites (attempt 1 failed on a missing test import, corrected). The full desktopTest suite
was not rerun locally; CI built the MSI.

Release: run 49137464992 (publish, windows) created normal release 0.1.42-nuviodv.12 at
c0489b79e. MSI sha256 3afe2541d359aec618346424ae3808a3763daaf53f473ae1954a571fed6aa301
matches SHA256SUMS.txt and the GitHub digest; verify_nuviodv_windows_msi.py: ProductVersion
1.1.4212, 0.1.42-nuviodv.12/61, SIMKL/MDBList/Trakt IDs present, Supabase configured,
updater Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll;
the jar contains the four sample clips and rule set v3. Not installed locally; engine
building on the owner's GPU is not yet observed live.

## 2026-12-13 fix: hide the Animation toggle while AnimeJaNai and SVP are off (0.1.42-nuviodv.11)

The per-title Animation toggle only steers AnimeJaNai (animation) and SVP (live action), yet it
was shown even with both Off in Settings, where it does nothing. 0f2469769 adds
`PlayerSettingsUiState.animationEnhancementsEnabled` (AnimeJaNai or SVP mode Automatic):
rememberAnimationToggle returns null without it, hiding the toggle on details, the
continue-watching sheet, poster menus and the player, and enhancementPanelSupported also
requires it, so the player's Enhancements panel/button is hidden. AnimationClassificationTest
asserts it is false by default and true with either mode Automatic. Version bump 300a1b692
(0.1.42-nuviodv.11, VERSION_CODE 60) is the last application commit.

Verification: contract tests 11/11. Build ticket 222ab9fda9afd016da8884e99cc34ea7 attempt 1
(`:composeApp:desktopTest :composeApp:packageReleaseMsi`) passed: 2529 tests in 362 suites,
0 failures, 15 skipped, tree exit verified; ticket closed.

Release: run 49133720522 (publish, windows) created normal release 0.1.42-nuviodv.11 at
300a1b692. MSI sha256 366cabd224c1badace3301a9bc41a4a9666e1ae7834f2cb6becd6607a28ebcbb matches
SHA256SUMS.txt and the GitHub digest; verify_nuviodv_windows_msi.py: ProductVersion 1.1.4211,
0.1.42-nuviodv.11/60, SIMKL/MDBList/Trakt IDs present, Supabase configured, updater
Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll. Not installed
locally.

## 2026-12-13 fix: Account settings sign-in without local wipe (0.1.42-nuviodv.10)

A signed-out app that entered with cached profiles showed only "Sign Out" on Settings >
Account, and Sign Out runs LocalAccountDataCleaner/DesktopStorage.wipe, deleting all of
%APPDATA%/NuvioDV (keys, settings, downloads). 72bea9b4b shows "Sign In" when not
authenticated: AuthRepository.requestSignIn() sets signInRequested, and AppGate (on
Unauthenticated) cancels the cached-profile entry, clears profiles in memory and opens the
Auth screen without touching disk. Version bump 8d25cbd0f (0.1.42-nuviodv.10, VERSION_CODE 59)
is the last application commit.

Release CI: run 49121598081 failed at "Fetch Windows runtime" because the repository's Git LFS
budget is exhausted. 627aa310d/81e5ba9f3 make that step download nuviodv-windows-x64.zip from
the owned Darkaxt/mpv release `nuviodv-windows-ajn.3` (byte-identical libmpv-2.dll and
ajn-mvtools.dll) and extract it with 7-Zip; runtime-pins.sha256 still verifies both. When the
pins are promoted, update `runtime_tag` in desktop-release.yml too. (The macOS job still uses
LFS; macOS is not published.)

Verification: contract tests 11/11. Build ticket c8cbfb237bb6d766a41d46eca88f639d attempt 1
(`:composeApp:desktopTest :composeApp:packageReleaseMsi`) passed: 2528 tests in 362 suites,
0 failures, 15 skipped, tree exit verified; ticket closed.

Release: run 49122157062 (publish, windows) created normal release 0.1.42-nuviodv.10 at
81e5ba9f3. MSI sha256 cb00be89f8662eca51ae62bc9f8e79f2dfc544886e201ee55c7e8859eac31233 matches
SHA256SUMS.txt and the GitHub digest; verify_nuviodv_windows_msi.py: ProductVersion 1.1.4210,
0.1.42-nuviodv.10/59, SIMKL/MDBList/Trakt IDs present, Supabase configured, updater
Darkaxt/NuvioDesktopDV, runtime pins libmpv-2.dll and ajn-mvtools.dll. Not installed locally.

## 2026-12-13 recurring maintenance: upstream Dev bef1e9ee8 (0.1.42-nuviodv.9)

Merged NuvioMedia/NuvioDesktop Dev bef1e9ee8 (20 commits, 60 files: Windows shortcut/icon
refresh and packaged icon sizes, Settings toggle to turn off gamepad input (#1280), controller
Back routing and hover-preview dismissal, search focus/Tab, editor shortcuts, hover action
labels, player pinch/sideways-scroll ignore and focused-button keys, primary-display maximize
bounds, shelf arrows and episode scrollbar, Linux fullscreen, hidden external-player page,
desktopTest profile isolation) in 1ce61a90b. Conflicts: build.gradle.kts desktopTest keeps
the fork's `nuviodv.storage.root` isolation and adds upstream's temporary user profile;
DetailActionButtons imports (fork classification plus upstream isDesktop/delay);
PlaybackSettingsModel keeps the fork's testable `desktop` parameter with upstream's Player-page
gate; DesktopMaximizedBounds takes upstream's null on the primary screen (native maximize) and
keeps the fork's resize-margin outer bounds on secondary screens (both tests kept);
WindowsAppShortcutIconUpdater uses upstream's icon resource layout under %LOCALAPPDATA%/NuvioDV,
also for the legacy cached-icon refresh. The gamepad toggle (`controllerInputEnabled`,
DesktopStorage `nuvio_controller_input`) is checked by ForegroundGate.pauseIfDisabled at the
top of the Windows XInput loop (the fork's controller path lives in the same
DesktopControllerInput) and the SDL loop: it releases held buttons, stops analog scroll and
deactivates the controller; re-enabling passes through the gate's suppress-held foreground
transition. No player_bridge.cpp changes; libmpv/ajn-mvtools pins unchanged. Version bump
dce015ea3 (0.1.42-nuviodv.9, VERSION_CODE 58) is the last application commit.

Verification: contract tests 11/11. Build ticket 94629601 attempt 1
(`:composeApp:desktopTest :composeApp:packageReleaseMsi`) passed: 2528 tests in 362 suites,
0 failures, 15 skipped (ControllerForegroundGateTest 16/16), tree exit verified; ticket closed.

Release: run 49105071476 (publish, windows; macOS/Linux skipped) created normal release
0.1.42-nuviodv.9 at dce015ea3. MSI sha256 a5f4a5dcad9ff7933a01aa0ae40dc7bf8dc4a024762e161159bf1557493b943a
matches SHA256SUMS.txt and the GitHub digest; verify_nuviodv_windows_msi.py: ProductVersion
1.1.4209, 0.1.42-nuviodv.9/58, SIMKL/MDBList/Trakt IDs present, Supabase configured, updater
Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll. Not
installed locally: the user updates through the app's updater.

## 2026-12-13 recurring maintenance: upstream Dev eea937394 (0.1.42-nuviodv.8)

Merged NuvioMedia/NuvioDesktop Dev eea937394 (132 commits, 276 files: Windows player
handle registry so callbacks for released players are ignored, shutdown thread owning the
worker it joins, no mpv retry of finished HLS streams (`reconnect_streamed` dropped),
resume by progress fraction, separate audio URL via EDL, animated splash, torrent
downloads, QuickJS plugin callbacks, download pause interruption, translations) in
ee9f93f46. Conflicts: DetailActionButtons imports (fork Animation/Check plus upstream
Bookmark); PlayerEngine.desktop keeps the AnimeJaNai/SVP status effect with upstream's
`sourceAudioUrl` key; NativePlayerController takes upstream `mpvPlaybackSource` and still
sets the AnimeJaNai preparation source, and passes `initialProgressFraction` on both the
plain and the start-options create paths. player_bridge.cpp auto-merged WRONG silently:
the fraction reached the fork's shared `createNativePlayer` but neither JNI entry point, so
it would not have compiled; both `create` and `createWithStartOptions` now take
`jfloat initialProgressFraction`, as do the Kotlin external and NativePlayerCreateArgs.
The JNI contract test maps Float to jfloat. Upstream's handle registry covers the fork
start-options path (shared `registerPlayer`). libmpv/ajn-mvtools pins unchanged. Version
bump 228ef8123 (0.1.42-nuviodv.8, VERSION_CODE 57) is the last application commit.

Verification: contract tests 11/11 (first run failed only on the missing Float mapping).
Build ticket 7861bdbe attempt 1 (`:composeApp:desktopTest :composeApp:packageReleaseMsi`)
passed: 2497 tests in 353 suites, 0 failures, 15 skipped, tree exit verified; ticket closed.

Release: run 49046361626 (publish, windows; macOS/Linux skipped) created normal release
0.1.42-nuviodv.8 at 228ef8123. MSI sha256 1c01a2535082f2b83fc62f1d4b88b9675aa709a56301b8cfc2715433344bdc76
matches SHA256SUMS.txt; verify_nuviodv_windows_msi.py: ProductVersion 1.1.4208,
0.1.42-nuviodv.8/57, SIMKL/MDBList/Trakt IDs present, Supabase configured, updater
Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll. Not
installed locally: the user updates through the app's updater.

## 2026-12-11 recurring maintenance: upstream Dev b3df86a3c (0.1.42-nuviodv.7)

Merged NuvioMedia/NuvioDesktop Dev b3df86a3c (3 commits, PR #1417: SDL2 pad input ignored
while another app is in front, Linux X11 foreground probe with cached window XIDs, a 100 ms
focus-probe throttle and PointerRoot handling) in 3659a1265. Clean auto-merge of
DesktopControllerInput.kt and ControllerForegroundGateTest.kt: the changes only touch the
SDL2 (Linux/macOS) loop and add ForegroundGate.onBackground/onForeground; the fork's Windows
XInput foreground gate, dual-pad input and spatial navigation are unchanged. No
player_bridge.cpp changes. Version bump c2a0c4f09 (0.1.42-nuviodv.7, VERSION_CODE 56) is the
last application commit.

Verification: contract tests 11/11. Build ticket 2b236059 attempt 1
(`:composeApp:desktopTest :composeApp:packageReleaseMsi`) passed: 2440 tests in 344 suites,
0 failures, 15 skipped (ControllerForegroundGateTest 15/15), tree exit verified; ticket closed.

Release: run 48846855173 (publish, windows; macOS/Linux skipped) created normal release
0.1.42-nuviodv.7 at c2a0c4f09. MSI sha256 3f688fb8daf1482c81d7d493885d85197f09e0ce715f6162f165591dc9ac2a3f
matches SHA256SUMS.txt; verify_nuviodv_windows_msi.py: ProductVersion 1.1.4207,
0.1.42-nuviodv.7/56, SIMKL/MDBList/Trakt IDs present, Supabase configured, updater
Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll. Not
installed locally: the user updates through the app's updater.

## 2026-12-09 recurring maintenance: upstream Dev 3bc13a527 (0.1.42-nuviodv.6)

Merged NuvioMedia/NuvioDesktop Dev 3bc13a527 (6 commits: #1388 video-only playback offer on
audio DRM failure and libmpv keeping video when audio fails to initialize; #1243 Linux HiDPI
player controls at logical resolution) in 71f57ffa7. Conflicts in NativePlayerController.kt
(kept fork AnimeJaNai/SVP handle attachment and debug hooks plus upstream disableAudio) and
windows/player_bridge.cpp (kept fork mpvLog forwarding plus upstream audio-error detection).
ccb9fd1d6 makes playWithoutAudio carry the AnimeJaNai/SVP plans. The silent auto-merge did not
compile: upstream used MPV_LOG_LEVEL_ERROR, absent from the fork's minimal mpv header, fixed in
3380b4656. Note: upstream sends mpvEndFileAudioError but no Kotlin consumer maps it to the
"[audio-drm] " prefix yet (same as upstream). Version bump b77f0b1b6 (0.1.42-nuviodv.6,
VERSION_CODE 55) is the last application commit.

Verification: contract tests 6/6 + 1 (2 subtests). Build ticket c6a465e6 attempt 1 failed
(C2065 in buildWindowsPlayerBridge); corrected attempt 2 (`:composeApp:desktopTest
:composeApp:packageReleaseMsi`) passed: 2432 tests, 0 failures, 15 skipped, tree exit
verified; ticket closed.

Release: run 48341664115 (publish, windows; macOS/Linux skipped) created normal release
0.1.42-nuviodv.6 at b77f0b1b6. MSI sha256 d738e75b0434dd4789c3fd37885e611d86c4a02447146100b6bab155147f5030
matches SHA256SUMS.txt; verify_nuviodv_windows_msi.py: ProductVersion 1.1.4206,
0.1.42-nuviodv.6/55, SIMKL/MDBList/Trakt IDs present, Supabase configured, updater
Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll. Not
installed locally: the user updates through the app's updater.

## 2026-12-09 recurring maintenance: upstream Dev f0a9648ab (0.1.42-nuviodv.5)

Merged NuvioMedia/NuvioDesktop Dev f0a9648ab (5 commits: focus rings fitted to card shapes
and drawn with the theme accent gradient, animated focus scroll with an edge gap, sidebar
padding before the focus ring) in af485798f. Clean auto-merge of 10 commonMain UI files and
.gitignore; no conflicts, no native/player_bridge.cpp changes. Version bump d064599ea
(0.1.42-nuviodv.5, VERSION_CODE 54) is the last application commit.

Verification: contract tests 11/11. Build ticket 4743f42c attempt 1
(`:composeApp:desktopTest :composeApp:packageReleaseMsi`) passed: 2432 tests, 0 failures,
15 skipped, tree exit verified; ticket closed.

Release: run 48195949447 (publish, windows) created normal Latest release 0.1.42-nuviodv.5
at d064599ea. MSI sha256 7e9477eb26b5377bb7dbe6431616d2d731d15dceda47ffe4c20302ac8d9ad27c
matches SHA256SUMS.txt; verify_nuviodv_windows_msi.py: ProductVersion 1.1.4205,
0.1.42-nuviodv.5/54, SIMKL/MDBList/Trakt IDs present, Supabase configured, updater
Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll. Not
installed locally: the user updates through the app's updater.

## 2026-12-08 recurring maintenance: upstream Dev 307f224da (0.1.42-nuviodv.4)

Merged NuvioMedia/NuvioDesktop Dev 307f224da (#1371 JNA dispatch library loaded from the
app cache, #1375 storage hardening: failure-tolerant preference writes, detached cursor
lookups, pending-cache cleanup, controller Enter replayed outside the Compose frame) in
a28a2a6dd. One conflict: DesktopStorage.persist takes upstream's atomic
`DesktopCache.writeAtomically` write with failure logging and keeps the "NuvioDV desktop
preferences" header and the fork `nuviodv.storage.root` property. No native/player_bridge.cpp
changes. Version bump 94caa06c5 (0.1.42-nuviodv.4, VERSION_CODE 53) is the last application
commit.

Verification: contract tests 11/11. Build ticket bff79b0e attempt 1
(`:composeApp:desktopTest :composeApp:packageReleaseMsi`) passed: 2432 tests, 0 failures,
15 skipped, tree and daemon exit verified. The QuickJS stress-test hang did not recur.

Release: run 48175459451 (publish, windows) created normal Latest release 0.1.42-nuviodv.4
at 94caa06c5. MSI sha256 a51bba58d49b18d1a13ddd86aac6bd6dad78cd441845da5eac3fadb78b705905
matches SHA256SUMS.txt; verify_nuviodv_windows_msi.py: ProductVersion 1.1.4204,
0.1.42-nuviodv.4/53, SIMKL/MDBList/Trakt IDs present, Supabase configured, updater
Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll. Not
installed locally: the user updates through the app's updater.

## 2026-12-08 recurring maintenance: upstream Dev a4aafd975 (0.1.42-nuviodv.3)

Merged NuvioMedia/NuvioDesktop Dev a4aafd975 "Merge mobile/cmp-rewrite into Dev" (139
commits) in e851e7499. Conflicts: composeResources strings.xml keeps fork
Animation/AnimeJaNai/SVP strings plus upstream calendar strings; MetaDetailsRepository
keeps `resolveMetaFromManifests` with upstream `requestTimeoutMs = FETCH_TIMEOUT_MS`;
HomeContinueWatchingSection keeps the RPDB portrait selection and the poster-cache
fallback unwrap together with upstream premiere badges and its thumbnail-equality check.
No native/player_bridge.cpp changes in the merge. Version bump 872125f17 (0.1.42-nuviodv.3,
VERSION_CODE 52) is the last application commit.

Verification: contract tests 11/11. Build ticket 9f2bb70c attempt 1 failed:
PluginRuntimeConcurrencyStressTest hung a 30 s round again on quickjs-kt 1.1.1. Review
found per-runtime thread confinement and the plugin Semaphore intact; root cause NOT
confirmed (candidates: native QuickJS/JNI hang, or the quickjs-kt `withLockSync` spin fixed
upstream in unreleased PR #284; 1.1.2/1.1.3 contain no hang fix). No speculative fix:
decb42240 makes the test dump `plugin-js-*` thread stacks on a hung round and resume search
before each run. Attempt 2 (`:composeApp:desktopTest :composeApp:packageReleaseMsi`)
passed: 2432 tests, 0 failures, 15 skipped, stress test 1.3 s, tree exit verified. The
pass does not prove the hang is gone; the next occurrence will carry stacks.

Release: run 48154622262 (publish, windows) created normal Latest release 0.1.42-nuviodv.3
at 872125f17. MSI sha256 0b6344412724a5565a344aa34656eb620d87b850f78375a51148c2f030ea0c6c
matches SHA256SUMS.txt; verify_nuviodv_windows_msi.py: ProductVersion 1.1.4203,
0.1.42-nuviodv.3/52, SIMKL/MDBList/Trakt IDs present, Supabase configured, updater
Darkaxt/NuvioDesktopDV, RPDB key, runtime pins libmpv-2.dll and ajn-mvtools.dll. Not
installed locally: the user updates through the app's updater.

## 2026-12-04 recurring maintenance: upstream Dev 61ffbf9fe (0.1.42)

Merged NuvioMedia/NuvioDesktop Dev 61ffbf9fe (161 commits, 0.1.42-alpha) in ade3589d0.
Conflicts: NativePlayerController keeps upstream User-Agent retry, ClearKey `lavfOptions`
and state-read locking plus fork AnimeJaNai/SVP plans (enhancement streams restart in
attachSource, so a User-Agent retry gets a fresh stream; teardown detaches enhancements
before awaitStateReads; snapshot keeps the media-info fields). `createWithStartOptions`
(Kotlin external, NativePlayerCreateArgs and JNI) now also carries `lavfOptions`, so
ClearKey works with AnimeJaNai/SVP. player_bridge.cpp keeps fork start options and the
`mpvLog:` filter alongside upstream `sendPlayerLog`; on players a start-option log level
only raises verbosity (`raiseLogs`), never below upstream's info. PlayerEngine keeps the
enhancement status effect and onTick; SettingsNavigationTest keeps the fork desktop
parameter; values-zh from upstream. Release contract version base updated to 0.1.42.

Verification: ticket 8f800d4e attempt 1 failed in buildWindowsPlayerBridge (duplicate
`mpv_event_log_message` left by the auto-merge; fixed). Attempt 2 compiled and packaged
but PluginRuntimeConcurrencyStressTest hung one 30 s round on quickjs-kt 1.0.19 (the
earlier per-runtime thread confinement did not cover it). Root cause: quickjs-kt mutated
process-wide JNI globals without a lock on concurrent create/close (dokar3/quickjs-kt
#273); a63ca66fd moves to 1.1.1 (#274; 1.1.0's breaking change is ModuleLoader-only,
unused). Ticket closed; renewed ticket ceb7cd11 attempt 1: `:composeApp:desktopTest
:composeApp:packageReleaseMsi` passed, 2334 tests, 0 failures, 15 skipped, stress test
1.24 s, tree exit verified; contract tests 11/11. Publish run 47319658931 refused
0.1.42-nuviodv.1 because the bump was not the final application change, so fafecfac8
bumps to 0.1.42-nuviodv.2 / 51 (version-only; .1 never published). Publish run
47320016549 released normal Latest 0.1.42-nuviodv.2: MSI 9bcbb6e6...c8124, SHA256SUMS
OK, verifier: version/code 51, MSI 1.1.4202, jar 8c6f9e4a...6b59d, Supabase, RPDB,
updater Darkaxt/NuvioDesktopDV, runtime pins. Local install awaits the user's "install".

## 2026-12-01 recurring maintenance: upstream Dev ba5fa7735 (0.1.41)

Merged NuvioMedia/NuvioDesktop Dev ba5fa7735 (101 commits) as 0.1.41-nuviodv.1 / build 49
(MSI 1.1.4101) in b67243460. Six conflicts resolved: NativePlayerBridge adopts upstream
`nativeLibraryDirectory` (fork-private `loadedDirectory` removed, libmpv version probe reads
it); MainAppContent follows upstream's LaunchScreen refactor (launch overlay removed) while
keeping the RPDB resume-prompt poster; RPDB and Usenet rows both kept in integrations and
settings search; values-vi taken from upstream (fork side was line endings only); version
file. Release contract version base updated to 0.1.41. Runtime pins unchanged.

Verification: 11 contract tests pass; Gradle gate ticket e344e6c9e5a49c23048311c9ebc89267
attempt 1 (workflow cf759c10) `:composeApp:desktopTest :composeApp:packageReleaseMsi`
BUILD SUCCESSFUL, 2266 tests, 0 failures, 13 skipped, tree exit verified.

Release: publish run 46625120506 (windows) created normal release 0.1.41-nuviodv.1 at
b67243460. MSI SHA-256 87967b4826b1e83f1d743f7b332db4d61cec2138bb8adb21b42c943648c14ad9
matches SHA256SUMS.txt; verify_nuviodv_windows_msi.py: ProductVersion 1.1.4101,
0.1.41-nuviodv.1/49, SIMKL/MDBList/Trakt client IDs, Supabase, updater
Darkaxt/NuvioDesktopDV, RPDB key, runtime pins (libmpv-2.dll, ajn-mvtools.dll).

Installed 2026-12-01 on the owner's "install" via the elevation broker (msiexec exit 0,
launched/elevated true): DisplayVersion 1.1.4101; the installed composeApp-desktop jar
SHA-256 f96aef53...cc02 equals the verified release jar; %APPDATA%/NuvioDV profile kept.

Native mpv: Darkaxt/mpv master merged mpv-player/mpv 6a98198312 (7 commits: macOS
menu/input, CI, a whitespace fix in player/loadfile.c) as 82d052dbfd; no Windows source
impact, so no native rebuild or release.

## 2026-11-28 recurring maintenance: upstream Dev 1ece6d7ae

Merged NuvioMedia/NuvioDesktop Dev 1ece6d7ae (31 commits) as 0.1.39-nuviodv.2 / build 48
(MSI 1.1.3902); upstream semver is still 0.1.39. Six conflicts resolved: RPDB artwork kept
in the continue-watching wide card, poster card and grid (adopting upstream
memoryCacheKeyExtra, detail line and hover source); hover preview adopts the upstream
refactor with the fork's common-API scroll pointerInput; NativePlayerController keeps the
AnimeJaNai/SVP start options and uses upstream per-source eventSinkFor; player_bridge keeps
log-message events and adds upstream end-file error events. Runtime pins unchanged.

Test storage isolation: desktopTest previously read and wrote the user's real
`%APPDATA%/NuvioDV` profile (upstream has the same defect with `Nuvio`). An interrupted
fail-fast run left a fake-server fixture (`server_credentials.properties`, id cfake) that
broke HomeCatalogDefinitionTest and would have shown a fake "Box" server in the installed
app; it was moved out of the profile. Real `nuvio_watch_progress.properties` and
`nuvio_player_track_preferences.properties` were also modified during test runs (writing
tests not identified). DesktopStorage now honours the `nuviodv.storage.root` system
property (data/ and cache/ beneath it); the desktopTest task sets it to
`build/desktop-test-storage` and clears it before each run. DesktopTestStorageIsolationTest
guards it. After the fix the real profile is untouched by test runs.

QuickJS concurrency race (open finding from the Gradle 9.9.2 entry) fixed: concurrent
plugin executions intermittently hung (result callback never fired) or raised a spurious
QuickJsException via setUnhandledPromiseRejection. New PluginRuntimeConcurrencyStressTest
(40 rounds x 32 parallel, 30 s per round) failed on quickjs-kt 1.0.15 and still failed on
1.0.19. Fix: each desktop QuickJS runtime is confined to its own dedicated thread for its
whole lifetime (`withPluginJsThread` in PluginRuntime.desktop.kt; JsRuntime.use routes
through it); previously its continuations and async jobs resumed on arbitrary
Dispatchers.Default threads. Android/iOS keep their dispatchers (no-op hook). quickjs-kt
1.0.19 is kept (close() deadlock and JNI leak fixes); it raises kotlinx-coroutines to 1.11.0
and kotlin-stdlib to 2.4.21 at runtime. Coverage limit: the Android target of this repo
(quickjs-kt-android) is not compiled by the desktop gate check.

Verification (Gradle gate): ticket af2362b23355e8d157a33bdc91a84683 attempts 1-4 failed
(89dd5019 PluginRuntimeDesktopTest 60 s timeout; 3b43e0c2 HomeCatalogDefinitionTest from the
leftover profile fixture; 57a8ef99 stress test on 1.0.15; 10074185 stress test on 1.0.19)
and was closed at the correction limit. Renewed ticket 5fb49a025d8c32aa7e1b87101624c786
attempt 1 (workflow 57d37dd754b7cdb2086abd94a823b902): executed
`:composeApp:desktopTest :composeApp:packageReleaseMsi` BUILD SUCCESSFUL, 2179 tests,
0 failures, 13 skipped; stress test 1.19 s; tree exit verified. Source contracts pass
(pipeline 7ec86901).

Release: merge bfc2dac44 pushed to Dev; publish run 46139148833 (windows) created normal
release 0.1.39-nuviodv.2 (not draft/prerelease, tag at bfc2dac44). MSI SHA-256
9d61028f4e3a6ba663529d5edfbceb9f34f1ee50f016e15c86b25612d7333dc8 matches SHA256SUMS.txt;
verify_nuviodv_windows_msi.py: ProductVersion 1.1.3902, version/code 0.1.39-nuviodv.2/48,
SIMKL/MDBList/Trakt client IDs present, Supabase configured, updater Darkaxt/NuvioDesktopDV,
RPDB key, runtime pins (libmpv-2.dll, ajn-mvtools.dll).

PENDING: local install. The elevation broker declined the msiexec upgrade before launch
(`fullscreen_active`: a fullscreen app was active); nothing was started and installed is
still 1.1.3901. Resolution: resubmit the same verified MSI on the user's direction, then
verify installed 1.1.3902 and the packaged updater/SIMKL config.

## 2026-11-28 Gradle 9.9.2 wrapper (COMPLETE)

Request weekly-20261128-nuvio-gradle from LLM Coordinator: move from Gradle 9.4.1 to
9.9.2. Both wrappers change (`gradle/wrapper` and the unused-for-builds
`vendor/compose-media-player/gradle/wrapper`; the root build includes only
`vendor/compose-media-player/mediaplayer`), so no 9.4.1 reference remains. No
AGP/Kotlin/JDK change is required: Gradle 9.9.2 is tested with AGP 9.0-9.5.0-alpha10
and Kotlin 2.0.0-2.5.0-Beta1 and runs on JVM 17-27 (pins AGP 9.2.0, Kotlin 2.4.10,
local Zulu 21, CI JDK 25). Kotlin's own table lists Gradle only up to 9.7.0, so newer
Gradle may emit deprecation warnings; no KGP release lists 9.9.2 yet.

Verification (Gradle gate): original ticket 3186949f0bfa7c264b051deb4cbccbad attempt 2
(workflow a46fea31d6cd30100bdc3c40618ee2f4) failed 1 of 1321 tests
(PluginRuntimeDesktopTest concurrent scraper executions, QuickJsException at
setUnhandledPromiseRejection). The 9.4.1 control (6b92995c0a7650b635f4a5123edc92dc)
restored desktopTest FROM-CACHE and is not evidence. Renewed ticket
225a3e64e6de65657c7202eb2342d04b: `--version` 9.9.2 (0c35f7271ea127db984909498386cfb8);
executed `:composeApp:desktopTest :composeApp:packageReleaseMsi` BUILD SUCCESSFUL
(84c0937c609c7b83f8e3272a1ea04dfb); three forced reruns of PluginRuntimeDesktopTest
pass (ce743d48129a9f387f034e2192ee4d03, 48d3151acaf4618b78ab5aa82ca564cc,
71a5fcb53dd06cef6380eb2ab92ebdf1). Tree exit verified for all.

Open finding (not fixed): the concurrent QuickJS test is intermittently flaky (1 failure,
4 passes); suspected native quickjs-kt 1.0.15 concurrency race, unconfirmed. Non-blocking
warnings: `registering` deprecation (composeApp/build.gradle.kts:1740), Gradle 10
deprecations, and a configuration-cache problem in packageReleaseMsi.

## 2026-11-22 Desktop delivery completion (COMPLETE)

The user renewed the expired installation approval. Native broker request
63ef3b434cc59ab57b7a4e06e2b2ca59e4631526d4194cf9245e541a002d40c1 is accepted,
launched and completes elevated with command/MSI exit 0, no reboot. The downloaded
normal 0.1.38-nuviodv.1 MSI matches the previously qualified immutable SHA-256
6fde6db151209c5e3c835fb7f245c87fadf5d6543551f6d43e9741adbe9ee393. No rebuild or
new release is needed. This resolves the Desktop installation stage left BLOCKED
on November 20; no maintenance acceptance criteria, blockers or deferrals remain.

Actual installed executable and MSI registry report 1.1.3801, application
0.1.38-nuviodv.1 / code 46. Installed JAR equals the exact public JAR SHA-256
1deb95fc09b1f06a4d9cfbae000e96103d17a02d489cee77a3fbb1136b20d38b. Non-empty
provider hashes, Supabase/RPDB/updater configuration and pinned libmpv/MVTools
pass. Local/Roaming profile creation identities match the freshly captured old
installation. The installed app is relaunched, responsive with one main window.

Required pre/post validation uses Pipeline workflows 041849607f89a0114ee815503d942109
and b7a93261808f1798db17611b66e24f76, each capped at 512 MiB. Both exit 0 with
verified whole-tree exit and no memory failure; no Gradle build runs. Exact D:
scratch D:\Temp\nuviodv-install-20261122 is the installed Pipeline runtime's
required scratch exception. Preverify scratch is immediately removed through
c4b0e17bcafb1101b8026366f243dddc (3 members / 1116 bytes). Final cleanup
472eb0a3c65fd3af13627733cf42cfda removes E:\Temp\nuviodv-install-20261122 and remaining
exact D: scratch (13 members / 216936777 bytes), zero exclusions/errors/residuals.
Published artifacts, application profiles, settings and credentials are preserved.

## 2026-11-25 recurring maintenance

Authorization: Claude-owned NuvioDV maintenance task (taken over from Codex
2026-11-22): all four forks, normal releases and local Windows upgrade.
Inspected tips: Mobile 0d20af832 (47 missing), Desktop 04c94b543 (134 missing),
native master d32c910be6 (38 missing), Android wrapper FortunasXP (zero missing,
AAR run 42532012258 healthy; no rebuild).

| Maintenance stage | Status | Acceptance / remaining work |
| --- | --- | --- |
| Native master sync and qualified delivery | COMPLETE | Merge 3eb49ff4bb contains d32c910be6 (libmpv gpu-next render backend, API 2.7 additive). Run 45592148860 passes pinned build, 16/0 native tests and Windows WARP GPU-next SDR/P5/P8.1, publishing normal nuviodv-windows-dv.6. Independent ZIP 7c97c36a…56b8be / DLL 82b31152…a671 hashes, manifest pins, licenses and isolated API 2.7 load pass. Evidence 11b6a7e63e pushed; worktree removed. App DLL pins unchanged. |
| Desktop upstream sync and Windows delivery | COMPLETE | Merge db7d02d816 contains 04c94b543 (JDK 25 packaging, JVM heap flags, subtitle blur JNI, controller navigation); vi line-ending and version conflicts resolved; 0.1.39-nuviodv.1 / 47. Contracts and gated desktopTest (303 suites, 0 failures) + packageReleaseMsi pass. Windows-only run 45595585449 publishes normal 0.1.39-nuviodv.1. Public MSI SHA-256 d65074c9587f9f91ef7a9c245b033f2058a89efc8eb733cdb890556e43ff06e7 matches SHA256SUMS; verifier confirms version/code, SIMKL/MDBList/Trakt IDs, Supabase, RPDB key, updater Darkaxt/NuvioDesktopDV and pinned libmpv/MVTools. Broker-approved upgrade installs MSI 1.1.3901 (exit 0); installed JAR equals public JAR 21bdf1cb…8909; Roaming/Local profiles retained. |
| Android upstream sync and normal delivery | COMPLETE | Merge 7bed9843bc contains 0d20af832; failed daily sync 45419876570 repaired (vi line-ending and version conflicts). Contracts, focused host tests (61 suites) and full debug APK pass. Signed run 45596471577 publishes normal v1.1.0-nuviodv.6 / 12275; APK 6e6299ea…0a8c, existing signer 1fb94424…d571 (v2), identity, ARM64-only payload and AAR-identical native libraries pass. |
| Issue delta | COMPLETE | Candidates only: #2574 purple screen after minutes of playback (new 11-22 comment, no logs or player identified); #2754 libmpv addon subtitles with broken fonts/joined words (no logs). Baselines #1730/#1675/#1723 unchanged. |

## 2026-11-20 recurring maintenance

Authorization: existing heartbeat, all four source forks, normal releases and
local Windows upgrade. Preserve all shipped features and native application pins.
Inspected tips: Mobile e022cfdf7 (already contained in origin 0df56f67e), Desktop
f63acabea (40 missing commits), native master d11ffba253 (90 missing commits),
Android wrapper fee434bfc (zero missing). Canonical native feature checkout stays
on 814006b7fa; use a disposable detached master worktree only for native work.

| Maintenance stage | Status | Acceptance / remaining work |
| --- | --- | --- |
| Android delivery and wrapper reconciliation | COMPLETE | Daily sync 44741250885 and release 44534094643 pass. Normal v1.1.0-nuviodv.3 / 12272 at 0df56f67e contains inspected upstream. Downloaded APK SHA-256 4a7f7051507bcb2125dea77ac98cc1229a6a4ae3cc8c630efe15a9fba958b159; existing signer/v2 signature, identity, all ten AAR libraries, provider hashes and updater pass. Wrapper run 42532012258/artifact 13637774468 healthy, unexpired; no native changes/rebuild. |
| Desktop upstream sync and Windows delivery | BLOCKED | Merge adc0ee5a5 contains inspected upstream. Full tests/local MSI pass; Windows-only run 44830008863 publishes normal 0.1.38-nuviodv.1 / 46. Public MSI SHA-256 6fde6db151209c5e3c835fb7f245c87fadf5d6543551f6d43e9741adbe9ee393 and contents/pins/provider hashes pass. Exact upgrade request ccff2debf7cd7f325585b77aaa4702b23140753a4579b6837d20a592144f8307 returns approval_timeout / launched=false. Installed MSI remains 1.1.3701; the new-version installed/continuity gate requires renewed genuine broker consent. |
| Native master sync and qualified delivery | COMPLETE | Merge 556759ef6e contains inspected d11ffba253; run 44831823224 passes pinned native build/contracts and actual Windows SDR/P5/P8.1 on attempt 1, publishing normal nuviodv-windows-dv.5. Independent public assets/source/lock/licenses/API/frame checks pass. Final evidence eaa4384755 is pushed; canonical feature HEAD/pins unchanged. Disposable worktree/private registration cleanup 2721dc7d25f620347b764b0bfca3cddd removes 992 members / 15985261 bytes, zero residuals. |
| Issue delta and final reconciliation | COMPLETE | All four live inspected upstream tips are contained in pushed fork branches; relevant sync/release/native/AAR runs succeed and all public releases are normal with independently verified assets. Issue delta/baselines reconciled, #2730 is an owner-review candidate only. Desktop installed version/configuration/JAR/profile identities remain unchanged after approval_timeout. Final cleanup e94349db971da6d23978c1bdcdaf854b removes 40 members / 638055512 bytes with no residuals. Overall local Desktop delivery remains incomplete at the explicit external consent blocker. |

Each maintenance stage is a complete independent product outcome; only one is
ACTIVE. Required implementation, integration and source reconciliation within
that outcome precede compilation and delivery. No parallel heavy workloads,
automatic feature-branch promotion or issue-driven patches. No tracked deferrals.
Scratch: E:\Temp\nuviodv-maintenance-20261120, registered in cleanup transaction
e94349db971da6d23978c1bdcdaf854b. Exact D: exceptions for native/worktree and MSI
small-file I/O will be recorded before creation and cleaned after last use.

Desktop source is ready for validation at the integrated merge of f63acabea:
all 40 upstream commits are present; owned workflows are retained, Desktop version
is 0.1.38-nuviodv.1 / 46. Windows event handling retains both filtered enhancement
logs and upstream VIDEO_RECONFIG-driven SDR-only RTX HDR. Existing start-option
JNI signatures, shutdown order, native pins, animation overrides/ledger, RPDB,
updater and provider configuration remain intact. Shared subtitle labels, download
redesign, focus/navigation, source fallback and ratings/Trakt changes are retained.
No unresolved merge/source gaps. Source contracts, full managed desktopTest and
packageReleaseMsi plus public MSI/installed checks are still unexecuted.
Readiness scope nuviodv-maintenance-20261120-desktop uses the single source stage
desktop-upstream-integration and exact relative source hashes. Required tasks:
:composeApp:desktopTest :composeApp:packageReleaseMsi, managed two workers,
no parallel projects, 3 GiB Gradle/Kotlin heaps and one 512 MiB test fork.
Keep the known-compatible Kotlin 2.4.10 daemon strategy; in-process compilation
has no demonstrated need here and would change an already qualified strategy.

Desktop validation: readiness 501dc44ab0047ab9697fffca676a04ee / attempt 1,
workflow ee9d2f957eee6332ec730539e9e10de6. Full desktopTest/packageReleaseMsi and
source/JNI contracts pass. Adapter build exit 0, shared mutex acquired, observed
two workers/no parallel/3 GiB Gradle, configured 3 GiB Kotlin and one 512 MiB test
fork; no memory failure, peak aggregate working set 5329207296 bytes. Single-use
Gradle daemon exit is verified. MSVC's surviving VCTIP.EXE telemetry descendant
(PID 18620, creation 134396869915292023) kept the native job alive after the adapter
finished. Supported original-owner stop retires this exact job: native exit stays
0, full tree exit verified, native workflow CANCELLED / wrapper 130. This is an
intentional lifecycle retirement, not a failed compile or a fully green native
workflow; no unchanged compilation was repeated. Initial unquoted PowerShell argv
was rejected before admission; the same original receipt was then used with exact
quoted arguments. No second build or new receipt was launched.

Local MSI SHA-256 dfbbea910b5475988ee552344a4fb86ac0e01cabfe321739965289d175149878
passes MSI 1.1.3801 / app 0.1.38-nuviodv.1 / 46, original UpgradeCode, configured
provider hashes, Supabase, RPDB/updater and both unchanged native pins. Extraction
is spent and removed immediately: transaction 3c1aa84c02a8d9c022115cb0fd440b42,
2 members / 98975001 bytes, zero exclusions/residuals. Public release and installed
upgrade remain required. Only this evidence text changes after compiled validation.

Desktop delivery is verified at normal tag 0.1.38-nuviodv.1, source adc0ee5a5,
Windows-only run 44830008863. Public MSI SHA-256
6fde6db151209c5e3c835fb7f245c87fadf5d6543551f6d43e9741adbe9ee393 matches GitHub and
SHA256SUMS.txt. Public JAR SHA-256
1deb95fc09b1f06a4d9cfbae000e96103d17a02d489cee77a3fbb1136b20d38b passes version/code,
original UpgradeCode, provider hashes, Supabase, RPDB/updater and native pins.
MSI remains unsigned as in the established personal channel. Public extraction
cleanup ccc8a35305ba47dc274393d53ee5886c removes 2 members / 98962381 bytes with no
exclusions/residuals; spent build logs cleanup 5df84ec5a700a3c9c019289156d8f24a
removes 3 / 588470. Native broker request ccff2debf7cd7f325585b77aaa4702b23140753a4579b6837d20a592144f8307
returns approval_timeout / launched=false. No install command ran and installed
MSI remains 1.1.3701. External blocker: genuine per-command broker consent for the
exact public upgrade; resolution is a newly requested/approved broker action,
then installed-JAR/profile/configuration verification. Do not automatically replay
the expired request. This independent installation blocker parks Desktop while
native maintenance proceeds. Source/public release are verified, local deployment
is incomplete.

Native normal merge 556759ef6e contains inspected d11ffba253. Original hosted run
44831823224 passes all gates on its first attempt and publishes normal
nuviodv-windows-dv.5. Public ZIP SHA-256
d44c0a66230b266c28c4d3b90067fac31822ec52b2be713c540f12983039f0c2, DLL
d8b1c1438cc44eff8ed9ff12f8d8ab044dd1b450dde5e2788182f7097ad9fdf2, API 131078 / 2.6,
all nine asset digests, exact source/lock, ten license directories, CLI/headers/import
library, zero-failure build evidence and all Windows SDR/P5/P8.1 GPU-next cases pass.
All three public frames are visually inspected and correctly mapped. Dependency
pins, WASAPI history and canonical feature HEAD 814006b7fa remain unchanged.
Final source/evidence eaa4384755 is retained on local/origin master. Immediate
API cleanup 0d45c034952c75a38fbf8b58e9c9d44f removes 2 members / 161508352 bytes;
worktree/private-registration cleanup 2721dc7d25f620347b764b0bfca3cddd removes
992 / 15985261. Both apply without exclusions/errors/residuals. Only the canonical
feature worktree remains. No application runtime promotion or new P7 acceptance.

Issue review since 2026-11-17T21:59:28Z reads 16 open updated issue bodies and all
their comment pages, plus 11 existing baselines and PR #2676. New high-relevance
candidate #2730 (updated 2026-11-20T14:27:28Z) explicitly reports Android libmpv,
GPU-next, hardware decoding, YUV420P disabled, approximately 23.8 descriptor/s,
32768-FD exhaustion after 1348 seconds, and 32245-32446 anon_inode:sync_file entries
in 16 tombstones. It corroborates the file-descriptor exhaustion class tracked by
#1730 and references #2444. This is upstream package com.nuvio.app evidence, not a
reproduction on our patched AAR and not proof that the existing c93aa134 pin
resolves this particular report. Keep it for owner-directed validation; no patch
or upstream comment is made. #1675/#1723 and the pink/ASS/audio-focus baselines
have no new logs. #2675 / PR #2676 remain unchanged and unmerged. #2685 is now
closed (2026-11-20T21:22:40Z), with no new comments/native evidence. #2731 fails
before playback in torrent metadata/mobile-network retrieval and is not evidence
against the native rendering path. Other updates concern metadata, preferences,
iOS or feature requests outside this bounded player maintenance.
Next check uses overlap cutoff 2026-11-20T22:03:13Z and compares candidate update
times so unchanged evidence is not notified again.

Final reconciliation completes after midnight local time (November 21), retaining
the original November 20 task identity. Live remote branch tips still match the
inspected upstream tips for all four forks, and ancestry checks pass. Relevant
daily sync, Android publication, Windows publication, native qualification and
unchanged ARM64 AAR workflows are all successful. Public latest releases are
normal/non-draft/non-prerelease with the independently verified exact source and
assets listed above. Non-documentation Desktop readiness pins are byte-unchanged
after successful compilation. Re-read of the actual installed old application
matches its complete before report, including JAR hash, provider hashes, updater,
native pins and Local/Roaming profile creation identities. Broker has no active
or pending request after its timeout. No command was launched or replayed.

Final reviewed cleanup e94349db971da6d23978c1bdcdaf854b applies to 40 exact members /
638055512 bytes, zero exclusions/errors/residuals. All task E: scratch, the exact
new locally generated MSI, both D: MSI extractions, API scratch, native detached
worktree/private registration and spent D: gate logs are absent. Public artifacts,
canonical repositories, installed version, settings and pre-existing outputs are
preserved. No ACTIVE stages or tracked deferrals remain. Desktop's genuine
per-command administrator-consent blocker remains unresolved; overall installed
delivery is explicitly incomplete, although source/public release maintenance
and all independent work are verified. Next action is a newly authorized native
broker request for the same public 0.1.38-nuviodv.1 MSI (re-download and verify its
recorded hash), followed by exact installed-JAR/configuration/profile checks.

## 2026-11-17 recurring maintenance

Authorization: the existing three-day heartbeat covers all four source forks,
normal releases and the local Windows upgrade. All worktrees were clean. No other
active Nuvio repair owner appeared in the current/pinned chat inventory. Mobile
was fast-forwarded to the already published `949e6a5df` / `.2` before integration.
Inspected upstream tips: Mobile `b2e3d67ba` (66 missing commits), Desktop `c0eb7bfa7`
(111), native master `f92afa75cd` (57), wrapper `fee434bfc` (zero missing).
Mobile sync `44094106133` failed closed at merge conflicts; release `43712275657`
is healthy. Desktop `43649060098`, native `43650453489` and unchanged AAR
`42532012258` are successful. These existing deliveries do not cover the new tips.

| Maintenance stage | Status | Acceptance / remaining work |
| --- | --- | --- |
| Android upstream sync and normal delivery | COMPLETE | Merge `60c33e2d7` contains inspected `b2e3d67ba`; source contracts, managed focused tests/full debug APK and CI full Linux suite pass. Run `44188988989` publishes normal `v1.1.0-nuviodv.1` / 12270. Downloaded APK SHA-256 `1707d8ec218dfab700239fa692bae0a59113f5969272bd9ff58d36474c1d4984`, signer, identity, all native pins, provider hashes and updater pass. Fresh daily sync `44190047181` succeeds. Evidence commit `d20411813` is pushed. |
| Desktop upstream sync and Windows delivery | COMPLETE | Merge `f926cd1ba` contains inspected `c0eb7bfa7`; full gated tests/MSI, source/JNI contracts and independent public checks pass. Windows-only run `44195032115` publishes normal `0.1.37-nuviodv.1` / 45. Public MSI SHA-256 `309a4a77d7ba9b312464568fa9802854f8a401629cc4def5352d2822d906df04` is installed by approved broker request `10aa18f5eb79f7ca7f897be78368242e2992174b1cb15d18f0756cd5b5a7809b`, exit 0/no reboot. MSI registry is 1.1.3701; installed/public JAR bytes, provider hashes, updater, runtime pins and profile creation identities match. Git-only cleanup repair `b7e1f2abc` is pushed and verified without recompiling unchanged app code. |
| Native master sync and qualified delivery | COMPLETE | Source `7e14bd6985` contains inspected upstream `f92afa75cd`; original build `44197733666` passes pinned compilation/contracts. Canonical fixture-host repair `22ff2fd7b7` and same-identity requalification `44200966496` attempt 2 pass Windows SDR/P5/P8.1 and publish normal `nuviodv-windows-dv.4`. Independent ZIP SHA-256 `55e88ac1b36c2af8a5f3477b32c519f42fc7764592d8253a0248db9e2a25c570`, lock/licenses/build/runtime evidence, frames and DLL API 2.6 pass. Final evidence `52df85e9d0` is pushed; exact worktree/private registration cleanup `bcfcc6399d2c596a8e947d5d0328f9c9` removes 989 members / 15936135 bytes, no residuals. Canonical feature HEAD and app pins are unchanged. |
| Issue delta and final reconciliation | COMPLETE | Complete issue/body/comment delta and baseline checks yield owner-review candidates #2675 / low-confidence #2685; no issue-driven patch or upstream comment. Mobile M1 repair `a8752bb08` and fresh no-op `44203646649` pass with no prior cleanup warning. All four inspected upstream tips are contained; latest workflows/releases, immutable public digests and installed Windows state pass. Reviewed final cleanup `62065b13c00778b026cdfdd5ead9ace1` removes all 66 spent members / 753678136 bytes, with zero exclusions/residuals. |

Tracked deferral M1 is resolved: Mobile repair `a8752bb08`, its source regression,
actual recursive Git command and fresh successful no-op daily sync `44203646649`
verify the unused orphan-Gitlink correction. No remaining tracked deferrals.
No ACTIVE stages or unresolved blockers remain. Wrapper source/native inputs are unchanged,
so no AAR rebuild or dependency promotion is required. Native source maintenance
runs independently of app changes. E: task scratch is
`E:\Temp\nuviodv-maintenance-20261117`, cleanup transaction
`62065b13c00778b026cdfdd5ead9ace1`; exact compiler/native small-file I/O exceptions
may use registered D: scratch and must be cleaned immediately after last use.

Desktop source reconciliation: normal merge of `c0eb7bfa7` retains the complete
upstream controller/input, exact-seek, subtitle and RTX HDR changes. Release becomes
`0.1.37-nuviodv.1` / code 45 (upstream 37, previous fork 44). Combine upstream
active-profile state with animation preloading and combine HDR storage fields with
machine-local AnimeJaNai/SVP fields. The Vietnamese conflict has no fork semantic
changes, so retain upstream XML values and normalize only line endings/whitespace.
Keep owned non-Desktop workflows; Desktop's VERSION_BUILD_KEY change is required
by the updated metadata helper. Its normal-publication guard remains intact.

Both Windows JNI creation paths now forward the new HDR boolean in matching
Kotlin/C++ argument order, including the fork's start-option path. A cross-language
signature contract verifies both entry points. RTX HDR owns d3d11va/d3d11vpp, so it
excludes the existing VapourSynth enhancements just as RTX VSR already does;
otherwise enhancement options can override decoding beneath the HDR filter.
Session regressions check the exclusion before runtime/title lookup. No native
pin changes or new enhancement functionality are included. The full Desktop tests,
native bridge/MSI packaging, normal public verification and installation remain
required. Kotlin 2.4.10 keeps its established daemon strategy and the managed
3 GiB Gradle/Kotlin, two-worker/no-parallel/one-test-fork profile.

Windows validation passes on original readiness `a36192b5297ad1bc4c6ee64b16a3903c`
/ attempt 1 / workflow `fa043d31d72c62dc19025e7d589ded1e`. Full `desktopTest`,
native bridge compilation and release MSI complete with exit 0, exact unchanged
compiled inputs and verified whole-tree/daemon exit. The adapter verifies shared
mutex acquisition, two workers/no parallel projects, observed 3 GiB Gradle heap,
configured 3 GiB Kotlin daemon heap and one 512 MiB test fork. No memory failure
or budget increase; peak aggregate working set 5642375168 bytes. New coexistence
tests actually execute without skips and pass. No emulator, inference or WSL build
is used. Local MSI SHA-256
`b529678c75e52b97ff02be929b93353dd5c5f59a04d88f6d6e757a003e914d3a` verifies version
`1.1.3701`, application `0.1.37-nuviodv.1` / 45, original upgrade identity,
provider-client hashes against the installed baseline, Supabase configuration,
RPDB/updater and exact libmpv/MVTools pins. Normal public delivery/installation
remain unverified. Spent D: gate logs are removed through reviewed transaction
`97b79e4d65c4ae8abc44da287b6def4b` (3 members / 584972 bytes); the exact local MSI
extraction is removed through `0becfb36a081aaa83d0add8b76c715bb` (2 / 98879806).
Both apply with zero exclusions/residuals after required evidence is inspected.

Normal public Windows delivery passes: run `44195032115` publishes
`0.1.37-nuviodv.1` from `f926cd1baa8c108cea8241d2f3a86d773bf3e867`; all Linux/macOS
jobs are skipped. Independently downloaded MSI SHA-256
`309a4a77d7ba9b312464568fa9802854f8a401629cc4def5352d2822d906df04` matches GitHub
and SHA256SUMS. Its version/code/upgrade identity, all provider-client hashes,
Supabase/RPDB/updater and both native pins pass. Public application JAR SHA-256 is
`22bbef7580da8c15b02e796da2d325a9aa9ea11e3d1db71651a1dc668767d71d`.
The exact public MSI extraction was immediately removed through reviewed
`e467eb4cd5459ceddb0b6bec5def11a9` (2 members / 98867185 bytes), no residuals.
Broker-managed installation and installed/public readback remain required.

CI's successful metadata job exposed a real post-checkout cleanup defect:
`git submodule foreach --recursive` exits 128 because `libass-android` lacks a
`.gitmodules` URL. The new Git-index regression additionally identifies orphan
`vendor/quickjs-kt`. Both directories are empty, neither is included by the build,
and the actual Android dependencies are bundled AARs / declared Maven artifacts.
Remove only those unused index gitlinks, preserving their directories and AARs;
retain the legitimate MPVKit mapping. The new contract fails before that repair,
then all contracts and the actual recursive cleanup command pass. This Git/CI-only
correction changes no compiled input or public MSI; it requires no duplicate app
compilation/publication. Mobile's matching checkout warning is assigned to the
final reconciliation stage for diagnosis and any same bounded metadata repair.

Local Windows delivery passes: approved broker request
`10aa18f5eb79f7ca7f897be78368242e2992174b1cb15d18f0756cd5b5a7809b` executes the
hash-bound public MSI, installer exit 0 / no reboot. Registry ProductCode
`AFA0F649-D3D2-3FEA-B854-F2E93318BF83` reports `1.1.3701`. Installed/public JAR
bytes match exactly; provider-client hashes and native pins match the baseline,
and Local/Roaming profile directory creation identities are unchanged. The app is
relaunched after installed-package verification. The MSI is unsigned as in the
existing personal release channel; GitHub/SHA256SUMS/source/package checks establish
its delivery identity rather than claiming an Authenticode signer. No playback or
visual UI acceptance beyond these maintenance gates is claimed.

Final issue/release/source reconciliation passes before cleanup. The complete
open-issue API delta since `2026-11-14T23:21:00Z` returns one page with 34 entries
(16 issues, 18 PRs). All issue bodies and comments on the seven commented issues
are reviewed. All nine prior native-player baseline issue records are checked;
all comments on the commented baselines have no post-cutoff updates. #1730 remains
the high-relevance historical descriptor-exhaustion/libplacebo baseline covered
by the pinned `c93aa134` ancestry; #1675/#1723 remain low-confidence. No new
DV/libplacebo/GPU-next/hardware-decoder/pink-output/long-playback-failure evidence.

Owner-review candidates only; no issue-driven changes or upstream comments:
- #2675 (updated `2026-11-15T16:13:32Z`): reproducible delayed add-on subtitle
  auto-selection failure, including a reported host test and shared Desktop
  reproduction. Current shared `PlayerScreenRuntimeEffects.kt` retains the early
  all-preferences-applied return, and `PlayerScreenRuntimeTrackActions.kt` retains
  the primary-only later-match guard. Upstream fix PR #2676 is open/unmerged.
  This is a stronger shared-player candidate, not evidence of a native pipeline
  crash; a fork reproduction/PR review is the next owner-directed step.
- #2685 (updated `2026-11-16T07:49:38Z`): injected-ad streams reset the displayed
  timeline, so seeking can jump to 00:10. The reporter also names Windows/macOS,
  but provides no mpv logs. Low confidence for this fork; require a sample and
  native-player logs before assigning the cause. #2693 explicitly uses ExoPlayer
  and includes TV reports, so it does not establish a fork libmpv defect.
Other updates concern UI/catalogs/downloads/iOS distribution or feature requests.
Use heartbeat start `2026-11-17T21:59:28Z` as a conservative overlapping next-query
checkpoint; compare candidate timestamps above to avoid duplicate notifications.

Fresh remote/source checks contain all inspected tips: Mobile `b2e3d67ba`, Desktop
`c0eb7bfa7`, native master `f92afa75cd`, wrapper `fee434bfc`. The native canonical
feature binding is still clean at `814006b7fa`; source/evidence master is retained
at `52df85e9d0`. Wrapper source `27bde9f7` remains unchanged, and its successful
run `42532012258` artifact `13637774468` is unexpired through `2027-02-06`.
The latest Mobile sync/release (`44203646649` / `44188988989`), Desktop release
`44195032115` and native qualification `44200966496` attempt 2 all succeed.
Independent latest-release readback matches every previously downloaded asset
digest and exact source commit. All 64 Mobile, 10 Desktop and seven native public
releases are normal; latest endpoints resolve to the three verified deliveries.
The installed Windows package/profile/configuration result remains applicable;
no compiled input changed after its checks. Final reviewed cleanup
`62065b13c00778b026cdfdd5ead9ace1` is applied: 66 exact spent members / 753678136
bytes, zero exclusions/errors/residuals. The E: task root, all D: native/gate/API/MSI
scratch and both generated C: verification packages are confirmed absent. Public
releases, installed files/profiles, maintained repositories and shared Git state
are preserved. All required maintenance criteria pass; final evidence is committed
and pushed from this verified state without another software release for records.

## 2026-11-14 recurring maintenance

Existing authorization covers normal releases and the local Windows upgrade.
Inspected upstream tips: mobile `ba149964c`, Desktop `c8ee76215`, native mpv
`bb4823e5f0`. Mobile origin contains its inspected upstream and has successful
sync `43590697115` / normal `.7` release `43591048141`; fast-forward the clean
local checkout without rebuilding. Android library remains zero behind with
successful AAR run `42532012258`, so preserve its pin and do not rebuild it.
Desktop's prior `.5` blockage was recovered and superseded by normal `.7`, now
installed as MSI `1.1.3507`. Preserve current AnimeJaNai/animation decisions,
adaptive playback and all other authorized fork behavior, including the current
owned DLL `03efdd2f3a88685a4f1cd6793baea4ac3d89fdd825d2684fa19a37f7c85daa9f`.
Do not implement new AnimeJaNai/SVP features or promote another native runtime.

| Maintenance stage | Status | Acceptance / remaining work |
| --- | --- | --- |
| Desktop upstream and Windows delivery | COMPLETE | Merge `a73c18937` contains inspected upstream `c8ee76215`; full gated tests/MSI, contracts and independent local/public package checks pass. Windows-only run `43649060098` publishes normal `0.1.36-nuviodv.1` / code 44 from that exact application commit. Public MSI SHA-256 `6cd3be30b22886c7d3f84dfad327d46baec2eebd0d51840401912994ac6f29fd` matches GitHub and SHA256SUMS. Broker request `55000481d7f66c6d3589983ee713f11cc78f8cbb4ca8dc28bdcf6e8661768074` installs with exit 0/no reboot. Installed/public JAR SHA-256 `0e7a0e447eabb5a07fa4d6525f6ac0db5ce72629622bbc00575512982b5e66fa` matches; MSI registry and executable version 1.1.3601, provider hashes, updater, runtime pins and original profile creation identities pass. |
| Native master sync and delivery | COMPLETE | Normal `nuviodv-windows-dv.3`, source `436e1f060a`, run `43650453489`, contains inspected upstream `bb4823e5f0` plus the existing WASAPI patch. Full pinned build and actual Windows GPU-next SDR/P5/P8.1 checks pass. Independent public asset hashes, dependency/source manifest, licenses, DLL API 2.6 and DV frames pass; ZIP SHA-256 `2d18f5a13d58570a5118620615190d4af8bec23d68627b60e3e93fed1090a478`. Evidence commit `02c516dad3` is pushed to master; canonical feature checkout and application pins are unchanged. Exact spent worktree/private registration cleanup `62e604a9bcb328253cde303169eb2878` removed 987 members / 15915976 bytes. |
| Issue delta and final reconciliation | COMPLETE | Issue delta and in-place schedule correction pass. The later Mobile tip `6b7f15e40` is delivered as normal `v0.6.13-nuviodv.1` / code 12268, source `1c1847736`, run `43654900049`; full Linux host suite, local focused tests/debug package and independent signed public APK checks pass. All four source branches contain their freshly inspected upstream tips; public release census and installed Windows checks pass. Reviewed final cleanup `8765ae50f6f55f7b288f5c7c83b53ece` removed all 60 spent members / 741102037 bytes with no exclusions or residuals. Evidence-only documentation records the complete verified outcome. |

No blockers, tracked deferrals or ACTIVE stages. The old phantom run `43096139223` has
been superseded by verified deliveries and is historical, not an active build.
Use `E:\Temp\nuviodv-maintenance-20261114` for disposable reports/downloads.
Compiler/native extraction I/O may use exact registered D: task scratch; remove
it immediately after its last consumer. Existing project build bindings remain.

The following source/validation/delivery notes retain the execution history;
the table above records the final reconciled status.

Desktop source boundary: version `0.1.36-nuviodv.1` / code 44 integrates all 55
inspected commits. Folder routing keeps `catalogRouteKey()` plus the upstream
`folderCatalogTabLabel`; XML key comparisons retain all Bulgarian keys, and
incoming translation line endings are normalized without changing XML values.
The release contract now checks upstream base 0.1.36. Release/RPDB source contracts
pass and both runtime files match `runtime-pins.sha256`; the current AnimeJaNai,
SVP, classification/ledger, player-details, RPDB and credential wiring remain.
No known source gap remains; source is ready for validation, not verified.
Run full `desktopTest` and `packageReleaseMsi` once through the managed Gradle gate
with a readiness snapshot of the integrated files. Use existing WebView2 SDK
1.0.4258.31 locally; the public CI build retains its own pinned SDK. Kotlin
2.4.10/Compose 1.13 retains the previously verified daemon strategy rather than
changing compilation mode during this merge. Initial Gradle/Kotlin budgets remain
3 GiB each, two workers, no parallel projects and one test fork. This is a scoped
local profile, not a host memory guarantee. Final installation uses the public MSI.

Validation correction: original readiness `cf0023e0878edf46a1d9787bbaea300d`,
attempt 1 / workflow `a8fc67754fdf0d81b4a8f0f2e61fd7b3` failed with native exit 1
and verified whole-tree exit, peak working set 5438730240 bytes, no memory failure.
`ServerWatchedTest.mirrorsCatalogMarksWhenAddonMetadataIsOn` exceeded its 15-second
deadline. The shared matcher converts its IMDb-only requests through real TMDB
and can fetch real title metadata even with a fake server. The fixture now uses
valid non-converting Kitsu IDs and a complete fake exact-ID lookup, retaining
movie/episode/unmatched/mark/unmark assertions. It joins the actual job rather
than racing an arbitrary deadline. No production mirroring behavior changes.
Revalidate on the original failure-linked receipt. Full-suite evidence remains
required because the first fail-fast run never passed the complete suite; MSI
packaging also remains unexecuted. The new reusable read-only MSI/JAR verifier
has checked the installed `.7` baseline without exposing credential values.

Corrected original attempt 2 / workflow `86bfd9c8d58abc94b462e1572e0cecd5`
completed full Desktop tests and the release MSI with native exit 0 and verified
whole-tree exit. It waited for the other host build rather than overlapping it;
peak working set was 2809020416 bytes. No memory budget increase or WSL was used.
Independent local MSI inspection verifies `1.1.3601`, desktop version/code 44,
the existing upgrade identity, exact current libmpv/MVTools pins, configured
Supabase/SIMKL/MDBList/Trakt and fork updater/RPDB. Provider-client hashes match
the installed `.7` baseline. Local MSI SHA-256 is
`68573680d1515359d43908b27738737bd8c26f4eda4f2db3cb5d70aa1422c9a3`.
The reusable read-only verifier was exercised against both the installed package
and this MSI. No architecture consolidation is needed for this bounded merge;
the one test-fixture correction and the verifier serve the current delivery.
Normal public publication, independent public MSI checks and installation remain.

Delivery reconciliation: a broad repository ignore rule initially omitted the
read-only verifier from the merge commit. Follow-up `e1b6b98a8` tracks it explicitly;
its only delta from the application commit is that verification script. The
established ephemeral release branch at `a73c18937` therefore publishes the exact
validated application/version commit without weakening the final-version guard or
changing the version again. The branch was removed after release verification;
the tag and Dev retain all source history. Both D: JAR extraction copies and the
compiler scratch were removed through reviewed cleanup immediately after use.

Final delivery audit: all 62 Mobile, nine Desktop and six native releases are
normal/non-draft; latest endpoints resolve to `v0.6.13-nuviodv.1`,
`0.1.36-nuviodv.1` and `nuviodv-windows-dv.3`. Independently downloaded mobile APK
SHA-256 `cb631f31fb6a10498cd5ed243a8db1c5cb7097eed659fba2383a9ce3ac3323a5`
has the expected existing signer/v2 signature, package/version/code, provider
identifiers, fork updater and all ten pinned AAR native hashes. The public C++
runtime is byte-identical; local debug symbol stripping was separately proven
against every allocated ELF section without a production patch.

Fresh installed Windows inspection still matches the exact public JAR and
MSI version 1.1.3601, configured providers/updater and the original profile
identities. Both feature runtime pins remain unchanged. Source refresh confirms
zero missing commits at Mobile `6b7f15e40`, Desktop `c8ee76215`, native master
`bb4823e5f0` and Android wrapper `fee434bfc`; native canonical feature HEAD remains
`814006b7fa`. Wrapper artifact `42532012258` is available and unexpired.

Issue delta covers all 18 open issues (31 API entries including 13 PRs) updated
since November 11 21:31 UTC and all new comments; baselines have no new updates.
No newly actionable native-player evidence or issue-driven patch was found.
Mobile maintenance specification records the next overlapping issue cutoff.
The existing three-day heartbeat was updated in place to preserve shipped
AnimeJaNai/SVP/Anime4K behavior, current native feature checkout and immutable
app pins. Read-back verifies the same cadence, active state, target chat and quiet
notification intent. No new feature or additional schedule was introduced.

Original Desktop build lifecycle receipts were rechecked before exact gate-cache
cleanup `5f99079321a8bbf11fb05731e8e6cfa1` (205 members / 6748814 bytes). The later
Mobile gate cache cleanup `d06866618e44d001da5601dc918610fb` removed 10 members /
3362963 bytes after verified tree exit. Native API/worktree scratch was already
removed. Final E: verification copies/scripts and the exact local MSI/debug APK
were removed through inspected transaction `8765ae50f6f55f7b288f5c7c83b53ece`
(60 members / 741102037 bytes), without exclusions, warnings or residuals.
Installed apps, canonical repositories, user data, credentials and public release
assets are retained. Maintenance is COMPLETE; no required deferral remains.
Public delivery and local installation criteria are now satisfied; no Desktop
blocker or consolidation requirement remains for this round.

## Authority and scope

The user authorized an end-to-end personal fork of `NuvioMedia/NuvioDesktop`, a bounded comparison with the verified NuvioDV Android fork, implementation of missing applicable features, publication through the fork's normal release channel, local Windows installation, and launch to the login boundary.

The comparison baseline is:

- Android fork: `Darkaxt/NuvioMobileDV:cmp-rewrite` at `65c6a10c03e16d6198e67fd43edd899e80c5ffca`.
- Desktop upstream/fork baseline: `NuvioMedia/NuvioDesktop:Dev` / `Darkaxt/NuvioDesktopDV:Dev` at `897efe93`.

## Requirements

### R1. Evidence-based parity inventory

Identify user-visible behavior present in the Android fork but absent or incomplete in the desktop baseline. Each candidate must cite concrete source evidence in both repositories and be classified as:

- applicable to Windows desktop and required for this fork;
- already present/equivalent on desktop; or
- Android-specific or otherwise inapplicable.

Do not infer parity gaps from names alone, and do not broaden this fork into unrelated desktop redesign or generalized cross-platform work.

### R2. Applicable fork behavior

Implement every applicable, missing fork-specific behavior identified by R1, preserving the desktop architecture and upstream behavior. At minimum, the inventory must explicitly assess:

- player stream-derived technical details and its setting;
- RPDB custom-key local profile behavior;
- Continue Watching episode-artwork resolution and priority;
- Dolby Vision/libdovi and long-playback pipeline protections where the desktop player path can actually use them;
- release/update routing needed for a personal fork.

Android-only APK identity, Android decoder settings, Android package installation, and mobile-only UI are excluded unless a directly equivalent Windows requirement is proven.

The completed inventory established these required Windows gaps:

1. Add the persisted inline, stream-derived playback details row, sourcing codec, dimensions, dynamic range and frame rate from the native desktop player's actual media properties.
2. Add the Android fork's dedicated RPDB integration: a profile-scoped enabled state, the public `t0-free-rpdb` default, an optional profile-scoped custom API key that remains local-only, a dedicated Integrations settings page, RPDB poster URL resolution, and source-poster fallback without changing episode-thumbnail priority.
3. Preserve episode-thumbnail priority while unwrapping a valid HTTP(S) fallback from failed `meta.remaxku.eu/poster-cache/` artwork URLs.
4. Coalesce same-key metadata requests and rate-limit the shared metadata network boundary to two starts per second so Continue Watching enrichment cannot overwhelm the provider path.
5. Add the Android fork's native authenticated Trakt collection catalogue sources and website-compatible serialization.
6. Add the collection-management action that rebuilds collection-backed Home rows in current collection order, removes stale collection rows, preserves unrelated row state, persists/synchronizes once, and requires confirmation.
7. Route desktop updates to `Darkaxt/NuvioDesktopDV` and give the Windows package a distinct NuvioDV product name and MSI upgrade identity so it cannot replace the upstream Nuvio installation.

The Android ARM64 AAR, Android FDSAN handling, Android decoder settings and MediaCodec-specific patches are not directly portable to Windows. The bundled Windows player contains libmpv, libplacebo and Dolby Vision/RPU code, but binary strings alone do not establish its libplacebo revision, libdovi integration, or inclusion of the fork's required pink-output fix. The Windows runtime must therefore receive a reproducible provenance check and be replaced when that check cannot prove the required behavior.

### R3. Fork identity and updates

The installed personal build must not silently replace or update from an upstream build with different fork behavior. Any identity or updater adjustment must be the narrowest change needed for a coherent personal fork and must preserve user data unless the platform packaging system requires otherwise.

### R4. Verification

Run focused automated checks for the changed behavior and the repository's applicable Windows release verification. Every Gradle invocation must use the shared Gradle build gate and the required low-memory profile. Inspect actual results and record any limitation.

### R5. Delivery

Commit and push the verified implementation to `Darkaxt/NuvioDesktopDV:Dev`. Publish one normal, non-draft, non-prerelease Windows release from the exact verified commit, independently inspect the downloaded installer, install it locally, and launch only to the login boundary. Do not enter credentials or claim authenticated behavior.

### R6. Launch-background gradient quality

Prevent visible color banding in the generated profile mesh used by the launch and profile-selection backgrounds. Preserve the existing mesh geometry and colors, add no compressed texture dependency, and avoid temporal noise or per-frame work. Verify the dither distribution, the packaged Windows result, and the locally installed launch surface.

### R7. Dedicated RPDB integration

Desktop must expose RPDB as its own integration rather than treating the generic custom-poster URL editor as equivalent. The custom API key must use profile-scoped local storage and must never enter provider-credential or profile-settings cloud payloads. Enabling RPDB without a custom key must use the public key. Portrait artwork must prefer the RPDB URL only for supported movie/series IDs, retain the original source poster as an image-error fallback, and preserve Continue Watching's episode-thumbnail priority.

### R8. Windows Dolby Vision player provenance

Establish the exact source/build provenance of the bundled Windows `libmpv-2.dll`, including the relevant FFmpeg, libplacebo and libdovi state. The delivered runtime must support Dolby Vision base-layer/RPU playback through the Windows libmpv path and include a libplacebo revision containing the known pink-output correction. Android-only MediaCodec/P010 patches and Dolby Vision Profile 7 FEL enhancement-layer playback remain out of scope. If the existing binary cannot be proven to satisfy these requirements, replace it with a reproducible Windows build that does.

### R9. Upstream synchronization and SIMKL release configuration

Synchronize the fork with the current `NuvioMedia/NuvioDesktop:Dev` history while preserving the verified NuvioDV identity, updater routing, RPDB behavior, player features, and pinned Windows libmpv provenance. The Windows release configuration must require a non-empty `SIMKL_CLIENT_ID`; absence of that property must fail the release before packaging. The packaged and installed application must contain the same non-empty public SIMKL client identifier as the corresponding upstream release without exposing its value in logs or committed source. Advance the fork version from the current upstream base version, publish one normal non-draft/non-prerelease release from the exact verified commit, and upgrade the local NuvioDV installation while preserving user profiles.

### R10. Native Windows maximized frame geometry

When maximized on Windows, NuvioDV must fill the current monitor's work area with no exposed or clipped resize-frame strip on any edge. The invisible native resize frame must extend outside the work area while visible content and chrome remain flush with it. Preserve the taskbar reservation, per-monitor placement, mixed-DPI behavior, restore behavior, and native Windows caption controls. Verify the geometry at the installed application's real Windows/DWM boundary and compare the visible result with the supplied maximized-window reference.

## Staged plan and reconciliation ledger

### 2026-11-11 scheduled Desktop maintenance

The current stage is the Desktop stage in the cross-repository ledger at
`D:\Projects\mpv\DOCS\NUVIODV_WINDOWS_RUNTIME_SPEC.md`; no separate concurrent
implementation stage is opened here. Integrate inspected upstream `37ce07d35`
(62 commits), preserve R3/R7-R10 and all delivered fork behavior, publish a normal
Windows-only release, independently verify its MSI/configuration and upgrade the
local installation through the elevation broker with profiles preserved.

Source reconciliation: the single Bulgarian resource conflict resolves to
upstream only after XML key comparison proves every fork key remains (34 added).
Upstream's AutoSync/auth/player changes are integrated. The Trakt catalogue test
recorder receives the same Mutex correction established by Android's Linux suite.
Desktop already retains correct post-credits targets and realistic legacy-progress
fixtures. Updater, RPDB, About version, banding and maximized-window sources remain
connected; the DLL remains SHA-256 `04e4d27dc385dc18ddd93fbe69c75e635b864f3c6ec53a9122df54c2f7842f4a`.
The upstream base stays 0.1.35; advance to `0.1.35-nuviodv.5` / code `41`.
All required source paths are present with no unresolved merge or known source gap.
Source is ready for validation, not verified or delivered. Run the fork contracts,
full desktop tests and Windows release MSI package under the managed Gradle gate.
Use existing local toolchain bindings, two workers/no parallel projects, initial
3 GiB Gradle/Kotlin heaps and one test fork. Final delivery uses the exact verified
public Windows MSI; native Windows mpv promotion and AnimeJaNai/SVP remain separate.

Local validation passed: readiness receipt `c226ceb54996f66cdbdad30ea40057b9`,
workflow `57e876d77864bd2beb852e4bc2a68e06` completed full desktop tests and
`:composeApp:packageReleaseMsi` with native exit zero and verified whole-tree exit.
The shared Gradle gate retains two workers/no parallel projects, initial 3 GiB
Gradle/Kotlin heaps and one test fork; no memory failure occurred. The existing
WebView2 SDK `1.0.4258.31` was used locally; final CI retains pinned `1.0.4078.44`.
Read-only MSI table/cabinet inspection verifies product `NuvioDV`, MSI `1.1.3505`,
upgrade identity `9710d835-a9d6-5e42-a15f-6ff37d179456`, actual desktop version/code,
unchanged provider-client hashes, updater/RPDB and exact libmpv pin. Local candidate
SHA-256 is `97e0d7dfead0466a8f047505e917f83cff82f275b0b7e56b7926af4d0c7d4aa0`.
Normal CI publication, independent public MSI verification and supported local
upgrade remain required; this local candidate is not the installation source.

External delivery blocker: original Windows-only publish run `43096139223`
targets verified source `868730fb1736b184768a02952667a6514ad93701`. It failed
internally before any job around GitHub incident `dvy0t3mvh1lg`; the supported
rerun was accepted at 20:39 UTC. After GitHub reported full backlog recovery at
21:21 UTC, its run API still says queued / attempt 1 / no jobs, while its attempt
API says completed / startup_failure. Cancellation was refused because GitHub
considers the run completed. No build was interrupted and no duplicate dispatched.
There is no `.5` public release or MSI to verify/install, so delivery is BLOCKED,
not complete. Local installation stays `0.1.35-nuviodv.4` / code 40 / MSI 1.1.3504.
Readiness and successful local verification remain valid for unchanged application
code; documentation-only evidence commits after the dispatched source do not alter
the pending build. Resume by inspecting the same run/attempt until consistent,
use supported rerun only when terminal, then wait for actual workflow completion,
verify normal `.5` public release/tag/source and download its exact MSI/checksum.
Independently inspect the package/configuration, install through the elevation
broker and verify installed/public JAR equality, version and preserved profiles.
Exact pending recovery inputs are retained at
`E:\Temp\nuviodv-maintenance-20261111-recovery`: the verified installed-baseline
hash report and read-only MSI/JAR, installer and installed-package helpers.
They contain no secret values. Remove this exact recovery folder transactionally
after the original Desktop delivery consumer finishes. All bulk downloads and
local preflight MSI copies from the completed checks are expendable.

Recovery (2026-11-12): run `43096139223` stayed a wedged phantom (queued in the run
API, startup_failure in the attempt API; cancel/force-cancel return HTTP 409) and is
left alone; it does not block new runs. A dispatch from Dev (`43209887104`) correctly
failed the metadata guard because documentation commits follow the version bump.
Branch `release/0.1.35-nuviodv.5` was created at exactly `868730fb1` and publish run
`43210104541` (`mode=publish`, `target=windows`) succeeded. Public release
`0.1.35-nuviodv.5` (published 2026-11-12T11:40:19Z, not draft/prerelease) has tag ->
`868730fb1736b184768a02952667a6514ad93701` and Windows-only assets
`NuvioDV-Windows-x64-0.1.35-nuviodv.5.msi` (SHA-256
`572ea3cdde6f44164004b1c2e34ed2b2e498bbcafd2d71f106caccccb57f8c84`, matches
`SHA256SUMS.txt` and the GitHub asset digest) plus `SHA256SUMS.txt`. Independent
public-MSI inspection passed: product `NuvioDV`, MSI `1.1.3505`, the upgrade code
above, desktop `0.1.35-nuviodv.5` / code 41, provider-client hashes equal to the
installed baseline, updater `Darkaxt/NuvioDesktopDV`, RPDB present, JAR SHA-256
`29f7ccea…aff7`, libmpv SHA-256 `04e4d27d…2f4a`. The release branch was deleted.
Local installation COMPLETE (2026-11-12): two earlier broker requests ended
`approval_timeout` with nothing launched because the approval dialog was not shown
(placement bug, fixed in LLM Coordinator). After the Coordinator update, the user
accepted one broker request: msiexec exit 0, no reboot. Installed-vs-public
verification passed: installed JAR SHA-256 equals the public MSI JAR
(`29f7ccea…aff7`), desktop `0.1.35-nuviodv.5` / code 41, MSI `1.1.3505`, product
`{C3313280-A0ED-3929-A178-73924104C7D7}`, provider-client hashes unchanged, and
both existing profile directories preserved. Desktop `.5` delivery is complete.

| Stage | Status | Requirements | Acceptance evidence | Blockers | Tracked deferrals |
|---|---|---|---|---|---|
| 1. Corrected parity inventory | COMPLETE | R1, inventory portion of R2, R8 provenance decision | Exact-commit source comparison established that Desktop's generic poster editor is not the Android fork's RPDB integration; binary inspection established only unproven DV/RPU capability and therefore requires source/build provenance before acceptance | None | None |
| 2. Initial seven-gap implementation | COMPLETE | Initial non-RPDB portions of R2, R3 | The first implementation integrated the stream-details, Continue Watching, metadata, Trakt, Home-layout, identity and updater changes and passed its focused checks; it is retained as prior work but is not final parity evidence | None | None |
| 3. Initial delivery | COMPLETE | Historical delivery evidence only | Published normal release `0.1.32-nuviodv.1` from commit `2d6ced41`, independently retrieved and package-verified the MSI, installed the matching launcher and application JAR, and launched the responsive NuvioDV window without entering credentials; this release is superseded because it lacks R7/R8 and R6 | None | None |
| 4. Corrected parity implementation and replacement delivery | COMPLETE | R2, R4, R5, R6, R7, R8 | Commit `3cc7e7bd` integrates the dedicated local-only RPDB path, stream-derived player details, Continue Watching fallback/priority behavior, bounded metadata requests, Trakt collection sources, Home-layout rebuild, fork identity/update routing, pinned Windows libmpv `v0.41.0-1227-ge471496c5` with the required libplacebo/DV provenance, and deterministic overlay dithering. Focused checks and the gated Windows release build passed. GitHub Actions run `40114679682` built the final MSI; normal release `0.1.32-nuviodv.3` publishes the exact commit and MSI SHA-256 `6757ddef72e8f6b64103a49d61abde78191f808a0905aeadc3d9157e33605c76`. An independent public download verified version/configuration/RPDB/updater/runtime contents, MSI version `1.1.3203`, product and upgrade identities, and the pinned libmpv hash. The exact public package was installed through the persistent elevation broker; registry/product identity, one active application JAR, byte equality with the public package, responsive launch, preserved profiles, and the de-banded profile-selection surface were verified without entering credentials. | None | None |
| 5. Upstream synchronization, SIMKL repair, and replacement delivery | COMPLETE | R3, R4, R5, R9 | Commit `706e0289` contains the upstream `0.1.34` integration and release-path repairs while preserving the NuvioDV identity, RPDB/player behavior, fork updater target, and pinned libmpv. Focused contracts, the full desktop test evidence, and the gated Windows package build passed without memory failure. Windows-only workflow run `41724530160` published normal release `0.1.34-nuviodv.1` from the exact commit; macOS and Linux were skipped. The independently downloaded MSI SHA-256 `c7ab48f07456fffba6ba37d477c30fa01fceda81992478831daa2d8eb1017d13` matches both GitHub's asset digest and `SHA256SUMS.txt`. Its application JAR contains the verified non-empty upstream SIMKL identifier hash, targets `Darkaxt/NuvioDesktopDV`, and embeds pinned libmpv SHA-256 `04e4d27dc385dc18ddd93fbe69c75e635b864f3c6ec53a9122df54c2f7842f4a`. The exact public MSI was installed through the persistent elevation broker; registry version `1.1.3401`, installed/public JAR byte equality, packaged configuration, and a responsive `NuvioDV` window were verified without entering credentials. | None | None |
| 6. Current upstream synchronization and Windows delivery | COMPLETE | R3, R4, R5, R7, R8, R9 plus the desktop-version footer correction | Merge commit `7c4d426b` integrates upstream `a021aae1`, preserves the NuvioDV fork features and pinned Windows libmpv, advances the release to `0.1.35-nuviodv.1`, and retains the desktop-specific About version source. Both focused fork contracts and the gated full desktop test plus Windows MSI build passed with the required two-worker, non-parallel, 3 GB Gradle/Kotlin profile and no memory failure. Windows-only workflow `42095526359` skipped every macOS/Linux job and published normal release `0.1.35-nuviodv.1` from the exact merge commit. Independent public download verified the MSI/checksum digest `c65291d38dcc9965fa85e7c90c90007bcc4e9f2f0a04eb3d8a035506457b2de4`, packaged version `0.1.35-nuviodv.1` / code `37`, non-empty SIMKL and MDBList client identifiers, updater routing to `Darkaxt/NuvioDesktopDV`, RPDB public-key behavior, and pinned libmpv hash `04e4d27dc385dc18ddd93fbe69c75e635b864f3c6ec53a9122df54c2f7842f4a`. Its local-delivery criterion is satisfied by the verified newer replacement in stage 7 rather than by installing the obsolete `.1` package. | None | None |
| 7. Post-release upstream replacement sync | COMPLETE | R3, R4, R5, R7, R8, R9 | Merge commit `1330a82b` integrates current upstream `a81a207b`, preserves fork behavior, advances to `0.1.35-nuviodv.2` / code `38`, and passes the focused fork contracts plus the gated footer test and Windows MSI package build with the required two-worker, non-parallel, 3 GB Gradle/Kotlin profile and no memory failure. Windows-only workflow `42100075484` skipped every macOS/Linux job and published normal release `0.1.35-nuviodv.2` from that exact commit. Independent public download verified the MSI/checksum digest `48c501c1ec875805eb28cc5c22ab56920b1c30327f3f9d1b23e5b6c979f1b32e`, packaged version/code, non-empty SIMKL and MDBList identifiers, updater routing to `Darkaxt/NuvioDesktopDV`, RPDB public-key behavior, and pinned libmpv hash `04e4d27dc385dc18ddd93fbe69c75e635b864f3c6ec53a9122df54c2f7842f4a`. Fresh elevation-broker request `bd3b4c1f3365404fad5b085e755fa862` installed the verified public MSI successfully. Post-install verification confirmed application version `0.1.35-nuviodv.2` / code `38`, MSI and executable version `1.1.3502`, updater routing to `Darkaxt/NuvioDesktopDV`, non-empty SIMKL and MDBList identifiers, and preserved pre-existing Local and Roaming NuvioDV profile directories. | None | None |
| 8. Windows maximized-frame repair and delivery | COMPLETE | R3, R4, R5, R10 | The installed `.2` build reproduced an 11/11/12/11 px DWM inset at 150% DPI. Commit `6e942e5d1` corrects outer maximized bounds and adds geometry regression tests; merge `2c4d3523e` integrates upstream `00e50ef2c`, and `649342d06` restores upstream post-credits classification. Focused contracts and the full gated desktop tests/MSI package passed with two workers, no parallel projects, 3 GB Gradle/Kotlin heaps, one test fork, verified daemon exit and no memory failure. Final version commit `f7f806942` was published by Windows-only workflow `42495538879` as normal release `0.1.35-nuviodv.4` / code `40`; the first `.3` dispatch correctly rejected an application change after its version bump and published nothing. Public MSI SHA-256 `5a93e5b39b121afedb2a7d35d1fbf3776a30d3b4ddb2cc29a0d80d51480d0a3d` matches GitHub and SHA256SUMS; packaged updater, SIMKL/MDBList, RPDB and pinned libmpv were verified. Broker request `4006d6b4c3c34b76b488a95fc2a75924` installed MSI `1.1.3504`; installed/public application JAR hashes match and profiles remain present. Live installed geometry is outer rect `-11,-11..5131,2099`, DWM rect `0,0..5120,2088`, with zero visible gaps on every edge. The owner confirmed the maximized window works. | None | None |

Only one stage may be ACTIVE. A stage closes only when all its acceptance criteria have fresh applicable evidence. Overall completion requires zero blockers and zero tracked deferrals.
