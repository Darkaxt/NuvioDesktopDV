# Structured stream card (NuvioDV Desktop)

## Intent
The stream card shows an addon's free text (emoji lines from AIOStreams) plus a badge row. The owner wants a
proper UI instead of a text blurb, inspired by a mockup: a resolution tile, a title line with chips, labelled
Video / Audio / Release rows, and a right column with cache status, size and bitrate.

## Goals
- Every stream card is laid out from fields, not from the addon's text.
- The fields come from two sources:
  1. **Filename parser** (all addons): Nuvio's release parser (`StreamReleaseParser` in
     `usenet/StreamRankingEngine.kt`), extended with AIOStreams' filename patterns
     (`packages/core/src/parser`, AGPL-3.0; the ported file keeps an AGPL notice). It reads
     `behaviorHints.filename`, falling back to the name/description text. It yields resolution, quality,
     encode, visual tags (DV, HDR10+, HDR, 10bit), audio tags/channels, release group, network, editions,
     repack, container, season/episode and season pack.
  2. **AIOStreams description reader** for the configured formatter. It fills only what a filename cannot
     carry: Ready/Not Ready and the service short name, indexer, seeders, age, SeaDex, languages and subtitles
     (flags), folder size, library/proxied/type, message. When both sources have a value, the
     description's value wins for languages and size (it is AIOStreams' own); the parser's wins for the rest.
- Bitrate: the description's 📊 value, else size ÷ runtime from the title's metadata, else hidden.
- A setting, **AIOStreams formatter**, under Settings → Streams: `NuvioDV standard` (default; the owner's
  name/description templates of 2026-12-15, recorded below) or `None` (filename parser only). More formatters
  can be added later as new entries.

## Layout
```
┌────────┬──────────────────────────────────────────────┬──────────────┐
│ 🍿 4K  │ Title (Year)  S01 · E11   [Extended][Repack]  │ ⚡ READY  TB │
│ DV·10b │ Video   WEB-DL · HEVC · 57m                   │ 💾 4.2 GB    │
│        │ Audio   DDP Atmos · 5.1 · 🇬🇧 🇪🇸 +2 · Subs 🇬🇧  │ 📊 18.3 Mbps │
│        │ Release NTb · indexer · network · 🧩 addon    │ 🌱 120       │
└────────┴──────────────────────────────────────────────┴──────────────┘
```
- Tile: resolution coloured by tier (4K gold, 1440/1080p blue, lower grey; unknown "?"), visual tags under it.
- Chips after the title: editions, Repack, SeaDex, Regraded, Open Matte, Season pack.
- Rows are omitted when empty; a row's empty items are skipped.
- Right column: Ready pill (green) / Not Ready (grey) with service short name; size (+ folder size); bitrate;
  seeders (P2P) or age (Usenet).
- Footnote line (small, muted): 💡 message and 📄 filename, only when present.
- Existing parts kept: the badge-pack row with its placement and size settings, the current/party labels,
  the addon logo, click/long-click/right-click behaviour, the current-stream highlight.
- When neither source yields a resolution or quality, the card shows the addon text as today.
- The player's stream list uses the same card; below a width threshold the right column moves under the rows.

## Non-goals
- The mockup's ratings header ("73 overall | IMDb …") and the All/AIOStreams filter.
- Reimplementing AIOStreams' template language.
- Spoofing AIOStreams' user agent to get its `streamData` JSON.
- Mobile and TV in this pass (they follow once Desktop is accepted).

## Anti-goals
- Losing information the current card shows: every field the formatter prints has a place.
- Breaking cards from other addons: they get the parser fields or the current text.

## Owner's formatter (NuvioDV standard), markers the reader keys on
Name: resolution emoji (🍿 4K, 🎟️ 1440p, 🎫 1080p, 🖥️ 720p, 💿 576p, 📺 480p, 📼 360p, 🧱 240p, 🥔 144p, ❓ Unknown),
then ` • `-separated tags (🎨 HDR, 🎆 HDR10+, 🌈 DV, 🤖 AI, 👁️ IMAX, 👓 3D, 🖍️ 10bit, editions, 🏆 SeaDex,
♻️ Repack, 🖌️ Regraded, 🌶️ Uncensored, 😈 Unrated, 🖼️ Open Matte).
Description: 🎬 title (year) 🍂 seasons 📼 episodes / 📀 quality ⚙️ encode ⏱️ duration / 🎶 audio 🔊 channels
🗣️ language flags 💬 subtitle flags / 💾 size 📁 folder size 📊 bitrate 🌱 seeders 🕰️ age / 🏷️ group 📡 indexer
🎭 network / ⚡ Ready or ❌ Not Ready (service) 📌 Library ☁️ Usenet 🔗 P2P 🌍 Web Link 🟥 Youtube 📡 Live
🛡️ Proxied 🕵️ Private 🧩 addon / 💡 message / 📄 filename. Note 📼 and 📡 each have two meanings; position
(line and order) disambiguates them.

## Left to the builder
Exact colours and spacing within the app theme, parser data structures, the width threshold, and tests:
parser fixtures from real filenames, reader fixtures from formatter output, and card rendering checks.
