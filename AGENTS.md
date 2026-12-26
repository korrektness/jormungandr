# AGENTS.md

SnaKt is a Kotlin compiler plugin that proves functions correct against their contracts. It translates each function to
the Viper language and runs the Silicon verifier and the Z3 solver on the result. A change is wrong if it lets a false
claim verify, even when every test passes.

## What to read

Read the row for your task, and the rest when you need it.

| Task | Read |
|:-----|:-----|
| Find the code that does something, or trace a diagnostic to its cause | [docs/architecture.md](docs/architecture.md) |
| Change conversion, ownership checking or verification | The `snakt-encoding` skill |
| Work out what ownership does with a construct, or which rule a false verification breaks | [docs/ownership.md](docs/ownership.md) |
| Add or regenerate a test, or see what SnaKt says about some Kotlin | The `snakt-fixtures` skill |
| Choose which tests to run | [Tests](docs/developing.md#tests) |
| Commit or land | The `snakt-land` skill, then [Landing](docs/agents-dev.md#landing) |
| Learn what users can write and what it means | The matching section of [SPECIFICATIONS.md](SPECIFICATIONS.md); search its headings, because the file is long |
| Rely on or add an unproven assumption | [docs/soundness.md](docs/soundness.md) |
| Change an option, or the Gradle plugin | [docs/configuration.md](docs/configuration.md) |
| Work on the scripts, the kept test JVM or the outcome cache | [docs/agents-dev.md](docs/agents-dev.md), [docs/viper-outcome-cache.md](docs/viper-outcome-cache.md) |

The skills are in [.agents/skills](.agents/skills), one `<name>/SKILL.md` each. If your tools do not list them, read the file.

## Commands

```sh
agent-scripts/test.sh <pattern>                    # convert matching fixtures and compare goldens; the fast loop
agent-scripts/test.sh --verify <pattern>           # also run the verifier on them
agent-scripts/test.sh --update-goldens <pattern>   # rewrite their goldens; read what it prints
./gradlew detekt apiCheck                          # static checks that the gate runs
```

A pattern is a fixture's file name or path. Without one, `test.sh` covers every fixture. The first run in a checkout also
compiles the plugin. [Exit codes](docs/agents-dev.md#exit-codes) explains the results of `check-all.sh`.

## Rules

- Keep unreported defect candidates out of the repository. `origin` is a public fork of JetBrains/SnaKt, so everything on
  `main` is public, including `docs/` and the skills.
- Never run `./gradlew --stop`, because it stops the builds of every session on the machine. `agent-scripts/test.sh --stop` stops
  only this checkout's test JVMs.
- When you brief a subagent as read-only, forbid tests, Gradle, java and builds explicitly. It may otherwise launch `test.sh`
  outside `budget`.
- Fix or delete each statement in the docs that your change makes false, in the same change. `agent-scripts/check-docs.py`
  finds citations of files and symbols that no longer exist.
