# Labirint Metadata Provider — Design

**Date:** 2026-11-13
**Status:** Implemented
**Updated:** 2026-12-03. Matching, HTTP, cache and refresh are shared with the
other providers; see `2026-12-03-metadata-providers-shared-design.md`.

## Intent

Add `labirint.ru` as an opt-in source of precise bibliographic metadata: ISBN,
publisher, series and page count, alongside title, authors, annotation, year,
cover and rating.

## Source Contract

- Search: `GET https://www.labirint.ru/search/{urlencoded_query}/` — the
  trailing slash is required. Pagination uses `?page=N`.
- Details: `GET https://www.labirint.ru/books/{id}/`.
- Search is HTML (`div.product-card[data-product-id]`), details are Nuxt SSR
  HTML with schema.org microdata, `meta` tags, `id="annotation"` and labelled
  feature blocks.
- Labirint is not behind Cloudflare. It sets `PHPSESSID`, `UserSes` and related
  cookies. Requests use browser headers, a cookie jar, a one-second
  politeness interval and retries on 403/429/5xx through the shared
  `ScrapingHttpClient`.
- The search finds something for almost any query: 295 goods for «щыжюхзвкь»
  on 2026-12-03. A real empty search carries `data-goods_count="0"`.

## Decisions

- **Search cards** are filtered to books by `data-dir="books"`,
  `data-sgenre-name="книга"` or a `/books/` link. Games, calendars and
  stationery are discarded.
- **Top three search results are hydrated from detail pages.** Cards carry
  title, authors, cover, publisher and series, but ISBN, page count, exact year
  and rating exist only on the detail page. Hydration is bounded because detail
  pages are large and requests are paced. Detail values are merged over the
  card so a gap in detail parsing never removes card data. Since 2026-12-03:
  - cards are scored by title and author first (`MatchRanking.rankPreview`),
    and only plausible ones are loaded;
  - the loaded books are ranked again;
  - a refresh stops at the first one that scores 1.0;
  - with an ISBN, up to ten cards are loaded.
- **Search order:**
  1. ISBN variants.
  2. When both a title and an author are known, the author's catalogue
     (`/authors/{id}/`, up to 2 profiles and 5 pages each). It lists every
     edition, while the product search ranks in-stock goods first and often
     misses out-of-print books.
  3. The product search with title and author queries.

  With an ISBN and no edition carrying it, the catalogue accepts only an exact
  title.
- **ISBN is a hard filter.** When an ISBN is supplied, only results whose
  ISBN-10/ISBN-13 matches are returned; fuzzy non-matching cards are never
  applied. ISBN-10 and ISBN-13 are normalized before comparison.
- **Detail parsing avoids hashed Nuxt classes.** It uses:
  - `h1[itemprop=name]` plus the author suffix cleanup. The suffix can list
    several authors ("Страшная сказка о сером волке: Гусейнова, Медведева"); it
    is removed only when every comma-separated part names one of the authors;
  - schema.org `meta[itemprop=isbn|ratingValue|reviewCount]`;
  - `#annotation` (largest text block);
  - text labels ("Автор", "Издательство", "Серия", "Страниц", "ISBN") and
    stable links (`/authors/`, `/pubhouse/`, `/series/`, `/genres/`);
  - `og:image` for the full cover and `link[rel=canonical]` for the URL.
- **ISBN search** uses the required trailing-slash search URL and tries raw and
  digits-only ISBN forms. When a title/author is also present, the ISBN is a
  normalized filter after hydration.
- **Author search** uses the shared patronymic fallbacks
  (`Галина Васильевна Герасимова` → `Галина Герасимова`).
- **Persistence:** `labirintId`, `labirintRating`, `labirintReviewCount` are
  stored in `book_metadata` (migration `V154`), sidecar, refresh options,
  browse filters/sorting, rules, duplicate detection, bookdrop and v2 API.
  They are not embedded into file metadata.
- **Series number (added 2026-12-03).** The page has no number, and "Серия" is
  mostly the publisher's series ("Литрес: Любовный роман", "Колдовские миры").
  "Книга N" / "Том N" in the title is used as the number only when the series
  name stands right before it ("Истинные для повелителей нагов. Книга 2"), so a
  cycle number is never paired with a publisher series (user decision).
- **Language is left unset.** Labirint carries foreign-language editions, so
  hard-coding `ru` would be wrong; the detail page does not expose a reliable
  language field.
- **Lock migration.** `V155` backfills the Russian-provider lock columns for
  books that were fully locked before those providers existed, so upgrading
  does not silently clear the "all fields locked" state.
- **Opt-in:** disabled by default.

## Non-goals and known limitations

- `robots.txt` disallows `/search/`; this provider is opt-in and paced.
- Series number only in the case above; otherwise Labirint exposes the series
  name only.
- Year is the publication year of the edition, not the year the work was
  written.
- Multiple editions of the same work are possible; ISBN is the strongest
  disambiguator when supplied.
