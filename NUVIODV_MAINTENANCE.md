# Maintaining NuvioDV Desktop

How to test, release and merge upstream in this fork, and the traps found so far. Status and open work are in the issues. What each release contained is in `NUVIODESKTOP_PARITY_SPEC.md`. The playback design is in `docs/WINDOWS_PLAYBACK_ENHANCEMENTS_SPEC.md`, the libmpv pins in `docs/WINDOWS_LIBMPV_RUNTIME.md`. The phone and tablet app has its own `NUVIODV_MAINTENANCE.md` in Darkaxt/NuvioMobileDV; the TV app has `NUVIODV_TV.md` on that repository's `tv` branch.

## Test

- `gh workflow run nuviodv-desktop-tests.yml -R Darkaxt/NuvioDesktopDV --ref Dev` runs the whole suite in 6 to 10 minutes and keeps the results as the artifact `desktop-test-results`. The module no longer compiles within a 3 GB Kotlin heap, so don't run it locally with that limit.
- Contracts: `python -m unittest discover -s .github/scripts -p "test_*.py"`.
- Read the counts from the XML files. A test task can come from the build cache without running.
- Tests use `build/desktop-test-storage` (`nuviodv.storage.root`), never the real profile.
- The player page tests (`controls.test.cjs`) run in the Desktop test workflow; locally they need node, playwright-core and `PLAYER_EXECUTABLE` pointing at Edge.

## Release (Windows only)

1. `git fetch upstream` and check `git rev-list --count HEAD..upstream/Dev`. Pushing needs `git merge-base --is-ancestor origin/Dev HEAD`; never force-push.
2. Get the audit's AUTHORIZE for the commit.
3. In `composeApp/Configuration/DesktopVersion.properties` set `VERSION_NAME=<upstream version>.<n>`, like `0.1.45.64`, and raise `VERSION_CODE`. `<n>` restarts at 1 with every new upstream version (`check_nuviodv_release_version.py` checks both numbers against the published tags; up to `0.1.45-nuviodv.63` the form was `<upstream version>-nuviodv.<n>`), otherwise goes up by one, and has no upper limit. The code never restarts: the installer version is `1.2.<VERSION_CODE>`, so Windows upgrades by that code (at most 65535). This must be the last application commit: the workflow refuses anything after it. To retry a version that was never published, keep the name and raise the code in a new last commit.
4. `gh workflow run "Build Desktop Release" -R Darkaxt/NuvioDesktopDV --ref Dev -f mode=publish -f target=windows` (about 10 minutes). `mode=build-only` runs the MSI upgrade test without publishing.
5. Verify: the release is normal and Latest and targets the bump commit; it is the first entry of `gh api "repos/Darkaxt/NuvioDesktopDV/releases?per_page=1" --jq '.[0].tag_name'` (apps up to `0.1.45-nuviodv.63` cannot sort the new tag and only look at the first release); the MSI matches `SHA256SUMS.txt`; the packaged `AppVersionConfig` has the version; `SupabaseConfig`, `MdbListConfig`, `SimklConfig`, `TmdbConfig` and `TraktConfig` are present; the updater class names NuvioDesktopDV. `scripts/verify_nuviodv_windows_msi.py` helps with this.
   The tag and the file names carry the new number, the title the old form (`0.1.45-nuviodv.64`, nothing around it), because installed apps up to `0.1.45-nuviodv.63` cannot read the new tag. The title keeps the old form until the owner's Desktop, phone and tablet run a four-number version; then remove it: set `OLD_FORM_TITLE = False` in `.github/scripts/nuviodv_release_title.py`, here and in Darkaxt/NuvioMobileDV, and delete `ReleasedUpdater.kt` with the tests that use it.
6. Record it at the top of `NUVIODESKTOP_PARITY_SPEC.md`: commits, tests, audit, run and hash.

Before every commit, check the staged diff for the TMDB key (count only, never print it).

## Where our code goes

Files that upstream also edits stay as close to upstream's text as possible: every line of ours in them costs a merge conflict sooner or later, and makes a large file larger. New work goes into our own files, and upstream's file gets only the call. Don't split or reorder upstream's own code: it would conflict with almost every merge.

