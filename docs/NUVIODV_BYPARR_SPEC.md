# Byparr public-metadata transport — issue #203 (first stage)

The phone/tablet (`cmp-rewrite`), Windows (`Darkaxt/NuvioDesktopDV`, `Dev`) and
TV (`tv`) forks share the same protocol and scope, based on the opt-in relay in
[Darkaxt/komikku](https://github.com/Darkaxt/komikku/blob/byparr/docs/byparr-spec.md).

- Settings > Advanced > Byparr: save an HTTP(S) base URL (optional `/v1`),
  test `/ready`, or remove it. No address is bundled, and the address is not
  part of Nuvio profile synchronization.
- `ByparrClient.get` ordinarily uses the direct response. Only explicitly
  identified Cloudflare challenges on the public metadata allowlist, or
  successful HTML that the source identifies as incomplete, use the relay.
  Generic 403, 401, 429, network errors, and other HTTP failures are not retried.
- `ByparrClient.render` supports explicit public page rendering for future
  metadata adapters. `request.get` uses `/v1`; the response is the rendered
  page, not cookies or a clearance token. The relay has its own HTTP client,
  does not follow service redirects, and receives no authentication headers,
  cookies, API keys, or app traffic. It is not a general HTTP proxy.
- The service request has a 10-second connect timeout, 60-second page budget and
  115-second total budget. Caller cancellation still takes precedence. Service
  errors are reported without the address, unvalidated content, or cookies.
  Responses are size-limited; incorrect final titles and content types fail.
- The existing MyAnimeList anonymous review-page fetch uses the direct-first
  transport on the first page. It retains the existing shared eight-second
  review budget and no-redirect pagination; configuring the relay alone does
  not lengthen this budget. A slower render may therefore be canceled. Ready Trakt and AniList cards are
  published before MAL begins; the page cursor advances only when all sources
  complete. Duplicate cards and results from a superseded title/profile are ignored.

## Follow-up under #203

This change supplies the network integration, not the new review providers.
IMDb public title/review URLs and known Rotten Tomatoes movie/series audience
review URLs are recognized by the scoped transport. The provider adapters must
resolve the exact title, parse real cards, and publish independently (including
on timeout or refusal), rather than blocking the existing Trakt/other results.
TMDB's official paginated reviews API is separate and does not use this relay.
No episode route is invented. New sources and source labels, deduplication,
spoilers, paging, independent updates, and real-device validation are still
tracked by C1–C8. Do not mark the issue complete on a transport-only change.

## Tests

`ByparrClientTest` exercises address validation, disabled and direct paths,
challenge-only fallback, incomplete-page rendering, the exact anonymous relay
payload, readiness, response validation, cancellation and timeout behavior.
Run the normal target test workflow before release. A real relay should be
configured and tested on each target before considering the integration live.


## Komikku parity and deliberate scope differences (#210)

| Komikku requirement | Nuvio implementation |
| --- | --- |
| R1 settings | Device-local Address / Test / Remove; immediate application, validation and distinct ready, unconfigured, timed-out, unreachable and wrong-service feedback. TV keeps focus during tests and moves focus to Address before removing. Windows only reports a successful save/removal after a durable commit. |
| R2 default | No address means the existing direct path, without a relay call. |
| R3 direct/solver/relay | Nuvio has no Komikku manga-source WebView solver; direct metadata GET first, confirmed challenge or explicitly incomplete success only, then the rendered document. No POST, form replay, cookie transfer or generic proxy. |
| R4 host backoff | No WebView solver to back off; no repeated relay attempt. Provider 429 preserves only validated Retry-After seconds and uses the existing per-source cooldown (default 60 seconds). A relay HTTP 429 is a relay failure, not a provider rate limit. |
| R5 interceptors | No manga extension interceptor chain to replay. The existing provider parser consumes the validated response. |
| R6 images | Images, streams, subtitles, downloads and arbitrary addon URLs are excluded. |
| R7 errors | Fixed application diagnostics, never the relay's diagnostic text/address. Empty/blank rendered documents fail rather than becoming successful cached pages. |
| R8 timing | Connect 10 s, readiness 15 s, relay 115 s, source 8 s as before; cancellation wins and ready cards stay visible. |
| R9 privacy | Anonymous public metadata GET only. Device-local configuration, separate relay client, no auth, cookies, account/sync/trackers or playback traffic. |

R10–R14 concern Komikku's separate packaging, sync and release lifecycle; they
are not part of Nuvio's relay transport. IMDb, Rotten Tomatoes and TMDB remain
separate provider work under #203.

### Verification checklist

Run transport and review regression tests for each target; Windows also runs
the persistence failure/reopen/retry test. On a real phone/tablet, Windows and
TV, save/test/remove a real relay, test an unreachable address, timeout and
wrong service, open a title with fewer than five Trakt/AniList cards and a slow
MAL relay, then navigate to another title/profile. On TV use only D-pad/OK/Back:
Test must keep focus and repeated OK must not start another call; Remove must
move focus to Address before the controls become unavailable. Verify both
normal direct metadata and opt-in relay paths with a live relay. Capture
side-by-side settings evidence against Komikku for each platform (initially
disabled, saved address, successful and failed Test, removed address), with
private addresses redacted. These are
acceptance checks, not a claim that devices or a live server have been tested.
