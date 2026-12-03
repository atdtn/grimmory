# Fantasy Worlds Metadata Provider — Design

**Date:** 2026-11-11
**Status:** Implemented
**Updated:** 2026-12-03. Matching, HTTP, cache and refresh are shared with the
other providers; see `2026-12-03-metadata-providers-shared-design.md`.

## Intent

Add `fantasy-worlds.org` as an opt-in metadata provider for Russian-language
books, following the LitRes provider architecture.

## Source Contract

- Search: `GET https://fantasy-worlds.org/search.json?q={query}`
  returns `{books, authors, keywords}`. The server caps results at 50.
- Details: `GET https://fantasy-worlds.org/lib/id{id}/` returns HTML with
  schema.org Book microdata.
- `robots.txt` requests `Crawl-delay: 10`. The shared HTTP client keeps ten
  seconds between the end of one response and the next request to the host.
- The site does not search by ISBN (`search.json?q=ISBN` returns no books), so
  ISBN is used for filtering when title/author search returns candidates.

## Decisions

- **Search uses JSON only, details are lazy.** The search JSON already has
  title, authors, annotation, year, ISBN, series, rating and cover, so a search
  makes one request. `DetailedMetadataProvider` parses the HTML page on demand;
  this avoids ten-second delays per search result.
- **Rating scale.** The site uses 0–10 (`ratio: "9.6/58"`). Grimmory provider
  ratings are displayed on a 5-point scale, so the value is divided by two
  (`4.8`, review count `58`), matching the LubimyCzytac provider.
- **Series number.** `serNumb` is the actual position in the series (verified
  against the detail page); `series_order` is only a fallback.
- **ISBN.** The JSON may contain several comma-separated ISBNs with leading
  spaces. The first valid 10/13-digit ISBN is normalized.
- **Genres.** The search JSON has only a numeric `genre` id. Until 2026-12-03
  it was stored as a category `genre:<id>`; now no category is written. No
  id → name table could be built:
  - `/lib/genre:1/` returns the same page as `/lib/`;
  - detail pages show no genre names;
  - only id 13 is known, from the link title «Не отображать романтическую
    фантастику».

  Human-readable tags are parsed from the detail page (`a[href^=/lib/tag]`).
- **Covers.** Full-size cover URL:
  `https://fantasy-worlds.org/img/full/{floor(id/100)}/{id}.{book_ext}`.
- **Persistence.** `fantasyWorldsId`, `fantasyWorldsRating`,
  `fantasyWorldsReviewCount` are stored in `book_metadata` (migration `V152`),
  sidecar files, refresh options, browse filters/sorting and the v2 API.
  They are not embedded into EPUB/PDF/CBX files.
- **Matching (updated 2026-12-03).** Results whose ISBN matches come first.
  The rest are ranked by `MatchRanking` (title and author score, threshold
  0.65). Queries are tried in this order, stopping at the first that gives a
  match:
  1. the cleaned title + author;
  2. each title form alone;
  3. author variants (only without a title);
  4. ISBN variants.
- **Opt-in.** The provider is disabled by default.

## Non-goals and known limitations

- No Cloudflare/proxy handling (not needed for this site).
- No automated crawl of the whole catalogue.
- No genre categories until the site exposes a genre lookup.
- The crawl-delay makes every uncached request cost ten seconds. Since
  2026-12-03 refresh no longer holds a database transaction during the
  requests. A book with a stored `fantasyWorldsId` needs one request, and a
  cached page needs none.
