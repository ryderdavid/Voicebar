# Making a VoiceBar extension

An extension adds suggestions to the keyboard's strip. It's a zip holding one file, `plugin.json`, and optionally a `README.md` that's shown on its page in Settings. There is no code: an extension can only describe what to suggest, so a zip can't run anything on your phone.

To install one: Settings › Extensions › **Add extension (.zip)**. It arrives switched off; switch it on on its page.

## The smallest extension

```json
{
  "format": 1,
  "id": "work-email",
  "name": "Work email",
  "suggestions": [
    { "fields": ["email"], "text": "me@work.example" }
  ]
}
```

Zip it from Terminal:

```bash
cd work-email && zip -r ../work-email.zip plugin.json README.md
```

Or put `plugin.json` in a folder and use Finder's *Compress*: a zip holding one folder works too.

## plugin.json

| Field | Required | What it is |
|---|---|---|
| `format` | yes | Always `1`. |
| `id` | yes | 2–64 lowercase letters, digits, `.` or `-`. Installing a zip with the same id updates the extension and keeps its settings and remembered answers. |
| `name` | yes | Shown in Settings. |
| `version` | no | Shown in Settings. |
| `description` | no | One or two sentences, shown in the list and on its page. |
| `settings` | no | Text values you fill in on its page: `[{ "key": "domain", "label": "Your email domain", "hint": "example.com", "default": "" }]`. Keys are lowercase letters, digits and `_`. Add `"optional": true` to a setting whose suggestions can just stay hidden while it's empty (it isn't asked for on setup), and `"from"` to let **Import from my contact card** fill it from the phone's own card: one of `name`, `given_name`, `family_name`, `email`, `phone`, `street`, `city`, `region`, `postal_code`, `country`. |
| `lookups` | no | Values worked out once per app (below). |
| `suggestions` | yes | What to suggest: `[{ "fields": [...], "text": "template", "copy": false }]`. With `"copy": true`, tapping it also puts it on the clipboard. |

### Fields

`fields` says which boxes a suggestion is for:

- `email`: the app marked the box as an email address, or its hint or name mentions email.
- `username`: its hint or name mentions user, login, sign in or account.
- `name`, `given_name`, `family_name`: the box is marked as a person's name, or its hint or name says name, first name or last name (not user name, company or card holder).
- `phone`: a phone number box, or its hint or name says phone, mobile or tel.
- `street`, `city`, `region`, `postal_code`, `country`: an address box, or its hint or name says street or address, city, state or province, zip or postal code, country.
- `text`: any other plain text box.
- `any`: every box above.

Password boxes never get suggestions. In browsers, only suggestions made from settings alone show: the keyboard only knows it's in a browser, not which site, so anything using `{app.…}` or a lookup is left out.

A suggestion shows while what's typed before the cursor is the start of it (or the box is empty) and nothing follows the cursor. Alone, it takes the whole strip. Only a tap puts it in; Space never does.

### Templates

`text`, a lookup's `ask` and its `fallback` are templates: text with names in braces.

| Name | Value |
|---|---|
| `{app.id}` | The app's ID, like `com.dd.doordash`. |
| `{app.name}` | The app's name, like `DoorDash`. |
| `{app.links}` | The websites the app has proved to Android it owns, like `doordash.com, doordash.sng.link`. Often empty. |
| `{app.guess}` | The app ID's first two parts reversed: `com.dd.doordash` → `dd.com`. |
| `{setting.KEY}` | One of the extension's settings. |
| `{lookup.NAME}` | One of its lookups (only in suggestion `text`). |

Add filters after a bar: `{lookup.company|reverse}` turns `doordash.com` into `com.doordash`; `|lower` lowercases. They chain: `{app.name|lower|reverse}`.

If any name in a suggestion or fallback has no value (an empty setting, say), it isn't used: that's how an extension waits until it's set up. In a lookup's `ask`, an empty name becomes `none` and the question still goes out.

### Lookups

A lookup is a value per app, such as the company's domain:

```json
"lookups": {
  "company": {
    "ask": "Android app ID: {app.id}\nApp name: {app.name}\nWhat is the company's main website domain? Reply with the domain only.",
    "model": "luna",
    "expect": "domain",
    "fallback": "{app.guess}"
  }
}
```

- `ask`: a question for a fast model, sent once per app with your own key. `model` is `luna` (GPT-6 Luna, the default), `haiku` (Claude Haiku) or `cleanup` (whichever cleanup uses); if only the other key is saved, that one is used. The question is the only thing sent, and the extension's page shows it.
- `expect`: `domain` keeps only a bare domain (`https://www.doordash.com/` → `doordash.com`) and ignores anything else; `text` keeps the first line.
- `fallback`: used with no key, no connection, or an answer that fails `expect`.

While the question is out (three seconds at most) the suggestion waits, so it doesn't change under your thumb. The first time a suggestion goes into a box, the lookup values it used are kept for that app for good. Kept values can be changed or forgotten on the extension's page.

## Checking your extension

If a zip can't be installed, Settings lists every problem: a missing field, a bad id, a template naming a setting or lookup that doesn't exist. The built-in extensions are complete examples: Reverse-domain email (`app/src/main/assets/extensions/reverse-domain-email/plugin.json`) uses a lookup; Contact details (`app/src/main/assets/extensions/contact-details/plugin.json`) uses optional settings filled from the contact card.
