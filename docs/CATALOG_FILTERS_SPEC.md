# Catalog filter bar specification

Authorization: `already_authorized` by the user on 2026-12-22: "yes, lets start by the Desktop
version and move on to the others, being the more sensitive one the Android TV which needs proper
navigation".

## Requirements

- **R1 Filter bar.** The full catalog page (CatalogScreen, every CatalogTarget) shows a bar under its
  title with: genre, from year, to year, age rating, score site, minimum score, hide watched, sort
  and, once something is set, reset. A set filter is visibly highlighted.
- **R2 Genre.** An add-on catalog that declares genre options is filtered by the add-on (request
  parameter). Any other list offers the genres found in its loaded titles; with none, no genre chip.
- **R3 Year.** A series counts by its first year. Bounds are inclusive.
- **R4 Age rating.** Read from the title, then from the text next to its year, then from MDBList.
- **R5 Score.** The score that came with the list always works. With MDBList active, each rating site
  enabled in its settings can be chosen. Every site is compared as a percentage. RPDB is not a source:
  it only delivers finished poster images.
- **R6 Missing data.** While a filter is active, titles without the data it needs are hidden and
  counted in the status line, never shown as matches.
- **R7 Loading.** With a filter on, pages keep loading until the screen is full or the list ends. With
  a sort on, they load regardless of the scroll position. Loading pauses after 500 titles without
  user action; scrolling to the end or the footer button continues it.
- **R8 Status.** A line states matches, titles checked, and whether the whole list was checked.
- **R9 Failures.** A failed page or a failed ratings request is shown with a retry. It is never
  presented as the end of the list or as "no matches".
- **R10 Memory.** The choice is remembered per list and per profile, on the device, without storing
  add-on addresses (they contain credentials).
- **R11 Request economy.** MDBList is asked only for titles that pass every other filter, in batches,
  once per title and app session.
- **R12 Unfiltered behavior** (order, paging, scroll restore, prefetch) stays as it was, except R9.
- **R13 Input.** Mouse, keyboard and controller reach and operate every chip.
- **R14 Out of scope by user decision:** 4K / HDR / Dolby Vision filters. A badge does not guarantee
  that the streams found will match it.

## Stages

| Stage | Outcome | Covers | Evidence |
|---|---|---|---|
| S1 Desktop | Filter bar released in NuvioDV Desktop | R1-R14 | unit tests, audit, release, live look |
| S2 Android | Same code in NuvioMobileDV, touch layout | R1-R14 (touch) | host tests, audit, release |
| S3 Android TV | Own code base (NuvioTV): same behavior with D-pad focus | R1-R12, R14, plus D-pad: enter the bar from the grid's first row, move along it, open and close a picker, return to the same chip, Back never traps, grid focus survives reloads | tests, audit, release |

S2 consumes from S1: CatalogFilters.kt (rules), CatalogFilterRepository, CatalogTitleFacts, the bar and
the strings, all in commonMain. S3 ports the rules and writes its own UI.

## Review focus

- A list with thousands of titles and a filter that matches nothing.
- MDBList off, out of quota, or failing halfway through.
- Going to a title and back with a filter set: same titles, same position.
- An add-on whose genre list changed since the choice was saved.
- Sorting while pages arrive: the view stays at the top until the user scrolls.

## Ledger

S1 COMPLETE: released in Desktop 0.1.44-nuviodv.49, except one open check: the bar in the running app
with a controller, including a narrow window where the chips wrap (R13). S2 COMPLETE: released in NuvioMobileDV
1.1.0-nuviodv.42, not looked at on a device. S3 COMPLETE: released as tv-v1.1.1-nuviodv.3, tested with
real key events on the host, not on the box.

- Ruling: age filter is "up to 7 / 10 / 14 / 16" or "17 and over", because raw labels differ by country.
  Cost if wrong: one enum.
- Ruling: titles lacking data are hidden (R6), otherwise a minimum score would show unrated titles.
- Ruling: choices are not cloud-synced; list identifiers differ between devices' add-on setups.
- Ruling: TMDB collections are filtered in the app like other lists; server-side Discover parameters
  for them already exist in the collection editor.
- S1 source ready 2026-12-22: rules CatalogFilters.kt; persistence CatalogFilterRepository.kt; MDBList
  lookups MdbListTitleFactsRepository.kt; loading rules CatalogFilterState.kt; UI CatalogFilterBar.kt;
  wiring CatalogScreen.kt. 366 catalog, mdblist, settings and library tests passed; 99 core.ui tests
  passed. The loading tests found and fixed two defects: a page loaded too many (stale layout) and a
  filter without matches that stopped loading.
- Not verified yet: the bar in the running app with a controller (R13), live MDBList use from the app.
- Ruling (S2): on phones and tablets the bar is the first grid item and scrolls away, because a fixed
  bar would take too much of the screen. Cost if wrong: moving one composable.
- S1 audit nit N7 (late scores could lift the loading pause) is fixed after .49 and ships with the next
  Desktop release.
- N7 shipped in Desktop .50 and Android .42.
- Ruling (S3): the TV gets its own full list page, opened with "Open full list" in the poster menu and
  from the home See all cards. Its Modern layout has no page for a whole list, and most of the owner's
  collections open as rows. Changing the rows themselves would put the existing navigation at risk.
- Ruling (S3): Back in the grid goes to the filter bar, Back on the bar leaves, like Discover and
  collection folders. Cost if wrong: one BackHandler.
- Open after S3: the owner's look at all three apps, the Desktop bar with a controller (R13), and the
  TV footer staying on screen (9e78e0c29, unreleased).
