# Metadata Providers — Shared Matching, HTTP and Refresh

**Date:** 2026-12-03
**Status:** Implemented (branch `local/metadata-quality`)

## Intent

The Russian providers (LitRes, Fantasy Worlds, Litnet, Labirint, FB2.top) were
written one by one, each with its own relevance filter, retry loop, cookie jar
and pause. The application log showed wrong books applied by refresh, slow
refreshes and silent empty results. This document describes what they now share.
How each site is read stays in the provider documents. Measurements and the
step-by-step history are in
`docs/superpowers/reports/2026-12-02-provider-search-verification.md`.

## Match score (`service/metadata/match/BookMatchScorer`)

One score from 0 to 1 says how likely a catalogue entry is the library book that
was searched for.

- **Title** is 1.0 when the titles name the same book by the rules of
  `MetadataSearchUtils.titleMatches`. Those rules ignore self-published markers,
  a leading series position, a volume number before the series separator and a
  series prefix; parts joined by "или" may come in either order. Otherwise the
  title score is the harmonic mean of the searched words found in the candidate
  and the candidate words that were searched for, so extra words cost as much
  as missing ones. Words are compared tolerating Russian inflection. 1–2-letter
  words are ignored; numbers are not. Bracketed additions ("(Russian Edition)",
  "[СИ]") are removed first.
- **Author:** the surname is the key, and a matching first name alone is not a
  match. "Фамилия Имя Отчество" order is recognised by the patronymic. Names
  are compared across scripts through `Transliteration.latinKey`, so
  "Zavojchinskaja M.V." matches «Милена Завойчинская».
- **Total** is 0.6 · title + 0.4 · author.
  - A known author that does not match caps the total at 0.40.
  - With no author, only the same title is accepted; a partial title is capped
    at 0.50.
  - Compilations and derivatives ("сборник", "трилогия", "Книги 1–3",
    "Том 9.", comics, summaries, omnibus) are halved unless the searched title
    is one itself.
- **Series entry:** "Песнь златовласой сирены 2" matches the book whose series
  is "Песнь златовласой сирены" at position 2.
- **Threshold `ACCEPT_THRESHOLD = 0.65`**, a code constant (user decision).
  It was checked on 220 labelled candidates and 343 Goodreads ISBN results:
  - another author scores at most 0.40;
  - another book by the same author that shares one word scores 0.60;
  - every correct book scores at least 0.67.

## Ranking inside the providers (`MatchRanking`)

- `rankPreview(cards, title, author, authorsReliable)` judges search cards
  before their detail pages are loaded, so only plausible books cost a detail
  request. A card is judged as if its author matched in two cases:
  - its authors are unreliable — Litnet cards show the uploader;
  - it shows no authors at all.
- `rank(results, title, author)` is applied to the loaded books:
  - it keeps those at or above the threshold, best first, ties in the site's
    order;
  - once an exact title (title 1.0, not a compilation) is among them, partial
    titles are dropped ("Мастер и Маргарита. Окончание");
  - with only an author, it keeps that author's books in the site's order.
- `isBestPossible` lets a refresh stop loading detail pages at the first result
  scoring 1.0, since nothing found later can rank above it.

## Refresh path

- **Guard (`RefreshMatchGuard`).** The top result of every provider (Amazon,
  Google, Goodreads and the others too) is checked before refresh, bookdrop or
  reviews apply it without review. It is accepted in four cases:
  - the book has no title to compare;
  - the ISBN is the same;
  - a stored provider ID is the same;
  - it scores at least 0.65.

  Otherwise it is dropped with the INFO line
  `Rejected <provider> candidate "<title>" by <authors> for "<title>" by <authors> (<score>)`.
- **Stored ID (`StoredIdLookup`).** If the book already has the provider's ID,
  `fetchTopMetadata` loads that detail page directly. If the load fails, it
  logs a WARN and falls back to search. On the live check this made one request
  per book instead of 2–7. Goodreads worked this way before.
- **Top only.** `fetchTopMetadata` uses the same search but stops loading detail
  pages at the first result scoring 1.0. Manual search is unchanged.
- **Network outside the transaction.** `MetadataRefreshService.refreshMetadata`
  handles each book in three parts:
  1. A short read transaction loads the book, its options and providers.
  2. Provider requests run with no transaction.
  3. A short write transaction builds the metadata and applies it or saves a
     proposal.

  Before, a database connection was held for the whole network time — tens of
  seconds per book with Fantasy Worlds.
- **Priority.** `RefreshMetadataTask` runs inside
  `ScrapingHttpClient.runInBackground`. Its requests let waiting manual-search
  requests to the same host go first. This is covered by a unit test only.

## HTTP (`service/metadata/http/ScrapingHttpClient`, `HostPolicy`)

Every provider builds a `HostPolicy`; the client applies it.

- **One request at a time per host**, with a pause measured from the end of
  one response to the next request. Different hosts never wait for each other.
- **Retries:** up to 3 attempts.
  - `Retry-After` is honoured in seconds or as an HTTP date, capped at 30 s;
    without it the wait is 1 s per attempt.
  - The pause after a retry, or after a site's own "too many requests" page,
    holds back every request to that host.
- **Cookies:** the per-host jar honours `Max-Age`/`Expires`; a cookie with
  neither lives 30 minutes. Values that cannot be sent as a header are dropped.
