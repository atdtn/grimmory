# Russian Providers — Author and ISBN Search Fallbacks

**Date:** 2026-11-12
**Status:** Implemented
**Updated:** 2026-12-03. Name variants now only build queries; whether a result
is the book is decided by the shared match score, see
`2026-12-03-metadata-providers-shared-design.md`.

## Problem

Users often have an author with a patronymic ("Галина Васильевна Герасимова")
while catalogue records contain only first name and surname ("Галина
Герасимова"). Fantasy Worlds returned zero for the full name because its search
treats every word as required. The same class of issue applies to LitRes and
Litnet author searches.

Books also carry ISBN in different forms. Fantasy Worlds stores
`978-5-9922-3373-5`, while a user or another metadata source may provide
`9785992233735`. Filters must compare normalized ISBNs, not raw strings.

## Decisions

- Added `MetadataSearchUtils` with:
  - `authorVariants` (changed 2026-12-03). The variants are:
    - the full name;
    - first name + surname (drops the patronymic);
    - for "Фамилия Имя Отчество" order, recognised by the patronymic, also
      "Фамилия Имя";
    - the surname.

    The first name alone is no longer a variant: it returned large result
    lists of other authors' books.
  - `isbnVariants`: raw and digits-only form (with `X` normalized).
  - `titleSearchVariants` (added later). It gives the cleaned title, the title
    without a volume number before the series separator, and the part after a
    series prefix when it is meaningful on its own.
- **Fantasy Worlds** tries a cascade of queries until something matches:
  1. the cleaned title + author;
  2. each title form alone;
  3. author variants (only without a title);
  4. ISBN variants.

  Results whose normalized ISBN matches come first. The rest are ranked by the
  shared match score; the old filters by title and by author variants were
  removed on 2026-12-03.
- **LitRes** tries ISBN variants, then the cleaned title + author, then each
  title form. Author variants are tried only when there is no title.
- **Litnet** searches each title form when a title is present (its search does
  not tolerate combined terms). For author-only searches it tries author
  variants. Ranking uses the shared match score.
- ISBN-only searches against Fantasy Worlds still cannot succeed: the site's
  search index contains titles/authors/tags, not ISBNs. The provider therefore
  uses ISBN as a normalized filter whenever a title or author is supplied. This
  limitation is source-level, not a parser bug.
