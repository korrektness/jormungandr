---
name: snakt-encoding
description: Use when changing how SnaKt converts, ownership-checks or verifies Kotlin, in the core, facts, locality, uniqueness, viper or plugin modules or a bundled library specification.
---

# Changing the encoding

Read [Architecture](../../../docs/architecture.md) first: it names the file that owns each stage and lists the separate
code paths for calls. For a change that touches `@Unique`, `@Borrowed` or the fold state, read the
[ownership model](../../../docs/ownership.md) too, because it states the rules that the change must keep. For the test, use the
`snakt-fixtures` skill; before landing, use `snakt-land`.

## Before editing

1. Write a throwaway fixture that shows the current behaviour, as `snakt-fixtures` describes.
2. Go through [the code paths for calls and accesses](../../../docs/architecture.md#code-paths-for-calls-and-accesses) and
   decide for each row whether the change applies. Fix every row it applies to in the same change, because a fix to one
   path that leaves its siblings wrong is the most common logic error in this repository.
3. Try the variants that take different branches: owned and shared receiver, nullable and platform type, source and
   library callee, `@Pure` body, specification block, inlined body, constructor and `init` block.

## While editing

- **Arguments.** Get them from `contextAndExplicitArguments`, `functionCallArguments` or `parameterArguments` in
  `FirUtils.kt`, because `argumentList` alone leaves out context arguments and receivers. Convert them with `operandOf` and
  `evaluateOperands` in `CheckedConversions.kt`, which add the null checks of platform types at the point where Kotlin
  makes them. A call with an operand that no binder evaluated fails with an internal error.
- **Evaluation order.** Share the applicable call checks, but place operand evaluation, null checks and exceptional exits
  where Kotlin puts them for that call form. Evaluate each operand once. Bind it with `declareAnonVar` when the lowering
  uses it twice or in only one branch.
- **Skipped nodes.** When a lowering accounts for a FIR node without converting it, call `executionAudit.consume` on the node.
  Otherwise the declaration fails with an internal error.
- **Unproven facts.** Record each fact that SnaKt assumes in the trust report and in the soundness register; the
  [change table](../../../docs/architecture.md#where-a-change-goes) lists the files. Where a path reports an opaque library call,
  it also calls `trust.recordOpaqueLibraryCall`.
- **Ownership.** When you wrap an expression in a new `ExpEmbedding`, make `ownedPath` in `FoldState.kt` see through the wrapper
  if it still denotes the same object. Otherwise a write through it is rejected and a read of it knows nothing.
- **Implicit calls.** Use the resolved callee's checked or explicitly trusted non-retention guarantee when it applies to
  the operand. If retention is unknown, treat the operand as possibly retained. Account for a result that aliases an
  operand separately from what the callee writes.
- **External specifications.** The contract comes from the bound model (`externalSpecificationSymbol`), and the name in
  reports from the library declaration. Check both when a callee can be bound.
- **Opt-outs.** Test `neverConvert` and `neverVerify` (`OptOuts.kt`) before reporting a new error, because the user asked SnaKt
  not to look at that code.
- **Unsupported input.** In a syntax classifier, treat an unknown kind as unknown behavior, not as inert code. Use a sound
  conservative encoding when available. If the construct may affect a proof and has no sound encoding, throw
  `UnsupportedFeatureException` at the construct. Throw `SnaktInternalException` for a broken invariant.

## Check the result

1. Run `agent-scripts/test.sh` without a pattern. Explain each golden that changes; one you cannot explain is a bug.
2. Run `agent-scripts/test.sh --verify <pattern>` on the fixtures of every feature the change can affect, including those
   whose goldens did not move.
3. After adding an assumption, an axiom or an `inhale`, run `agent-scripts/test.sh --vacuity <pattern>`, which reports facts that
   contradict each other.
4. Update `SPECIFICATIONS.md`, `docs/soundness.md` and the KDoc of what you changed. Search them for the names you touched, since
   a statement that the change makes false is often in a section about something else.
