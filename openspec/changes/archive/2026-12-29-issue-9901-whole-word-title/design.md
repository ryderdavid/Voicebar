## Context

`Reports.browser` built the title with `text.lineSequence().first().take(80)`. That is the cause: it counts characters
and knows nothing about words. Connected phones send only the text; the Mac makes that title, so they aren't affected.

## Decisions

- **The limit stays 80 characters, ellipsis included.** The report is about where the title ends, not how long it is.
- **Cut at the last whitespace that leaves room for the ellipsis.** A word that ends exactly at the limit is kept.
  Whitespace rather than a word-break iterator, which would also stop inside an address or a hyphenated word.
- **Punctuation left at the cut goes** (`. , ; :`), so the title doesn't end in ",…".
- **No whitespace to cut at** (one long address, or a language written without spaces): cut at the limit with the
  ellipsis, but not inside a character such as an emoji. An empty or bare "…" title would be worse.

## Risks

- A short word followed by a very long address gives a short title. The body still has everything.
- `issue-autofix` also adds to `issue-report` and isn't archived yet. This change only adds a requirement with its own
  name, so the two can be archived in either order.
