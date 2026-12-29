# Our own score labels on posters

The owner, 29 December 2026, about RPDB posters with outdated scores: "With all the information we have on imdblist, the
reliance on RPDB is not really that needed since we could create our own banners. Check what Komikku is implementing".
Requests of the owner that hold for every feature: [OWNER_REQUESTS.md](OWNER_REQUESTS.md).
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
  settings show "off" for both. "Switched off" is stored once as the choice "Off", so settings restored later without the switch
  do not reopen it; a switch that was never used stays open.

  RPDB on becomes our own labels because that is what the owner asked for; the way back is this one setting, and the key
  is kept. A choice once made is never changed by an update. Settings from an older app, or restored without this
  field, leave the stored choice alone; without a stored one the table applies. A restored choice "Rating service" without
  the key uses RPDB's public key, as today.
- **L4 Never double.** With our own labels, posters come without a rating service's labels, on every screen that makes poster
  addresses itself (downloads too).
- **L4a The right title.** Scores are asked with one typed number of the title: the one that opens it, as every place knows that one, else
  the numbers a media server's title brings along (Plex, Jellyfin, Emby, Silo), IMDb before TMDB. TMDB only together with film or series.
  Poster, hero and title page so ask under the same number. Without a sure number: no label.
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
  "isn't this exactly what we are already using for the collection banners and what komikku is implementing?" He uses MDBList for
  scores only, so with a scores server everything the apps ask MDBList for goes through it. The server is his existing Manga Scores
  server; the agreement between apps and server is below. The labels are still drawn by the apps.
- **L6 Fresh where it is seen.** Opening a title asks for its scores as today. A new answer goes into the shared store and the
  labels follow; an older answer never replaces a newer one. The sorted number of L2 stays until the list is sorted anew.
- **L7 Out of the way.** No error message over posters. Scrolling stays smooth: no work on the interface thread, no request per
  poster, no jumps. With "RPDB" or "Off" nothing is asked for posters.
- **L8 One profile's data.** A change of profile or account ends open questions; answers never pass to an account they were not asked
  with. The age ratings that the filter bar uses for children's profiles stay in the shared store.
- **L9 Readable by screen readers.** Site and score are part of the poster's description.

## The scores server (L5b): agreement between apps and server

**Question.** `POST /films/scores` with `{"titles": ["imdb:movie:tt0111161", "tmdb:show:1429", ...], "opened": false}`, 1 to 200 titles
of any kind together. Kinds: `imdb`, `tmdb` and `tvdb` with `movie` or `show`, and `mal:any`. The server's key goes in the `X-Api-Key` header.
Nothing else is sent: no MDBList key, account, profile, title name or device.

**Answer.** Always 200 when the key is right, with one entry per title asked:

| `state` | Meaning | The app |
|---|---|---|
| `ok` | scores, with `age` in seconds since MDBList gave them | stores them with that age |
| `none` | MDBList has nothing for this number, with `age` | stores "no scores" with that age |
| `pending` | asked, not here yet; older scores with their `age` if there are any | shows older ones, asks the server again |
| `unavailable` | cannot be asked now; older scores with their `age` if there are any | shows older ones, asks again after `retry_after` |

An `ok` or `none` entry is at most a day old, apart from the older scores named above. An entry has `ratings` (source, value, score, and
"certified" for Rotten Tomatoes), `certification` (the age rating, or null when MDBList has none) and nothing else of MDBList's answer.
At the top: `upstream`: `ok`, `limit`, `unreachable` or `key_refused`, and `retry_after` in seconds.

**Form.** `{"titles": [{"title": "imdb:movie:tt0111161", "state": "ok", "age": 120, "ratings": [{"source": "tomatoes", "value": 89, "score": 89,
"certified": true}], "certification": "R"}, {"title": "tmdb:show:1429", "state": "pending"}], "upstream": "ok", "retry_after": 0}`: one entry per
title asked, in the same order, with MDBList's own source names; value or score can be null. `age`, `ratings` and `certification` are missing
where there is nothing older to show. When only the reserve for opened titles is left, `upstream` stays `ok`, other missing titles are `unavailable` and
`retry_after` runs until the reset: the app holds back posters for that time, never an opened title. An opened title that cannot be asked anew
is `ok` with its true age. A question outside this agreement gets 422; the app treats that as 5xx.

**Age.** Each device turns `age` into its own time. An answer, from wherever, replaces a stored one only if it is newer, and never makes it
younger than it is. `pending` and `unavailable` are never stored as "no scores" or as "no age rating".

