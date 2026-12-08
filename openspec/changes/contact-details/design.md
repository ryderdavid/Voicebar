# Design

- `FieldKind.of` handles `TYPE_CLASS_PHONE` (always `PHONE`) and `TYPE_CLASS_NUMBER` (only `POSTAL_CODE`, from its words) before the text checks. For text boxes not marked email: a person's name (variation or words, excluding user name, nickname, company, card holder and similar) becomes `GIVEN_NAME`, `FAMILY_NAME` or `NAME`; phone words add `PHONE`; one address part is chosen in the order postal code, city, region, country, street (so "City" in a postal-address box isn't the street). `TEXT` still means nothing more specific.
- `Manifest.Setting` gains `optional` and `from` (validated against `ContactCard.FIELDS`); `needed` leaves out optional settings; `fromContactCard` says whether to show Import.
- `ContactCard.read` queries `ContactsContract.Profile` data rows (name, email, phone, postal address only), preferring primary entries; `fromRows` is pure and tested. `Extensions.fillFromCard` writes the matching settings and returns how many.
- `Extensions.blank` (every setting empty) drives the "Tap to set up" cue and the open-on-switch-on, alongside `missing`.
- `Offers` skips a browser only for suggestions naming something other than `setting.*`.
- Manifest permissions: `READ_CONTACTS` (runtime, asked on Import) and `READ_PROFILE`.
