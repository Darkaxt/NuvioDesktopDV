# Player Enhancements menu (Windows)

Agreed with the owner on 27 December 2026 (issues #109, #110, #111). Status lives in the issues. It replaces, in
WINDOWS_PLAYBACK_ENHANCEMENTS_SPEC.md, the parts that tie activation to the Animation choice (P2, P5) and that leave RTX
Video Super Resolution out (P4). The technical rules there for scripts, budgets, engines and SVP Manager stay.

## Requirements

- **E1 Independent choices.** Each feature has its own Auto / On / Off, changeable while watching. SVP Off with
  FSRCNNX On works, as does every other combination without a conflict listed in E4.
- **E2 Explicit choices win.** On and Off are always obeyed. No recommendation, learned limit, title classification or
  live measurement overrides them. If a feature the user turned On cannot run, its row says why.
- **E3 Auto.** Auto runs what is recommended for this video on this computer, and may step down after measured frame
  loss. The Animation choice of a title only informs Auto; it never blocks an On. Auto and the stars follow the decoded and the
  drawn picture: what a picture of this size, range or frame rate does not need is neither run nor starred, and an
  upscaler that cannot run or still prepares leaves the picture to the scaler.
- **E4 Conflicts.** Only real ones exclude each other: one motion engine at a time, one upscaler at a time, and pairs
  that need different graphics paths. Turning one On returns a conflicting On to Auto; the row that yields says to what.
- **E5 Everything in the video.** No visit to Settings and no manual restart. When a feature needs another graphics path,
  the player reopens the stream itself and keeps position, pause state, speed, audio and subtitle selection. The choices
  are read again right before the old player is closed and before the new one is made; one taken back cancels the reopening.
- **E6 Quiet.** Status, recommendation, cost and warnings appear only in the feature's own row. No pop-up, toast, sound or
  opening of the menu.
- **E7 Recommendation.** A star marks what is recommended for this video. It follows live performance: a feature that was
  measured as too expensive in this video loses its star. Counters start again when the combination, the picture size or the
  place in the video changes. A heavy combination is named as such: which part costs how much is not measured.
- **E8 Live performance.** The menu shows dropped and late frames of the last seconds and the graphics time per frame
  against the time available.
- **E9 Original.** Holding "Show original" shows the picture without image processing; releasing it restores everything.
- **E10 One state.** The choices are remembered on this computer until changed, because they depend on its hardware, and
  Settings shows and edits the same ones. The values of the earlier switches are taken over once. RTX stays On only where
  neither SVP nor AnimeJaNai was automatic, because they kept it off for their videos and an On would now win. Automatic
  motion with Optical Flow stays automatic for live action, until SVP is chosen here.
- **E11 No regression.** Without a choice of the user, a video looks and starts as before, except that Auto
  picks the upscaler with anti-ringing, and debands animation only (before: every video). Playback never fails because of an enhancement.

- **E12 Target frame rate.** Under Motion: Auto, or one of the display's refresh rate divisors that suit this video. A
  chosen rate is kept above the size limits and learned limits of Auto; the row of the motion engine only warns and names the
  next lower rate. It is remembered as a divisor, so it follows another display.
- **E13 Room for more.** When no frame was lost for a whole window and drawing took at most a third of the time, FSRCNNX's
  row says, as an estimate, that there is room for it, where the picture is enlarged enough for it.

## Features

| Group | Feature | Auto runs it when |
| --- | --- | --- |
| Motion | SVP 4 | live-action title, SVP installed |
| Motion | NVIDIA Optical Flow | never by itself, except live action after an earlier automatic setting (E10) |
| Upscaling | EWA Lanczos Sharp | the picture is enlarged and AnimeJaNai does not run |
| Upscaling | FSRCNNX | never by itself |
| Upscaling | NVIDIA RTX VSR | never by itself |
| Upscaling | AnimeJaNai | animation title, SDR, below 4K, enlarged |
| Image | Anti-ringing | with EWA Lanczos Sharp or FSRCNNX |
| Image | Debanding | animation title |
| Image | Sharpening | never by itself |
| Image | RTX HDR | never by itself |

## Measurements

Shipped player library, RTX 4090 Laptop, 1920x800 to 3440x1440 at 165 frames per second (6.06 ms per frame), Direct3D 11.

| Drawing | Graphics time per frame |
| --- | --- |
| before (spline36, debanding) | 1.39 ms |
| EWA Lanczos Sharp, anti-ringing | 1.90 ms |
| the same with FSRCNNX 8-0-4-1 | 2.49 ms |
| the same with FSRCNNX 16-0-4-1 | 4.71 ms |

FSRCNNX 8 fits beside SVP and is the one shipped. At 24 frames per second the same shaders take about 18 ms, because the
graphics card lowers its clock: drawing time alone says nothing, so advice needs lost frames for a whole ten seconds and
drawing time of at least 60% of the time available.

With SVP itself (1920x800, 23.976 frames per second, eight seconds each): at 82.5 frames per second no frame is lost with
spline36, EWA Lanczos Sharp, FSRCNNX or RTX VSR behind it. At 165 SVP loses frames with the plain scaler too, so the
upscaler is not the cause; SVP's own rate planning handles that. RTX's filter takes the frames SVP made, so SVP and RTX do
not exclude each other. RTX still excludes AnimeJaNai and Optical Flow, which draw through Vulkan.

Faithfulness, three frames of a camera clip (1920x1072) shrunk to 1080x603 and enlarged again by the shipped library, against
the untouched frames; in brackets the same with film-like grain added. PSNR: higher is closer. Detail: fine contrast kept.
Halo: brightness beyond the real neighbourhood, lower is better.

| Drawing | PSNR | Detail | Halo |
| --- | --- | --- | --- |
| before (spline36, debanding) | 41.7 (38.0) | 73% (59%) | 2.4 |
| EWA Lanczos Sharp, anti-ringing | 41.3 (37.8) | 71% (57%) | 0.4 |
| the same with FSRCNNX 8-0-4-1 | 42.9 (38.3) | 81% (64%) | 0.7 |
| RTX VSR | 42.1 (38.2) | 74% (60%) | 0.9 |

On generated patterns full of the finest detail, RTX VSR kept the least of it (26 to 50%, FSRCNNX 41 to 76%).

## Stages

1. Measure the scalers with the shipped player library, alone and with SVP (E3, E7 defaults).
2. Choices, takeover of the old switches, resolver (pure, tested), live scaler options, own reopening (E1-E5, E10, E11).
3. Menu and Settings rows (E5, E6, E9, E10); live measurement and advice (E7, E8).
4. Host tests, contract tests, audit, release; the owner's installed copy confirms the picture.

## Review focus

- The menu is used before the first frame, during buffering, or twice quickly: only the last choice counts, one reopening.
- Reopening while paused, near the end, on a live channel, with an external subtitle, or with playback without audio.
- A source with the same size as the window, 4K on a smaller screen, HDR or Dolby Vision, a window resized while playing.
- SVP or AnimeJaNai missing, no NVIDIA card, or an integrated graphics processor that uses the fast profile.
- Choices from an older version, and an enhancement whose player refuses to start.
