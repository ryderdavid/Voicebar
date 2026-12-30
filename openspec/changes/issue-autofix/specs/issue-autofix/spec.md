## ADDED Requirements

### Requirement: Only the owner's issues start work
Work SHALL start only for an open issue written by the owner with the `autofix` label, as read from GitHub.

#### Scenario: A stranger's issue
- **WHEN** somebody else opens an issue, or a wake-up message names one
- **THEN** no agent starts

#### Scenario: Unsigned message
- **WHEN** a message without a valid, recent signature arrives
- **THEN** it is refused and nothing happens

### Requirement: Work goes on until the fix is right
A fix SHALL be merged only when the unit tests pass on the latest main, its OpenSpec change is valid, its Beads
issue is closed, and a reviewer approved it with no reviewer rejecting it. Otherwise it SHALL go back to the agent,
without a last attempt, also after a restart of the Mac.

#### Scenario: A reviewer rejects
- **WHEN** Astra or Neon rejects the fix
- **THEN** its reasons go to the agent and the fix isn't merged

#### Scenario: The Mac restarts
- **WHEN** the service starts with an unfinished issue
- **THEN** it goes on from the last finished stage

#### Scenario: The owner closes the issue
- **WHEN** an issue is closed while it is worked on
- **THEN** the work stops and nothing is merged

### Requirement: A fix can't change its own guards
A fix that touches the pipeline, the workflows, the signing setup or the agent rules SHALL be sent back.

#### Scenario: A changed workflow
- **WHEN** a fix changes a file under `.github/`
- **THEN** it isn't merged

### Requirement: The agent can't reach what publishes
The agent and the code it writes SHALL run without the release key, credentials or push access, and write only to its worktree and
caches of its own. Only the commit that was tested and reviewed SHALL be merged.

#### Scenario: Something left lying around
- **WHEN** the agent leaves a file in its worktree that isn't committed
- **THEN** it can't get into the release

### Requirement: Merged fixes are released once
A merged fix SHALL be built from a new copy of main, checked for its signature and version, and published as a GitHub release.

#### Scenario: Interrupted release
- **WHEN** the service stops between publishing and notifying
- **THEN** it notifies after the restart and doesn't publish again