- Texts: `values/strings_nuviodv.xml` (new keys only; changing an upstream text stays in `strings.xml`).
- Main screen: `MainAppNuvioDv.kt`, called from `MainAppContent.kt`.
- Player screen: `PlayerScreenEnhancements.kt`, called from `PlayerScreenRuntimeUi.kt`.
- Player page: `player-badges.js`, `enhancements.js`, `badge-template.js`, `pointer-gestures.js`, called from `controls.js`. A new file also needs its line in `controls.html` and in `NativePlayerBridge.exportControlsPageAssets`.
- What the player says about interpolation: `SvpFacts.toStatus()` only.

## Merging upstream

**Theirs wherever it is as good.** When an update touches a file we changed, compare both versions of our change first. Where upstream now solves the same problem at least as well, take theirs and drop our version, with its extra tests and files. Keep ours only where the user would lose something: a fixed fault comes back, or a feature or choice goes. Name in the merge commit what was dropped, and close or correct its documentation. This lowers the maintenance; it is not a reason to give up our improvements (owner, 31 December 2026).

Keep these:

- NuvioDV identity and RPDB, including the lookup by IMDb number first (`features/rpdb/RpdbImdbIds.kt`, the same file as in the mobile app). RPDB matches some new TMDB titles to another show.
- Playback details, AnimeJaNai, SVP and the animation ledger; `runtime-pins.sha256`; SIMKL and MDBList configuration; the updater pointing at Darkaxt/NuvioDesktopDV.
- Installer (`native/windows/installer/*`): upgrade code `{9710D835-A9D6-5E42-A15F-6FF37D179456}`, registry key `SOFTWARE\Darkaxt\NuvioDV`, the `NuvioDV-*` file names, the WixCA binary (the launch checkbox needs it), `REINSTALLMODE=amus`, and the test that accepts a missing HKLM key. Releases up to .51 could delete unrelated files in the install folder; these parts prevent it.
- No `SENTRY_DESKTOP_DSN`: crash reports stay off.
- `features/trakt/TraktLibraryLedger.kt` and the catalog filter files are the same in both apps. Change them together.

Watch for:

- Desktop-only APIs stay out of `commonMain`, otherwise the Android compile breaks.
- Files mix LF and CRLF. Edit without converting and check `git diff --stat`.
- An automatic merge of `player_bridge.cpp` can leave duplicate declarations or missing JNI arguments. Only the native compile finds these.
- Player panels belong in the web layer (`player-ui/controls.*`). Compose UI is hidden behind the native video surface.
- When the libmpv pins change, change `runtime_tag` in `desktop-release.yml` too. The workflow downloads the runtime from the Darkaxt/mpv release because this repository's LFS budget is used up.

## Playback traps

- SVP changes the frame count, which a libmpv soft reset does not expect: it needs `skip-seek-pre-target=no`. Near the display's refresh rate it also needs `display-resample`; with `video-sync=audio` frames are dropped at presentation.
- After a VapourSynth reinit SVPflow keeps an old `__SVP_BINARY_CACHE` address and crashes (#64). Our script clears it.
- SVPflow draws a red border when SVP Manager is not running, so the app starts it and closes only the one it started.
- Prepare AnimeJaNai with the title's real stream. `testsrc2` fails because the filter needs CUDA frames. `vf-command aji poll ""` checks the engine, `aji slot 0` bypasses it live. With `stream-mode=required`, a missing engine ends playback, so check first.
- Sources of 540p use the SD model in both profiles. Compare profiles at 720p or higher, on a clip with motion.
- Destroy mpv before its window. The other order crashed the NVIDIA driver on exit.
- libmpv fetches with libcurl here, not with FFmpeg's http code. YouTube trailers need 10 MiB ranges (`curl-max-request-size`).
- In the debug bridge the web controls ignore `ctl key`; use `ctl player event=...` (list in `DesktopDebugControl.kt`).
- Sign Out deletes all of the app's stored data. Never use it in a test on a real profile.
