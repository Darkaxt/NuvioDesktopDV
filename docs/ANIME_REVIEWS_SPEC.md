# Reviews for anime

The owner, 29 December 2026: "Another thing I am missing is more "comments", most animes have no critics at all."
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
  than 5 from those two, MyAnimeList's reviews follow.
- **R2 No login needed** for AniList and MyAnimeList: without Trakt an anime still has its reviews. Other titles stay as they are.
- **R3 The right title.** Kitsu, MyAnimeList, AniList, IMDb and TMDB numbers are told apart. A number of one service is
  never used at another. A film gets only the film's reviews, a series never a film's. Several seasons under one number are
  put together, and each review names its season's title; specials count only when there is nothing else.
- **R4 Anime only.** No request for a title that cannot be anime: it has an anime number, the type `anime`, or the genre
  Anime or Animation. A cartoon without an entry at AniList shows only Trakt's comments.
- **R5 Readable.** Reviews are plain text with their paragraphs: no Markdown, HTML, image or video marks. Author, score out
  of 10, helpful votes as likes, date and the review mark are shown as for Trakt, plus the source's name.
- **R6 Spoilers.** AniList's spoiler marks and MyAnimeList's spoiler label hide the text until it is revealed, as for Trakt.
- **R7 Each source alone.** A source that fails, is slow or changes its pages never hides the others. The error with Retry
  shows only when nothing was found and a source failed. Waiting ends after 8 seconds per source.
- **R8 Sparing.** Results are kept for 10 minutes, the numbers' translation for the session. A refusal for too many requests
  (AniList allows 30 a minute) is not repeated by itself.
- **R9 One switch.** The present Comments switch rules all sources and can be used without a Trakt login. Its texts name the
  sources, in every language of the app that has them.
- **R10 Translation (Desktop).** The reviews go through the automatic translation as Trakt's comments do.

## Where it applies

| Place | |
|---|---|
| Desktop, phone and tablet, TV: comment row and open comment on the title page | yes |
| Paging, Retry, next and previous in the open comment | yes, over all sources |
| TV: comments of one episode | no: AniList and MyAnimeList review whole titles, not episodes. Stays Trakt |
| Settings: switch, its search entry and texts | yes (R9) |
| Settings synchronised between devices | already covers the switch |
| Automatic translation | Desktop only, as the other apps have no translator |

## Design

- Numbers: `https://arm.haglund.dev/api/v2/` (`imdb?id=`, `themoviedb?id=` give a list; `ids?source=kitsu|myanimelist|anilist&id=`
  gives one entry), with `anilist`, `myanimelist`, `media` (TV, MOVIE, OVA...) and `themoviedb-season`.
- AniList: `https://graphql.anilist.co`, no key; `Page { media(id_in: [...]) { id title reviews(sort: RATING_DESC, page, perPage) } }`.
- MyAnimeList: `https://myanimelist.net/anime/<id>/x/reviews`, read from the page (`review-element`).
- Our code goes in its own files (package `features/comments`); the large upstream files only get the calls.

## Review focus

- A title with a Kitsu number whose value is also a TMDB number of something else.
- A show with many seasons and no Trakt login.
- MyAnimeList changing its page: nothing shown, no error next to other reviews.
- Leaving the page or switching profile while the sources load.
- A review of 20,000 characters.
