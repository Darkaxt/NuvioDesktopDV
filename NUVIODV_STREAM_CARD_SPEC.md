# Structured stream card (NuvioDV Desktop)

## Intent
The stream card shows an addon's free text (emoji lines from AIOStreams) plus a separate badge row. The owner
wants a proper UI instead: a resolution tile, a title line with chips, labelled Video / Audio / Release rows, a
stats column and a source column. The card's slots are filled with the active badge pack's images, so switching
packs restyles the same layout. The design was settled in a throwaway browser lab on 2026-12-15.

## Goals
- Every stream card is laid out from fields, not from the addon's text.
- Fields come from two sources:
  1. **Release facts** (all addons): Nuvio's existing `DebridStreamMetadata.facts()` (resolution, quality,
     visual tags, audio tags/channels, encode, languages, release group, size; it already reads
     `clientResolve.parsed` and the stream text). Extended where the card needs more: container, editions,
     repack, network, season/episode. No AIOStreams parser port.
  2. **AIOStreams description reader** for the configured formatter, for what a filename cannot carry:
     Ready/Not Ready and the service short name, indexer, seeders, age, SeaDex, audio and subtitle language
     flags, folder size, stream type, inner addon, duration, bitrate. The description wins for languages and
     size; the facts win for the rest. Plain addons (Torrentio style) also yield 👤 seeders, ⚙️ indexer, flags
     and "Multi Audio".
- Setting **AIOStreams formatter** under Settings → Streams: `NuvioDV standard` (default, the owner's templates
  recorded below) or `None` (facts only). More formatters can be added later.

## Layout
```
┌────────┬─────────────────────────────────────────────────────┬─────────────┬──────────────┐
│  4K    │ Title (Year)  S01 · E11  [EXTENDED][MKV]            │ [BIG FILE]  │  [logo]      │
│  UHD   │ Video    [REMUX] · [HEVC]                           │ 💾 92.4 GB  │  AIOStreams  │
│ [DV]   │ Audio    [ATMOS][TRUEHD][7.1] · [ENGLISH][SPANISH]  │ 📊 54 Mbps  │  [TORRENTIO] │
│ [10BIT]│ Subs     [ENGLISH]                                  │ ⏱️ 3h 48m   │  [CACHED]    │
│        │ Release  FraMeSToR · TorrentGalaxy · [HBO MAX]      │ 🌱 58 / 🕰️ 3d│  TB          │
└────────┴─────────────────────────────────────────────────────┴─────────────┴──────────────┘
```
- **Tile:** the pack's resolution badge, else resolution text coloured by tier (4K gold, 1440/1080p blue,
  lower grey, unknown "?") with a UHD/QHD/FHD/HD/SD label; visual badges (DV, HDR10+, 10bit…) under it.
- **Title line:** title, season · episode, then directly beside them edition/special/container chips
  (EXTENDED, REPACK, SeaDex, MKV…).
- **Video:** source and codec. **Audio:** audio, channels, audio languages. **Subs:** subtitle languages, on
  their own row so a long list never wraps under the audio values. **Release:** release group, indexer, network. Empty rows and items are omitted.
- **Stats column:** size-type badges (Big file), size (+ folder size), bitrate, duration (⏱️), seeders, age.
- **Source column:** addon logo and name, the inner addon (pack badge, else its plain name without the AIOStreams preset suffix:
  "Meteor - Midnight" shows "Meteor"; not repeated when it is the stream's own addon), the stream type when no badge shows it (Web link), the delivery badge (CACHED,
  USENET, NOT READY…) or the Ready/Not Ready pill, with the service short name (TB/RD/AD) under it.
- Not shown: the 💡 message line. 📄 filename only for streams with no parsed title.
- The tile, the stats column and the source column are centred vertically on the card's height.
- Rows with neither a resolution nor a quality (AIOStreams trailer and ratings rows) are the fallback card: name
  and description text only, no pack badges ("UK" in a rating line is not a language, "Trailer" not a sample).
- Narrow width (player list, below a threshold): the source column is hidden and its badges join the stats row.

## Badge pack rules
- Pack filters are assigned to slots by keyword on their group name and id (packs use different group ids:
  `resolution`, `gr`, "Media Source", "Quality"…).
- Matching runs only on the name line, the filename and the formatter's descriptive lines (🧩, 📀, 🎶), not on
  the stats lines (fixes false 3D from "3d" age, Season pack, Bengali). Values read from the stats lines are
  looked up directly in their own slot instead: indexer → trackers & indexers (TorrentGalaxy, 1337x, Nyaa),
  network → network.
- Languages: each flag is mapped to a language name (and "Multi" to "Multi Audio") and matched against the
  pack's language badges, separately for audio and subtitles.
- Within one slot, a badge is shown once: the same image twice, the same name twice (REMUX / Remux 1), or a
  name that the other badge extends (WEB vs WEB-DL keeps WEB-DL). Audio and subtitle languages are different
  slots and may both show English.
- A text item is dropped when a badge already says it (addon name, stream type, name-line tags).
- Every value the addon wrote stays on the card: within a slot, values with a pack badge show the badge and
  the others stay as text beside it ("DD | DD+ | Atmos" with only an Atmos badge shows DD, DD+, [ATMOS]).
- Indexer values naming a debrid account ("DebridAccount|torbox") are not indexers and are dropped. A video or
  audio tag at the end of a filename ("…HDR-DV.mkv") is never taken as the release group.
