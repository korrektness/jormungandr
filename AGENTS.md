# AGENTS.md

For test tiers, fixture paths, conversion/verification modes and local task
selection, use [docs/developing.md — Tests](docs/developing.md#tests).

For golden regeneration and its outcome-change safeguard, use
[docs/agents-dev.md — Regenerating](docs/agents-dev.md#regenerating).
Read what `--update-goldens` prints.

For required pre-landing verification, gate selection and nightly coverage, use
[docs/agents-dev.md — Landing and nightly](docs/agents-dev.md#landing-and-nightly).
Interpret results using [Exit codes](docs/agents-dev.md#exit-codes).

Human-facing entry points: README.md, docs/developing.md, SPECIFICATIONS.md.

Public repository: `origin` is a public fork of JetBrains/SnaKt, so everything
on `main`, including `docs/`, is public. Keep unreported defect candidates out
of it.

Review briefs: a subagent briefed as read-only may still launch `test.sh`
outside `budget`. Forbid tests, Gradle, java and builds explicitly.
