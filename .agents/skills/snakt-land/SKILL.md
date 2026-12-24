---
name: snakt-land
description: Use before committing or landing a finished SnaKt change, to run the required checks and review the diff for what land reviews here reject.
---

# Preparing a change to land

[Landing](../../../docs/agents-dev.md#landing) says what the gate runs and when a change needs more verification than that.
`review.extra_standards` in `land-gate.yaml` holds this repository's own review rules.

## Run

1. `./gradlew detekt apiCheck`. Fix what detekt reports by splitting the code, and update an intended API change with
   `./gradlew apiDump`.
2. The [handwritten tests](../../../docs/developing.md#tiers-and-local-selection) of each module you changed.
3. `agent-scripts/test.sh` without a pattern, on the commit you will land, rebased on `main`. The gate reuses the passes that this
   run stores.
4. `agent-scripts/test.sh --verify <pattern>` for every feature whose verification can change without a golden changing.

## Review the whole diff

These are the usual reasons for a rejection, the most frequent first.

1. **A sibling path is still wrong.** Compare the diff with
   [the code paths for calls](../../../docs/architecture.md#code-paths-for-calls-and-accesses). Then search for other uses of each
   function you changed and each pattern you fixed.
2. **A statement is false.** Read each sentence you wrote or whose subject you changed in KDoc, `SPECIFICATIONS.md` and `docs/`
   against the code, including its "every", "only" and "never". Search for the names you touched to find the sentences outside
   the diff.
3. **The commit message claims too much.** Check each claim against the diff, such as "no other golden changed". Mention every
   change in behaviour. Name each verification command you ran with its result.
4. **A comment is not a contract.** Keep KDoc that tells callers what a declaration promises. Delete KDoc on private helpers that
   explains the implementation, comments in fixtures, and any history. After inserting a function, check that the KDoc above it
   still belongs to the function below it.
5. **A test proves nothing.** Each new fixture function fails without the change and covers a branch that no other covers. Fixtures
   that report diagnostics use `// DIAGNOSTIC_KINDS`.
6. **An error message lacks its data.** State what was observed, with the values that differ. Leave out guesses at the cause.

After a rejection, look for every other instance of each finding before resubmitting.
