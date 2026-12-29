# Our own score labels on posters

The owner, 29 December 2026, about RPDB posters with outdated scores: "With all the information we have on imdblist, the
reliance on RPDB is not really that needed since we could create our own banners. Check what Komikku is implementing".
Status lives in the issues of each app, not here.

## What was checked

- Komikku gets a server of its own for scores and rated covers, because no service has scores for manga. Films and series have
  MDBList, and Nuvio already asks it (`MdbListTitleFactsRepository`: 200 titles per request). So Nuvio needs no server: the app
  draws the labels itself, over the normal poster. They are then always as fresh as the scores, sharp at every size, and
  cost no second picture.
- MDBList, asked on 29 December 2026 for nine titles of one list: its TMDB scores were at most one point from TMDB's own.
  RPDB's stored pictures showed 91% for 76%. Each title also has IMDb, Trakt and MyAnimeList, some Letterboxd.
- A free MDBList account has 1,000 requests a day, for all devices together.
- MDBList has no field for the picture quality (4K, 1080p) that RPDB prints on posters.

## What RPDB offers, and where it is

RPDB stays in the settings as it is, with every option of its service, for whoever prefers it. The rows below are what our own
labels do.

| RPDB | Our labels |
|---|---|
| Up to three labels with logo and percentage along the poster's lower edge | L1, L2 |
| Which sites, in which order | L3 |
| Poster of the title; the plain poster when there is no score | L1: always the app's normal poster, in the user's language |
| Quality label (4K, 1080p) at the top | Only with RPDB. MDBList has no such data, and the owner turned down 4K filters because nothing guarantees that a result matches the label |
| Themes, position, colours, font, size, roundness | One look that fits the app. RPDB's choices stay available with RPDB |
| Certificate, single-site, textless, backdrop and language variants | Only with RPDB, through the service's own address |
| Tiers, monthly limits, own key | None: the MDBList account the app already uses |

## Requirements

- **L1 Labels.** A poster of a title with scores shows up to three labels: the site's logo and its score in percent, on a dark
  rounded ground with light text at the lower edge. Only those that fit completely are shown: two on narrow posters. No score, no
  label. The labels never move or resize the poster, and nothing depends on telling colours apart.
- **L2 The sorted score first.** Where a list is sorted or filtered by a site's score, that site's label comes first and shows
  exactly the number that was used. For "This list" of a TMDB list that is TMDB's score from the list itself.
- **L3 Choice.** Settings, next to the RPDB switch: "Scores on posters" with "Our own labels (MDBList)", "RPDB" and "Off". The sites
  and their order are those of the MDBList settings. Default: our own when MDBList is set up; otherwise what was there before.
  RPDB's key and switch are kept when another choice is made.
- **L4 Never double.** With our own labels, posters come without a rating service's labels: neither RPDB nor a custom address of a
  known rating service is used. Custom addresses of other services stay.
- **L5 Sparing.** Titles that come on the screen together are asked together, up to 200 at a time, and never twice while a question is
  open. Answers are kept on the device for a day and shown without a connection; older ones show until the new ones arrive. A
  title without scores is remembered for a day too. After "too many requests" nothing is asked until the limit's end that MDBList names.
- **L6 Fresh where it is seen.** Opening a title asks for its scores as today; the poster's labels follow that answer.
- **L7 Out of the way.** No error message over posters. Scrolling stays smooth: no work on the interface thread, no request per
  poster, no jumps. With "RPDB" or "Off" nothing is asked for posters.
- **L8 One profile's data.** A change of profile or account ends open questions; answers never pass to an account they were not asked with.
- **L9 Readable by screen readers.** Site and score are part of the poster's description.

## Where it applies

| Place | |
|---|---|
| Home rows, lists and grids ("see all"), collections and folders, search, library, person pages, similar titles | yes, portrait posters |
| Continue watching and its menu, where they show portrait posters | yes, as RPDB today |
| Wide cards | no: RPDB has none there either; they show a title logo in that corner |
| Hover preview and title page | already show the scores from MDBList |
| Desktop, phone and tablet, TV | yes, each with the same rules; TV also where it uses custom poster addresses |
| TV: rows and recommendations on Android TV's own home screen | drawn by the system, which only takes a picture's address: they keep what they show today |
| Titles from own media servers | yes when they have an IMDb or TMDB number |
| Settings, their search, and their synchronisation between devices | yes |

## Plan

| Stage | Covers | Verification |
|---|---|---|
| 1. Desktop: scores store | L5, L6, L8: one store for posters and filter bar, in features/mdblist | unit tests with a fake client and clock: joining, a day's memory, restart, limit reached, account change |
| 2. Desktop: labels and settings | L1 to L4, L7, L9 | drawn pictures of the poster card at 96, 130, 180 and 260 dp, light and dark poster, one to three scores, large text; sorted list; settings; a full test run |
| 3. Phone and TV | all, with Desktop's code | the same tests in each app, pictures at each app's poster sizes |
| 4. Release of each app | all | audit, build, checks of the published files |

Interface between 1 and 2: `scoresFor(items): StateFlow<Map<stable key, scores in percent by site>>`, asked by the visible posters.

Rejected: a server that draws posters (another thing to run, and a second picture per title); asking TMDB itself (one site only,
one request per title).

## Review focus

1. A list of 1,000 titles scrolled fast: number of requests, order of the answers, no wrong label on a reused card.
2. The daily limit is used up in the middle of the day.
3. RPDB was on before the update, with and without MDBList.
4. A list sorted by "This list" whose scores are not from TMDB (an add-on's own list): no TMDB logo beside another site's number.
5. A profile without MDBList next to one with it.
