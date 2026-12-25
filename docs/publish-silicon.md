# Publishing Silicon

SnaKt builds against the Silicon version in `gradle/libs.versions.toml`. A version
named `<date>_fork-<commit>` is a build of that commit of
[our Silicon fork](https://github.com/jesyspa/silicon). Gradle takes it from the local
Maven repository, so [install it](#installing-a-fork-build) before you build SnaKt.
Any other version comes from
[our Maven Space repository](https://jetbrains.team/p/kotlin-formver/packages/maven/maven).

Prerequisites: JDK 17, [Maven](https://maven.apache.org/index.html),
[SBT](https://www.scala-sbt.org/).

Clone and build Silicon:

```bash
# Recursive cloning pulls `silver` as well.
git clone --recursive https://github.com/viperproject/silicon.git
cd silicon
sbt compile
# Builds the fat JAR containing Silicon, the Scala library and the rest.
sbt assembly
```

Apply [the patch](../resources/patches/silicon-publish-maven.patch) to Silicon's
`build.sbt`.

Create `~/.sbt/space-maven.credentials` with a write-access token. The
repository page has the instructions under `Connect -> Publish` with `sbt`
selected; the drop-down there creates the token.

```bash
sbt publish
```

A 401 while publishing means the Space repository is set to public access; set
it to private.

## Installing a fork build

Clone the fork with its `silver` submodule, check out the commit that the version names,
and run `agent-scripts/install-silicon.sh <silicon-checkout>`. The CI workflow does the
same. sbt refuses to overwrite an installed version; to reinstall one, first delete its
directory under `~/.m2/repository/viper/silicon_2.13`.
