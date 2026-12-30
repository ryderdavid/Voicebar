## Context

The text lived only in `rememberSaveable` in `ReportSheet`. That outlasts a rotation, but Android throws it away when
the activity finishes, and the X, a tap outside and back all finish it. That is the cause.

## Decisions

- **A file, `draft.txt`, in the `reports` folder under `noBackupFilesDir`.** Android leaves that folder out of cloud
  backup and of the transfer to a new phone, and Voicebar's own settings export only reads settings. A preference
  would have been in both. Reports waiting to be sent are already kept there.
- **Written in `onPause`, not with every letter.** Every way of closing the sheet goes through it, as do Home and
  the screen turning off, and it runs before a newly opened sheet reads the file (`onStop` may not). It is one write of
  at most 4000 characters. A crash of the app while the sheet is in front still loses what was typed since then.
- **Kept as typed, not redacted.** What comes back has to be the owner's own text. It is redacted when it is sent, as before.
- **Sent means handed over:** put in the queue for the Mac, or opened in GitHub's form in the browser. Whether the form
  is then posted can't be seen from here, and the browser has the text. If no browser opens, the draft stays.
- **After sending, nothing is written any more.** The sheet still pauses after that, and the keyboard can still
  finish a word in it; without this the sent text would come back.
- **The cursor goes to the end.** Compose puts it at the start of a text it is given, so going on typing would have
  landed in front of the draft. The field therefore keeps its text together with the cursor.
- **An empty or blank text removes the file**, so clearing the field is the way to throw a draft away. No button for it:
  the report doesn't ask for one.

## Risks

- If the draft can't be written (storage full), it is lost as before. That is logged, without the text.

## The test that failed in the check

`SpaceTypingFlowTest.aSlowPreviewCannotOverwriteNewTypingOrTheWordAlreadyAccepted` failed on main with this change. The
change has nothing to do with it: the test failed now and then before too (voicebar-pb84, voicebar-zr9c). Since it holds
up any change, its cause is settled here.

`setUp` changes a setting, which makes the service load the real word model on its worker. It then put the test's model in
from the test's own thread without waiting for that load. On a busy machine the load could finish last and replace the
test's model with none, so the check the test waits for never came. Waiting longer wouldn't have helped: after 40 seconds
the worker was idle. Both typing tests with this setup now put their model in on the worker, behind the load. Nothing in
the app changes: there, only the worker touches the model.
