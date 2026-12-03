# Litnet Metadata Provider — Design

**Date:** 2026-11-12
**Status:** Implemented
**Updated:** 2026-12-03. Matching, HTTP, cache and refresh are shared with the
other providers; see `2026-12-03-metadata-providers-shared-design.md`.

## Intent

Add `litnet.com` as an opt-in Russian metadata provider following the LitRes
and Fantasy Worlds architecture.

## Source Contract

- Search: `GET https://litnet.com/ru/search?q={query}` (20 books per page).
- Details: `GET https://litnet.com/ru/book/x-b{id}` (the slug is not validated;
  `x` avoids the redirect a bare `-b{id}` URL produces).
- Both pages are Angular SSR; metadata lives in
  `<script id="ng-state" type="application/json">`.
- The detail page also has a JSON-LD `Book` block with `aggregateRating`,
  `description`, `datePublished`, `genre` and `image`.
- Cloudflare fronts the site. Requests use browser headers, a cookie jar, a
  one-second politeness interval, and retries on 403/429/5xx and on the
  Cloudflare check page, all through the shared `ScrapingHttpClient`. The check
  page is recognised by "Just a moment...", `cf-chl` and `cf_chl_opt`.

## Decisions

- **Search reads `items-books-*` from `ng-state`.** The site has no public JSON API.
- **Search by title, not "title author".** Litnet treats every word as a
  required term, so a combined query such as "Дюна Фрэнк Герберт" returns zero
  even though "Дюна" returns results. The provider therefore queries the title
  (or the author when there is no title) and uses the author only to rank the
  hydrated results. Each title form from
  `MetadataSearchUtils.titleSearchVariants` is tried in turn, so "Чужие крылья
  [СИ]" is found as "Чужие крылья".
- **The top search results are hydrated from the detail page.** Search exposes
  the uploader as `author` and omits the average rating, publisher and cycle.
  The process (updated 2026-12-03):
  1. Cards are scored by title only (`MatchRanking.rankPreview` with unreliable
     authors).
  2. The best three that can be the book are loaded from the detail page. A
     refresh stops at the first one that scores 1.0.
  3. The loaded books are ranked by title and real author.

  If a detail fetch fails, the card is kept with the uploader as author. When
  an author was searched for, such a card falls below the threshold and is
  dropped. Without an author it can remain.
- **Details read the book node from `ng-state` and use JSON-LD as fallback**
  (and for the average rating, which search results do not expose). Both the
  transfer-cache snake_case node and the page/card camelCase node are accepted.
- **No ISBN.** Litnet has no ISBN data, so an ISBN-only query returns an empty
  result and logs that the source cannot search by ISBN. If a title/author is
  also present, the query proceeds normally and the ISBN field stays empty.
- **Search rating semantics.** The search-state `rating` is a count, not an
  average; it is mapped to `litnetReviewCount`. The average rating is available
  only from the detail JSON-LD and fills `litnetRating` there.
- **Authors.** Search results usually expose the uploader/publisher as
  `author`; the detail page has the real author (and optional co-author), so the
  detail fetch is authoritative.
- **Cover.** `image_original` is used when present; otherwise the search
  `image` URL is rewritten from `/covers/220/` to `/covers/0/`.
- **Genres/tags.** `genres[].name` and `tags[].name` (whitespace trimmed).
- **Series/cycle.** `cycle` is often `null`; when present, its `name` is stored
  as `seriesName` and `priority_cycle` as `seriesNumber`.
- **Persistence.** `litnetId`, `litnetRating`, `litnetReviewCount` are stored in
  `book_metadata` (migration `V153`), sidecar, refresh options, browse filters,
  sorting, rules and the v2 API. They are not embedded into file metadata.
- **Provider path variables.** A `Converter<String, MetadataProvider>` accepts
  both the Java enum name (`LITNET`) and the JSON/frontend name (`Litnet`),
  so the detail endpoint works with the provider id advertised by the API.
- **Opt-in.** Disabled by default.

## Non-goals and known limitations

- No Cloudflare bypass/proxy. If Cloudflare still shows its check page after
  three attempts, the request ends with an ERROR "kept answering with a check
  page" and the provider returns empty results. A search page without `ng-state`
  or without the `items-books-…` list is logged as `layout changed?`. An empty
  search has that list, empty.
- No ISBN support (source limitation).
- Search results do not include a series name or average rating; those require
  the detail page.
- The detail fetch adds at least one second of politeness delay per request.
