# Our own score labels on posters

The owner, 29 December 2026, about RPDB posters with outdated scores: "With all the information we have on imdblist, the
reliance on RPDB is not really that needed since we could create our own banners. Check what Komikku is implementing".
Status lives in the issues of each app, not here.

## What was checked

- Komikku gets a server of its own for scores and rated covers, because no service has scores for manga. Films and series have
  MDBList, and Nuvio already asks it (`MdbListTitleFactsRepository`: 200 titles per request). So no server has to draw posters: the app
  draws the labels itself, over the normal poster. They are then always as fresh as the scores, sharp at every size, and
  cost no second picture.
- MDBList, asked on 29 December 2026 for nine titles of one list: its TMDB scores were at most one point from TMDB's own.
  RPDB's stored pictures showed 91% for 76%. Each title also has IMDb, Trakt and MyAnimeList, some Letterboxd.
- A free MDBList account has 1,000 requests a day, for all devices together, until midnight UTC. Measured with the key: one
  question costs one request, whether for one title or five. Every answer names what is left for the whole account
  (`x-ratelimit-remaining`, `-limit`, `-reset`), so each device sees what the others used.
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
| Key: none (public key), own key, cleared again; the key stays on the device and is not synchronised | Unchanged, for "Rating service" |
| Numbers: IMDb first, also for TMDB titles, else TMDB with film or series; wide cards and episode pictures left out; the normal poster after an error | L1, L4a: the same numbers and places; the poster is always the normal one |
| Own address per screen, with own picture, label and badges, and the normal poster after an error | Unchanged, for "Rating service" (L3) |

## Requirements

- **L1 Labels.** A poster of a title with scores shows up to three labels: the site's logo and its score in percent, on a dark
  rounded ground with light text at the lower edge. Only those that fit completely are shown: two on narrow posters. No score, no
  label. The labels never move or resize the poster, and nothing depends on telling colours apart.
- **L2 The sorted score first.** Where a list is sorted or filtered by a site's score, that site's label comes first and shows
  exactly the number that was used. The list hands that number and its origin to its posters, beside the shared scores: the
  same title can have another number in another list, and later answers never change it while the list is shown. For "This
  list" of a TMDB list the origin is TMDB; from an add-on or media server it is the list, shown with a star and no site's logo.
- **L3 One choice.** "Scores on posters" replaces the RPDB switch: "Our own labels (MDBList)", "Rating service" and "Off". The
  sites and their order are those of the MDBList settings.
  - Rating service: RPDB, or the own address of a rating service where one is set for that screen, exactly as today. The
    key and the addresses show below it and are kept with every choice.
  - Off: no labels, no RPDB, and an own address of a rating service is not used either.
  - Own addresses of other services give the poster with every choice; our labels are drawn on them too.
  - Without a working MDBList, "Our own labels" shows plain posters, and its row says that MDBList has to be connected. It never
    falls back to a rating service by itself.
  - TV has no RPDB switch: the choice stands beside its custom poster address, "Rating service" meaning that address.
- **L3a After the update**, once per profile, when no choice is stored yet:

  | Before | MDBList active | MDBList not active |
  |---|---|---|
  | An own address of a rating service | Rating service | Rating service |
  | RPDB on | Our own labels | Rating service |
  | RPDB switched off (the switch is stored as off), with or without a key | Off | Off |
  | Switch never used, with or without a key | Our own labels | Off; our own labels as soon as MDBList is connected, until a choice is made |

  A stored "off" and a switch that was never used are different things; both are read from the storage itself, as the loaded
  settings show "off" for both.

  RPDB on becomes our own labels because that is what the owner asked for; the way back is this one setting, and the key
  is kept. A choice once made is never changed by an update. Settings from an older app, or restored without this
  field, leave the stored choice alone; without a stored one the table applies. A restored choice "Rating service" without
  the key uses RPDB's public key, as today.
- **L4 Never double.** With our own labels, posters come without a rating service's labels, on every screen that makes poster
  addresses itself (downloads too).
- **L4a The right title.** Scores are asked with the title's typed numbers: IMDb, else TMDB together with film or series. Titles from
  media servers bring their numbers along, apart from the number used to open them. Without a sure number: no label.
- **L5 Sparing.** When a poster without scores comes on the screen, the question takes along the other loaded titles of its row or
  list, up to 200, after a short wait (300 ms) that joins several rows. Never twice while a question is open; filter bar and
  posters share one store. Answers are kept on the device for a day and shown without a connection; older ones show until the
  new ones arrive. A title without scores is remembered for a day too.
- **L5a The daily limit.** Posters are the first to go without. They ask only while more than 40% of the day's requests are left,
  by the newest answer of any MDBList call, with a key as with an account. An answer without that number counts against a
  limit of 200 poster questions a day on this device. After "too many requests" nothing is asked until the end that MDBList
  names, else for an hour. Both are remembered over a restart and hold for all profiles with the same key or account. This
  keeps a reserve of about 40%; it is no guarantee, as devices do not talk to each other.