- **Session challenge** (FB2.top): cookies set by a 503 page's script are
  applied, and the request is repeated at once. The same challenge again drops
  the host's cookies.
- **Check pages:** a 2xx body that is not the page yet is retried — the
  Cloudflare check on Litnet, and LitRes' error status inside a 200 JSON. If it
  is still there after the last attempt, the result is an ERROR and no page.
- **Unreachable host:** after 2 connection failures in a row, the host gets no
  requests for 10 minutes, with one WARN. A connect timeout or a refusal counts
  as a failure; a slow response does not.
- **Summary:** every 10 minutes, one INFO line per host with requests, retries,
  the number of 429 and 403 responses, and the average time.

| Provider | Pause | Timeout | Retried statuses | Cookies | Other |
|---|---|---|---|---|---|
| LitRes | — | 15 s | 403, 429, 5xx | no | in-body API status retried |
| Litnet | 1 s | 15 s | 403, 429, 5xx | yes | Cloudflare page retried |
| FB2.top | 1 s | 20 s | 403, 429, 5xx | yes | session challenge; own client, 5 s connect timeout |
| Fantasy Worlds | 10 s (robots.txt `Crawl-delay`) | 15 s | 403, 429, 5xx | no | |
| Labirint | 1 s | 20 s | 403, 429, 5xx | yes | |
| Goodreads site | 1 s | 15 s | 429, 5xx | no | |
| Goodreads GraphQL | 0.5–1.5 s | 15 s | 429, 5xx | no | 401/403 logged as a refused API key |

## Cache (`ProviderResponseCache`)

- One Caffeine cache is shared by all providers:
  - search pages are kept 24 h;
  - book pages and Goodreads GraphQL answers are kept 7 days;
  - for the Goodreads ISBN redirect, only the target address is kept.
- Pages are stored gzip-compressed, up to 50 MB in all (user decision). A
  Labirint page is 0.4–0.8 MB of text, about 1.5 MB in memory as a Cyrillic
  string. Without compression, 50 MB held a few dozen pages.
- Not cached:
  - errors;
  - the FB2.top "Слишком много запросов" page;
  - GraphQL answers with `errors`.
- Turned off with `METADATA_CACHE_ENABLED=false` (`app.metadata-cache.enabled`).
- Running the 40-book set twice through one cache, the second pass made 0
  requests and gave the same results. How much memory the cache really takes
  was not measured.
- Parsers built outside Spring (tests, the live evaluation) use
  `ProviderResponseCache.disabled()` unless one is passed in.

## Logs and layout warnings

- `Fetching <provider> metadata for "<title>" by <author>`, then one line per
  request:
  - `<provider>: N results for "…" by …; first "<title>" by [<authors>] (score 1.00)`;
  - or `<provider>: nothing found for …`.

  Per-query counts are DEBUG.
- **WARN `layout changed?` / `API changed?`** with the URL when a page arrives
  but has nothing to parse. An empty search is not reported. What an empty
  search looks like was checked on each site on 2026-12-03:

  | Site | Empty search looks like |
  |---|---|
  | FB2.top | the text «ничего не найдено» |
  | Litnet | an empty `items-books-…` list in `ng-state` |
  | Labirint | `data-goods_count="0"`; the site finds something for almost any query |
  | LitRes | an empty `payload.data` array |
  | Fantasy Worlds | an empty `books` array |

  A detail page without a title is reported for all five.

## Goodreads (upstream provider, changes kept small)

- **ID from the ISBN redirect.** It is read from URLs both with and without a
  slug. Before, the last digit of the ID was cut off when there was no slug,
  which landed on unrelated books.
- **ISBN results:**
  - ISBNs with a wrong check digit are ignored;
  - an ISBN result is accepted only if it looks like the requested book
    (`GoodreadsCandidateSelector.acceptIsbnResult`);
  - transliterated stub editions are taken as they are (user decision).
- **Title search:**
  - it tries title forms, then title + surname;
  - candidates are picked by score, then by the same script, then by number of
    ratings, one per work;
  - only the picked ones are loaded through GraphQL.
- **Details:**
  - dates are in UTC;
  - series position "1-3" becomes 1;
  - up to 5 genres, without generic shelves such as "Fiction".

## Verification

- `MetadataEvalLiveTest` (enabled with `METADATA_EVAL=true`) runs 40 labelled
  library books (Fantasy Worlds: 25) against the live sites. It records a
  verdict, the first three results and the number of requests for each book.
- Options:
  - `EVAL_PROVIDERS` chooses the providers;
  - `EVAL_TOP=search|stored` calls `fetchTopMetadata` the way refresh does;
  - `EVAL_CACHE=true` runs the set twice through one cache.
- Per-provider live smoke tests are enabled with variables such as
  `FB2_TOP_LIVE_TEST=true`.

## Known limitations

- There is no scheduled live check. It was decided on 2026-12-03 to skip it:
  a broken site shows up as empty searches and `layout changed?` warnings.
- Matching cannot fix the sites' own data:
  - FB2.top lists another author for one labelled book;
  - FB2.top and Labirint have no series number for "Песнь златовласой сирены 2".
- Fantasy Worlds genre names are unknown (see its document).
- Results are not streamed to the UI one by one. A partial title shown early
  could not be removed later when the exact title arrives (user decision).
