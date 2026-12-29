# Reviews for anime

The owner, 29 December 2026: "Another thing I am missing is more "comments", most animes have no critics at all."
Requests of the owner that hold for every feature: [OWNER_REQUESTS.md](OWNER_REQUESTS.md).
Status lives in the issues of each app, not here.

## Why they are missing

- Titles of the type `anime` are left out of the comments.
- A Kitsu, MyAnimeList or AniList number is looked up at Trakt as if it were a TMDB number (Desktop, phone): nothing is
  found, or another title's comments.
- Without a Trakt login there are no comments at all.
- Trakt has none for many anime. Measured on 29 December 2026, 50 titles per group, by AniList popularity: something at Trakt
  or AniList for 49 (rank 451-500), 42 (1951-2000) and 31 (3951-4000). Of 16 titles with neither, MyAnimeList had
  reviews for 15.

## Requirements

- **R1 More sources.** An anime's title page shows Trakt's comments, then AniList's reviews (most helpful first). With fewer
  than 5 from the first page of those two together, counted when both have ended, MyAnimeList's reviews follow. Each source has
  its own place in the paging and is not asked beyond its end; what is already shown never changes its order.
- **R2 No login needed** for AniList and MyAnimeList: without Trakt an anime still has its reviews. Other titles stay as they are.
- **R3 The right title.** Kitsu, MyAnimeList, AniList, IMDb and TMDB numbers are told apart. A number of one service is
  never used at another. A TMDB number that belongs to a season (also season 0) is a series' number, also when the entry is
  called a film: AniList 100465 has TMDB 1429, season 0, but TMDB film 1429 is another film. Entries that contradict the title
  are dropped; without a sure number a source is not asked. A direct number works also when the translation of numbers fails.
  A film gets only the film's reviews, a series never a film's. Several seasons under one number are
  put together, and each review names its season's title; specials count only when there is nothing else.
- **R4 Anime only.** No request for a title that cannot be anime: it has an anime number, the type `anime`, or the genre
  Anime or Animation. A cartoon without an entry at AniList shows only Trakt's comments.
- **R5 Readable.** Reviews are plain text with their paragraphs: no Markdown, HTML, image or video marks. Author, score out
  of 10, helpful votes as likes, date and the review mark are shown as for Trakt, plus the source's name. A review is known by
  source and number together, in the row, the open comment, the revealed spoiler and the translation.
- **R6 Spoilers.** AniList's spoiler marks and MyAnimeList's spoiler label hide the text until it is revealed, as for Trakt.
- **R7 Each source alone.** A source that fails, is slow or changes its pages never hides the others. The error with Retry
  shows only when nothing was found and a source failed. Waiting ends after 8 seconds per source; the translation of numbers
  counts as part of AniList's.
- **R8 Sparing.** Results are kept for 10 minutes, the numbers' translation for the session. A refusal for too many requests
  (AniList allows 30 a minute) stops every question to that source, for any title, until the time it names, else for a minute.
  An incomplete result is kept for one minute only.
- **R9 One switch.** The present Comments switch rules all sources and can be used without a Trakt login. Its texts name the
  sources, in every language of the app that has them.
- **R10 Translation (Desktop).** The reviews go through the automatic translation as Trakt's comments do, also without a Trakt
  login, with its settings. The sources name no language. Of AniList's 300 latest reviews 271 were English, the rest Spanish,
  Portuguese or French: the language is told by its common words. When that is not clear, no language is
  given and the review stays in the original, so a language the user excluded is never translated by a wrong guess.

## Where it applies

| Place | |
|---|---|
| Desktop, phone and tablet, TV: comment row and open comment on the title page | yes |
| Paging, Retry, next and previous in the open comment | yes, over all sources |
| TV: comments of one episode | no: AniList and MyAnimeList review whole titles, not episodes. Stays Trakt |
| Settings: switch, its search entry and texts | yes (R9) |
| Settings synchronised between devices | already covers the switch |
| Automatic translation | Desktop only, as the other apps have no translator |

### Everything Trakt's comments have (parity)

| Trakt's comments | AniList and MyAnimeList |
|---|---|
| Row on the title page, open comment, next and previous, further pages, Retry | the same row and dialog (R1, R7) |
| Author, score, likes, date, review mark, spoiler cover | the same fields (R5, R6) |
| Switch, its search entry, texts, synchronisation | the same switch (R9) |
| Kept answers, pause after a refusal | the same store and rule (R8) |
| Automatic translation | the same one, Desktop (R10) |
| Comments of one episode | left out: both services have reviews of whole titles only. The Episode view says so where an anime has it |
| Login | not needed (R2) |

## Design

- Numbers: `https://arm.haglund.dev/api/v2/` (`imdb?id=`, `themoviedb?id=` give a list; `ids?source=kitsu|myanimelist|anilist&id=`
  gives one entry), with `anilist`, `myanimelist`, `media` (TV, MOVIE, OVA...) and `themoviedb-season`.
- AniList: `https://graphql.anilist.co`, no key; `Page { media(id_in: [...]) { id title reviews(sort: RATING_DESC, page, perPage) } }`.
- MyAnimeList: `https://myanimelist.net/anime/<id>/x/reviews`, read from the page (`review-element`).
- Our code goes in its own files (package `features/comments`); the large upstream files only get the calls.

## Plan and checks

| Stage | Checks, with the expected result |
|---|---|
| 1. Desktop: numbers and readers | shortened real answers: the case of R3, a real film, one number for film and series, several parts of one season, lookup failing with and without a direct number; real pages with spoiler, emoji, 20,000 characters, changed markup: right reviews or none |
| 2. Desktop: joining | fake clock and separate delays: late Trakt, one source failing, 429 with and without a time, equal numbers in two sources with one spoiler, paging after the last review, leaving and profile change: nothing lost, doubled or shown for another profile |
| 3. Desktop: page and settings | row, open comment, next and previous, Retry, settings and their search; the Comments switch found and used without Trakt, and restored on another device of the platform; translation without Trakt: a clearly English review, an unclear one and an excluded language stay right, nothing before the spoiler is revealed; one run against the real services |
| 4. Phone and tablet, then TV | the tests of 1 and 2 in each app; both title layouts on phone; the Comments switch found and used without Trakt (phone greys it out today, TV hides it) and restored on another device of the same platform; TV: the switch between title and episode, with and without Trakt, focus on the new reviews |
| 5. Release of each app | full test run, audit, build, checks of the published files |

## Review focus

- A title with a Kitsu number whose value is also a TMDB number of something else.
- A show with many seasons and no Trakt login.
- MyAnimeList changing its page: nothing shown, no error next to other reviews.
- Leaving the page or switching profile while the sources load.
- A review of 20,000 characters.
