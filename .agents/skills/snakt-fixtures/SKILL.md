---
name: snakt-fixtures
description: Use when adding, changing or regenerating a SnaKt test fixture under testData, or to find out what SnaKt reports for a piece of Kotlin.
---

# Working with fixtures

[Developing the plugin](../../../docs/developing.md#tests) owns the test tiers, the directory layout and the directives.
[Regenerating](../../../docs/agents-dev.md#regenerating) owns the golden files.

## See what SnaKt does with some code

Write a throwaway fixture in plain Kotlin, without diagnostic markers, and let the test driver fill in the markers:

```sh
probe=formver.compiler-plugin/testData/diagnostics/language/zz_probe
cat > $probe.kt <<'EOF'
// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

class Slot(var value: Int)

fun write(slot: Slot) {
    slot.value = 1
    verify(slot.value == 2)
}
EOF
agent-scripts/test.sh --update-goldens --record-outcomes zz_probe
cat $probe.kt          # SnaKt's verdict, as markers around the code
cat $probe.viper.txt   # the generated Viper
rm $probe.*
```

Here `verify` gets the marker `<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>`. A function whose only marker is `VIPER_TEXT`
verified.

Put all the variants you want to compare in one file, because the runs of one checkout queue behind each other.

## Write the fixture

1. Extend the existing fixture for the feature when there is one. A new file needs a feature of its own.
2. Reproduce the exact state of the bug. An object is *owned* when its path is `@Unique` and *shared* otherwise, and the two take
   different code paths, so a fixture about an owned object does not test a fix for a shared one.
3. Pair each function that verifies with a sibling that must fail, as
   [Negative tests](../../../docs/developing.md#negative-tests) describes.
4. Give a new form of call or access a row in `language/call_forms/`, with every cell that
   [Call forms](../../../docs/developing.md#call-forms) lists. If a cell's false claim verifies, do not commit it; report it.
5. Start the file with `// DIAGNOSTIC_KINDS` if it reports any diagnostic. Add `// BUNDLED_SPECS` if it uses a library class that
   SnaKt specifies.
6. Leave out comments that say what the code does.
7. Run `agent-scripts/test.sh --vacuity <pattern>`. Mark each context that is contradictory on purpose with
   `// VACUOUS: <declaration> <Viper method> <ENTRY|EXIT>`, as
   [The vacuity check](../../../docs/soundness.md#the-vacuity-check) describes. Any other contradiction is a defect.

## Generate and check the goldens

1. Run `agent-scripts/test.sh --update-goldens <pattern>` and read all it prints. It refuses to record a function that newly
   fails, is newly skipped or newly verifies.
2. Add `--record-outcomes` only when the printed change is the one you intend, as it is for a new negative test.
3. Show that the test can fail. Save the fix as a patch, take it out, and run the test. The diff covers every
   source change on the branch; it leaves out new files until you `git add` them.

   ```sh
   fix=$(mktemp)
   git diff "$(git merge-base HEAD origin/main)" -- '*/src/*' '*/resources/*' > "$fix"
   git apply -R "$fix"
   agent-scripts/test.sh --verify <pattern>   # must fail in the function you added
   git apply "$fix"
   ```

   If it passes without the fix, the function reaches a different branch; change it until it fails. Delete a
   function that covers the same branch as another.
4. Commit the `.kt` with every golden the run wrote. `agent-scripts/check-testdata.sh` reports a missing or orphaned one.