**Server.** Keeps every answer a day. Groups what is missing by kind, one MDBList question per kind; a title is never in two open questions, also
when batches overlap ([A, B] and [B, C] ask C once more, not B). Waits 2 seconds, then answers `pending` for the rest and finishes
the question. `opened: true` (one title) asks anew if the answer is older than an hour. Of the day's requests the last 20% are kept for opened
titles; other missing titles are then `unavailable`. After a 429 or a refused key it asks nothing until the reset, or an hour, and goes on
answering from storage; it recovers by itself.

**App.** Order for each question: stored scores, the server, MDBList directly.

| What happens | Next |
|---|---|
| Entry `pending` | the same titles again after 3, 10 and 30 seconds, only while they are on the screen; then at the next view. Never MDBList directly |
| `upstream` is `limit` | wait for `retry_after`, but at most 10 minutes, as the server still gives what it has stored; titles without an answer, opened ones included, never directly, as it is the same account |
| `upstream` is `key_refused` or `unreachable` | wait for `retry_after`; opened titles may go directly under L5a |
| No connection, 404 or 5xx | directly under L5a; the server again after 5 minutes, and at once after an address change |
| No answer within 5 seconds | not known whether it was accepted: once more at the server after 5 seconds, then as "no connection" |
| 401 or 403 | the settings say that the key is wrong; directly under L5a until address or key change |

**One owner per title.** A session is one profile with one server and credential. In it a title is in one state, and in one question at a
time. What may be sent is decided when it is sent, not when it was wanted. What is on the screen while there is no account or server
asks as soon as there is one, as after any other change of session.

| Event | Not wanted | Wanted, not sent yet | In a question (of posters, filter bar, hero or page) | Accepted (`pending`), repeat to come |
|---|---|---|---|---|
| Poster, hero or filter bar shows it | wanted, unless its answer is less than a day old; sent after 300 ms | stays, with the stronger reason (page, then hero and filter bar, then poster) | joins; asked again only if a poster was refused and this is not one | joins the repeats |
| Page opened | asked at once as opened, unless its answer is less than an hour old or a page got its final answer within the last hour | asked at once as opened | joins; afterwards asked as opened only if it has no answer new enough for a page | asked at once as opened, only at the server |
| Last view gone, page left, filter bar left | - | dropped | goes on, as it was sent; no second attempt and no MDBList question if none of its titles is shown | dropped when the repeat is due, unless it is shown again before |
| `ok`, `none` | - | an answer under its other number ends the wish | answered; for an opened title this is "opened recently", also with a repeat | - |
| `pending` | - | - | repeat after 3, 10, 30 seconds, only at the server whatever it answers then; after the last one not wanted until a new view, or a page that joined | - |
| `unavailable` | - | - | MDBList directly if the server's state (below) allows it for this question and the title was never accepted; else not wanted until the next view | - |
| No connection, 404, 5xx, wrong key, second timeout | - | - | as `unavailable`, by the state of the server at that moment | - |
| First timeout | - | - | 5 seconds later once more at the server, if nothing below forbids it by then | - |
| Limit or failure learned by another question | - | not sent to the server while it is held | nothing goes to MDBList under a limit, not even a question's second part | the repeat ends without a question |
| Profile, server, key or account changed | - | dropped | ended, a late answer is dropped | dropped |

"Answered" is "Not wanted" with a stored answer. A server is **held** for as long as the table above says, each address and key for itself. Of two
holds the stricter one stays (limit, then `key_refused` or `unreachable`, then a failure), and of equal ones the longer. The time in which only
the reserve is left counts beside them, for posters only. A check in the settings belongs to its profile and saved pair: it ends with
them or the page, and lifts only a hold that was there when it began, a limit only when MDBList answers again. What it learns itself counts as from any
other question, apart from a single timeout. Saving a pair ends the failures of that pair, not a wait the server named, and nothing of another
pair. A filter bar counts only for the titles it needs at this moment: none when its sort or filter is cleared. A list that needs others now
ends its older request without a word, does not wait for it, and does not ask again about titles it needed all along.
Each list waits and fails for itself, title by title. Titles that failed wait for the Retry of that list, also when it needed others in
between; titles it has not asked about yet are asked. So a genre that shares some failed titles with the one before asks about its other
titles only, and shows Retry when those are done.

**Removing the account.** Scores, daily limits and the numbers of server titles are each cleared by their owner, in one step with what it has in
memory. A question or write from before that stores nothing afterwards.

