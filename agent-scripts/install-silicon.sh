#!/usr/bin/env bash
# Usage: agent-scripts/install-silicon.sh <silicon-checkout>
#
# Builds the Silicon version that gradle/libs.versions.toml names and installs it in the local Maven repository.
# The version is <date>_fork-<commit>; <silicon-checkout> is a clone of github.com/jesyspa/silicon at that commit,
# with its silver submodule. Needs a JDK and sbt.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
version="$(sed -n 's/^silicon = "\(.*\)"$/\1/p' "$root/gradle/libs.versions.toml")"
if [[ "$version" != *_fork-?* ]]; then
    echo "install-silicon.sh: no <date>_fork-<commit> silicon version in $root/gradle/libs.versions.toml" >&2
    exit 1
fi
commit="${version##*_fork-}"
cd "${1:?usage: install-silicon.sh <silicon-checkout>}"
head="$(git rev-parse HEAD)"
if [[ "$head" != "$commit"* ]]; then
    echo "install-silicon.sh: $PWD is at $head, but version $version names commit $commit" >&2
    exit 1
fi

sbt "set List(common / publishM2 / skip := true, version := \"$version\", publishMavenStyle := true) ++ addArtifact(assembly / artifact, assembly).settings" \
    "set Seq(Compile / publishArtifact := false, Test / publishArtifact := false, pomPostProcess := { n: scala.xml.Node => new scala.xml.transform.RuleTransformer(new scala.xml.transform.RewriteRule { override def transform(n: scala.xml.Node): Seq[scala.xml.Node] = n match { case e: scala.xml.Elem if e.label == \"dependency\" => scala.xml.NodeSeq.Empty; case o => o } }).transform(n).head })" \
    publishM2
