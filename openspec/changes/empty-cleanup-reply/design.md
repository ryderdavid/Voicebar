## Decisions
- One shared function, used by every provider: they share the instructions that let a model drop repeats and stray words.
- Only a reply that is `<text></text>` (leftover tags aside) counts. No reply, an error or commentary is handled as before.
- The leftover tags of an empty reply are ignored: a model that dropped everything isn't trusted to delete from the field.
- Eight words: recognizers punctuate a phrase that short well enough. Losing the cleanup of a longer one would show.
- The instructions stay as they are; rewording them would touch every cleanup to fix about 1% of them.