- **L5b One cache for all devices.** The owner, the same day: "wouldn't it make sense to centralize the requests and cache them?" and
  "isn't this exactly what we are already using for the collection banners and what komikku is implementing?" Where a scores
  server is set (address and key, beside MDBList's settings, on each platform), scores of titles are asked there, with MDBList's own calls and
  answers. The server asks MDBList once per title for everybody: it keeps answers for a day, also "no scores", answers a
  question for 200 titles from what it has and gets the rest in one question, and joins equal open questions. A title that is opened may
  ask anew, at most once an hour per title. It holds the MDBList key and the daily limit; when that is used up it gives its older answers.
  - The server gone, slow (3 seconds) or wrong: stored scores show, missing ones are asked at MDBList directly under L5a, and the
    server is tried again after 5 minutes. Without an address everything is as in L5a.
  - The server waits 2.5 seconds for MDBList, then answers with what it has and names the ids still open; the question goes on and
    its answer is stored for the next one. The app asks for those ids again later, not at MDBList.
  - It is a module of the owner's Manga Scores server (same address, same key), switched off without an MDBList key file; a fault
    in it never touches the manga part. Its storage is bounded and its own.
  - Only scores and age ratings go there. Lists, watched titles and scrobbling belong to an account and stay with MDBList.
  - The key is kept like MDBList's: on the device, not synchronised. Address and key are never in this repository or in logs, and
    the server does not log titles.
- **L6 Fresh where it is seen.** Opening a title asks for its scores as today. A new answer goes into the shared store and the
  labels follow; an older answer never replaces a newer one. The sorted number of L2 stays until the list is sorted anew.
- **L7 Out of the way.** No error message over posters. Scrolling stays smooth: no work on the interface thread, no request per
  poster, no jumps. With "RPDB" or "Off" nothing is asked for posters.
- **L8 One profile's data.** A change of profile or account ends open questions; answers never pass to an account they were not asked
  with. The age ratings that the filter bar uses for children's profiles stay in the shared store.
- **L9 Readable by screen readers.** Site and score are part of the poster's description.

## Where it applies

| Place | |
|---|---|
| Home rows, lists and grids ("see all"), collections and folders, search, library, person pages, similar titles | yes, portrait posters |
| Continue watching and its menu, where they show portrait posters | yes, as RPDB today |
| Downloads: rows and their menu (48 dp wide) | no room for a label: the plain poster, never a rating service's with our own labels or Off |
| Days of the calendar | no: they are for choosing a date, not titles |
| Wide cards | no: RPDB has none there either; they show a title logo in that corner |
| Hover preview and title page | already show the scores from MDBList |
| Desktop, phone and tablet, TV | yes, each with the same rules; TV also where it uses custom poster addresses |
| TV: rows and recommendations on Android TV's own home screen | drawn by the system, which only takes a picture's address: they keep what they show today |
| Titles from own media servers | yes when they have an IMDb or TMDB number |
| Settings, their search, and their synchronisation between devices of one platform | yes; platforms do not share these settings, before or after |

## Plan

| Stage | Covers | Verification |
|---|---|---|
| 1. Desktop: scores store | L4a, L5, L5a, L6, L8: one store for posters and filter bar, in features/mdblist | unit tests with a fake client and clock: joining, a day's memory, restart, account change, late older answer; three independent stores on one fake quota of 1,000, each scrolling 1,000 titles, films and series mixed, IMDb and TMDB numbers: about 400 stay for the rest; a question for 200 titles against the real service costs one request; headers missing; key and account |
| 2. Desktop: labels and settings | L1 to L4, L7, L9 | drawn pictures of the poster card at 96, 130, 180 and 260 dp, light and dark poster, one to three scores, large text; two lists with one title and different numbers, then title page and back; every row of the L3a table, "off" stored against never used, each also after a restore from an older app, without the key, and when MDBList is connected later; downloads row and menu with a rating service's address; a full test run |
| 3. Scores server, a part of the owner's existing one | L5b | tests with a fake MDBList: two devices asking for the same titles cost one question, 200 titles partly known, "no scores", limit used up, MDBList down, wrong key; then the real answers of the server and of MDBList compared for ten titles; Desktop with the server on, off and slow |
| 4. Phone and TV | all, with Desktop's code | the same tests in each app, pictures at each app's poster sizes |
| 5. Release of each app | all | audit, build, checks of the published files |

Interface between 1 and 2: the store gives `StateFlow<Map<title reference, scores in percent by site, age rating, time>>` and
takes `want(visible, loadedAround)`; the reference is typed (IMDb, or TMDB with film or series), never the number used to open the
title. The list gives each poster `ListScore(origin or none, percent)` separately. TV has its own store and drawing with the
same rules, as it shares no code with the others.

Rejected: a server that draws posters (a second picture per title, less sharp, and nothing without a connection); asking TMDB itself (one site only,
one request per title).

## Review focus

1. A list of 1,000 titles scrolled fast: number of requests, order of the answers, no wrong label on a reused card.
2. The daily limit is used up in the middle of the day.
3. RPDB was on before the update, with and without MDBList.
4. A list sorted by "This list" whose scores are not from TMDB (an add-on's own list): no TMDB logo beside another site's number.
5. A profile without MDBList next to one with it.
6. The server answers for a week while its MDBList key is no longer valid.
