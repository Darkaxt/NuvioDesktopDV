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
  not lengthen this budget. A slower render may therefore be canceled. This
  avoids silently extending the existing comments row delay.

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
