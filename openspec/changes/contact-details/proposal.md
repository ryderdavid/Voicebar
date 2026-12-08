# Contact details extension

## Why

Ryder wants contact boxes (name, email, phone, address) to offer his own details. It should keep only his basic contact card, nothing more. Bead: voicebar-3629.

## What Changes

- A built-in declarative extension, Contact details, with ten optional settings: full name, first name, last name, email, phone, street, city, state or region, postal code, country. No model lookups; nothing is sent anywhere.
- New field kinds: `name`, `given_name`, `family_name`, `phone`, `street`, `city`, `region`, `postal_code`, `country`, detected from the box's input type (person name, postal address, phone; a number box only for a postal code) and its hint and field name.
- Settings can be `"optional"` (not asked for on setup; their suggestions stay hidden while empty) and have `"from"`, a part of the phone's own contact card. An extension with such settings gets **Import from my contact card**, which asks for contacts permission and copies the owner's "Me" card once.
- An extension whose settings are all empty reads "Tap to set up" and opens its page when switched on.
- In browsers, suggestions made only from settings now show; anything using the app or a lookup still doesn't.
