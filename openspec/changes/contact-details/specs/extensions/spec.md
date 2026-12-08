# Spec Delta

## ADDED Requirements

### Requirement: Contact details extension

The app SHALL include a built-in Contact details extension, off by default, that keeps only the owner's basic contact details (full, first and last name, email, phone, street, city, region, postal code, country) as optional settings, and offers each set detail in boxes of its kind. Empty details SHALL never be offered. It SHALL send nothing anywhere.

#### Scenario: A checkout form

- **WHEN** the extension is on with name, email and phone filled in, and Ryder focuses a box hinted "Full name"
- **THEN** the strip offers his full name, and a tap puts it in; a "City" box offers nothing because city is empty

### Requirement: Contact field kinds

Suggestions SHALL be able to target `name`, `given_name`, `family_name`, `phone`, `street`, `city`, `region`, `postal_code` and `country` boxes, detected from the input type and the hint and field name, without changing how `email`, `username` and `text` boxes are detected. A user name, company or card-holder box SHALL NOT count as a person's name; an email address box SHALL NOT count as a street address.

#### Scenario: Phone box

- **WHEN** an app's box has input class phone
- **THEN** it is a `phone` box

### Requirement: Import from the contact card

An extension whose settings declare `"from"` SHALL offer Import from my contact card, which, with contacts permission, reads only the basic parts of the owner's own profile card once and fills the matching settings. Without permission nothing is read.

#### Scenario: Importing

- **WHEN** Ryder taps Import and allows contacts access
- **THEN** the settings his card has are filled in and a message says how many

## MODIFIED Requirements

### Requirement: Browsers

In browsers, suggestions whose text uses only settings SHALL be offered; suggestions using `{app.*}` or a lookup SHALL NOT.
