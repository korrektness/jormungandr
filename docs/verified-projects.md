# Verified projects

Each repository below forks or copies parts of an existing Kotlin project and adds proofs. Its README has the results
and the command to rerun them, and its VERIFICATION.md file states the contracts, assumptions and limits. A repository
builds with the Jormungandr commit that it pins, which can differ from the current one.

Only `verified-kotlinx-collections-immutable` is public. The links to the other repositories need access to them.

A proof covers the functions and inputs its contracts name, not the whole project. The repositories differ in which
code the verifier reads:

- **Shipped sources**: the project's own source files with specifications added.
- **Annotated ports**: copies of selected declarations, adapted for verification. A result applies to the original
  only as far as the copy matches it. A source comparison, where a repository has one, does not prove that the
  adaptations preserve behaviour.

| Repository | Code the verifier reads |
|:--|:--|
| [verified-algorithms](https://github.com/korrektness/verified-algorithms) | Annotated ports of searches, scans and other functions from ktoml, AndroidX, OkHttp and Okio. The originals are included, but the build does not compare the copies with them. |
| [verified-androidaps](https://github.com/korrektness/verified-androidaps) | An annotated copy of one bolus conversion file, and ports of the Omnipod basal mapper and encoders. See [below](#androidaps). |
| [verified-kotlin](https://github.com/korrektness/verified-kotlin) | Annotated ports of standard-library functions, such as quicksort and `ArrayDeque`. The standard library itself is unchanged. |
| [verified-kotlinx-collections-immutable](https://github.com/korrektness/verified-kotlinx-collections-immutable) | Shipped sources, with specifications applied as patches to copies of them. |
| [verified-kotlinx-datetime](https://github.com/korrektness/verified-kotlinx-datetime) | Annotated ports of date, time and arithmetic code. |
| [verified-kotlinx-serialization](https://github.com/korrektness/verified-kotlinx-serialization) | Both: protobuf proofs on the shipped sources, and separate proofs on adapted copies, called kernels, for JSON, protobuf, CBOR and HOCON code. |
| [verified-ktor](https://github.com/korrektness/verified-ktor) | Annotated ports, each checked against its source lines and a recorded diff. |
| [verified-wire](https://github.com/korrektness/verified-wire) | Annotated ports of a byte-array protobuf reader. See [below](#wire). |

## Expected failures

A successful run of a verification script can include compilations that fail. The repositories keep deliberately wrong
implementations or claims, called negative controls, and their scripts require the verifier to reject them. Follow each
repository's README to tell a pass from a failure; a failing Gradle task alone says neither. Wire and AndroidAPS also
expect diagnostics from code that is not an injected mistake.

The compiler census that some repositories include measures how many unannotated functions pass the verifier's default
checks. It proves no contracts.

### Wire

The proofs do not verify `wire-runtime` directly. They check ports of `ByteArrayProtoReader32` against vendored
snapshots, and the expected outcome differs by port:

- The standalone varint port verifies without diagnostics.
- The current reader port reports three arithmetic checks that the verifier cannot prove. They are open obligations,
  so the reader port as a whole does not verify. They show neither that the arithmetic overflows nor that it is safe.
- Two ports with deliberately wrong implementations must be rejected.
- Two ports of Wire revisions from before published security fixes must be rejected.

### AndroidAPS

The proofs concern specific Kotlin calculations, not insulin delivery or treatment safety.

- **Bolus conversion.** The build compiles the annotated file twice. With the app's original spelling of two provider
  calls, the verifier reports internal errors, which the run expects. Only the variant that spells them `.invoke()`
  verifies, so the result relies on the two spellings being equivalent. One bound also relies on an assumed contract for
  rounding.
- **Omnipod basal programs.** The port of the released code is expected to fail with two integer overflows, described in
  [a public report](https://github.com/nightscout/AndroidAPS/issues/5718). A separate corrected port verifies. The
  correction is in the port only, not in the app.
- **Omnipod wire fields.** Ports prove the encoded bytes from supplied field values, not from a dose or profile.
