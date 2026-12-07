# Design

## Format

An extension is a zip holding `plugin.json` and, optionally, `README.md`, at its root or inside one folder. Nothing else in the zip is read. There is no code: an extension can only declare suggestions from fixed building blocks, so a zip cannot run anything on the phone.

```json
{
  "format": 1,
  "id": "reverse-domain-email",
  "name": "Reverse-domain email",
  "version": "1.0",
  "description": "Suggests com.company@yourdomain in email and username boxes.",
  "settings": [
    { "key": "domain", "label": "Your email domain", "hint": "example.com" }
  ],
  "lookups": {
    "company": {
      "ask": "Android app ID: {app.id}\nApp name: {app.name}\nWebsites this app has proved it owns: {app.links}\nWhat is the main website domain of the company behind this app? Reply with the domain only, like example.com.",
      "expect": "domain",
      "fallback": "{app.guess}"
    }
  },
  "suggestions": [
    { "fields": ["email", "username"], "text": "{lookup.company|reverse}@{setting.domain}" }
  ]
}
```

- `id`: lowercase letters, digits, `.` and `-`; 2 to 64 characters. Installing a zip with an id already installed replaces it, keeping its settings and remembered answers.
- `settings`: text values the user fills in on the extension's page. `{setting.<key>}` in templates.
- `lookups`: values worked out per app. `ask` is a question for a fast cloud model (`model`: `luna`, `haiku` or `cleanup`, default `luna`; the other is used when only its key is saved). `expect` checks the answer: `domain` or `text`. `fallback` is used when no model can be asked or the answer fails the check.
- `suggestions`: `fields` is any of `email`, `username`, `text`, `any`. `text` is the template. `copy: true` also puts it on the clipboard when tapped in (the next step is often a password manager).

Switching an extension on while a setting its suggestions need is empty opens its page, and its row says what's missing.

## Templates

`{name}` or `{name|filter}`. Names: `app.id`, `app.name`, `app.links` (the registrable domains the app has proved it owns, comma-separated), `app.guess` (the app ID's first two parts reversed: `com.dd.doordash` → `dd.com`), `setting.<key>`, `lookup.<name>`. Filters: `reverse` (dot-separated parts reversed), `lower`. If any name in a suggestion or fallback is empty, it isn't used: an unset setting hides the suggestion. In an `ask`, an empty name becomes `none`.

## Lookups and consistency

The point of an address per company is that it never changes. A lookup's value for an app is kept once it has gone into a field (locked). Before then a model answer replaces the fallback. Each app is asked about once per process when there's no saved answer. While the question is out (at most 3 s), the suggestion waits rather than flicker from fallback to answer. Locked values can be edited or forgotten on the extension's page.

What a lookup sends: only its rendered `ask` text, once per app, to the chosen model with the user's key. The extension's page shows the question template and which service it goes to.

## Fields

Passwords never get suggestions. `email`: the field's input type says email, or its hint or name mentions email. `username`: the hint or name mentions user, login, sign in or account. `text`: other plain text fields. Suggestions show while the field before the cursor is empty or a prefix of the suggestion and there's nothing after the cursor.

Browsers (any app that opens arbitrary web links, and web apps) get no app-based suggestions: their package says nothing about the site (`voicebar-g5t`).

## Strip

An extension suggestion is a strip choice with role `EXTENSION`. It shows even in fields where word suggestions are off (email fields). Alone, it takes the whole strip. Space and a flick on Space never put it in: only a tap does. A tap replaces what was typed with the whole suggestion and locks the lookups it used.