**Who may ask.** One decision for every place that shows scores (posters, filter bar and its Retry, hero, hover preview, title page, continue
watching, TV's prefetch, the recommendations after playing):

| MDBList switch | Server set | MDBList key or account | Asked |
|---|---|---|---|
| off | any | any | nobody |
| on | yes | yes | server, then directly |
| on | yes | no | server only; "MDBList active" in L3 and L3a includes this |
| on | no | yes | directly (L5a) |
| on | no | no | nobody; the settings say what is missing |

Only opening a title's page sends `opened`; preview, hero, prefetch and Back do not.

**Address and key.** One pair per profile, stored on the device in its own place: not in the synchronised settings and not in the
synchronised provider keys, where MDBList's key is. Only https, redirects are not followed. There is no key without an address: its
field can be used only while a usable address stands in the form, and any change of that address clears it, stored or typed. Another spelling of the
same address does not. A change of profile, address or key ends open questions, and late answers are dropped. The server's key goes only to that
address, MDBList's only to MDBList. No address, key or title in logs or error texts, in the apps and on the server.

**Server operation.** A module of its own that is off without its MDBList key file (then 404); a fault in it does not touch the manga part.
Its storage is bounded, survives restarts and is separate from the manga data. `/health` names the state of `upstream` without turning red.

## Where it applies

| Place | |
|---|---|
| Home rows, lists and grids ("see all"), collections and folders, search, library, person pages, similar titles | yes, portrait posters |
| Continue watching and its menu, where they show portrait posters | yes, as RPDB today |
| Downloads: rows and their menu (48 dp wide) | no room for a label: the plain poster, never a rating service's with our own labels or Off |
| Days of the calendar | no: they are for choosing a date, not titles |
| Wide cards | no: RPDB has none there either; they show a title logo in that corner |
| Hover preview | the scores already in the store, up to five in the order of the MDBList settings, instead of the catalog's IMDb number; it asks nothing |
| Title page | already shows the scores from MDBList |
| Desktop, phone and tablet, TV | yes, each with the same rules; TV also where it uses custom poster addresses |
| TV: rows and recommendations on Android TV's own home screen | drawn by the system, which only takes a picture's address: they keep what they show today |
| Titles from own media servers | yes when they have an IMDb or TMDB number, also in the library and in continue watching: a saved title keeps its numbers in its entry; those of played and opened titles stay on this device by the server's id, apart from the progress, and are not synchronised |
| Settings, their search, and their synchronisation between devices of one platform | yes; platforms do not share these settings, before or after |

## Plan

| Stage | Covers | Verification |
|---|---|---|
| 1. Desktop: scores store | L4a, L5, L5a, L6, L8: one store for posters and filter bar, in features/mdblist | unit tests with a fake client and clock: joining, a day's memory, restart, account change, late older answer; three independent stores on one fake quota of 1,000, each scrolling 1,000 titles, films and series mixed, IMDb and TMDB numbers: about 400 stay for the rest; a question for 200 titles against the real service costs one request; headers missing; key and account |
| 2. Desktop: labels and settings | L1 to L4, L7, L9 | drawn pictures of the poster card at 96, 130, 180 and 260 dp, light and dark poster, one to three scores, large text; two lists with one title and different numbers, then title page and back; every row of the L3a table, "off" stored against never used, each also after a restore from an older app, without the key, and when MDBList is connected later; downloads row and menu with a rating service's address; a full test run |
| 3. Scores server and Desktop's use of it | L5b | Server, with a fake MDBList that counts: overlapping batches of two devices; a batch with all four states; slow, 429, refused key for a week, then recovery; the 20% limit; restart; bounded storage; the fields given out. Desktop, with a fake server and fake MDBList: every row of the three tables with the calls counted at both; a slow `pending` answer causes no direct question; an older server answer after a newer direct one; `pending` age rating in a children's profile; profile and address change in the middle; settings and key synchronisation there and back without the pair; made-up keys never at the wrong address or in logs. Then ten real titles compared with MDBList |
| 4. Phone and TV | all, L5b's three tables in each app; TV also with `tvdb` and `mal` numbers, with Desktop's code | the same tests in each app, pictures at each app's poster sizes |
| 5. Release of each app | all | audit, build, checks of the published files |

Interface between 1 and 2: the store gives `StateFlow<Map<title reference, scores in percent by site, age rating, time>>` and
takes `show(visible, loadedAround)` for as long as posters are on the screen; the reference is typed (IMDb, or TMDB with film or series), never the number used to open the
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
7. A server answer that takes just longer than the app waits.