- The same file listed by several addons (same file name after `.`/`_`/space normalising, same size within 2%)
  fills the card's missing audio languages, subtitles, duration, encode, audio, channels, group, network and
  bitrate from the others. Facts about the copy itself (indexer, seeders, age, ready, service, inner addon,
  type) are never borrowed.
- Missing badges are generated as text chips in the same slot (container, languages, Big file at ≥ 50 GB,
  any tag), so a sparse pack or no pack ("None") still fills the layout.
- For the packs with the most badges (the 45 largest in the catalogue), those text chips take the pack's look:
  the pack's own badge plate stretched behind the value, or just the pack's lettering for packs without a
  plate, in a bundled font matched to the pack and the pack's text colour. The templates (plate edges, a
  background strip, text position, font and colour per slot) are built offline and published on the
  `badge-templates` branch of Darkaxt/NuvioDesktopDV; the app fetches the active pack's template once per
  session and falls back to the plain chip when a pack has none or the download fails. Every other label on
  the card (release group, inner addon, service, a source's own labels such as CACHED, and slots the pack
  has no template for) takes the pack's general look (its edition, source or codec template, in that order).
  A plate with a repeating pattern (a clapperboard's stripes) is not stretched under a long value: its template
  carries a long strip of the pattern, drawn at its own shape and cut to the value's width rounded up to whole
  stripe periods; the plate's edges continue the strip, so the stripes run unbroken from edge to edge.
- A dotted run of filename tags ("dl.dual.ddp5.1.atmos") is never a release group; a dotted name with no tag
  in it ("YTS.MX") still is.
- Badge images are decoded at full size, trimmed of transparent padding, then scaled down once (2x2 averaging
  steps, then a Mitchell cubic pass) to the exact pixel size the chip draws (`BadgeTrimInterceptor`), so they
  draw 1:1 instead of being stretched. Sizes: Small 16, Website 22, Medium 26, Large 32 px.

## Existing features and how they change
| Feature (today) | Conflict | Decision |
| --- | --- | --- |
| Badge row and **Badge position** setting (Top / Bottom) | Badges now live in slots, there is no row | Remove the setting from the page; the stored value is ignored |
| **Badge size** setting | None | Kept; drives chip height |
| **File size badges** setting and `StreamFileSizeBadge` | Size is always in the stats column | Setting removed; size shown whenever known |
| **Addon logo** setting (default off) | The source column is part of the layout | Setting kept but only toggles the logo image; the name and source badges always show |
| `appendInstantServiceToDefaultName` (" - RD Instant" after the name) | Duplicates the delivery badge and service letters | Removed; cached debrid status feeds the source column (CACHED + provider short name) |
| Built-in debrid formatter (`DebridStreamFormatter`, name template "4K RD Instant") | Rewrites the name/description of streams Nuvio resolves itself, which the reader cannot parse | The card takes facts from `DebridStreamFacts` and the cache status, not from the formatted text; the formatter keeps running for its other consumers (to be confirmed per consumer in the plan) |
| Usenet label badges (`isLabelBadge`: AVAILABLE, UNAVAILABLE, SEASON PACK) | Not images | AVAILABLE/UNAVAILABLE go to the source column as delivery text; SEASON PACK to the title chips |
| `streamSubtitle` (addon description text) | Replaced by the rows | Kept as the fallback card when neither source yields a resolution or quality; still passed to player and downloads |
| Current-stream label, watch-party label, outlined shared card, click / long-click / right-click | None | Kept on the title line and card frame |
| Badges in player (`PlayerBadges`, own source) | None | Unchanged; gets the same per-slot dedupe |
| Stream background mode | None | Unchanged |

## Non-goals
- The mockup's ratings header and the All/AIOStreams filter.
- Reimplementing AIOStreams' template language or spoofing its user agent for `streamData`.
- Mobile and TV in this pass (they follow once Desktop is accepted).

## Anti-goals
- Losing information the current card shows: every field the formatter prints has a place.
- Breaking cards from other addons: they get the facts layout or the current text.

## Owner's formatter (NuvioDV standard), markers the reader keys on
Name: resolution emoji (🍿 4K, 🎟️ 1440p, 🎫 1080p, 🖥️ 720p, 💿 576p, 📺 480p, 📼 360p, 🧱 240p, 🥔 144p, ❓ Unknown),
then ` • `-separated tags (🎨 HDR, 🎆 HDR10+, 🌈 DV, 🤖 AI, 👁️ IMAX, 👓 3D, 🖍️ 10bit, editions, 🏆 SeaDex,
♻️ Repack, 🖌️ Regraded, 🌶️ Uncensored, 😈 Unrated, 🖼️ Open Matte).
Description: 🎬 title (year) 🍂 seasons 📼 episodes / 📀 quality ⚙️ encode ⏱️ duration / 🎶 audio 🔊 channels
🗣️ language flags 💬 subtitle flags / 💾 size 📁 folder size 📊 bitrate 🌱 seeders 🕰️ age / 🏷️ group 📡 indexer
🎭 network / ⚡ Ready or ❌ Not Ready (service) 📌 Library ☁️ Usenet 🔗 P2P 🌍 Web Link 🟥 Youtube 📡 Live
🛡️ Proxied 🕵️ Private 🧩 addon / 💡 message / 📄 filename. 📼 and 📡 each have two meanings; position
(line and order) disambiguates them.

## Left to the builder
Exact colours and spacing within the app theme, data structures, the width threshold, and tests: facts
fixtures from real filenames, reader fixtures from formatter output, slot/dedupe tests against real packs,
and card rendering checks.
