# Writing Specifications in Jormungandr

Jormungandr translates Kotlin code with formal specifications to [Viper](https://www.pm.inf.ethz.ch/research/viper.html) for verification. This guide assumes familiarity with Hoare logic; see the [Viper tutorial](http://viper.ethz.ch/tutorial/) if needed.

## Verification Control

Jormungandr converts and verifies application functions in the sources being compiled. External specification sources are
analysis-only; see [External specifications](#external-specifications). A function's specification comes from its
`preconditions` and `postconditions` blocks, its Kotlin `contract { }`, its ownership annotations, `@Pure`, and its
types:

```kotlin
import org.jetbrains.kotlin.formver.plugin.*

fun divide(numerator: Int, denominator: Int): Int {
    preconditions { denominator != 0; numerator != -2147483648 || denominator != -1 }
    return numerator / denominator
}
```

**Annotations:**
- `@NeverVerify` — do not verify this function or look at its body. Its signature and specification are still
  converted for its callers, and problems in them are reported. docs/soundness.md says what its body is trusted to do.
  [Pure functions without a body](#pure-functions-without-a-body) says when two calls of a `@Pure` one agree
- `@NeverConvert` — skip Viper conversion entirely. Every declaration is treated so in a file that the
  [file selection](docs/configuration.md#selecting-files) leaves out

An annotation on a class applies to every declaration in the class: its construction, its members and its nested
classes.

Every value has its static Kotlin type. A value of a type bound to an external-specification model also has that
type's Kotlin supertypes. A platform-typed value, such as the result of a Java call, may be null. Used as the receiver
of a call or property read, as an argument or vararg element for a non-null parameter (including a default and a
`super` constructor argument), as a comparison operand, as a condition or an operand of `&&` or `||`, as a returned value,
as an initializer or assigned value of a non-null type, or as the result of a branch of `if`, `when`, `try` or `?:` whose
type is non-null, a null platform-typed value throws, and evaluation otherwise
continues with a value of the expected type. It throws as it is evaluated, except that a member's receiver of a
non-primitive type throws once every explicit argument of its call or write, including the assigned value, is evaluated,
where the call or write would happen. The same holds for the operations of arrays, `StringBuilder` and collections that
Jormungandr translates directly.

Kotlin makes no check against a declared type that admits null, such as a type parameter `T`. A call is therefore
unsupported when it instantiates such a type parameter with a type that excludes null and passes a platform-typed value
for it, as an argument, vararg element or extension receiver: `arrayOf<String>(System.getProperty("k"))`,
`listOf<String>(javaString)` and `val name: String = identity(javaString)` are. So is an assignment of such a value to a
generic extension property, as `box.contents = javaString` is for `var <T> Box<T>.contents: T` and a `Box<String>`.

Kotlin also makes no check, although the declared type excludes null, for the receiver of `String.plus` and of `toString`
on a primitive type, and for the argument of `contains`, `indexOf`, `lastIndexOf` and `remove` on a collection and of `get`,
`containsKey`, `containsValue` and `remove` with one argument on a map. A call that passes a platform-typed value there is
unsupported: write `"${javaString}x"` for `javaString + "x"`, or `javaString!!` to exclude null.

An override without a written type may have a platform type, as `override fun name() = javaString` does. Its body or initializer is
unsupported when it gives a platform-typed value and the overridden declaration's type excludes null, because Kotlin makes no
check there either. For the same reason a concrete class is unsupported when a member that it inherits for another supertype, or
forwards with `by`, has a platform type and overrides a declaration whose type excludes null.

The body of a custom property getter or setter is verified too, against the contract its callers use. Apart from a
[setter's own contract](#setter-contracts), that contract states nothing beyond the Kotlin types of its receivers,
parameters and result, so a `preconditions` or `postconditions` block on a getter is an unsupported construct. A
`@Pure` getter is a pure function instead.
A read of a top-level property with a custom getter calls the getter, and a write to a top-level property calls the
setter. A default setter is a method without a body, so later reads do not know the written value. An accessor of a top-level property that reads or writes `field` is an unsupported
construct.

The initializer of a top-level property, the expression after `by` of a delegated one and the initializer of an explicit
backing field are verified as a function of their own, which tells callers nothing about the property. The initializer of
a `const` property, a literal, an object, an enum entry and a read of a `const` property run nothing and are not converted.
A delegate whose class has a `provideDelegate` operator is an unsupported construct. `@NeverVerify` on the property leaves
its initialization unverified.

The constructors, superinterface delegates (the `EXPR` in `class C : I by EXPR`), property initializers and `init` blocks of
every class, with those of its superclasses, are verified as one construction against the constructor's
header. A superinterface delegate runs after the superclass constructor and follows the rules of a property initializer. A
platform-typed one is an unsupported construct, because Kotlin does not check it for null. A construction that Jormungandr cannot convert, that breaks the construction discipline
(Class laws), or that has a `@NeverVerify` constructor is not verified, and its constructor header gives callers no
field values. The class's other constructors are still verified. A delegated property or one with an explicit
backing field (`val y: Any field = e`) makes the construction unconvertible, and a `lateinit` property that construction leaves unassigned breaks the discipline.

The construction of an enum is verified once for each entry with arguments or a body: the arguments, the constructor that they
select, run on these arguments, and the property initializers and `init` blocks in the body of the entry. So `init { verify(bits > 0) }`
verifies in `enum class W(val bits: Int) { A(32), B(64) }`. A constructor that no such entry runs is verified for all
arguments. Where an entry calls a `@NeverVerify` constructor, its arguments and its body are still verified, and the body knows only
the types of the properties that the constructor sets. This code runs before the later entries exist: an entry
may read those declared above it, and any other read of an entry in this code, including a branch condition of a
`when`, is an unsupported construct, as is a read of a property that the body of an entry declares.

A function that uses a construct Jormungandr cannot translate gets an `UNSUPPORTED_FEATURE` warning at the construct and a
`VERIFICATION_SKIPPED` warning at its name, and is not verified. Compilation continues. In an ordinary body, a
potentially boxed reference-identity test can instead give an arbitrary Boolean. Jormungandr keeps the
`UNSUPPORTED_FEATURE` warning, records the expression in the trust report, and verifies the rest of the body.

A call that Jormungandr translates without knowing what it computes gets an `OPAQUE_CALL` warning, and the function is
still verified. The call may throw, and its result is some value of its type. These are:
- a call of a library function, or a read of a library property, that Jormungandr gives no model: no built-in
  translation, external specification, library contract or Kotlin contract. Library operators are calls too;
- a read of a top-level property other than a `const val`, a `@Pure` property with a getter body or a property with
  a custom getter, and a read of a Java field;
- a search of a collection for a value whose equality is not known (see [Equality](#equality)).

A read of a `const val`, in source or in a library, is the value the Kotlin compiler evaluates it to: with
`const val BITS = 32` and `const val MASK = BITS - 1`, `x and MASK` is `x and 31`. The value wraps around
as Kotlin's constants do, and the read does not check the initializer for overflow.

References to the same named Kotlin `object`, including a companion or `data object`, have the same identity.
A non-null value of the object's type, such as `t` after `t is Leaf`, is that object.
The reference is shared: it gives no ownership of the object's state.

A write to a Java field is dropped, as a write through a shared path is (see
[Unique and shared paths](#unique-and-shared-paths)); a later read gives an arbitrary value. An access of a Java field
through a null receiver of platform type throws.

For a local or final delegated property with at most one receiver and no context parameters, a read calls the
delegate's `getValue` directly, and a write calls `setValue`, under that function's contract; with none, the call is
opaque. The delegate of a property that is not local is an arbitrary value of its type, since construction, which sets
it, is not converted. When `getValue` or `setValue` is a member
extension of an outer class, the outer object it is called on is an arbitrary value of its type too; for a local delegated
property, such an accessor is unsupported. Other delegated properties are read and
written through their accessors.

`x::class` evaluates `x` and gives an arbitrary non-null value of its static type; `C::class` gives an arbitrary
non-null value of its type.

A constructor of a library class and a function returning `Nothing` get no such warning.

Such a library call or read is listed in the trust report. A standard-library member without a model counts as one
even when its receiver or result is a collection or string that has a model; only the members a model declares get
its contract. The call passes its receiver and arguments as the library declaration's parameters do: an owned value
passed to a parameter without annotations is moved. A final standard-library member whose result and parameters are
all primitives, `String`, `Unit` or `Nothing`, that has no context parameters, no receiver of a function type and some
receiver that can be owned (one that is none of those types, an array or an object declaration), instead borrows its
receivers, on the trusted assumption that it keeps no reference to them; the trust report lists it as a non-retaining library call. After such a call, every object the
caller owns that the call can reach through the receiver keeps only its class invariants and laws, and a model's
observers on it are unknown:

```kotlin
fun keepsOnlyInvariants(): Int {
    val list = mutableListOf<Int>()
    list.add(4)
    val total = list.sum()           // OPAQUE_CALL; borrows list
    val before = list.size
    verify(before >= 0)              // verifies: a law of the model
    list.remove(total)               // list is still owned and keeps its model
    return list.size
}

fun reliesOnChangedState() {
    val list = mutableListOf<Int>()
    list.add(4)
    list.sum()
    verify(list.size == 1)           // fails: sum may have changed list
}
```

Select compilation checks and external specification inputs through the
[configuration reference](docs/configuration.md).

## Diagnostics

A verification error means Jormungandr could not establish a Kotlin obligation; it does not by itself establish a
counterexample. `VERIFICATION_CONDITION_NOT_ESTABLISHED` identifies explicit Kotlin proof clauses, and
`THROWS_CONDITION_NOT_ESTABLISHED` a `throwsOnlyIf` condition (see [Exceptions](#exceptions)). The `EXCEPTION_FROM_*`
and `EXCEPTION_IN_TRY` errors mark an exception that may leave a function checked under
[Exception freedom](#exception-freedom). Backend obligations without a Kotlin classification use `VIPER_VERIFICATION_ERROR` and
include backend error and reason codes. The `errorStyle` option selects Kotlin wording, backend evidence, or both
for the same diagnostic.

Warnings about unsupported conversion, skipped verification or opaque calls indicate incomplete coverage. `UNTRACKED_WRITE`
warns of a write through a shared local to a property that the program does not read on a shared object, or to elements
of an array class of which it neither reads a shared array by index nor searches one: the write is excluded from the translated
state, and the warning is not a proof of it.
`UNCHECKED_LIBRARY_CALL` marks a call that is the opaque library call because it does not own the receiver its
external specification owns (see [External specifications](#external-specifications)).
Internal failures, unavailable verifiers and invalid generated programs carry machine-readable reason codes.

The authoritative diagnostic names, severities and source-positioning policies are in
[`FailureKind`](formver.common/src/org/jetbrains/kotlin/formver/common/Failure.kt).
The structured payload, counterexample bindings and typed values are defined in that file;
[`FailureToFirRenderer`](formver.common/src/org/jetbrains/kotlin/formver/common/FailureToFirRenderer.kt)
is the Kotlin diagnostic rendering boundary.

The registry groups user-visible problems as follows:
- Proof conditions: assertions, refutations, laws, preconditions, postconditions, `throwsOnlyIf` conditions, loop
  invariants and exhaustive `when` expressions;
  Kotlin returns effects and conditional effects; array and string index bounds;
  ownership obligations and override refinement. Unclassified backend obligations retain their Silver identifiers.
- Specification declarations: invalid specification functions, external specification bindings, observer bindings,
  observers and laws.
- Locality and uniqueness: incompatible attributes, captures, construction, escape and exit states;
  duplicate or overlapping unique arguments, moved accesses, annotation placement, override and expect/actual
  compatibility, pure results and unique predicates.
- Conversion: impure expressions, unsupported ownership flows or constructs, untracked writes and skipped units.
- Tool failures: internal invariants or unexpected exceptions, verifier availability and invalid generated Viper programs.

Primary locations identify the failing use or implementation. A postcondition of an impure function that does not
hold is reported at the `return` it fails on, or at the function body when the body ends without one. An impure
`verify` or `refute` condition of an inline function in another file is reported at the call that inlines it, with the
condition as a related location. Related
locations retain available clause declarations, ownership-loss origins and counterexample binding declarations. When
the failing clause of a contract lies apart from the primary location, the message quotes it with its line and column.
A loop invariant failure says whether the invariant was not established on entry, not preserved by an iteration, or
not established where the loop exits. A class law failure names the law and the owned path it was checked for. A class law
failure for shared objects gives the last write to a property that the law reads as a related location.
Integer operations are spelled as Kotlin operators, and an operation whose result may fall outside its range is
reported once.

### Counterexamples

Silicon's mapped model supplies optional Kotlin counterexample bindings for parameters, locals and fields of unique
receivers. `this` identifies a receiver; `old(path)` identifies a value in the function-entry state. Parameters cannot
change, so a parameter's own entry value is not shown; entry values of fields reached through it are. A failure at
function exit, a postcondition or a returns effect, binds the returned value as `result`. A `List` or other collection
binds its size as `xs.size`, and a [primitive array](#primitive-arrays) or `Array<T>` as `arr.size`, through any reference. Bindings follow declaration order,
with `this` first and `result` last; entry-state bindings follow the failing-state ones. A binding retains its
declaration source, displayed as a line and column. Values render as Kotlin integers of every width, booleans, escaped
characters, `null`, or enum entry names. Several enum names separated by `/` identify indistinguishable model values.

Bindings expose only source-attributed values supported by the presentation. Missing models, ambiguous declaration
names, unsupported values, and conditional or quantified predicate snapshots contribute no binding. A model describes
the translated obligation; it can reflect abstraction or missing specifications rather than an executable Kotlin input.

A solver can return a model from a query it could not decide, such as one with nonlinear arithmetic. For
`INTEGER_OVERFLOW` and `DIVISION_BY_ZERO`, the failing bound or divisor check is evaluated in the model before it is
shown. A model in which the check holds does not show the failure and is dropped. A model in which the check cannot be
evaluated, for example because an operand is read from the heap, is shown under `Counterexample (unchecked):`.

Enable model generation with `formver { counterexamples(true) }` in Gradle, or the compiler-plugin option
`counterexamples=true`. Generation is opt-in because measured model extraction adds substantial verification cost.
[`SiliconFrontend`](formver.compiler-plugin/viper/src/org/jetbrains/kotlin/formver/viper/SiliconFrontend.kt) controls
the backend configuration. Golden-file tests opt in with the test-only `COUNTEREXAMPLES` directive; ordinary goldens record
proof diagnostics independently of solver-selected values. The dedicated
[`counterexamples.kt`](formver.compiler-plugin/testData/diagnostics/language/reporting/counterexamples.kt) fixture constrains
its failing values uniquely.

## Integer arithmetic

`Int`, `Long`, `Short`, `Byte` and `Char` values have their Kotlin finite ranges. An integer operation has one of three modes:

- **Bounded**, the mode of executable code. The result is the mathematical value when its type can represent that value, and otherwise an unknown value of the type. Overflow is not an error, but a proof can use the mathematical value only where the operation cannot overflow: `verify(x + 1 > x)` fails for an unconstrained `x`.
- **Checked**. The result must be representable; overflow reports `INTEGER_OVERFLOW`. Specification expressions (contracts, laws, loop invariants, termination measures and quantifier bodies) are checked, and so is executable code that `@OverflowSensitive` selects, and all executable code under the `overflow_checks=all` [option](docs/configuration.md#overflow-checks).
- **Wrapping**, selected by the annotations below.

A `@Pure` body has the mode of executable code, and so do the arguments of `verify`, `refute` and [lemma](#lemmas) calls outside quantifier bodies and `proof` blocks. Arithmetic written in a `proof` block is checked unless an annotation selects wrapping. Byte and Short arithmetic uses Kotlin's resolved promotion to Int, while increment and decrement retain the receiver's width.

Division truncates toward zero; remainder has the dividend's sign. A zero divisor reports `DIVISION_BY_ZERO`. A zero divisor is an error in every mode. `MIN_VALUE / -1` overflows; `MIN_VALUE % -1` is zero. The `floorDiv` and `mod` extensions round toward negative infinity: `floorDiv` has the promoted width, `mod` has the divisor's width and sign, and both report `DIVISION_BY_ZERO` for a zero divisor. `floorDiv` overflows when its result leaves that width, as `Int.MIN_VALUE.floorDiv(-1)` does. Widening conversions are exact; a narrowing conversion overflows when the target type cannot represent the value. Char arithmetic and conversions overflow outside 0 through 65535. Arithmetic failures are proof obligations, not catchable exits.

`@WrappingIntArithmetic` selects two's-complement wrapping for resolved primitive binary `+`, `-` and `*`, unary `-`, `++` and `--` with an `Int` result, so `-Int.MIN_VALUE` is `Int.MIN_VALUE`, and modular wrapping for binary `+`, `-` and `*`, `++` and `--` with a `UInt` result. `@WrappingLongArithmetic` selects them for the same operations with a `Long` or `ULong` result. `@WrappingNarrowing` selects two's-complement truncation for narrowing `toByte`, `toShort`, `toInt` and `toChar` conversions, so `200.toByte()` is `-56` and `(-1).toChar()` has code 65535; widening stays exact. Mixed Byte/Short/Int/Long operands follow Kotlin's overload resolution and exact widening. The annotations are independent and may coexist. They include compound assignments, the annotated function's body, its specifications and its `@Pure` body. In the body of a member function that overrides `Any.hashCode`, `Int` results of these operations wrap with no annotation, since `hashCode` may return any `Int`; so do the operations `@WrappingIntArithmetic` selects for `UInt`. This covers only that function's own body; inlined callees and lambdas keep their own mode. Operations that no annotation selects for wrapping, including division/remainder and `floorDiv`, follow the bounded and checked rules above. User-defined operators remain ordinary calls. Each converted function (including an inline callee) and separately converted lambda uses its own declaration's mode; specification DSL blocks use their containing declaration's mode. Callers evaluate callee contracts in the callee's mode and subsequent caller arithmetic in their own mode. The trust report lists these semantic opt-ins, and `hashCode` overrides that wrap, separately; they encode Kotlin semantics exactly and introduce no assumption.

`@OverflowSensitive` on a function checks every executable operation in its body, and on a class or a file every one in the bodies and initializers of its members. Nested lambdas, local functions and local classes are included; inline callees keep the mode of their own declaration. The innermost scope decides: a function with a wrapping annotation, or a `hashCode` override, inside a sensitive class or file wraps the operations it covers, and its other operations are checked. A `hashCode` override that is itself `@OverflowSensitive` is checked. An operation that a wrapping annotation and `@OverflowSensitive` on the same function both select is an error, `OVERFLOW_MODE_CONFLICT`.

```kotlin
@OverflowSensitive
fun midpoint(lo: Int, hi: Int): Int {
    preconditions { 0 <= lo && lo <= hi }
    return lo + (hi - lo) / 2 // `(lo + hi) / 2` reports INTEGER_OVERFLOW
}
```

`@OverflowSensitive` on a property, a local variable or a value parameter checks the operations that produce a value stored into it: the arithmetic operators and conversions whose result is the stored value, directly or through other arithmetic operators and conversions. It stops at calls, reads and every other expression. Initializers, assignments, compound assignments, `++` and `--` are stores; for a parameter, so are its default value and the argument at each call. Reads are unaffected. A wrapping operation that produces a stored value is an error, `OVERFLOW_MODE_CONFLICT`, also for an argument in a specification expression.

```kotlin
fun total(a: Int, b: Int, c: Int): Int {
    val t = a * b                    // bounded
    @OverflowSensitive val s = t + c // `+` is checked
    return s
}
```

### Unsigned integers

`UByte`, `UShort`, `UInt` and `ULong` values are the integers from 0 through 255, 65535, 2^32 - 1 and 2^64 - 1, with the
modes above: comparisons, literals such as `1u` and `0xFFuL`, `/` and `%` are exact, a zero divisor reports
`DIVISION_BY_ZERO`, and `+`, `-`, `*`, `++` and `--` overflow when the result leaves the range, as `0u - 1u`
does. `UByte` and `UShort` arithmetic is promoted to `UInt` as Kotlin resolves it. The wrapping
annotations select the result modulo 2^32 or 2^64 instead.

A conversion between a signed and an unsigned type, or between unsigned widths, such as `x.toUInt()`, `u.toInt()`
or `u.toUByte()`, overflows when the target type cannot represent the value and is exact otherwise. `@WrappingNarrowing`
selects Kotlin's reinterpretation of the low bits instead, so `(-1).toUInt()` is `UInt.MAX_VALUE` and
`UInt.MAX_VALUE.toInt()` is `-1`. Other members of the unsigned types, such as the bitwise operations, shifts,
`floorDiv` and `mod`, have no model: a call is an opaque library call. Unsigned ranges are not converted.

```kotlin
fun midpoint(lo: UInt, hi: UInt): UInt {
    preconditions { lo <= hi }
    postconditions<UInt> { r -> lo <= r && r <= hi }
    return lo + (hi - lo) / 2u
}
```

### Bitwise operations

`and`, `or`, `xor`, `inv`, `shl`, `shr` and `ushr` on `Int` and `Long` have the JVM's two's-complement semantics in executable code and specifications. Shift distances are masked to their low 5 (`Int`) or 6 (`Long`) bits, so `x shl 33 == x shl 1` for an `Int`. `shl` wraps; it never reports `INTEGER_OVERFLOW`. None of these operations has a precondition.

The encoding stays in integer arithmetic, and its cost depends on the operands:

- A literal operand or shift distance becomes division and remainder by constant powers of two: `x and 0x7F` is `x mod 128`, `x shr 3` is floor division by 8. Literal masks and shifts add no case splits.
- Operands with no bit in common, as seen from masks and literal shifts in the same expression (`(b0 and 0xFF) or ((b1 and 0xFF) shl 8)`), combine as `+`. So do `a op b` when `0 <= a < 2^k` holds and the low `k` bits of `b` are clear, as for `b = x shl d` with a literal or variable `d`.
- `a xor b` is `a - b` when `-2^k <= a < 0` holds and the low `k` bits of `b` are clear, and `b - a` with the operands swapped. This covers the sign bit in ZigZag decoding, `t xor (raw and (1 shl 31))` for a negative `t`. A proof is fastest when `b` is a shift or a mask with a literal in the same expression.
- `x and ((1 shl s) - 1)` written in one expression is the remainder of `x` by `2^s`, also where the subtraction [wraps](#integer-arithmetic).
- With an operand of 0 or -1, the result follows directly, as in ZigZag's `(n shl 1) xor (n shr 31)`.
- A variable shift distance multiplies or divides by a table of powers of two; a proof splits on the distance.
- Other combinations of two non-literal operands are summed bit by bit, except next to the bit counts below. Such proofs, and failing proofs about them, can reach the [limit on one assertion](docs/configuration.md#timeouts) or the verification timeout. So can chains of literal `xor`s other than 0 and -1.

For `n = x.countLeadingZeroBits()` on a value of `w` bits, `Int` or `Long`, `n` is `w` when `x` is 0 and 0 when `x` is negative. When
`x` is positive, `n` is between 1 and `w - 1` and gives the position of the highest set bit: `2^(w-1-n) <= x < 2^(w-n)`. A proof
splits on `n`. Class laws can call this function.

`countOneBits` and `takeLowestOneBit` on `Int` are defined for literals. For other operands, Jormungandr knows these facts, where
`m` is a single bit, that is `m.countOneBits() == 1`:

- `x.countOneBits()` is between 0 and 32, and is 0 exactly when `x` is.
- `(x and y).countOneBits()` is at most the count of `x` and of `y`. `(x and (m - 1)).countOneBits()` is less than the count of
  `x` when `x and m != 0`. For `m == Int.MIN_VALUE` this needs `m - 1` to [wrap](#integer-arithmetic).
- For single bits `m` and `n`, let `rank(x, m)` stand for `(x and (m - 1)).countOneBits()`, the index of the entry of `m` in an array
  with one entry for each set bit of `x`. In the unsigned order of bits, where `Int.MIN_VALUE` is last, and with a `m - 1` that wraps:
  - When `m` is below `n`, `rank(x, n)` is at least `rank(x, m)`, and greater when `x and m != 0`. So distinct set bits have distinct
    indices.
  - When `x and m == 0`, `rank(x or m, n)` is `rank(x, n) + 1` for an `m` below `n`, and otherwise `rank(x, n)`. When `x and m != 0`,
    `rank(x xor m, n)` is `rank(x, n) - 1` for an `m` below `n`, and otherwise `rank(x, n)`.
  - `1 shl s` is below `1 shl t` when `0 <= s < t <= 31`.
- When `x and m == 0`, `x or m` has one bit more than `x`. Otherwise `x and m == m`, and `x xor m` has one bit fewer.
- `1 shl s` is a single bit, and so is each constant power of two and `Int.MIN_VALUE`, also when a local holds it.
- `(x and y) and m != 0` exactly when `x and m != 0` and `y and m != 0`; for `x or y`, when either holds, and for
  `x xor y`, when exactly one does.
- `x.takeLowestOneBit()` is 0 exactly when `x` is. Otherwise it is a single bit `t` with `x and t == t` and `x and (t - 1) == 0`.
- For `a >= 0`, `a and b` is between 0 and `a`; `a and b` is negative when both are.
- `a or b` is non-negative exactly when both are, and `a xor b` exactly when both or neither are. For non-negative `a` and
  `b`, `a or b` is at least each of them, and `a or b` and `a xor b` are at most `a.toLong() + b`.
- `and`, `or` and `xor` are commutative. When `x and y == y` and `x and z == z`, `x and (y or z) == y or z` and
  `x and (y xor z) == y xor z`. The latter also follows from `x and y == y` and `y and z == z`.

Class laws can call both functions.

These facts are about operations on non-literal operands. A count also knows them for an `and` with a mask `2^k - 1` and for an `or`
or `xor` with a literal that is written inside the counted expression, as in `(x or 32).countOneBits()`. `x and m != 0` agrees with
`x and 32 != 0` when `m` is 32, and likewise for the other bits. A declaration whose proof uses one of the two functions leaves out
the bit-by-bit sum of `Int` operations, so other properties of two non-literal operands, such as `(x xor y) xor y == x`, are not
provable there. It also knows the value of `1 shl s` only for a known `s`, so a bound such as `1 shl s <= 16` for `s` in `0..4` is not
provable there.

```kotlin
@WrappingIntArithmetic
fun entry(bitmap: Int, mask: Int, entries: IntArray): Int {
    preconditions {
        mask.countOneBits() == 1 && bitmap and mask != 0
        entries.size == bitmap.countOneBits()
    }
    return entries[(bitmap and (mask - 1)).countOneBits()]
}
```

### Ranges and coercion

`x in a..b`, `x in a..<b` and `x in a until b`, and their `!in` forms, are comparisons with the ends when the
range is written at the membership test with `Int` or `Long` ends and the element is an `Int` or `Long`, in any
mix, as in `formatLength !in 0..Int.MAX_VALUE` for a `Long` `formatLength`, or with `Char` ends and a `Char` element, as in
`c in '0'..'9'`. This includes `in` branches of `when`.
It excludes a range or a test whose function has a [model that you supply](#external-specifications).
Membership in a range held in a variable or built another way is a library call.

The ends are evaluated before the element. For a range of any type written at the test, `indices` included, Kotlin evaluates
the upper end only when the element is not below the lower end, if the element and the lower end are constants, parameters
or local variables. So a claim about what `next()` changes must also hold where `x in 0..next()` does not call it. When the
range is of values that compare by code of the program, such an upper end is an `UNSUPPORTED_FEATURE` unless it runs no
code. So is a test that reads a local variable while another of its operands may assign it, as in `y++ in y..5`.

Without a [model that you supply](#external-specifications), `coerceAtLeast`, `coerceAtMost` and the two-bound `coerceIn`
on `Int`, `Long`, `Double` and `Float` have their stdlib definitions. `coerceIn` throws when its minimum exceeds its maximum. On `Double` and `Float` they compare as
[Floating point](#floating-point) describes, so the result can be NaN.

## Equality

Kotlin `a == b` is `a.equals(b)`, or `b === null` when `a` is null; `a != b` is its negation, and a `when` branch
compares its subject with `==`. Jormungandr picks the meaning of `equals` from the static type of `a`:

- `Int`, `Long`, `Short`, `Byte`, the unsigned integer types, `Char`, `Boolean`, `String` and `Unit` compare by value.
- `Double` and `Float` compare as described in [Floating point](#floating-point).
- A class whose `equals` is `Any.equals` or `Enum.equals` for every value of the type compares by identity: a final
  class, an enum class, an `object`, and a sealed class whose inheritors all qualify.
  Two entries of an enum class differ, so `d == Direction.NORTH` implies `d != Direction.SOUTH`, also when a library
  declares the enum.
- A source data class that does not override `equals` compares as its generated `equals`: `a === b`, or `b` is of
  the class and each primary-constructor property compares with `==`.
- A source class that declares `equals` calls it through its specification. The call may throw like any other.
- A type parameter compares by value or identity when one of its bounds does. Otherwise one with
  [`@LawfulEquality`](#lawful-equality-of-a-type-parameter) compares by an equivalence relation that never changes.
- Any other type, such as an interface, an open class, an `expect` class, any other type parameter, a library
  class or a source class that inherits the `equals` of a library class such as `AbstractMutableList`, gives an
  arbitrary result (Dynamic equality). The call may throw. In ordinary executed code, when `b`
  names a Kotlin `object` whose `equals` is `Any.equals`, or a `data object` with generated `equals`, a receiver of
  that object's type compares equal without throwing. This includes objects from libraries, but not objects that
  inherit a custom `equals`. Other receiver types keep their own equality behavior.
- A comparison with such an object, whose left operand has identity equality, is a type test: an object has one
  instance, so a value of its type is that instance.

In a specification, `==` is unsupported when the static type of `a` has an `equals` that may change or is not known:
one that is neither a `@Pure` function nor declared with `@LawfulEquality`, a data class with a `var` component, a data class that contains itself, and any
type with Dynamic equality. State such a fact with `===`, or compare the properties that matter. The type parameters of
an external specification are exempt: there `==` is `EqualsRelation`, a relation that only says what a null `a`, a value
type or an identity class gives.

In executed code, the generated `equals` of a data class reads the `var` components of an operand that the function owns
as unknown values, so what the function knows about them does not decide the comparison. A `val` component keeps its value.

### What `==`, string templates and searches may keep

An executed `a == b` calls `equals`, and a string template calls `toString` on each part, which by default calls
`hashCode`. When such a call may run code of your program or of a library, it may store its operands, as a call with a
parameter that is not `@Borrowed` may: a `@Borrowed` operand is a `LOCALITY_MISMATCH`, and an owned operand is moved. A
conditional operand, written with `if`, `when` or `?:`, stands for each of its results, and the subject of a `when` for
the expression it is made from. A later part of a template cannot use what an earlier part moved.

The same holds for the argument of a [search of a collection](#equality) with a bundled `@Pure` model, such as
`contains`, `indexOf`, `containsKey`, `containsValue` and `Map.get`, when the `equals` or `hashCode` of the argument may run
such code. `getOrPut` searches for its key before it runs the lambda, so the lambda cannot use a key that you annotate as
owned and that this search may keep.

No such code runs for:

- numbers, `Char`, `Boolean`, `String`, `Unit` and, in a template, `StringBuilder`;
- `==` with identity equality, and `==` with `null`;
- a search for a value with identity equality that inherits `hashCode` from `Any` or `Enum`;
- `toString` on a final class that overrides neither `toString` nor `hashCode`, and on an enum class that does not
  override `toString`;
- the generated `equals`, `hashCode` or `toString` of a data or value class, when none runs for any of its components;
- an `equals`, `toString` or `hashCode` that is `@Pure` in a final class, and `==` on a `@LawfulEquality` type.

### When `toString` runs

Kotlin compiles nested string templates, `+` and `plus` on strings, and the `toString()` calls among their parts into one
concatenation. With `-jvm-target` 9 or later it evaluates every part and then calls each `toString`; with `-jvm-target`
1.8 or `-Xstring-concat=inline` it calls each one before it evaluates the next part. A claim has to hold under both
orders. So when a later part runs code, or reads something that code can change, what the `toString` of an earlier part
may change is forgotten both at that part and after the concatenation, where that call may also throw.

In executed code two forms are then unsupported:

- an explicit `toString()` on anything but a number, `Char`, `Boolean`, `String` or `Unit`, followed by such a part.
  Bind its result to a `val` before the concatenation;
- a concatenation of more than 100 parts that calls a `toString` of your program before such a part.

In specification blocks (`preconditions`, `postconditions`, `loopInvariants`, `verify` and laws), `a === b`
compares model references, and `a !== b` is its negation. Values injected one-to-one into `Ref` compare by value.
This introduces no assumption about `equals`.

In executed code, `a === b` gives an arbitrary Boolean when both operands may hold a value of the same type among
the signed and unsigned integer types, `Char`, `Boolean`, `String`, `Float` and `Double`, such as `x: Any` and
`y: Int`, or when both may hold boxed value classes. In particular, an open interface may have value-class
implementations in other modules. Whether two boxes of one value are the same object depends on the value and
on where each box came from. Jormungandr evaluates
both operands in order and rejects the comparison if it contains a jump out of itself or occurs in a `@Pure` body.
External specifications' own type parameters denote model elements and are exempt from this rule.

The collection specifications compare elements with `==`: `list.contains(x)` holds when `x == list[i]` for some
index, and `Set.contains`, `MutableSet.add` and `Map.containsKey` look for an element equal to the argument. An
element held by the collection itself is contained. They say this only of a value with known equality:

- `null` and a value that compares by value;
- a `Double` or `Float`, which the library compares as boxed values: by `equals`, not by the primitive `==`;
- a value that compares by identity, unless its class overrides `hashCode`;
- an instance of a class with [`@LawfulEquality`](#lawful-equality);
- an instance of a source data class that does not override `hashCode` and whose components are all `val`s of such types,
  except `Double` and `Float`.

In generic code, a value of a [`@LawfulEquality` type parameter](#lawful-equality-of-a-type-parameter) has known equality
too, but the collection contracts say nothing about what a search for it finds. A [search of an array](#arrayt) without a
[model that you supply](#external-specifications) does.

The bundled models of `contains`, `indexOf`, `lastIndexOf`, `containsKey`, `containsValue` and `Map.get`, the
[searches of arrays](#arrayt) without a model that you supply and the search that `getOrPut` makes take the known equality from the static type of their argument.
For any other type, such as a data
class with a `var` component, a class that declares `equals` or `hashCode` without `@LawfulEquality`, `Any` or an
unbounded type parameter without `@LawfulEquality`, the search may throw, change shared state and give different results on two calls.
In executed code it reports `UNCHECKED_LIBRARY_CALL` when the receiver lacks the ownership required by the model,
and `OPAQUE_CALL` otherwise.
An `indexOf` of an `Array<T>` still gives -1 or an index of the array.
A specification that contains it is rejected. `add`, `put`, `set` and `remove` accept such a value, and their
contracts then do not say whether the collection contains it
(docs/soundness.md, "Element equality in collections").

An update of an owned `MutableMap` or `MutableSet` keeps the presence and value of every key `k` with `k != key`, when
both keys have known equality. For any other key, an update leaves the other entries unknown (docs/soundness.md, "Keyed
frames of mutable maps and sets"). `putAll` and `addAll` have no model.

`set + element`, `set - element` and `map.mapValues { ... }` hash the elements or keys again, so two that have become equal
since they were added merge in the copy. The size and order of the copy are known when all the elements or keys have
known equality by their static type, or when each two of them certainly differ, such as instances of a data class with
different `val` components. In generic code they are not known, even for a `@LawfulEquality` type parameter. After
`set - element`, the copy is known not to contain `element` only when each element has known equality or certainly differs
from it: an element with its own `equals` may be removed in its place.

### Lawful equality

`@LawfulEquality` on a class declares that its `equals` and `hashCode` obey the equality laws. Jormungandr proves the laws, and
then relies on them wherever values of the class are compared or searched for:

```kotlin
@LawfulEquality
class Entity(val id: Int, val label: String) {
    override fun equals(other: Any?): Boolean = other is Entity && other.id == id
    override fun hashCode(): Int = id
}
```

The class must be a final source `class`, not a value class, that overrides both `equals` and `hashCode` itself. Any
other use of the annotation is an `INVALID_LAW`. The two members are `@Pure` functions without being marked so, which
means that they cannot throw, have effects or read a shared `var`; see
[Pure functions and specifications](#pure-functions-and-specifications). A class whose `equals` calls itself on a
component, such as a linked node that compares `next` with `==`, is not supported: its laws need induction, so Jormungandr
rejects them.

For all instances `a`, `b` and `c` of the class, Jormungandr proves that

- `a.equals(a)` holds;
- `a.equals(b)` and `b.equals(a)` agree;
- `a.equals(b)` and `b.equals(c)` imply `a.equals(c)`;
- `a.equals(x)` implies that `x` is an instance of the class, for every `x: Any?`;
- `a.equals(b)` implies `a.hashCode() == b.hashCode()`.

A law that cannot be proved is a `VERIFICATION_CONDITION_NOT_ESTABLISHED` that states the law, at the member it is about.

In `@Pure` functions and specifications, `x.hashCode()`, unless you supply a [model](#external-specifications) of it, is a fixed `Int` that depends only on `x`, when `x` compares by
value or by identity and its class does not override `hashCode`. Nothing else is known about that `Int`. A call on a
`@LawfulEquality` class calls its member, and a call on a value of a
[`@LawfulEquality` type parameter](#lawful-equality-of-a-type-parameter) agrees with `==`. A call on any other value,
such as a `Double` or a data class, is unsupported there.

#### Lawful equality of a type parameter

`@LawfulEquality` on a type parameter lets a function or class rely on the `==` of that type:

```kotlin
fun <@LawfulEquality E> indexOf(arr: @Unique @Borrowed Array<E>, element: E): Int
```

In the declaration and its specifications, `==` on values of type `E` or `E?` is reflexive, symmetric and transitive. It
does not throw, has no effects and never changes. Nothing else is known about it, except that `null` equals only `null`.

Without a [model](#external-specifications) that you supply for it, `x.hashCode()` on such a value is a fixed `Int` too, in
executed code as well as in specifications: the call does not throw
and has no effects, `a == b` implies `a.hashCode() == b.hashCode()`, and the hash code of `null` is 0. Equal hash codes
say nothing about `==`. On an unbounded type parameter without the annotation, an executed `x.hashCode()` is an `OPAQUE_CALL`: it may run any
code, so it forgets the shared `var` properties.

Each call to a function with such a parameter must give it a type with known equality: one from the list under
[Equality](#equality), `Double`, `Float`, or a type parameter with `@LawfulEquality`. Any other function type argument
is an `UNSUPPORTED_FEATURE`. The caller knows that `==` on `E` is the `==` of its type argument, except for `Double`
and `Float`. It knows that `hashCode` on `E` is the `hashCode` of its type argument when that is a class with
`@LawfulEquality` or compares by value or identity. An executed `s.hashCode()` on a `String`, or on another value that
compares by value or identity, gives an unknown `Int`; only specifications can name that hash code.

A function override must repeat the annotation on the same type parameters, as must an `actual` function and each
member that an `actual` class or type alias supplies; otherwise it is an `INVALID_LAW`. A `@SpecOf` function must repeat
the annotation to match its target. A callable reference to such a function is unsupported.

An unchecked cast may name the parameter, or a type parameter bounded by it, as in `x as E`. Jormungandr trusts that the
value has the target type, of which the runtime checks at most the class, and lists the cast in the
[trust report](docs/soundness.md#the-trust-report) as an `unchecked cast`. Kotlin warns about these casts, except about a
cast inside a generic class to that class with its own type parameters. A cast to such a parameter that is `reified`
is not unchecked. It is unsupported, unless the static type of the operand is already a subtype of the target.

The annotation can mark an invariant type parameter of a final class that is not a value class, `expect` or `actual`:

```kotlin
class Box<@LawfulEquality E>(val a: E, val b: E) {
    fun has(e: E): Boolean {
        postconditions<Boolean> { it == (e == a || e == b) }
        return e == a || e == b
    }
}
```

A class type argument must have the same known equality as a function type argument. Jormungandr checks written type
references and the resolved types of accesses, including inferred constructor calls and types inside other type
arguments. A star projection such as `Box<*>` hides the argument and does not require proving equality of its bound.
An `as` or `as?` cast that names a non-star argument of such a class is accepted when the operand's static type is
already a subtype of the target or of its nullable form, as in a cast from `Box<Int>?` to `Box<Int>`; the runtime class
check does not establish a type argument. A cast to `Box<*>` is allowed. An unchecked cast is also accepted when each
such argument names a type parameter with `@LawfulEquality`, as in `cells[i] as Tree<E>` inside
`class Tree<@LawfulEquality E>`; it is an `unchecked cast` in the trust report. An unchecked cast to `Box<Int>` is
rejected, and so is one to a type parameter whose bound names `Box<Int>`, as in
`<@LawfulEquality T : List<Box<Int>>>`. Since the runtime check does not establish a type argument, the type argument of a
`reified` type parameter cannot name a non-star argument of such a class, even inside another type: with
`inline fun <reified T> safeCast(x: Any): T? = x as? T`, the calls `safeCast<Box<Int>>(x)` and
`safeCast<List<Box<Int>>>(x)` are rejected and `safeCast<Box<*>>(x)` is allowed. The library functions `arrayOf`, `arrayOfNulls`, `emptyArray` and
`toTypedArray` accept any such type. A constrained class cannot have subclasses or use its constrained parameter in a
supertype. Violations of these class rules, and the annotation on a property type parameter, are `INVALID_LAW`.

## Natural ordering

`@TrustedComparable` lets a function call the `kotlin.Comparable.compareTo` member on two values of the same
non-null type parameter with a `T : Comparable<T>` bound, or on values of type `T?` smart-cast to non-null.
This applies to explicit `compareTo` calls and to `<`, `<=`, `>` and `>=`, both in the function body and in
its specification. An inherited specification uses its author's opt-in; the overriding body uses its own.
Calls on a concrete type or on a `Comparable<T>` receiver retain their usual meaning.

The comparison is a stable `Int` for each pair of operands. Only its sign defines the order: two distinct
values may compare as zero, and swapping operands need not negate the exact `Int`. For `Byte`, `Short`, `Int`,
`Long` and `Char` type arguments the order is the numeric order, so `clamp(x, 1, 3)` on a generic `clamp`
gives the caller integer bounds. The verifier does not check that the implementations meet this contract; see
[Comparable ordering](docs/soundness.md#comparable-ordering).

## Floating point

This section describes operations without a [model that you supply](#external-specifications).
`Double` and `Float` values have an order but no arithmetic. Arithmetic (`+`, `-`, `*`, `/`, `%`, unary operators, `++`
and `--`), `compareTo`, numeric conversions, `isInfinite` and `isFinite` are uninterpreted functions: an operation on
the same values gives the same result, and nothing else is known about the result. They can be used in specifications and
`@Pure` functions, as can literals, comparisons and `isNaN`. Other library members, such as those of `kotlin.math` and
conversions to or from unsigned types, have no model.

`<`, `<=`, `>`, `>=` and `==` follow IEEE 754 when both operands are `Double`, or both are `Float`:

- A comparison with a NaN operand is false, so `x == x` and `x <= y || y <= x` do not hold in general. `x.isNaN()` is
  equivalent to `x != x`.
- The other values, including the infinities, are totally ordered, and `0.0 == -0.0`.
- A literal, or a literal with a minus sign, is not NaN and has its place in this order: `-1.0 < 0.5` holds.

The types that count are the declared ones, or their nullable versions after a null check. A comparison is uninterpreted
when an operand has a type parameter's type, a platform type or a smart cast from another type such as `Any`, or when it
mixes `Double` with `Float` or an integer. `compareTo` orders NaN and the zeros differently, so nothing relates
`x.compareTo(y) <= 0` to `x <= y`.

`coerceAtMost`, `coerceAtLeast` and `coerceIn` return NaN when their receiver is NaN. A bound on their result needs both
operands to be numbers:

```kotlin
fun cappedDose(dose: Double, cap: Double): Double {
    preconditions { !dose.isNaN() && !cap.isNaN() }
    postconditions<Double> { it <= cap }
    return dose.coerceAtMost(cap)
}
```

Kotlin has two equalities on these types, which are unrelated here:

- `a == b`, where `a` and `b` both have a static or smart cast type of `Double` or `Float`, compares primitive values.
- `a.equals(b)`, `==` where only one operand is known to be floating, and the comparison of a data class component
  compare boxed values. It is reflexive, but `0.0.equals(-0.0)` does not follow from `0.0 == -0.0`, nor the converse
  for NaN. A `@Pure` function cannot use it.

To state that a result is a particular value, use `equals`: `r.equals(half(x))`.

## Destructuring declarations

A destructuring declaration, `val (a, b) = x`, in a local declaration, a `for` loop or a lambda parameter, calls
`componentN` on its value, as does an explicit `x.componentN()` call. The `componentN` member of a data class, including
a library data class such as `Pair`, `Triple` or `IndexedValue`, reads the class's `N`th primary-constructor property,
and `component1` and `component2` of a `Map.Entry` read its `key` and `value`. The read has the static type of the
call: the components of a `Pair<Int, String>` are an `Int` and a `String`, and the key and value of an entry in a
`for` loop over a `Map<String, Int>` are a `String` and an `Int`. A read of a library property without a model reports
`OPAQUE_CALL` at the destructured name. Any other `componentN`, such as an operator member of a class that is not a
data class or an extension function, is an ordinary call.

## Types

A value has the facts of its Kotlin type: its class and whether it can be null. These types have no class of
their own:

- A type parameter has its upper bounds: inside `fun <T : Base> f(x: T)`, `x` is a `Base`. A cast `x as T` or
  `x as? T` gives only the erased bound that the JVM checks: with `T : A, T : B` for interfaces `A` and `B`, the
  result is an `A`.

  With `inline fun <reified T : Base>`, the JVM checks the type argument instead, which Jormungandr does not track. After
  `x is T` or `x as? T` succeeds, `x` is a `Base`; when it fails, nothing follows, unless `x` is not a `Base` or its
  static type is already a `T`. `x as T` may throw. The same holds for the component type in `x as Array<String>` and
  `x as? Array<String>`. In specifications and `@Pure` functions such a check is unsupported, unless the static type of
  `x` already decides it.

- `T & Any` is `T` without null.
- An intersection type, such as the `A & B` that a value of type `A` gets when smart cast to `B`, has every
  component type.
- An unsupported memberless anonymous object literal has its declared-supertype view.
- A captured type, such as the type of a read through a star projection, has its upper bounds: reading `value`
  from `Box<*>`, where `Box<T : Number>`, gives a `Number`.
- A Java platform type is its upper bound, which admits null: `String!` is `String?`, and the platform collection
  type `(Mutable)List<String!>!` is `List<String!>?`.

A supported memberless anonymous object literal has its own nominal class with its declared supertypes.

An `as` or `as?` cast, or a smart cast, is unsupported when the target type is a subtype of `MutableIterable`,
`MutableMap`, `MutableIterator` or `MutableMap.MutableEntry` and the operand type is not a subtype of any of them.
For example, `list as MutableList<Int>` for a `List<Int>` is unsupported: the value may be a view of a collection
that another path owns, as the result of `subList` is. This restriction does not apply to an `is` test alone.
An object literal that adds only overriding methods and private helper methods may also use a primary or secondary
constructor of an abstract class. Its result has the literal's non-null nominal type; the caller gets no facts about
its fields or the results of its overrides from construction. This fragment excludes methods with explicit specifications,
`@Pure` helpers and [unsupported captures](#inner-classes-and-anonymous-objects). Object literals with property declarations
are outside this construction fragment.
An object literal that implements one source interface and adds only such methods also has its own nominal type.
Its interface hierarchy must be available as source and must carry no observer family, interface laws or inherited
implementation obligations. The verifier models the result directly because the literal has no initialization beyond `Any()`.
Construction is unsupported when the abstract superclass has inherited implementation obligations that require a concrete subclass proof.
It is also unsupported when a superclass property is initialized directly with a lambda or anonymous function.

A read of a property of a source enum class gives one of the values its entries pass to it when the property is a
final `val` declared by a primary constructor parameter and every entry passes that parameter a literal or a
`const val` through the primary constructor. With `enum class W(val bits: Int) { A(32), B(64) }`, `w.bits` is `32`
with `w == W.A` or `64` with `w == W.B`. An entry that uses a default argument or a secondary constructor, or passes
any other expression, leaves the property an arbitrary value of its type. [docs/soundness.md](docs/soundness.md),
"Enum entry constructor values", states what this assumes.

## Preconditions and Postconditions

```kotlin
fun abs(x: Int): Int {
    preconditions { x > -2147483648 }
    postconditions<Int> { result ->
        result >= 0
        result == x || result == -x
    }
    return if (x >= 0) x else -x
}
```

A constructor may have a `preconditions` block over its parameters. A secondary constructor starts its body with the block.
For a primary constructor, the block is the first statement of the first `init` block of the class:

```kotlin
class Sized(var n: Int, var a: Array<Any?>) {
    init { preconditions { a.size == n } }
    @Law @Pure fun sized() = a.size == n
}

fun wrap(a: Array<Any?>) = Sized(a.size, a)      // verifies
fun grow(a: Array<Any?>) = Sized(a.size + 1, a)  // error: the precondition does not hold
```

The block cannot read `this`, including the properties of the object under construction. In the block of a primary
constructor, a property that the constructor declares, such as `n` and `a` in the example, stands for its parameter. All code of the construction assumes the conditions, including property initializers above the `init`
block. Constructor calls, `this(...)` and `super(...)` delegations, and calls of the generated `copy` of a data class
establish them before construction executes. The block does not run: unlike a `require`, it checks nothing in callers that
Jormungandr does not verify. Preconditions of an `object` or enum class are an unsupported construct.
A `postconditions` or `throwsOnlyIf` block that leads a secondary constructor's body or the first `init` block of a class, alone or
after the `preconditions` block, is an unsupported construct. So is a `preconditions` block that leads the first `init` block
of a class without a primary constructor. A specification block anywhere else in an `init` block has no contract semantics.

Multiple conditions are implicitly conjoined. The postconditions block receives the return value as its parameter.
A call on an instantiated generic receiver uses the member declaration's specification, with the class's type
parameters standing for the call's type arguments.

A condition is a single expression. Besides operators, it may use `if`, `when`, `?.`, `?:` and `as?` for their
values, and call `@Pure` functions and inline functions whose bodies are in the sources being compiled, together
with the lambdas passed to them. Inside such a lambda, a local can be declared and initialized once, and a
`return@label` can end the lambda as its last expression. Anything that needs a statement is reported as an
unsupported construct: loops, assignments to other variables, an `if` or `when` whose value is unused, and calls
to other functions. Supported standard-library scope functions are inlined as described under
Inline functions and default arguments.

### Context parameters

A context parameter (`context(c: C) fun f()`) is an ordinary parameter of its function. Specifications and
contracts may mention it like any other parameter, and it is shared unless annotated `@Unique` or `@Borrowed`.
A call passes the context arguments Kotlin resolves for it, including a caller's own context parameter or the
receiver of an enclosing `with(x) { }` or single-value `context(x) { }`. In the generated Viper method, the receivers come
first, then the context parameters, then the value parameters. Lambdas with context parameters follow the same
rule. Reading or writing a property passes the resolved context arguments to its accessor in the same order;
for a setter, the assigned value comes last.

### Setter contracts

A setter may start with `preconditions` and `postconditions<Unit>` blocks. A write to the property checks the
preconditions and learns the postconditions, as a call does:

```kotlin
class Buffer(tail0: Array<Any?>) {
    private var cached: Any? = null
    var size = 0
    var tail: Array<Any?> = tail0
        private set(value) {
            postconditions<Unit> { tail === value; size == old(size) }
            if (value !== field) { cached = null; field = value }
        }

    fun setTail(a: Array<Any?>) {
        postconditions<Unit> { tail === a; size == old(size) }
        tail = a                  // verifies
    }
}
```

These setters may not have a contract, and one that does is an unsupported construct:

- the setter of a property that can be overridden;
- with preconditions, the setter of a property that overrides another or belongs to a class that can be extended,
  since a write through a supertype would not check them.

`throwsOnlyIf` and `decreases` are unsupported constructs on a setter.

### Specifications beside a member

A member without a body, such as an abstract or interface member, takes its specification from a sibling function
annotated `@SpecOf` with the member's name. Any member may be specified this way instead of in its body.

```kotlin
interface Measure {
    @SpecOf("size")
    fun sizeSpec(limit: Int) {
        preconditions { limit > 0 }
        postconditions<Int> { r -> 0 <= r && r <= limit }
    }

    fun size(limit: Int): Int
}
```

The `@SpecOf` function is declared beside its target in the same class or interface, or in the same package for a
top-level `@ExternalFunction` or `@ExternalProperty` model. Its value parameter types, ownership annotations included, and positional
type parameters match the target; this picks the overload it specifies. For a property model it specifies the getter
and has no value parameters. It returns `Unit`. An extension receiver
is allowed for an external function or property model and matches the target's receiver type. Its body holds only a
`preconditions` block, a `postconditions` block, whose type is the target's return type, and a `throwsOnlyIf` block,
in this order; a property or `@Pure` target takes no `throwsOnlyIf` block. Its parameters stand for the member's parameters
by position. It is never converted, verified or called. A member has at most one `@SpecOf` function, none if its
body has a specification. Each violation, and a call to a `@SpecOf` function, is
reported as `INVALID_SPEC_OF`.

### External specifications

Use external specifications to describe declarations whose implementations are in compiled dependencies. Supply
ordinary Kotlin files as external specification inputs. `@ExternalSpec("package.Type")` on a model interface binds
its members to that dependency type. `@ExternalMember("name")` selects a different target member name.
`@ExternalFunction("package.function")` binds a top-level model function, including an extension function.
A model that you supply for a library function or property replaces the meaning that Jormungandr otherwise gives calls of it,
such as the meaning of `coerceIn`, the loop that `forEach` stands for or the exceptions that `hashCode` cannot throw. What this
document says about a library function or property holds for calls without such a model. A model of `getOrPut` replaces its meaning
only if the model has a specification.
`@ExternalProperty("package.property")` binds a top-level model property, including an extension property.
`@ExternalConstructor("package.Type")` binds a top-level, non-extension model function to one public constructor.
Its type parameters and bounds match the dependency class's in order. Its non-null result is that class's bound
model applied to the function's own type parameters in order, without projections or additional nullability.
Its value parameters match the constructor by count, type and vararg status. The result's `@Unique` annotation is
the model's ownership claim; a result without it is shared. Its contracts use the function-model machinery below.
A library constructor without such a binding, of a bound class or one with a bound supertype (such as
`LinkedHashMap()`), gives a shared object: nothing establishes the model's laws and observers for it, so calls on it
are unchecked library calls. The [primitive arrays](#primitive-arrays), such as `UIntArray`, which implements
`Collection`, are exempt: their constructors give unique arrays.
A library type that binds an observer of a bound supertype through its own members, such as `java.util.SequencedMap`,
has every observer of that supertype's model.

```kotlin
package models

import org.jetbrains.kotlin.formver.plugin.*

@ExternalSpec("external.library.Counter")
interface CounterModel {
    @Pure @Unique fun value(): Int
    @Law @Pure @Unique fun nonnegative(): Boolean = value() >= 0

    @Unique @Borrowed fun advance(step: Int): Int
    @SpecOf("advance") @Unique @Borrowed fun advanceSpec(step: Int) {
        preconditions { step >= 0; value() <= 2147483647 - step }
        postconditions<Int> { result -> result == old(value()) + step; value() == result }
    }
}
```

The model supplies the existing observer, law, ownership and contract machinery. Dependency types in client
signatures use the model's verification representation. Function-model bodies are placeholders; contracts come
from their leading specification blocks or a sibling `@SpecOf` holder. Property-model getter bodies are placeholders
too; a getter's contract comes from a `@SpecOf` holder. Model declarations are available during
analysis and removed before code generation. Application code references dependency declarations; references to
model declarations are compilation errors.

A member whose model owns its dispatch receiver (`@Unique`, or `@get:Unique` for a property) accepts any receiver,
and so does an extension whose model's extension receiver is `@Unique`. A
call whose receiver is owned gets the model's contract, observers and laws. A receiver is owned when it denotes at most
one path, which is not a field of a shared object, and every value it may produce is declared `@Unique`; a path rooted
at a local of inferred uniqueness counts when it is unique just before the call. A call on any other
receiver that is not an immutable view takes the unchecked path: it may throw, and its result is known only through its type, except that the
`size` of a Collection or a Map is at least 0, and that an extension whose model returns a `@Unique` result and
consumes no parameter (every `@Unique` parameter and receiver is `@Borrowed`), such as `map` or `filter`, gives an
owned result whose contents are unknown. Unless the model is `@Pure`, such a call may write the receivers and
arguments that it borrows, so what is known of the contents of those that the function owns is forgotten. Such a call is
reported as `UNCHECKED_LIBRARY_CALL`, and a specification cannot contain one. A class of the compiled sources that
implements the `size` of Collection or Map proves that its getter returns at least 0; a class that implements it with
a stored property, with a property whose getter is `@Pure`, or with a property inherited from a class where it does
not override that `size`, is an
unsupported construct, reported on the class. A parameter declared
`@Unique @Borrowed` gives the function's calls the model's contract. A member declared in source that owns its receiver
accepts only a unique one.

Bindings match callable kind, parameter and result types, generic parameters and bounds, extension receivers,
varargs, property mutability and suspend status. A `val` model may also bind a `var` with a private setter; only
its getter is bound. Model-interface types stand for their bound dependency types.
A model interface declares only functions and properties, and `@ExternalMember` appears only inside one.
Unresolved, incompatible, ambiguous and duplicate bindings are errors, each reported as `INVALID_EXTERNAL_SPEC` on
the model declaration; a module with any of them is not verified. Bundled and user specifications share this check.

A class declared in source with a modelled supertype, such as a class implementing `MutableMap`, is not modelled.
Its constructors give shared objects, as for a library class without a binding, so no `@Unique` local, parameter,
property or result can hold one, and calls of modelled members on one are unchecked library calls. Its own members are
converted with their own contracts, and are checked against the contract of each model member that does not own its
dispatch receiver ([Overrides](#overrides)). Its overrides must repeat the model's ownership of value parameters, extension
receiver and result, but not of the dispatch receiver. An override or inherited implementation of a model observer
need not be `@Pure`, and the class may implement a model observer by delegation.

External contracts, `throwsOnlyIf` conditions, purity, ownership and laws are trusted assumptions about the dependency's code. Jormungandr verifies
callers against them without proving the dependency's implementation. A call of a `@Pure` model has no exceptional
exit, so a `@Pure` binding asserts that the library function does not throw wherever the model's precondition holds;
bind a function that may throw on other inputs without `@Pure`, or with a precondition that excludes them. Audit each model against the exact
library version in the compilation classpath; a matching signature alone establishes no behavioral compatibility.
A binding to a declaration that Jormungandr verified in another module is reported as the warning
`EXTERNAL_SPEC_OF_VERIFIED_DECLARATION` on the model: the model's contract replaces the one Jormungandr proved. Jormungandr marks
each declaration it verifies with `@Verified` in the compiled output and reads that mark from the dependency. Only JVM
dependencies, whose class files keep the mark, are tested; a dependency that does not keep it gets no warning.
A contradictory specification would let every proof that assumes it succeed, so each compilation checks the
specifications it loads from `externalSpec` files for contradictions: the precondition of each model with a
specification, its postcondition given the precondition, and the laws each model interface declares together with
those it inherits. Each contradiction is the error `EXTERNAL_SPEC_VACUOUS` on its model. docs/soundness.md, "External
specifications", says which contradictions the check misses. The check goes through the verification cache. The bundled specifications are checked by the repository's tests instead of in each compilation.
The trust report lists the bindings and `throwsOnlyIf` conditions each verified declaration relies on (docs/soundness.md, "The trust report"). The bundled assumptions are the
sources indexed by `formver.compiler-plugin/plugin/resources/META-INF/formver/external-specs.list`.
They compile as part of the user's module, so they declare nothing public and raise no warnings: they compile under
explicit API mode and warnings as errors.
In a multiplatform compilation, specification sources belong to the common fragment that every other fragment depends
on, so their models apply in common and platform code alike. When the compilation has no single such fragment they
belong to the platform fragment, and a collection call in common code that needs the collection models is an opaque
library call.

### Overrides

A call to an open member is verified against the contract of the member the call names. Each override is checked
against the contract of every declaration it directly overrides: the overridden precondition must imply the
override's precondition, and the override's postcondition must imply the overridden postcondition. A declaration
without a specification has the precondition `true`, also in a library, so an override may require nothing that is not
always true there. A library declaration that an [external specification](#external-specifications) models has the
contract of its model, unless the model owns its dispatch receiver and so describes no class of the program. `old` in the
overridden postcondition refers to the state when the override is called. A failure is reported on the override,
naming the declaration whose contract it may not satisfy.

```kotlin
open class Base {
    open fun positive(x: Int): Int {
        preconditions { x > 0 }
        postconditions<Int> { result -> result > 0 }
        return x
    }
}

class Refining : Base() {
    override fun positive(x: Int): Int {
        preconditions { x >= 0 }                       // weaker: accepted
        postconditions<Int> { result -> result > 1 }   // stronger: accepted
        return 2
    }
}
```

A call or property access through `super`, as in `super.f()`, `super<I>.f()` or `super.p`, runs the named
supertype member on `this`, whatever overrides it. The call is verified against that member's contract; a member
without one gives the caller only its result type. `super` is an unsupported construct where `this` is under
construction, in a constructor or initializer, and in a lambda that is not inlined. A `super` access on a
`@Unique` receiver is an ownership error.

An override without a specification of its own has the specification of the declaration it overrides, and its body
is verified against it. When several declarations it overrides have one, it has none and must write its own.

The check runs when the override is converted. An implementation left unverified by the plugin's selection or by
`@NeverVerify` is trusted. Each class inheriting a contract-bearing implementation has a separate
obligation that verifies its body and contract refinements under that class's observer bindings, including an
implementation inherited from a superclass when the class adds an interface. This obligation checks the inherited
body even when its declaration has `@NeverVerify`. An abstract class carries this obligation for the implementations
that it inherits or forwards, and each of its subclasses carries it again. The constructors, property initializers and
`init` blocks of an abstract class are verified for the class itself, whether or not a subclass runs them.

An implementation without Kotlin source is checked too, from what is known about it. A member that a class inherits from a
library class has the contract of its external model. A member that Kotlin generates for a data or value class, such as
`component1` or `hashCode`, has only its result type:

```kotlin
interface PositiveHash {
    @SpecOf("hashCode") fun hashSpec() { postconditions<Int> { result -> result > 0 } }
    override fun hashCode(): Int
}
data class Point(val x: Int) : PositiveHash          // OVERRIDE_NOT_REFINING: write `hashCode` in the class
```

A member that a class forwards with `by` overrides that member of every other supertype. It is checked in each
class that has it, against every contract that it inherits, from the contract that the interface after `by` gives the
member:

```kotlin
interface Positive {
    fun f(): Int {
        postconditions<Int> { result -> result > 0 }
        return 1
    }
}
interface Plain { fun f(): Int }

class Forwarding(p: Plain) : Positive, Plain by p   // OVERRIDE_NOT_REFINING: p.f() may return 0
```

The delegate is an arbitrary object of that interface that nobody owns. A contract that depends on `this`, as
`result === this` or an observer in a postcondition does, says something about the delegate and not about the forwarding object, so
the check fails. It also fails for a member that owns `this`.

An inherited or forwarded member with a precondition is checked against the overridden declarations without a specification too: it may
not have a precondition that their callers do not know. A failure of any of these checks is reported on the class.

An object literal has no check of its own for the members that it does not declare. A literal that inherits or forwards a
member which must be checked against the contract of another of its supertypes is an unsupported construct:

```kotlin
open class Raw { fun f(): Int = -1 }
val positive: Positive = object : Raw(), Positive {}   // UNSUPPORTED_FEATURE: declare `f` in the literal
```

An `actual` function is checked against its `expect` declaration as an override is, because callers in common code know
only the `expect` declaration, which has no specification: the `actual` function may not have a precondition that is not
always true. A member that an `actual` class inherits, and a member of the class that an `actual typealias` names, has no
check against the `expect` member. Such a member with a precondition, or one that may throw where the `expect` member is
exception-free, is an unsupported construct, reported on the class or the type alias.

A `@Pure` function outside the observer mechanism cannot be open or override another; such a function, and a call to it,
is reported as an unsupported construct.

`@Synchronized` on a `@Pure` function or on the getter of a `@Pure` property is a `PURITY_VIOLATION`, since taking a
monitor makes writes of other threads visible. For the same reason a `@Pure` function may not read a property that is
`@Volatile` or has a `@Synchronized` accessor, even on an object it owns, or a Java field that is not final.

### Observers

An observer is an abstract `@Pure` function or `val` of an interface. A class implements it with a
`@Pure` function body or getter, declared in that class or inherited from a superclass. Open and abstract classes
may participate in the hierarchy, and subclasses may override observer implementations.
Property getters use the same binding, ownership-transfer and law encoding as function observers.
Use `@get:Unique` for a getter that reads mutable owned state.

```kotlin
interface Measure {
    @Pure val size: Int
    @Pure fun scaled(factor: Int): Int
}

class Fixed : Measure {
    @Pure override val size: Int get() = 1
    @Pure override fun scaled(factor: Int): Int = factor * size
}
```

These are reported as `INVALID_OBSERVER`:

- an override of an observer that is not `@Pure`;
- an observer implementation supplied by delegation;
- a class that implements an observer by inheriting a member that is not `@Pure` from a superclass, or with a member that
  Kotlin generates for a data or value class;
- a `@Pure` override of a member that is neither an observer nor an override of one;
- a `@Pure var`.

Observer domains are preconditions supplied by `@SpecOf` (see [Specifications beside a member](#specifications-beside-a-member)).
Calls must establish them, and implementations are checked under the inherited domain. An implementation's own
contract must refine the interface contract. Domain expressions use the same observer dispatch as other observations.

Observer bindings follow the object's runtime class. Interface and overridable class views use bodiless Viper
observer functions; an exact runtime-class fact connects a class view to its registered pure implementation.
A superclass view of a subclass does not expose the superclass's observer body as its runtime interpretation.
Permissions follow the `@Pure` encoding described in
[Pure functions and specifications](#pure-functions-and-specifications). On a shared interface receiver the result
is arbitrary. A consuming or borrowed ownership transfer between class views or between a class and an interface
preserves each observer's value from the pre-transfer snapshot. Function parameters are quantified over the
observer's domain, with the destination observer application as the trigger. Returning a borrowed view preserves
its current observations and runtime binding in the restored view. A bare interface view exposes no class-specific binding.

### Callable specifications

A `fun interface` has one executable abstract operation. Its ghost observers are zero-argument
`@GhostObserver @Pure` functions with the placeholder body `ghostObserver()`. Ghost observers have binary
annotation retention and can be called only in specification blocks or laws. A named class implements them
through the observer implementation and binding mechanism described in [Observers](#observers).
An interface cannot override a ghost observer.

```kotlin
fun interface CounterSpec {
    fun invoke(): Int
    @GhostObserver @Pure fun value(): Int = ghostObserver()
    @GhostObserver @Pure fun step(): Int = ghostObserver()
}

fun counter(start: Int): CounterSpec = CounterSpec {
    exposes(CounterSpec::class) { value() == start; step() == 1 }
    start + 1
}
```

`exposes` takes a class-literal specification token and a literal receiver lambda. It is the first statement
of a lambda SAM-converted to that exact interface. Each statement binds an observer on the block's receiver
with `observer() == expression`. Every ghost observer, including inherited observers, is bound exactly once.
Bindings on another receiver, binding values that read a parameter of the lambda, duplicate or missing bindings,
other operators and other statements are reported as `INVALID_EXPOSES`. The block does nothing at runtime; `ghostObserver()` throws if executed.

A literal lambda SAM-converted to a fun interface with ghost observers is lifted to a synthetic class. Its captured
values, receivers and `var`s are fields owned by the class's unique predicate. The lambda body is the class's `invoke`.
Leading `preconditions` and `postconditions` blocks after `exposes` define its own contract; with neither block,
it inherits the interface's `invoke` specification. The body is verified against that contract. The override
refinement check proves that it implements the interface contract under its observer bindings. Callers use the
interface contract. Each binding defines its observer on the class as the bound expression over the
captured state, so an observer follows the lambda's later writes to captured `var`s. The creation site constructs the
object and converts it to an owned value of the interface, carrying each observer's value across.

Creation-path conditions and creator preconditions whose free variables are captured `val`s and whose heap reads
are immutable become assertions over those capture fields in the synthetic class's predicate. Pure helper bodies
must also read immutable state; an abstract helper with owned arguments supplies no stable
creation fact, and neither does a function that [may read shared state](#pure-functions-without-a-body).
Bound variables in quantified facts stay local to the fact. The formula is finalized over all creation contexts
before emitting the synthetic constructor and predicate. The constructor requires that formula and returns initialized
fields with their permissions; folding at the creation site proves the capture assertions. The lifted body obtains
them by opening its owned predicate.

### Local functions and classes

A local function, and each member and constructor of a local class, is verified
as a declaration of its own. Capturing a delegated local is unsupported. A parameter or non-delegated `val` of an enclosing function that
it captures is known inside by its type and by the facts that hold where the
local function or class is declared: the enclosing preconditions and the path
conditions there whose free variables are captured `val`s or parameters and
that use only operators, built-in functions and type tests of types that the
local declaration's own program knows; facts that read fields or call other
functions are dropped. Every call runs
after the declaration and a
`val` does not change, so these facts still hold. When the declaration is
reached on several paths, the facts of one of them hold. These facts are
collected only when the declaration is in the body of a named function without
specified lambdas; elsewhere, such as in a lambda, accessor, constructor or
`init` block, a captured value is known by its type only. The body of a local
function, wherever it is declared, also knows the types Kotlin smart-casts a captured parameter, `val`
or receiver, or a path of member `val`s below one, to at the declaration.

A captured `var` is treated as for a lambda value ([Lambda values](#lambda-values)):
in the enclosing function, once the declaration of a function or class that assigns the `var` has been reached, every
read yields an arbitrary value of its type; before that, and when none assigns it, the `var` keeps its tracked
value. Inside the local function or class every read yields an arbitrary value
and writes are not kept.

A local function may capture a local the uniqueness checker inferred unique; as
for a lambda value, the local is shared from the declaration on, and inside the
local function it is shared.

A receiver of an enclosing declaration that a local function or class reads is
an arbitrary shared value of its type, the same at each read; no other facts about it
carry over from the declaration.

```kotlin
fun scale(n: Int): Int {
    preconditions { n > 0 }
    var calls = 0
    fun step(): Int {
        verify(n > 0)             // verifies: a precondition over a captured parameter
        calls = 1                 // not kept
        return n
    }
    val r = step()
    verify(calls == 1)            // fails: calls is arbitrary once step is declared
    return r
}
```

A contract of a local function or member that reads a captured value, a
`@Pure` local function or member that reads one, and a local function or class
that shares its name with another declaration in one program are reported as
`UNSUPPORTED_FEATURE`.

### Inner classes and anonymous objects

In a member or constructor of an inner class or anonymous object, the instance
of an enclosing class, read as `this@Outer` or as the implicit receiver of a
call or property read, is an arbitrary shared value of that class, the same at
each read in one body; no facts about it carry over from the object's creation.
A contract or `@Pure` member that reads an enclosing instance is reported as
`UNSUPPORTED_FEATURE`. Inside a local class, these receivers follow
[Local functions and classes](#local-functions-and-classes).

An anonymous object method can read a captured parameter or ordinary local `val` as
one shared value of its declared type and of the types Kotlin smart-casts it to at the
object's creation. The body also knows the types Kotlin smart-casts paths of member `val`s below a capture to there.
It assumes no other path condition of the creator.

A captured `val x by p` is supported when `p` is a shared value parameter and no `provideDelegate` call intervenes.
The method captures the delegate, not the result: each read calls `getValue` with its ordinary contract, effects and
possible exceptions. Other delegated local captures, local `var`s, callable reference aliases, and owned or borrowed
captures are unsupported. Contracts and `@Pure` methods cannot read captures.

A final delegated member of an anonymous object, such as `private val logger by lazy { ... }`, is not a lexical capture.
Its reads use the ordinary delegated-member rules. Checking a method body does not establish that the object's property
declarations or its construction can be verified.

### Interface laws

Declare a Boolean `@Law @Pure` interface member with a body to state a law. Laws have no value, type, extension,
or context parameters and cannot be overridden. Their bodies admit immutable locals, value operations, observers
on `this`, and `@Pure` top-level or companion helpers; assignments and mutable locals are rejected with
`INVALID_LAW`. Use `@Unique` when a law calls observers that require an owned receiver:

```kotlin
interface Sized {
    @Pure @Unique fun size(): Int
    @Law @Pure @Unique fun nonnegative(): Boolean = size() >= 0
}
```

Every interface has an abstract footprint predicate. Its ownership predicate contains that footprint, the runtime
subtype fact, and the conjunction of zero or more laws, including inherited laws. Observer functions require the
footprint; owned calls unfold the ownership predicate to supply it. An owned interface client can use the laws
without a separate precondition. Inheritance diamonds include each law once.
Implementation law harnesses prove inherited laws from the class's own ownership predicate, with its observer
bindings substituted. They check arbitrary legal representation states; a failure is reported on the class. Law declarations are specification bodies and have no standalone verification obligation.
A law that is rejected with `INVALID_LAW` is not part of any predicate: nothing is known from it and nothing is proved
for it, in its own declaration and in every function that uses the class or interface.

### Class laws

A class may declare `@Law @Pure` Boolean members with the signature and expression rules of interface laws.
Its unique predicate conjoins these representation invariants with its field permissions. A function that owns an
object knows the object's laws, and those of its superclasses, where it reads a field of the object and where it calls a
`@Pure` function that has a body and takes the object as `@Unique`. Observer calls in class
laws use the declaring class's implementation, including inherited bodies, expanded recursively to field reads.
Field reads and `@Pure` non-member calls retain their ordinary encoding. An observer without a visible body or a
recursive expansion is rejected with `INVALID_LAW` and a reason.

Class laws must hold wherever other code may reach an object through a shared path. A mutable field is **law-bound**
when its declaring class's own laws read it after observer expansion, or its declaration carries `@LawBound`.
A shared-path write to a law-bound field may break a law, but every law must hold again at each point where other code
may run or control may leave the function:

- a call of a function that is not `@Pure`, a constructor call, a call of a function object, and every point that forgets the `var` properties of
  shared objects ([Unique and shared paths](#unique-and-shared-paths)), such as an access of a `@Volatile` property;
- a `throw` and an operation that may throw, such as a cast or a write to an `Array<T>` that may throw an
  `ArrayStoreException` (see [Exceptions](#exceptions));
- the head of a loop, and the end of the function.

```kotlin
class Range(var low: Int, var high: Int) {
    init { require(low <= high) }
    @Law @Pure fun ordered() = low <= high
}

fun set(r: Range, low: Int, high: Int) {
    preconditions { low <= high }
    r.low = low                   // may break ordered()
    r.high = high                 // restores it; a call between the writes would fail
}
```

A law that does not hold there reports `VERIFICATION_CONDITION_NOT_ESTABLISHED` with the law and the write. After such a
point the law of every shared object is known again. In a contract it is known of the parameters and the result; of an
object reached through another one, if the body also uses that object, or for an argument that a `@Pure` function relies on
and that the contract reaches through stored properties and elements of held arrays. The declaration of the array must give
the class of its elements, as in `Array<Node>`, or the contract must check it with `is`; a type argument, as in `Cell<Node>`
for an `Array<T>`, does not count. Between a write and the next such point, nothing is known of the
laws of the written object, or of an object that may be the same one; `other !== r` separates two objects.

This holds for a law that reads a `var` or an element of a [held array](#held-arrays), reads only `var`s that its own class declares, takes no part of its object as a
`@Unique` argument, and belongs to a class whose superclasses, except `Any` and the abstract collection classes of
`kotlin.collections`, such as `AbstractMutableList`, are source classes with construction code that
uses `this` only to access stored properties. Other laws are not known for shared objects. A shared-path write to a law-bound field is rejected with
`UNSUPPORTED_FEATURE` where such a law, or one that Jormungandr cannot see, may read the field:

- the field's class or a class below it is open or abstract, unless it is sealed;
- a law of a subclass reads the field;
- the field carries `@LawBound`, which protects storage without asserting a law, or has a custom setter. The write may
  be a call of the setter or the setter's own write to `field`;
- the class is an `object`, an enum or `@Manual`.

In a class that extends an abstract collection class, the constructor proves the laws, and every override may rely on them
when library code calls it: the laws are proved before each call that may run library code. Jormungandr assumes that the
constructors of these library classes do not use `this`, and the trust report lists the class as a `library superclass`.
The constructor of any other library class may call an override before the laws hold, so a law of a class that extends one
is not known for shared objects.

The rules apply to nested owned children according to the child's field declaration. A class law may not read a
property with accessor methods, which is an open property or a `var` with a custom setter, nor one that is `@Volatile`
or has a `@Synchronized` accessor; such a read produces `INVALID_LAW`.
A class law may read its own fields and inherited `val` fields. It may read an inherited `var` only if that field
is law-bound in its declaring class; other inherited `var` reads produce `INVALID_LAW` with a pointer to this
section. A law may not read a `var` property, or an element of a held array, of another object that the class does not own, directly or through a
`@Pure` function, and it may read one of an object that the class owns only if the `var` carries `@LawBound`; other such
reads produce `INVALID_LAW`. A `@Pure` function that takes an object without `@Unique` reads it as one that the class does not
own. This protection applies across superclass and subclass views.

Constructor initialization has two phases. Phase one lasts until Kotlin definite assignment establishes every
property of the declaring class. During this phase, construction may initialize backing fields and read its own
stored properties that every path has already assigned, as in `class C(var a: Int, val b: Int) { var sum =
a + b }`. An assignment or a read by name in this phase reaches the backing field only when no subclass or enum entry
can override the property and the accessor it would run, the setter or the getter, is the default one. It may not
otherwise read, assign, pass, capture, or call on `this`. After definite assignment, own-field reads and writes, checks, local computation,
and calls without `this` or a member reference may execute before establishment. The proof establishes the
declaring class's laws without assuming them at the first exposure of `this`, or at constructor end, whichever
comes first. Throws before establishment are abnormal exits. After establishment, ordinary ownership operations
preserve the constructed representation. In a non-escaping constructor, phase-two `this` is unique.
During construction, an open class, or an enum class with an entry that has a body, may call on `this` only members
that no subclass or entry overrides and whose code has source. The bodies and default arguments of those members,
including defaults declared by the members they override, are held to the same rule. It may not pass `this` to
another function, call an extension on it or construct an inner class with it.

Constructor proofs allocate fresh field permissions, execute delegated construction, evaluate superinterface delegates,
and execute property initializers and init blocks in declaration order. Secondary constructors execute phase-two bodies after delegation.
When delegation targets a library superclass, the constructor proof evaluates the supplied arguments in call order,
including their checks and exceptional exits. It does not execute the library constructor body: the fields of that
superclass and its ancestors, except `lateinit` fields, are assumed to hold values of their declared types.
The library constructor may keep the arguments, change every shared object and throw. It changes nothing if its class is in
`kotlin`, `kotlin.collections`, `java.lang` or `java.util`, its parameters are primitive values and strings, and it cannot
use `this`. It throws nothing if, in addition, its class is `Any`, `Enum`, a `Throwable` or an abstract collection class, or if
it is `ArrayList()`.

In these four packages, the constructor of a `Throwable` can use `this` only by calling an override of `fillInStackTrace`,
that of `Any`, `Enum` or an abstract collection class cannot use it, and that of another class can use it by calling any override. A
superinterface delegate counts as an override of every member. The constructor of any other library class can use `this`.
A class whose library superclass constructor can use `this` gives shared objects. Its construction, that of its source superclasses
included, treats `this` as shared: it reads a stored `var` like that of any shared object, and owns nothing that `this` stores.
The returned representation and its opened-predicate description include the invariants. A violating proof reports
`VERIFICATION_CONDITION_NOT_ESTABLISHED` naming the law. Delegated properties and explicit backing fields in law-bearing classes are rejected with `INVALID_LAW`.

A construction-discipline violation is reported with its reason: `INVALID_LAW` for classes with own or inherited
class laws, and `VERIFICATION_SKIPPED` for other classes. Callers of such a constructor still assume the class laws.

Unfolding an owned class receiver exposes its invariant to the member body. Every refold proves the invariant,
including refolds for calls and control-flow joins. On member exit, a retained unique receiver with class laws is
refolded even when the receiver is consumed rather than borrowed. Ownership transfers prove the invariant before
moving the representation. An invariant violation reports `VERIFICATION_CONDITION_NOT_ESTABLISHED` naming the law.

For an owned receiver, a concrete observer's function definition reads its pure body under an unfolding of the
class's unique predicate. The interface-law harness connects the invariant's expanded field expression to the
concrete observer through that definition. It proves inherited interface laws from the class invariant without
an additional observer axiom.

### Held arrays

A class law may index an array that a property of its own class holds, as in `buffer[0]` or
`forAll<Int> { (0 <= it && it < buffer.size) implies (buffer[it] != null) }`. Such a property is declared `@Unique` with
an array type, is final without a custom getter or setter, and belongs to a class that is not a data or value class. Its
array is *held*: it stays in that object until the property is assigned another one.

```kotlin
class Node(val buffer: @Unique Array<Any?>) {
    init { require(buffer.size == 1 && buffer[0] != null) }
    @Law @Pure fun filled() = buffer.size == 1 && buffer[0] != null
}

fun first(items: @Held Array<Any?>): Any? {
    preconditions { items.size > 0 }
    return items[0]
}

fun use(node: Node, x: Any) {
    node.buffer[0] = x       // the law is proved again before other code runs
    first(node.buffer)
}
```

A held array can only be indexed, asked for `size`, `indices` or `lastIndex`, copied from with `copyInto`, `copyOf` or
`copyOfRange`, or passed to a `@Held` parameter; any other use is `INVALID_HELD_ARRAY_USE`. An element is written only as
`node.buffer[i] = v`. A held property takes only a unique array (`UNIQUENESS_MISMATCH`), also where the function does not own
the object, and the local that held the array cannot be used afterwards (`INVALID_MOVED_ACCESS`). `@Held` marks an array parameter, not `@Unique`, of a final function that is not inline, `@Pure` or
an override (`INVALID_HELD_ANNOTATION`). Such a parameter is read-only, and its argument and default value are each a held
property or another `@Held` parameter (`INVALID_HELD_ARGUMENT`).

For shared objects, a law over elements follows the rules of [class laws](#class-laws): a write to an element may break
it until other code can run. It is not known for them when it also reads elements in another way, such as through a
helper function, when a held array it reads is nullable, or when a subclass declares it over an inherited array. A
function that does not itself index or copy a held array of a class of elements does not get the law's facts about
arrays of that class. See `docs/soundness.md`, "Held arrays".

Each `@Unique` array property of a class with an [owner mark](#owner-marks) is a held property too, whether or not a law
reads its elements.

### Owner marks

An owner mark says who may still change a shared object in place. A builder keeps a token object and gives it to the nodes
that it creates. While the builder holds the token, it may change these nodes; when it takes a new token, they are frozen.

```kotlin
@OwnerToken class Ownership

class Node(var bits: Int, val cells: @Unique Array<Any?>, @OwnerMark val ownedBy: Ownership?)

class Builder(var root: Node) {
    var ownership: @Unique Ownership = Ownership()

    fun build(): Node {
        postconditions<Node> { result -> frozen(old(ownership)) }
        ownership = Ownership()     // every node with the old token is frozen
        return root
    }
}

fun setBits(node: Node, owner: Ownership) {
    preconditions { live(owner) }
    if (node.ownedBy === owner) node.bits = 1
}
```

`@OwnerToken` marks the token class. A `@Unique var` of that type in a class is its *token slot*. `@OwnerMark` marks the
property that holds an object's token or `null`; verified code never assigns it, even when it is a `var`. In
specifications:

- `live(token)`: the token is in the token slot of some object now. A token read from a slot is live.
- `frozen(value)`: the owner mark of `value` is `null` or not live. A value without an owner mark is frozen.

Both speak of the current state. They may be used in the contract of a function that is not `@Pure`, in `verify` and in
loop invariants, and are `UNSUPPORTED_FEATURE` in a `@Pure` function, a termination measure and code that runs. A law that uses one is
`INVALID_LAW`. A call may replace a token, so `live(token)` and `!frozen(value)` are forgotten wherever other `var` properties of
shared objects are, and so is `frozen(value)`; state it in the contract or loop invariant that needs it.

Two obligations report `VERIFICATION_CONDITION_NOT_ESTABLISHED`:

- A write to a `var` of an object with an owner mark, or to an element of an array it holds, needs an object that is not
  frozen. The test above proves this.
- Where other code may run, whatever an object with an owner mark stores, itself or in a held `Array`, is frozen or has the
  same mark. For a value of a type that may have a mark, such as `Any`, `frozen(value)` is the usual precondition.

An object of a class with an owner mark or a token slot is shared from its creation, so its constructor gives no
`@Unique` object. A token slot takes only a unique token (`UNIQUENESS_MISMATCH`), so a token that was replaced cannot return.
`INVALID_OWNER_MARK` reports:

- `@OwnerToken` on an interface, an object, an enum or a value class;
- an owner mark that is not of a token class, is `@Unique`, or is assigned, or that is declared outside a class or in an anonymous
  object; several owner marks or token slots in one class;
- a nullable token slot;
- a class with an owner mark or a token slot that is open, local, inner, a data or value class or `@Manual`, or whose
  construction uses `this` for more than access to stored properties. A class with an owner mark has no superclass;
- a stored property of a class with an owner mark, or a token slot, that is late-initialized, delegated, `@Volatile`, synchronized, an
  override or has a custom accessor, and a nullable `@Unique` array in a class with an owner mark;
- a `@Manual` stored property of a class with an owner mark, and a `@Manual` token slot;
- a `@Unique` type of such a class, a `@Unique` member function in it, and a reference to its constructor.

See `docs/soundness.md`, "Owner marks".

## Loop Invariants

```kotlin
fun sumUpTo(n: Int): Int {
    preconditions { 0 <= n && n <= 1000 }
    var sum = 0
    var i = 0
    while (i <= n) {
        loopInvariants {
            0 <= i && i <= n + 1
            0 <= sum && sum <= i * 1000
            sum + sum == i * (i - 1)
        }
        sum += i
        i++
    }
    return sum
}
```

Arithmetic in invariants is checked (see Integer arithmetic), so the invariants bound `i` and `sum` to show that
`i * (i - 1)` stays within `Int`. The same bounds make `sum += i` and `i++` exact.

The rules are as follows:
- Loop invariant must hold when the loop is entered.
- The loop body may assume the condition holds.
- Loop invariant must hold after each iteration.
- Loop invariant must hold when the loop is exited by `break`, and when it is exited because the condition fails.
  When the condition has side effects, as in `while (i++ < n)`, the invariant is checked where the condition is
  evaluated rather than where it fails: code after such a loop knows that the invariant held before the last
  evaluation of the condition.
- Code after the loop may assume the condition fails.
- Of the properties of unique objects the loop reads or writes, including through functions and lambdas inlined into
  it, code after the loop knows only what the invariant says. What was known about the other unique objects still
  holds.
- A non-nullable `Array<T>` or [modelled primitive array](#primitive-arrays) that the condition and body use only to
  read elements or the size, or as an argument of `@Pure` calls, keeps its contents: the body and the code after the
  loop know what was known about its elements when the loop was entered. Any other use, such as writing an element,
  passing the array to a function that is not `@Pure`, or assigning it, leaves only what the invariant says.

A `for` loop over an `Int` progression written with `until`, `..<`, `..` or `downTo`, optionally followed by
`step`, or over `indices` of a `String`, an `Array<T>` or a [modelled primitive array](#primitive-arrays), which is `0 until` its length or size,
puts its `loopInvariants` at the start of its body:

```kotlin
fun fill(arr: @Unique @Borrowed IntArray, v: Int) {
    postconditions<Unit> {
        forAll<Int> { k -> (0 <= k && k < arr.size) implies (arr[k] == v) }
    }
    for (i in 0 until arr.size) {
        loopInvariants {
            forAll<Int> { k -> (0 <= k && k < i) implies (arr[k] == v) }
        }
        arr[i] = v
    }
}
```

The ends and the step are evaluated once, before the loop. In the invariants, the loop variable holds the value of
the coming iteration, and after the last iteration the value one step past it; it stays at the start when the
range is empty. When the value one step past the last element is not an `Int`, as in `for (i in 0..Int.MAX_VALUE)`,
the loop leaves after the last iteration without stepping, as Kotlin does, and the invariants are not checked after
it. The body may assume the variable lies within the range. A step that is not positive throws.

A `do`-`while` loop runs its body once, then again while its condition holds; `continue` goes to the condition,
which may read the body's local variables. Its `loopInvariants` lead the body. They must hold when the loop is
entered, after every run, the last included, and when the loop is exited by `break`. Code after a loop that its
condition ends may assume the condition fails.

```kotlin
fun countTo(n: Int): Int {
    preconditions { 1 <= n && n <= 100 }
    var i = 0
    do {
        loopInvariants { 0 <= i && i <= n }
        if (i < n) i++
    } while (i < n)
    verify(i == n)
    return i
}
```

A `for` loop over a `String` or `ByteArray` evaluates its subject once and reads each element at the start of its
iteration. With the standard iterator operations and no user models for them, the body may start with `loopInvariants`.
The loop variable is not in scope in the invariants. `loopInvariants<Char> { seen -> ... }` for a string and
`loopInvariants<Byte> { seen -> ... }` for a byte array bind `seen` to the sequence of elements read in completed
iterations, including those that ended with `continue`. Its size is the next index.

A `loopInvariants` call is an `UNSUPPORTED_FEATURE` where it does not lead one of these:
- the body of a `while` or `do`-`while` loop, or of a `for` loop described here;
- a lambda passed to a collection template (Collection iteration);
- a lambda that a loop of an inline function runs, as described next.

### Loops of inline functions

A caller states invariants for the loops of an inline function at the start of the lambda it passes:

```kotlin
inline fun Int.forEachOneBit(body: (mask: Int, index: Int) -> Unit) {
    var rest = this
    var index = 0
    while (rest != 0) {
        val mask = rest and -rest
        body(mask, index)
        index++
        rest = rest xor mask
    }
}

fun countBits(bits: Int) {
    var count = 0
    bits.forEachOneBit { _, _ ->
        loopInvariants { 0 <= count && count <= 100 }
        if (count < 100) count++
    }
    verify(0 <= count, count <= 100)
}
```

The invariants belong to every loop between the call and the lambda: each loop of the inline function whose condition or
body runs the lambda, directly or through another inline function. They are added to the invariants that the loop has of
its own.
- When such loops are nested, the invariants must hold at each of them, so also when an inner loop is entered and left.
- When several such loops follow each other, the invariants must hold at each of them.
- A loop that does not run the lambda does not get them, and neither does a loop of the caller around the call.
- A call of the lambda outside such loops, as before the first iteration, neither checks nor assumes them.

At each of these loops they must hold where [the invariants of the loop itself](#loop-invariants) must: when it is
entered, after each iteration, and when it is exited by its condition or by `break`. `return@forEachOneBit` ends only the
lambda, so the iteration goes on. Leaving the loop from the lambda in another way, by a `return` from the caller, by a
`break` or `continue` of a loop around the call, or by an exception, does not check the invariants, and the code reached
knows only what held where the lambda was left.

The invariants may mention what the caller can name where it writes the lambda: its variables, parameters and `this`, and
the properties and elements it may read there. They cannot mention the variables of the inline function. The lambda's
own parameters and receiver have no value when a loop is entered, so reading them is an `UNSUPPORTED_FEATURE`, as are
`loopInvariants<E> { prefix -> ... }` and `decreases`. A lambda that the inline function passes on to a collection template as
it is follows the rules of the template. A property path that the inline function borrows, such as `h.counter` in
`f(h.counter) { ... }`, cannot be read in the invariants; that is reported as unsupported ownership.

## Universal Quantification

Use `forAll<T>` for quantified formulas:

```kotlin
fun example(arr: @Unique @Borrowed IntArray): Unit {
    preconditions {
        forAll<Int> { j ->
            (0 <= j && j < arr.size) implies (arr[j] > 0)
        }
    }
    // ...
}
```

The `implies` infix operator is provided for convenience (`a implies b` ≡ `!a || b`).

### Triggers

A quantifier without `triggers()` gets its triggers inferred by Viper, unless
its body contains `old(...)` or applies a function to its own result on the
bound variable, as `eval(t, eval(u, x))` does. In the second case Viper would
also use the inner call, whose value can fire the quantifier again without end.
With `old`, Viper's inference tends to keep only the term under `old`, so the
quantifier fires only where the old value is already known, and a fact about the
current state at a new index cannot use it. For either quantifier Jormungandr derives
the triggers itself: each largest current-state term that mentions the bound
variable and is built only from property reads, array element reads, sizes and
function calls becomes a trigger. In

```kotlin
forAll<Int> { k -> (0 <= k && k < arr.size && k != i) implies (arr[k] == old(arr[k])) }
```

the trigger is `arr[k]`. A term whose index is arithmetic, such as `arr[k + 1]`,
cannot be a trigger, so `forAll<Int> { k -> arr[k + 1] == old(arr[k]) }` has no
current-state trigger to derive and keeps the inferred `old` one; write
`triggers(...)` for it when a caller needs it.

The second case covers only one function applied to its own result, in the same
argument position. A quantifier that passes the bound variable through two
different functions, such as `f(t, g(u, x))`, keeps the triggers Viper infers.
If `g` returns a value of the type of `x`, that quantifier can also fire without
end and time out; write `triggers(f(t, g(u, x)))` for it.

A derived trigger fires only where a caller names the current term. A caller
that makes two calls in a row, or compares the entry value with a direct read of
the storage, names only the entry value, so a frame over a `@Pure` observer that
such callers use lists both terms: `triggers(elementAt(i), old(elementAt(i)))`.
`language/user_invariants/observer_frame_triggers.kt` shows the difference.
Triggers matter only where a quantifier is assumed; on a quantifier that is being
proved, in a `verify` or in the function's own postcondition, they have no effect.
A trigger never changes what a quantifier states: a poor choice makes a proof fail
or time out, and cannot make a false claim verify.

You can specify triggers explicitly; explicit triggers replace both the derived
and the inferred ones:

```kotlin
forAll<Int> { x ->
    triggers(x * x)  // Single trigger
    x * x >= 0
}

forAll<Int> { x ->
    triggers(x * x, x + 1)  // Multiple triggers
    x != 0 implies (x * x > 0)
}
```

Each argument to `triggers()` becomes a separate trigger. This differs from Viper syntax where you can group multiple expressions in a single trigger; currently Jormungandr only supports simple (single-expression) triggers.

## Ownership

Jormungandr reasons about mutable heap data through ownership. A value is either
*unique*, meaning one path owns it, or *shared*. Default `val` properties are
immutable and need no annotations. So is an abstract `val` of a sealed class or interface when every class below it
implements it with a default `val` that nothing overrides. A `var` property, or a primitive array or `Array<T>` element,
is read and written for real only through a unique path.

### Annotations

`@Unique` and `@Borrowed` annotate types, so they are written on the type:
`n: @Unique Node`, `fun f(): @Unique Node`, `var next: @Unique Node?`,
`fun @Unique Node.e()`. On a member function they describe the dispatch
receiver `this`: `@Unique @Borrowed fun track(line: String)`. A member bound by an external
specification accepts any receiver; see [External specifications](#external-specifications).

A final member extension that never mentions the `this` or `super` of its class, in its body, specifications or default
arguments, takes nothing of that `this`, whatever its annotations say. A member can therefore lend an owned field to
it: `out.encode(n)` with `private fun (@Unique @Borrowed Sink).encode(n: Int)`. An extension that is open, overrides
another, declares a class or mentions the class's `this` or `super` takes it as annotated, and lending it a `@Unique` field of
the same object is an overlapping argument.

| Site | Annotation | Meaning |
|:-----|:-----------|:--------|
| parameter or extension receiver | none | Shared. The function owns nothing. |
| parameter or extension receiver | `@Borrowed` | Shared, and the function may not store, return or capture the value. |
| parameter or extension receiver | `@Unique` | The caller hands the value over. The argument cannot be used after the call. |
| parameter or extension receiver | `@Unique @Borrowed` | The function owns the value during the call and gives it back. |
| function result | `@Unique` | The caller receives ownership of the result. |
| `var` or `val` property | `@Unique` | The object owns the property's value whenever the object itself is owned. |
| local | `@Unique`, or inferred | The local owns its value. |
| dispatch receiver `this` | on the member function: none, `@Borrowed`, `@Unique` or `@Unique @Borrowed` | As for a parameter. |
| class | `@Manual` | Permissions for the class are folded by hand. |
| `@Pure` function parameter or `this` | `@Unique` | Borrowed, as `@Unique @Borrowed`. |

```kotlin
class Node(val value: Int, var next: @Unique Node?)

fun consume(n: @Unique Node) { }
fun inspect(n: @Unique @Borrowed Node) { }
fun make(v: Int): @Unique Node = Node(v, null)
```

An inferred local is unique exactly when its initializer is a unique path or a
call to a function returning `@Unique`, until it is used as a shared value (see
[Inferred locals](#inferred-locals)). A constructor call does not count, so
a fresh object that should be owned needs the annotation:

```kotlin
val a = make(1)                   // unique
val b = Node(2, null)             // shared
val c: @Unique Node = Node(3, null)  // unique
```

A property declared without a type at the top level or in an `object` is
shared, whatever its initializer, since any function can reach it. `@Unique`
written on its type makes it owned, and its moves are checked as for any
unique path.

A constructor call gives a shared object, and no facts about its fields, when the class lets `this` escape
while it is constructed. That happens when a constructor body, an `init` block
or a property initializer, of the class or of a superclass, uses `this` in executable code other
than to read or write a field, to pass it to a `@Borrowed` parameter, or to
call a member that borrows `this` (`@Borrowed`, `@Unique @Borrowed` or
`@Unique @Pure`): for example, it calls an unannotated member function, reads
an open property or one with a custom getter, stores `this`, or captures it in
a lambda that is not inlined. It also happens when the constructor of a
library superclass can use `this` (see Class laws). Such a class compiles as usual, but its objects
cannot be owned:

```kotlin
class Parser(first: String) {
    private var depth = 0
    init { track(first) }        // member call on `this`
    private fun track(s: String) { depth += s.length }
}

val p: @Unique Parser = Parser("x")  // error: the construction of 'Parser' calls member 'track' on 'this'
```

During non-escaping construction, initialized stored unique fields are owned paths.
Construction phases and `this` ownership are described in Class laws. A final `@Unique @Borrowed` or
`@Unique @Pure` member may borrow the phase-two receiver.
A constructor call gives the type facts of every field. It also gives the value a parameter stores in a property,
unless construction code assigns that property or, for a `var`, uses `this`
other than to read or write a field. An argument stored in a `@Unique`
property keeps what the caller knew about it only when the constructor carries
no class laws, construction code neither reads nor assigns that property, and
uses `this` only to read or write fields.

The values of the `var` properties are also known where the call stores the new object as a shared one, returns it or passes it to a parameter that
does not own it, unless the call is a branch of a conditional there.

`@Unique` on a value type (a signed or unsigned integer type, `Boolean`, `Char`,
`String`, `Unit`, or their nullable forms) is rejected, since such values own nothing.

`@Borrowed` on a parameter of a function type, as in
`var onClose: ((@Borrowed Event) -> Unit)?`, admits only functions that do not
store, return or capture that argument. `null`, and any expression of type
`Nothing` such as a `throw`, holds no function and is accepted wherever a
function type is expected, whatever its annotations.

### Unique and shared paths

A unique path starts at a local, a parameter or an owned receiver. Outside
construction, a property of a shared `this` or of a call result, and a
top-level property, is shared, even when it is `@Unique` or takes uniqueness
from its initializer: a member call on it whose model owns its receiver is the
opaque library call, and its `var` properties and array elements are shared.

Through a unique path, the verifier tracks `var` reads and writes for that object alone. Through a shared path, a
`var` property of a source class keeps its value until a write to the same property, which may be through an alias, or
until code that may change it: a call, a constructor call other than one that [only writes new objects](#frames-of-shared-objects), a lambda call, an access through a shared path of a
property that is `@Volatile` or has a `@Synchronized` accessor, an access of a property that has a custom getter,
can be overridden, is delegated or belongs to a library, a write to a property that has a custom setter, an access of a
Java field that is neither final nor `modCount` of `java.util.AbstractList`, or a point where an owned object other than an
array, or a list or iterator of a library type with a model, may become shared. A setter's own
write to `field` is a write to the property. Calls to `kotlin`, `kotlin.math`, `kotlin.ranges` and `kotlin.text` functions over
primitive values and strings change nothing, and neither does creating a primitive array from its size alone, as in
`ByteArray(n)`. Reads of the size of an array, a string or an owned collection and of
`Pair`, `Triple`, `IndexedValue`, enum and progression properties change nothing. A loop keeps only what its
invariants state. This assumes that the program has no data race on the property; the trust report lists the
assumption.

The elements of a shared [primitive array](#primitive-arrays) with an element model and of a shared `Array<T>` keep
their values in the same way, until a write to an array of the same class that may be the same array. `a !== b` says
that two arrays are different. Elements that `copyInto`, `copyOf`, `copyOfRange` or a spread copies out of a shared
array are known only in a function whose body or contracts, or the contracts of a function it calls, also read an element
of a shared array of the same class by index or search such an array.

A write through a receiver that is not a path itself but may denote an owned object, as in `(if (c) a else b).n = 0`
with a unique `a`, is `UNSUPPORTED_OWNERSHIP`. This covers array element writes, `fill`, a `copyInto` destination and
`StringBuilder` updates too. Lending such an expression to a `@Borrowed` parameter that is not `@Unique`, or to a
function value, forgets the `var` properties and array elements of every object it may denote.

A library call that cannot run code of the program keeps what the caller knows about shared `var` properties and array
elements. A `catch` may lose it. These include `iterator()` on an array, and calls such as `add`, `isEmpty`, `iterator` and `next`
on a list or iterator that is known to come from the library: a `val` that is initialized by `mutableListOf`, or by the
iterator of an array or of such a list. A parameter or a `var` may hold an implementation of the program, so a call on it forgets.

A `@Volatile` property, a `var` with a `@Synchronized` getter or setter and a delegated, library or interface property
read through a shared path is arbitrary.
Shared `var` writes follow the law-bound field rule in Class laws.

A contract, `verify` or loop invariant may read a `var` property of a shared object and an element of a shared array.
A callee's postcondition, with its [`changes` clause](#frames-of-shared-objects), is all that its caller knows afterwards about shared
`var` properties and array elements, unless the callee is a constructor that [only writes new objects](#frames-of-shared-objects):

```kotlin
class Counter(var n: Int)

fun bump(c: @Unique @Borrowed Counter) {
    preconditions { c.n < Int.MAX_VALUE }
    postconditions<Unit> { c.n == old(c.n) + 1 }
    c.n = c.n + 1                 // verifies
}

fun reset(c: Counter) {
    c.n = 0
    verify(c.n == 0)              // verifies
}

fun move(from: Counter, to: Counter, k: Int) {
    preconditions { from !== to; from.n >= k; k >= 0; to.n <= Int.MAX_VALUE - k }
    postconditions<Unit> {
        from.n == old(from.n) - k
        to.n == old(to.n) + k
    }
    from.n = from.n - k
    to.n = to.n + k               // without `from !== to`, the postcondition fails
}
```

```kotlin
fun swap(a: Array<Any?>, i: Int, j: Int) {
    preconditions { 0 <= i && i < a.size; 0 <= j && j < a.size }
    postconditions<Unit> {
        a[i] === old(a[j])
        a[j] === old(a[i])
        forAll<Int> { (0 <= it && it < a.size && it != i && it != j) implies (a[it] === old(a[it])) }
    }
    val saved = a[i]
    a[i] = a[j]
    a[j] = saved                  // verifies
}
```

A `throwsOnlyIf` condition reads the property as it was on entry. An `exceptionalPostconditions` block reads it as it
is when the exception leaves, and `old` in the block reads it as it was on entry.

These reads are rejected with `UNSUPPORTED_OWNERSHIP`: in a `@Pure` function or its contract, except as
[Pure functions and specifications](#pure-functions-and-specifications) allows, in `decreases`, in the
contract of a `@Synchronized` function, in a postcondition on a parameter that the function consumes, through the
variable of a quantifier over references, and through a receiver that is neither a variable, a property nor an array element, such as
`(if (c) a else b)[0]`.

An owned array keeps its known elements when it becomes shared. When a call lends it to a `@Borrowed`
parameter that is not `@Unique`, the callee's contract reads those elements, and the caller knows afterwards what the
callee's postcondition says about them. After such a loan to an inline function its elements are unknown.

After a call that passes an owned value to a `@Borrowed` parameter, the
caller forgets what it knew about that value's `var` properties, since the
callee may have written them. A function-type parameter can only be
`@Borrowed`, so a call of a function object forgets this for every owned
argument.

### Frames of shared objects

`changes(...)` in a `postconditions` block lists the existing shared objects that a function may change. A caller then keeps
what it knows about the `var` properties and array elements of all others, and about the tokens that they hold ([Owner marks](#owner-marks)). `changes()` says that no existing object changes. Without the clause, a
call may change every shared object, unless it is a constructor call that only writes new objects, as described below, or a call that
[changes nothing](#unique-and-shared-paths).

```kotlin
class Counter(var n: Int)

fun reset(c: Counter) {
    postconditions<Unit> {
        changes(c)
        c.n == 0
    }
    c.n = 0
}

fun use(a: Counter, b: Counter) {
    preconditions { a !== b && b.n == 5 }
    reset(a)
    verify(b.n == 5)              // without `a !== b`, this fails
}
```

An argument is a parameter, a receiver, or an object that properties of a shared parameter or receiver lead to, such as `node.next` or
`node.cells`. It is read in the state before the call; `null` stands for no object. An argument may also be a conditional between such objects and `null`, as in
`changes(if (owner == null) null else this@Node)`, whose condition reads only parameters and shared objects, without
`old`, quantifiers, floating-point operations or a `StringBuilder`. An object covers its own `var` properties and the elements of its
[held arrays](#held-arrays). It does not cover other objects or arrays that it refers to: a write to `node.cells[0]` needs
`changes(node.cells)`, unless a class law makes the array held.

The body must prove, with `VERIFICATION_CONDITION_NOT_ESTABLISHED` where it cannot, that each shared object it changes is listed or new:

- the object of a write, also where the write restores the old value and where the program does not read what is written;
- each object in the `changes` clause of a function that it calls.

An object is new when the function creates it with a constructor call or an array factory, receives it from a function that returns `@Unique`, or owns it before it
becomes shared. An object that is only read from a new one is not known to be new.

Any other operation that may change shared objects fails there, since it may change all of them: a call of a function without the clause, of a
function value or of a library function that may run other code, a dynamic `==`, and an access of a `@Volatile` or `@Synchronized` property. These
operations are allowed:

- calls of `@Pure` functions and lemmas, and calls that [change nothing](#unique-and-shared-paths);
- [library calls that cannot run code of the program](#unique-and-shared-paths), such as `mutableListOf` or `add` on the list that it gives, also
  where they throw;
- a constructor call that only writes new objects: the construction code of the class only computes values and stores them in the new object. It may use its parameters,
  literals, properties, enum entries, comparisons, `if`, and calls of `@Pure` functions, such constructors, array factories and functions that change nothing, but not the library calls of the previous item. A
  `preconditions` block does not count, since it never runs. Every
  other construct in it, such as a lambda, a loop, a local variable or a call that omits an argument of anything but a constructor in the source, makes the call fail, even where it
  would change nothing. The default values of a constructor in the source count as construction code of its class.

A write to the `modCount` of a Java list is not checked: nothing is ever known about a Java field.

A call that omits an argument whose default value is compiled, other than of the Kotlin library, fails too.

The first use of a file, an `object`, a companion object or an enum runs its initializers. Every verified declaration, with or without a clause, assumes that these change no other object
that exists and raise no exception, in the module and in compiled dependencies: what it knows about an object holds after a first use,
and no `throwsOnlyIf` condition is checked there.
The [trust report](docs/soundness.md#the-trust-report) of each verified declaration lists
each file, object and enum in the source whose initializers are not known to do both, as `unchecked initializer`. A clause does not make them errors. The list is complete only
after a full build: an incremental one updates it for the declarations that it compiles.

A function that throws has changed only the listed objects too, so a `catch` keeps what it knows about others, as it does where a constructor that only writes new objects throws. It knows nothing if the call passes
an object that the caller owns.

The clause concerns shared objects only. What a function does to an object that it owns follows from its `@Unique` and `@Borrowed` parameters. A
call gives the caller no facts from the clause when it passes an owned object to a `@Unique` parameter after the caller has lent or shared an owned
object.

The clause is an unsupported construct on a function that is `@Pure`, `@Lemma`, `@Synchronized`, `inline`, overridable or an
[external specification](#external-specifications), and in any other place than as a statement of the `postconditions` block of a function or a setter.

### Moves

Passing a unique path to a `@Unique` parameter, assigning it, or returning it
moves it. A moved path cannot be used until it is assigned again. Moving a
property out of an object leaves a hole in it, and the object cannot be
passed on or returned while the hole is there:

```kotlin
fun detach(b: @Unique Node): @Unique Node? {
    val rest = b.next             // moves b.next out of b
    b.next = null                 // fills the hole
    consume(b)
    return rest
}
```

An argument or a receiver is evaluated before the arguments after it, and one of
these may move it to another owner. The callee then writes to the object at its new place, so the caller forgets
the `var` properties and array elements of the objects that it owns:

```kotlin
fun set(b: @Borrowed Node, v: Int) { b.value = v }

fun moveWhilePassing(b: @Unique Node, h: @Unique Holder) {
    set(b, run { h.node = b; 1 }) // h.node.value is unknown from here on
}
```

A parameter without annotations may keep its argument, so its object must not have another owner at the call. A call where a later
argument may have moved the object to one is `UNSUPPORTED_OWNERSHIP`. An array keeps an element in the same way, so the rule applies to
`set(value = b, index = ...)`, `fill(b, ...)` and a vararg element, which a later element or a later argument may move. This holds also where the path was assigned a new object since, and
where a later argument is a call that borrows an owner of the object, since that call may move it:

```kotlin
class Link(val node: Node, val weight: Int)

fun keepWhileMoving(b: @Unique Node, h: @Unique Holder) {
    Link(b, run { h.node = b; 1 }) // rejected: the link and h would both refer to the node
}
```

A `@Unique` parameter needs an object that no other code refers to. A call where a later argument passes the object, or a part of
it, to a parameter without annotations, stores it in a shared object, binds it to a shared local or moves it to another owner is
`UNSUPPORTED_OWNERSHIP`. So is an inline call where a later argument assigns another object to the variable or property that the
argument reads:

```kotlin
class Registry(var last: Node?) {
    fun register(b: Node): Int { last = b; return 1 }
}

fun consumeWith(b: @Unique Node, id: Int) { }

fun consumeAfterSharing(b: @Unique Node, r: Registry) {
    consumeWith(b, r.register(b)) // rejected: r refers to the node that consumeWith takes over
}
```

A conditional, `when` or block moves a fresh unique value when every branch
yields one or leaves abnormally (`throw`, `return`, `break` or `continue`).
A call returning `Nothing` as an arm of an owned conditional move is rejected,
including calls with an `@Unique` result annotation.

### Inferred locals

A local declared without a type takes its uniqueness from its initializer, as
described in [Annotations](#annotations). Its author did not ask for that
uniqueness, so where the local is used as a shared value Jormungandr weakens it
instead of reporting an error:

- Passing the local itself to a parameter or extension receiver that is neither
  `@Unique` nor `@Borrowed`, or storing it in an array element or in a property or
  local that is neither `@Unique` nor `@Borrowed`, makes it shared from that point on
  instead of moving it. The callee or the object may keep it. Passing the local
  only as a dispatch receiver that the callee may keep moves it instead. A local
  declared without a type that receives it, as in `val d = c`, is shared
  too. Passing or storing a property of the local, such as `c.next`, still
  moves that property.
- Assigning the local a shared value makes it shared from that point on.
  Assigning it a borrowed value makes it borrowed, and the rules for
  `@Borrowed` values apply.

Where control flow joins, the local is shared if it is shared on any incoming
path. Sharing it forgets the values of its `var` properties; from then on they are read as through any
[shared path](#unique-and-shared-paths). A shared local is still rejected where a declaration
requires a unique value: as the argument of a `@Unique` parameter, as the
result of a function returning `@Unique`, or as the value of a `@Unique` local
or property. A call on it to a library member whose model owns its receiver is
the opaque library call (see [External specifications](#external-specifications)).
A local whose type is written, such as `val c: @Unique Counter`,
follows the rules for moves above.

```kotlin
fun keep(c: Counter) { }

fun f(): Int {
    val c = make()                // unique
    c.n = 1
    keep(c)                       // c is shared from here on
    return c.n                    // accepted; the value is unknown
}

fun g() {
    val c = make()
    keep(c)
    consume(c)                    // error: consume requires a unique value
}
```

### Inline functions and default arguments

An inline function whose body is in the sources being compiled is verified as
its body inlined at each call, and its parameters keep the meaning of their
annotations there. Writes through a `@Unique @Borrowed` parameter are real,
and the caller knows the values written. A `@Borrowed` parameter whose
argument the caller owns, a variable or a property path such as `b.next`, is
treated the same way. A lambda the inline function invokes must not assign a
path the function borrows. Nor may a later argument assign a variable the function borrows. The same holds in any call
that has a default argument, names arguments out of order or calls a member on a receiver of platform type: a later
argument must not assign a variable the caller owns when the callee may own or borrow it. Neither a later argument nor
a lambda of an inline call may move the object passed to a parameter without annotations. SnaKt reports these cases
as `UNSUPPORTED_OWNERSHIP`. A lambda can state invariants for the
[loops of the inline function](#loops-of-inline-functions) that run it.
An `inline` `@Pure` function or getter is instead verified and called like any other `@Pure` function. One with a
`reified` type parameter is unsupported.

A call must meet the preconditions of the inline function, in a specification too, and a failure is reported at the
call. The caller learns what the body does, not only what the postconditions say. `old` in the inlined body reads the
state in which the call enters the body, which in a specification is the state that the specification reads. `old` in a
lambda reads the entry state of the function that the lambda is written in, wherever the lambda runs. `old` in a default
argument reads the state in which the default is evaluated.

```kotlin
inline fun raise(g: @Unique @Borrowed Gauge) {
    preconditions { g.level < 100 }
    g.level = g.level + 1
    verify(g.level == old(g.level) + 1)
}

fun raisesTwice(g: @Unique @Borrowed Gauge) {
    preconditions { g.level == 0 }
    raise(g)
    raise(g)                      // `old(g.level)` is 1 in this call
    verify(g.level == 2)          // verifies
}
```

A lambda passed to an inline function owns a parameter it annotates, as in
`{ c: @Unique Counter -> ... }`. A parameter without annotations is shared,
whatever the inline function passes to it.

```kotlin
inline fun setN(c: @Unique @Borrowed Counter, v: Int) {
    c.n = v
}

fun caller(c: @Unique @Borrowed Counter) {
    setN(c, 5)
    verify(c.n == 5)              // verifies
}
```

The standard-library scope functions `let`, `also`, `apply`, `takeIf`,
`takeUnless`, `run` (with or without a receiver), and `with` inline a literal
lambda, or an inline parameter bound to one. Kotlin's calls-in-place analysis
supplies the lambda's ownership facts. The receiver is evaluated once before the
lambda. `let`, `run`, and `with` return the lambda's result; `also` and `apply`
return the receiver; `takeIf` returns the receiver when the lambda gives `true`
and `null` otherwise, and `takeUnless` the reverse.
Assertions, exceptions, and labelled returns in the lambda are verified in the
caller's flow. Returning an owned object from a lambda called in place moves it,
whether it is returned explicitly or is the lambda's last expression.

A default value is verified with the function or constructor that declares it, also when that has no body and when no call omits the
argument. It must hold for every receiver and earlier argument of their types. The function's preconditions do not help, because
a call checks them after it evaluates the default values: in `fun at(a: IntArray, i: Int, v: Int = a[i])`, `a[i]` is an error
whatever the function requires of `i`. A call that omits the argument also verifies the default value for its own arguments.
For an enum constructor that an entry runs, only the entries that omit the argument verify the default value.

A default argument may read `var` properties through a `@Unique` parameter of
its function, as in `fun show(c: @Unique Counter, k: Int = c.n)`.
A call that omits a parameter whose default is declared by an overridden function
evaluates that default as written there, with that function's receiver and earlier
parameters bound to the call's arguments.

A function compiled without its source, such as a library function, keeps no
default values. An argument omitted in a call of one is some value of the
parameter's type: the callee's precondition must hold for every such value, and
the caller learns its postcondition for an unknown one.
The evaluation of an omitted argument may change every shared object and every owned
one that the call passes, so the caller forgets their `var` properties and array elements,
also in a call of a `@Pure` function. A function in a package of the Kotlin library is
assumed to change none there.

### Vararg parameters

A vararg parameter is an array: `vararg xs: Int` is an `IntArray`, and `vararg xs: T` is an `Array<out T>`. The
callee holds it shared, and its contract may read the elements. A call that supplies vararg elements passes a fresh array
holding them in order. If the call omits the vararg, Kotlin evaluates its default, including an inherited one, or passes an empty
array if it has no default. A spread `*a` contributes a copy of the elements of `a`: it reads
`a`, which stays owned when it was. A single element argument is shared, so passing a unique path as one moves it.
When a platform-typed `a` is null, the call throws as it evaluates the spread, except that a null `Array` spread next to other
arguments contributes no elements. As on the JVM, a spread in a vararg of a primitive type is copied once all elements are
evaluated, so it has what a later element writes to `a`; an `Array` spread is copied before the next element.

For a [primitive array](#primitive-arrays) with an element model and for `Array<T>`, the passed array's size is the
number of elements, each single argument is the element at its index, and the elements copied from an owned
or a shared array equal its elements. The exception is an owned array spread in a vararg of a primitive type when a later
element may move or replace that array: the copied elements are then unknown, and the size is still known. For other
array classes only the arguments' evaluation is modelled.

```kotlin
fun count(vararg xs: Int): Int {
    postconditions<Int> { it == xs.size }
    return xs.size
}

fun caller(a: @Unique IntArray) {
    preconditions { a.size == 2 }
    val n = count(1, *a, 2)
    verify(n == 4)                // verifies; `a` is still owned
}
```

### Lambda values

For a function value, `f(x)` and `f.invoke(x)` have the same meaning. The function expression runs once before
its arguments. In `f?.invoke(x)`, the argument and the call run only if `f` is non-null. A function type takes
its context arguments first, then its extension receiver, then its value arguments. Both spellings run an inlined
lambda in place and use the target's contract for a [known callable reference](#callable-references). An external
model bound to the function type's `invoke` is unsupported. An `operator fun invoke` declared by a class or interface
uses that declaration's contract and default arguments.

A lambda that is not invoked in place, such as one stored in a local, passed to
a function that is not inline or returned, evaluates to a fresh non-null value
of its function type. Unless it supplies a [pure callback parameter](#pure-callback-parameters), calling it
has no contract: its result is an arbitrary value of the result type. This includes a literal called directly,
such as `{ 1 }()`. A call of an opaque function object can throw and is not a library call to `invoke`.

A function type does not state that an input is owned, so the holder may pass one object twice. A lambda or anonymous
function with a `@Unique` parameter or receiver is therefore an `UNSUPPORTED_FEATURE` as a lambda value.

A lambda that the default value of a parameter creates is verified with the function that declares the default, whether or
not a call omits the argument. Its body knows the types of the earlier parameters it captures, and not the function's
preconditions. This includes a default for an inlined parameter of an `inline` function.

The result of a call has the uniqueness that the called function declares,
before its type parameters are replaced, so a result typed by a type parameter
is shared. The same holds for a property's type. A call of `run`, `let`, `with`
or `context` has the uniqueness of its callback's result.

The result of a call through a function value is shared, even where the type
inferred for the value names a `@Unique` result. Only a call of a callable
reference, written directly or held by a local `val` initialized with one (or
with another such `val`), has the uniqueness of the referenced function's
result.

The holder of a lambda value may run it later, any number of times. From the
lambda's creation on, each local `var` it assigns is read as an arbitrary value
of its type, and each object it captures is shared. Before the creation, the
`var` keeps its tracked value, and a `var` that the lambda only reads keeps it afterwards too. A read that Kotlin smart-casts has the smart-cast
type, since no write that may happen meanwhile gives the `var` a value of another type.

```kotlin
fun counter() {
    var x = 0
    x = 1
    val before = x
    verify(before == 1)           // verifies
    later { x = 2 }
    val after = x
    verify(after == 1)            // fails: the lambda may have run
}
```

The body of a function-typed lambda value written in a function body is verified
as a function of its own, against no contract. One written in a property
initializer or an `init` block is not verified. Its parameters are arbitrary values of their types. Each `val`,
parameter or receiver it captures is an arbitrary shared value of its type, the
same at each read. Where Kotlin smart-casts a captured `this`,
parameter or non-delegated local `val` at the lambda, as after `if (x == null) return`, or a path of member `val`s
below one, as after `if (x.next == null) return`, the body knows the value has the smart-cast type. Each local `var` it captures is an arbitrary value at each read, and the body's writes to it are not kept. Such a write is still a side
effect: a `verify` or `refute` condition containing one is a purity violation. A verification failure in the
body is reported in the body; it does not make the function that creates the
lambda fail.

```kotlin
fun body() {
    var x = 0
    later {
        x = 1
        val r = x
        verify(r == 1)            // fails: another read gives another value
    }
}
```

A lambda value may capture a local the uniqueness checker inferred unique; the
local is shared from the capture on, so passing it to a `@Unique` parameter
afterwards is a `UNIQUENESS_MISMATCH`. Capturing a root whose type is annotated
`@Unique` or `@Borrowed` is rejected (see [Rejected constructs](#rejected-constructs)).
A lambda that is inlined, has a `callsInPlace` contract, is an argument of a
specification or of an array constructor, or is lifted to a class does not share
its assigned local `var`s under the lambda-value model. If the conversion has to
keep such a lambda as a value, such as one passed to a non-inline function with a
`callsInPlace` contract, it is an `UNSUPPORTED_FEATURE` when it assigns a captured local
`var` that no other escaping code assigns.

### Functions that only run their argument

`@OnlyRunsArgument` on a top-level `expect` function states what callers in common code cannot see in its `actual`: when a
call returns, it has run its function argument at most once and changed nothing else.

```kotlin
// common code
@OnlyRunsArgument
expect fun assert(condition: () -> Boolean)

fun next(counter: Counter): Int {
    val before = counter.n
    assert { counter.n >= 0 }
    verify(counter.n == before)   // verifies
    return before
}

// JVM code
@OnlyRunsArgument
actual inline fun assert(condition: () -> Boolean) {
    if (ASSERTIONS_ENABLED && !condition()) assertionFailed()
}
```

The function has one parameter, of a type `() -> T`, no receiver, context or type parameters, and returns `Unit`.
A call that passes a lambda literal is verified as code that either runs the lambda's body or does not, so what the body
changes may have changed afterwards. The body is verified there, with what is known at the call. The lambda still shares what it
captures, as any [lambda value](#lambda-values) does. The call may throw, and says nothing about the lambda's result. A call
that passes anything else, or that calls a function from a compiled dependency, is an ordinary call.

Each `actual` repeats the annotation, is not `@Synchronized`, and its body is checked when its platform is compiled with the plugin. It calls the
parameter in at most one place, uses it in no other way, and otherwise contains only:

- literals, `&&`, `||`, `!`, `if`, `when` without a subject variable, `return` and local declarations;
- reads of local `val`s and of source top-level `val`s with the default getter and no delegate,
  whose getter is not `@Synchronized`;
- `throw` and calls of type `Nothing`, in which no `return` leaves the function;
- one-argument calls of `kotlin.assert`, `check` and `require`;
- calls, with every argument given, of source top-level functions without a receiver that are not `@Synchronized` and
  whose bodies contain only the forms listed here.

`INVALID_ONLY_RUNS_ARGUMENT` marks a function that breaks one of these rules.

### Ordinary SAM conversions

A literal lambda converted to a single-abstract-method (SAM) interface without
specification or ownership requirements follows the escaping lambda model. The
callback body is checked independently, and its captures become shared at
conversion. A call through the resulting interface value does not inline the
callback body or use it to infer the result or when the call throws.

The ordinary conversion requires a literal callback whose body the checker can
schedule from a checked function. An ordinary SAM literal in a class property
initializer or `init` block is unsupported because its body is not scheduled.
SAM methods with contracts the lambda would need to refine, such as `@Unique`
parameters, are unsupported, as are callbacks that use `super` on an enclosing
receiver.
[Ghost observer bindings](#observers) use the specified-lambda model.

### Callable references

A statically known reference to a supported function or constructor is checked
at direct invocation, through a local `val` alias, or in a modeled scope
function such as `let`. A bound reference evaluates and saves its receiver at
creation. In a scope function with a separate receiver argument, the callback
reference and the receiver argument are evaluated in the order written. A scope call with a bound external
specification does not use the built-in adapter. The invocation checks the
modeled target's obligations, including its preconditions and possible
exceptions.

A function body may return or pass a receiver-free constructor reference or a
reference to a source function with one receiver as an opaque function value.
For `receiver::method`, the receiver is evaluated once at creation. For
`Type::method`, the caller supplies the receiver as the first argument. The
verifier checks the target call on arbitrary arguments of the reference's
parameter types. The target's formals, including the receiver and any external
model's formals, must be neither owned, borrowed nor `@Immutable`, and the reference's inputs neither owned nor borrowed.
The holder learns no facts about the callback beyond its
function type. Adapting a non-`Unit` result to `Unit` is unsupported for an
escaping reference. SnaKt reports an ownership error if a callable reference
captures a receiver with tracked ownership or if an operand of its invocation
carries ownership. This includes a scope function that passes its receiver to the reference. A value that a call or a bound receiver passes to an `@Immutable` formal must be
[immutable](#immutable-collections), whatever the function type says; the body may own other values, which the target cannot reach. References with platform result types are unsupported. The library
adapters cover `String::trim` without arguments and the single-path
`java.io.File` constructor only when the target has no bound external
specification. These rules do not relax the
[termination checker](#termination-of-functions-and-loops)'s
rejection of callable references.

### Collection iteration

`IterationSequence<T>` is an immutable, specification-only sequence. It is
available in specifications, `@Pure` functions and the bodies of lemmas. `iterationSequenceOf(...)`
constructs one; `size` gives its length, `[i]` reads an element with an in-bounds
obligation, and `in` tests membership. Equality compares the elements in order.
`take(n)` gives the prefix of length `n` clamped between zero and the sequence's
size, and `drop(n)` the elements after it; `+` concatenates two sequences. Elements may be primitive values, references,
or null.

`iterationSequence(collection)` reads the abstract iteration observer of an
owned `Collection`; for a `List`, its length and elements agree with `size` and
indexed access. An `Iterable` that is not a `Collection` may have more than
`Int.MAX_VALUE` elements, more than an `Int` size can count, so Jormungandr rejects
its observer and the templates below on it. For a `Set`, the elements with
known equality differ from each other and `contains` holds for each of them.
`iterationSequence(map)` gives entries aligned with a keys sequence. Its keys with
known equality differ from each other and satisfy `containsKey`, and
entry values agree with lookup at those keys. Set and Map iteration order has
no guarantee. Reading `Map.Entry.key` and `value` requires no ownership of the entry. Both are
part of the shared state, because `MutableMap.MutableEntry.setValue` changes the `value` and a class of the program may
compute either in a getter: two reads are known to
agree only when no write, and no code that may change a `var` property of a shared object, comes between them. A read of `key` or
`value` in executable code is itself such code, because it may run such a getter. The
exception is a read on the lambda parameter of `Map.forEach` or `Map.map` over a map that the function owns or that is `@Immutable`:
the entry is an object of the library.

```kotlin
val a = e.value
g()
val b = e.value
verify(a == b)               // error: g may call e.setValue
```

While the function owns the map, each entry of `iterationSequence(map)` keeps its key, and its value agrees with lookup, whatever
other code runs. A class law cannot read the `key` or `value` of an entry.

The inline collection templates `forEach`, `forEachIndexed`, `map`, `mapNotNull`, `filter`, `filterNot`,
`any`, `all`, `none`, `count`, `indexOfFirst`, `firstOrNull`, and `fold` use this observer
for `Collection` receivers. `find`, which the library documents as `firstOrNull` with a predicate, uses the
`firstOrNull` template. The supported Map overloads are `Map.forEach` and
`Map.map` with a single entry lambda parameter. A literal
lambda, or an inline parameter bound to one, is verified through the inline
call path with Kotlin's calls-in-place ownership analysis. A search whose
lambda is a single pure expression preserves the predicate at its witness
and its negation before that witness. `count` is bounded by the collection
size. `fold` carries its accumulator through the loop and returns it, so
the function no longer owns an object that it passes as the initial value. The initial value runs
before the elements are read, so they include what it adds to an owned receiver. An initial value that may assign
the variable holding an owned receiver is an `UNSUPPORTED_OWNERSHIP` error.
`map`, `mapNotNull`, `filter` and `filterNot` return an owned List described by the computed iteration
sequence. A single pure `map` expression determines every result element at
its corresponding source index. A single pure `filter` predicate holds for
every result element; its size lies between zero and the source size. A
parameter-independent predicate also determines the size exactly. `filterNot`
is `filter` with the negated predicate. The elements of a `mapNotNull` result
are not null, and there are at most as many as in the source. For
element-dependent predicates, completeness and source order are not modelled.
The trusted allocation boundary is registered in docs/soundness.md, "Collection builder
allocation".

An ordinary `for` loop over a collection calls `iterator()`, `hasNext()` and
`next()`. Over an owned `List`, the iterator follows the `List.iterator()` model.
Over a `List` that is not owned, the iterator is owned and its elements are
unconstrained values of the element type. Over other collections these calls
are opaque library calls. Such a loop takes no `loopInvariants`; the templates
provide collection iteration with prefix invariants.

At the start of a collection-template lambda,
`loopInvariants<E> { prefix -> ... }` binds `prefix` to the iteration sequence
of elements already processed. It is empty on entry and contains every
visited element on exit; a search stops after visiting its witness. In a
`fold` lambda, the accumulator parameter names the current accumulator in
these invariants. The element parameter is unavailable at the loop head.
For example:

```kotlin
var visited = 0
values.forEach {
    loopInvariants<Int> { prefix -> visited == prefix.size }
    visited++
}
verify(visited == values.size)
```

### Immutable collections

`@Immutable` on a read-only `List`, `Set`, `Collection` or `Map` states that nothing modifies the collection any more. Such
a collection can be shared freely, for example by the copies of a data class, and still has the contract of its model:

```kotlin
data class Cart(val items: @Immutable Set<Int>, val discount: Int)

fun add(cart: Cart, item: Int): Cart {
    preconditions { !cart.items.contains(item) }
    postconditions<Cart> { it.items.size.toLong() == cart.items.size.toLong() + 1L }
    return cart.copy(items = cart.items + item)
}
```

Its size, elements and other observations are the same at every point of the program, so a call that Jormungandr knows nothing
about does not change them. They may be read in specifications, `@Pure` functions and quantifiers without ownership. A
library function whose model owns its receiver, such as `+` or `map`, may be called on an immutable receiver, and so may
the collection templates described under [Collection iteration](#collection-iteration).

A value may reach an `@Immutable` parameter, receiver, property, local or result only when it is

- read from a declaration whose type is `@Immutable`, or from a `val` without a written type that is initialized from one;
- the result of a call declared to return `@Unique`, such as `listOf(1, 2)` or `set + element`. Nothing else holds that
  result, so it becomes immutable there; or
- `null`.

Any other value, including an owned local, is an `IMMUTABILITY_MISMATCH`. `toList()` copies one into a fresh list. An
override and an `actual` declaration repeat the annotation. `INVALID_IMMUTABLE_DECLARATION` marks an `@Immutable` type that
is not one of the four read-only collections, is also `@Unique` or `@Borrowed`, or belongs to a parameter of a lambda, a
parameter or receiver of an anonymous function, or a delegated property. A local that holds a fresh result needs the annotation: `val rest: @Immutable Set<Int> = items - 1`.

The elements are ordinary shared values. `docs/soundness.md`, "Immutable collections", states what the annotation assumes.

### Exceptions

Verification establishes postconditions and Kotlin return effects on normal
return. `throw`, failed `require` and `check`, `error`, `!!` on null,
failed `as` casts, a read of an unassigned `lateinit` property, and a null
platform-typed value at a use listed under [Verification Control](#verification-control) leave abnormally.
Their operands are evaluated first.

A write to an element of an `Array<T>`, `fill` and `copyInto` may throw an `ArrayStoreException`, because the array object may
have a component type below `T`: `arrayOf("a") as Array<Any>` holds only strings. A write throws nothing when it stores the
literal `null`, when `T` is a final class or an array of such a class or of primitive values, or when the array is known to
have been created with the element type `T`: a call of `arrayOf`, `arrayOfNulls`, `emptyArray` or the `Array` constructor, or a `val`
initialized by one that has no custom getter and cannot be overridden. When `copyInto` throws, it may have copied some elements.

Casts and `!!` in specifications and `@Pure` bodies follow
[Pure functions and specifications](#pure-functions-and-specifications).

A `when` that Kotlin accepts as exhaustive without an `else` branch throws when no branch matches. Jormungandr proves
instead that a branch matches, from the branch conditions and the subject's type: a value of an enum class is one of
its entries, a value of a sealed class or interface is a value of one of its direct inheritors, and a `Boolean` is
`true` or `false` (or `null` for `Boolean?`). An `object` branch is a comparison with that object; see [equality](#equality).

An ordinary impure call may leave exceptionally after its arguments are
evaluated, before its normal-return facts apply. An exceptional exit of a call forgets the `var` properties of
shared objects, except as [Frames of shared objects](#frames-of-shared-objects) says for a `changes` clause and a constructor. A catch receives the union of
states at possible throw sites. Catch type and source-order selection are
overapproximated: any enclosing catch can receive an exception, and an
exception can escape the function. The catch parameter is an arbitrary value
of its declared type. Ownership restrictions are listed under Rejected constructs.
A `finally` block runs on normal completion and before a pending return,
throw, break, or continue leaves its `try`/`catch`. It receives the union of
states on those paths. A return value or `try` expression value is captured
before the finalizer runs. An abrupt completion in the finalizer replaces the
pending completion; nested finalizers run from the innermost outward.

Primitive array, `Array<T>` and String index bounds, division by zero, and checked integer overflow
remain verification obligations inside `try`. An element access of an unmodelled
primitive array type is an ordinary library call, which may throw. Integer overflow modes
are described under Integer arithmetic. Verification does not establish freedom
from exceptions in opaque library operations or from JVM resource, linkage,
or asynchronous failures.

#### Conditions for throwing

A `throwsOnlyIf` block after a function's `preconditions` and `postconditions` blocks states when an exception may
leave the function:

```kotlin
fun digit(d: Int): Int {
    postconditions<Int> { !(d < 0 || d > 9) }
    throwsOnlyIf { d < 0 || d > 9 }
    if (d < 0 || d > 9) throw IllegalArgumentException()
    return d
}
```

The condition follows the rules for preconditions and is read in the function's entry state: it reads the parameters
and the heap as they were on entry, and `old(e)` there means `e`. It says nothing about the state after the throw.
Together with the postcondition `!c`, `throwsOnlyIf { c }` states that the function throws exactly when `c` holds.

At each point where an exception may leave the function, the condition must hold, or
`THROWS_CONDITION_NOT_ESTABLISHED` is reported there. These points are the abnormal exits listed above and, in a
function with the condition, the exceptional exit of every call that is not `@Pure`, including a constructor call such
as `IllegalArgumentException()`. On a call's exceptional exit, a callee with its own `throwsOnlyIf` condition gives the
assumption that its condition held for the call's arguments when the call started; a callee without one, a function
object, and an opaque library call give no assumption. Catch selection keeps its over-approximation: an exception
thrown inside a `try` may escape the function even when a `catch` would receive it, so the condition must hold at
that point too. A call resolves to the condition of the declaration it names. A declaration in a dependency carries
none, so calls into it give no assumption, unless an external specification binds it: a function model's
`throwsOnlyIf` block, in its own body or in its `@SpecOf` holder, is the library function's condition. That condition
is a trusted assumption, and the trust report lists it.

An override without a specification of its own inherits the overridden declaration's, including its condition. An
override with a specification throws only where the overridden condition permits: its own condition must imply the
overridden one, and an override with a specification but no condition must establish the overridden condition
wherever it may throw. A failure is reported as `OVERRIDE_NOT_REFINING`. The same holds for a member that a class inherits
for another supertype or forwards with `by`.

An `inline` function proves its condition in its own program, like any other function. A call of one of its function
parameters that Kotlin inlines, which is every one that is neither marked `noinline` nor of a nullable type, is not an
exit of that program: what the
lambda raises is checked in each caller, where the body is inlined with the lambda that the caller passes. A caller
does not assume the condition of an inline function. It checks the inlined body against its own condition.

A function without `throwsOnlyIf` has no condition restricting when an exception may leave it, unless
[Exception freedom](#exception-freedom) is selected. `throwsOnlyIf` is an
unsupported construct on a `@Pure` function, on a constructor, on a property accessor and on a lambda or anonymous
function. JVM resource, linkage and asynchronous failures,
such as `StackOverflowError` and `OutOfMemoryError`, may leave any function whatever its condition.

#### Exceptional postconditions

`exceptionalPostconditions<E> { e -> ... }` checks the state when a function exits with an exception of exact class
`E`. The block's parameter is the thrown object. Use one or more blocks immediately after the other leading
specification blocks. Each block contains Boolean conditions; `old` reads the entry state and cannot mention the
exception parameter. Mutable state can be read through retained ownership, such as a `@Unique @Borrowed` parameter,
and as a [`var` property of a shared object](#unique-and-shared-paths).

```kotlin
class Account(var balance: Int)
class Declined : RuntimeException()

fun withdraw(account: @Unique @Borrowed Account, amount: Int, declined: Declined) {
    exceptionalPostconditions<Declined> { account.balance == old(account.balance) }
    if (amount < 0) throw declined
    account.balance = 0
}
```

Jormungandr checks these blocks on explicit throws of a known exact class in final, non-inline functions that do not override
another declaration. An exceptional exit of unknown class, for example from an opaque call, must be proved unreachable.
`try` in a body with an exceptional postcondition is unsupported. Callers do not assume these blocks.

#### Exception freedom

The `exception_free_by_default` option ([configuration](docs/configuration.md#exception-freedom)) treats every
function, property accessor, lambda and anonymous function of the compiled sources that has no `throwsOnlyIf`
condition, its own or inherited, as if it had `throwsOnlyIf { false }`: no exception may leave it, and a call that
names it assumes that none does. The rules of
[Conditions for throwing](#conditions-for-throwing) apply unchanged, except where this section says otherwise. A
function with its own condition keeps it and reports `THROWS_CONDITION_NOT_ESTABLISHED`.

Where an exception may leave an exception-free function, the error names what raises it:

| Error | Raised by |
|:--|:--|
| `EXCEPTION_FROM_THROW` | `throw`, including the construction of the thrown value, and the other abnormal exits listed under [Exceptions](#exceptions), such as failed `require`, `!!` and casts. |
| `EXCEPTION_FROM_UNSPECIFIED_CALL` | A call whose callee has no `throwsOnlyIf` condition: an opaque library call, a declaration of a dependency, an accessor of a delegated property, or a library operation such as an unmodelled `equals` or `toString`. |
| `EXCEPTION_FROM_THROWING_CALL` | A call whose callee's `throwsOnlyIf` condition may hold for its arguments. |
| `EXCEPTION_FROM_FUNCTION_OBJECT` | An invocation of a function object. |
| `EXCEPTION_IN_TRY` | Any of the above inside a `try` with a `catch`. A `catch` may receive the exception, but catch selection is over-approximated, so the exception may also escape. |

The two call errors also name the callee, when the call has a declared one, by its fully qualified name and as a
`source` or `library` callee: the declaration resolved at the call, the inherited declaration for a fake override,
the library declaration for an external specification model, and the property for an accessor.

The exit after a `finally` block that rethrows the exception of its `try` is not reported again: the exit that
raised the exception reports it.

The option covers declarations as follows:
- A `@Pure` function is unaffected: calls of pure functions have no exceptional exit, and its body proves its
  operations do not fail.
- A constructor is exception-free when its class's construction is verified (see [Verification Control](#verification-control)): its
  construction, including superinterface delegates, property initializers, `init` blocks and delegation to source
  constructors, is checked,
  and its callers assume that the constructor does not throw. Any other constructor gives no assumption.
- An override of a library declaration is exception-free and is checked like any other function. A call that
  resolves to the library declaration gives no assumption, so it reports `EXCEPTION_FROM_UNSPECIFIED_CALL`.
- An override with its own condition of an exception-free source function must refine it, so
  `OVERRIDE_NOT_REFINING` is reported unless the override's condition is unsatisfiable.
- An external specification model keeps its own condition, if any; the library function it binds is not compiled
  source. A `@Pure` model gives its calls no exceptional exit.
- An `inline` function is checked in its own program, where a call of an inlined function parameter is not an exit
  (see [Conditions for throwing](#conditions-for-throwing)). A caller checks the inlined body again (see
  [Inline functions](#inline-functions-and-default-arguments)) against its own condition, so an exception that the
  body may raise for the caller's arguments is also reported for the caller, at its place in the inline function.
- A property accessor that the sources write is checked, and the accessors that Kotlin generates for a backing field
  throw nothing, so a read or a write of a property of the compiled sources assumes that its accessor throws nothing.
  A delegated property runs the `getValue` and `setValue` of its delegate, so its accessors give no assumption. A class
  that implements an exception-free property with a delegated property, a `lateinit` property or a property
  inherited from a dependency is an unsupported construct, reported on the class.
- The initializer and the delegate expression of a top-level property are checked: no exception may leave them. A
  read of the property assumes nothing about its initialization.
- A lambda or an anonymous function that is converted as a program of its own is checked. An invocation of a
  function object gives no assumption, because the object may come from code outside the compiled sources.
- A call of `to`, of the `Pair` or `Triple` constructor, or of `toString`, `hashCode` or `equals` on a receiver whose
  static type is `String`, `Char`, `Boolean` or a signed or unsigned primitive number type, possibly nullable, throws
  nothing, unless you supply a [model](#external-specifications) of the function. These classes are final, so the call runs the library's own implementation. `hashCode` on a value of a
  [`@LawfulEquality` type parameter](#lawful-equality-of-a-type-parameter) throws nothing either. On any other receiver, such
  as `Any`, the call may dispatch to an override and reports `EXCEPTION_FROM_UNSPECIFIED_CALL`.
- A [search of an array](#arrayt) for a value with known equality throws nothing, unless you supply a model of the search.
- A write to an array that may throw an `ArrayStoreException` (see [Exceptions](#exceptions)) reports `EXCEPTION_FROM_THROW`.
- String concatenation, `+` or a string template, and `StringBuilder.append` of a `Char` or a `String` throw only when
  the result would exceed `Int.MAX_VALUE` UTF-16 code units, which is resource exhaustion (see
  [Exceptions boundary](#exceptions-boundary)): that exit may reach an enclosing `catch`, and no condition is checked
  where it leaves the function, also after a `finally` block. This holds for a value concatenated by its `toString` when its static type is one of
  the final types above, a nullable one or `Nothing?`; any other value, such as an `Any`, reports
  `EXCEPTION_FROM_UNSPECIFIED_CALL`.
- `StringBuilder.append(s, start, end)` with a non-null `String` argument and arguments in parameter order
  throws for `start < 0`, `start > end` or `end > s.length`. Otherwise it appends the characters at indices
  `start` up to but not including `end`, with the same resource limit as appending a whole string. The result
  is the builder itself. Only an owned builder tracks its contents.
- `first()` and `last()` on a `String` throw only when it is empty, and return its first and its last character. On
  another `CharSequence` nothing is known about either call. An explicit `toString()` on a `String` is the string itself.
- The `StringBuilder` constructors without an argument or with a `String` throw nothing; the capacity constructor
  throws for a negative capacity, and the `CharSequence` constructor calls the argument's methods.
- A collection factory that only allocates throws nothing: `emptyList`, `emptySet`, `emptyMap`, `listOf`,
  `listOfNotNull`, `mutableListOf`, `arrayListOf`, and the overloads of `setOf`, `mutableSetOf`, `hashSetOf`,
  `linkedSetOf`, `mapOf`, `mutableMapOf`, `hashMapOf` and `linkedMapOf` that take no `vararg`. Their `vararg`
  overloads call `hashCode` and `equals` of the elements or keys, so they throw nothing only when the element or key
  type is one of the final types above.
- `add(element)` on a `MutableList` or `ArrayList` throws nothing when its receiver is known to be growable: a call of
  `mutableListOf`, `arrayListOf` or an `ArrayList` constructor, or a `val` initialized by one that has no custom
  getter and cannot be overridden. Any other `MutableList`, such as a parameter, may be read-only or fixed-size and
  throw `UnsupportedOperationException`, so its `add` reports `EXCEPTION_FROM_UNSPECIFIED_CALL`. `add(index, element)`
  is not covered.
- A scope function (see [Inline functions](#inline-functions-and-default-arguments)) or an inline collection template
  (see [Collection iteration](#collection-iteration)) that inlines its lambda raises only what the lambda raises.
  A scope function given a [supported callable reference](#callable-references), literal or held in a local `val`,
  uses the referenced target's exception model. A scope function given a variable or property holding an opaque
  function object reports `EXCEPTION_FROM_FUNCTION_OBJECT`; given any other function-valued expression, or a
  template receiver that is not owned, the call is an opaque library call.
- `buildString`, `buildList`, `buildSet` and `buildMap` given a lambda and no capacity raise only what the lambda
  raises. The lambda runs on a builder known only by its type, and the result is known only by its type.
- The bundled model of `Map.getValue` throws only if the map does not contain the key.

A function whose verification is skipped keeps its condition, so its callers still assume it throws nothing, as they
assume its other contract clauses.

### Folding

Jormungandr manages permissions to the properties of unique objects automatically:
reads and writes, calls, loops and returns need no `fold` or `unfold`. On a
class marked `@Manual`, permissions are managed by hand:

```kotlin
@Manual
class Cell(var value: Int)

fun set(c: @Unique @Borrowed Cell) {
    unfold(UniquePred(c))
    c.value = 5
    fold(UniquePred(c))
}
```

`@Manual` on a property does the same for its field alone. It has no effect on a property that has a custom accessor, is
delegated or can be overridden: a read or write of that property calls its accessor.

### Primitive arrays

`IntArray`, `ByteArray`, `ShortArray`, `CharArray`, `LongArray`, `UByteArray`, `UShortArray`, `UIntArray` and `ULongArray` hold
their elements as a sequence of values of their element type. Each element
stays within its type's range, so `bytes[i].toInt()` lies in -128 through 127:
widening an element is exact, which for `Byte` is sign extension. Other
primitive array types have no element model. The rules below are stated for
`IntArray` and apply to each modelled class.

- `arr.size` needs no ownership and works on any array. It is never negative.
- `arr[i]`, `arr[i] = v`, `arr.get(i)`, `arr.set(i, v)`, `arr[i] += v` and
  `arr[i]++` read and write the elements of a unique array.
  None of them moves the array.
- `arr[i] += v` and `arr[i]++` write to the array that `arr` denotes before `i` is evaluated, as in Kotlin. When `arr` is a
  unique path, an index that assigns a part of the path, or passes an object that holds `arr` to a call that is not `@Pure`, is an
  `UNSUPPORTED_FEATURE`.
- The elements of a shared array keep their values as [shared paths](#unique-and-shared-paths) do. A shared array that a
  constructor call creates has unknown elements until they are written, unless it is a
  [constant array](#constant-arrays). All element accesses check the index bounds,
  including discarded reads. In a `@Pure` function, an element read needs a unique array.
- `IntArray(n)` creates an array of `n` zeros; `CharArray(n)` holds `n` copies of
  the character with code zero. As with any constructor call, a
  local holding it owns it only when declared `@Unique IntArray`.
- `IntArray(n) { init }` runs `init` on each index from `0` to `n - 1` in
  order, inlined into a loop. When the body of `init` is a single pure
  expression, every element is known to equal it at its index afterwards;
  otherwise only the size is known. The loop keeps ownership of the unique
  data around it, and keeps facts about that data as any loop does (see Loop
  Invariants).
- `copyInto` and `fill` on `IntArray`, `ByteArray`, `ShortArray`, `CharArray` and `LongArray`
  follow the ownership and range rules of the same operations on [`Array<T>`](#arrayt). `contains` and `indexOf` on these
  classes find a value as they do there.
- On the same five classes, `copyOf()`, `copyOf(newSize)` and `copyOfRange(fromIndex, toIndex)`
  borrow the receiver and return a new array that a local owns when
  declared unique. `copyOf(newSize)` proves `newSize >= 0`, keeps the elements below both sizes and
  holds zeros elsewhere (for `CharArray`, the character with code zero). `copyOfRange` proves
  `0 <= fromIndex <= toIndex <= size` and holds exactly that range.
  Unsigned arrays have no model of these operations or of the searches.
- `UIntArray(n) { init }` and its unsigned siblings are library functions, not constructors; a call is an opaque
  library call, and its lambda is unsupported.

```kotlin
fun swap(arr: @Unique @Borrowed IntArray, i: Int, j: Int) {
    preconditions {
        0 <= i && i < arr.size
        0 <= j && j < arr.size
    }
    postconditions<Unit> { arr[i] == old(arr[j]) && arr[j] == old(arr[i]) }
    val tmp = arr[i]
    arr[i] = arr[j]
    arr[j] = tmp
}
```

`@PointwiseArrayWrites` on a function changes how the element writes in its body and its lambdas, on primitive and
generic arrays and in `IntArray(n) { ... }`, reach the verifier, not what they mean. Without it a write replaces the
contents by the sequence update. With it the contents become a fresh sequence that has the old length, holds the
written value at the index and equals the old contents at every other index. The two encodings describe the same
sequence. The pointwise one keeps the verifier's sequence update and slicing axioms out of the proof of single-element
writes, which can make a function with many writes and quantified invariants verify where the update encoding times
out. `fill` and the copying operations keep their slicing encoding under the annotation. It also gives no
multiset fact about the write, so a statement about `contents(arr)` across a write needs the update
encoding (see Multisets). The annotation has no effect on writes to shared arrays.

### `Array<T>`

A unique generic array stores a sequence of references. Indexed reads and writes,
including `get` and `set`, follow the ownership and bounds rules of [primitive arrays](#primitive-arrays).
A read inhales its static element type; the unchecked-cast assumption is in
`docs/soundness.md`, "Type invariants". Elements themselves are shared values.
Storing an owned reference moves that value, including through an erased cast.
Indexed assignment and `set` borrow the array receiver.
`size` is permission-free and `lastIndex` is `size - 1`.

`arrayOfNulls<T>(n)` requires `n >= 0` and creates `n` null slots.
`emptyArray<T>()` creates zero slots. A local owns either result when declared
`@Unique Array<...>`. `Array(n) { ... }` has no element model outside [constant arrays](#constant-arrays).

`arrayOf(...)`, `byteArrayOf(...)`, `charArrayOf(...)`, `shortArrayOf(...)`, `intArrayOf(...)` and `longArrayOf(...)`
give a new shared array, as for a [vararg parameter](#vararg-parameters): its size is the number of single arguments
plus the size of each spread array.

`src.copyInto(dst, destinationOffset, startIndex, endIndex)` replaces `endIndex - startIndex` destination
slots beginning at `destinationOffset` with the source range and preserves all
other slots. Both arrays are borrowed. The result aliases `dst`, so assigning
it moves the destination path. The same unique path in both roles is `UNSUPPORTED_FEATURE`.

`arr.fill(element, fromIndex, toIndex)` replaces
exactly that range with `element` and moves an owned element argument.

`arr.copyOf()` and `arr.copyOf(newSize)` borrow `arr` and return a new array that a local owns when declared unique.
`copyOf(newSize)` proves `newSize >= 0`, keeps the elements below both sizes and holds `null` elsewhere. `copyOfRange`
and the `copyOf` overload that takes an `init` lambda have no model on `Array<T>`.

Without a [model that you supply](#external-specifications), `arr.indexOf(x)` is the least index `i` with `x == arr[i]`, or -1 when there is none, and `x in arr`, or
`arr.contains(x)`, says whether there is one. For an `x` of type `Double` or `Float`, nullable or not, the library compares boxed values
instead: the result is still -1 or an index of the array, and `contains` still agrees with `indexOf`, but neither `x == arr[i]` nor
`x.equals(arr[i])` follows for the index found. Both borrow `arr`, and specifications can use them:

```kotlin
fun <@LawfulEquality E> find(arr: @Unique @Borrowed Array<E>, x: E): Int {
    postconditions<Int> { r ->
        (r >= 0) == (x in arr)
        (r >= 0) implies (arr[r] == x)
    }
    return arr.indexOf(x)
}
```

This needs known [equality](#equality) of the static type of `x`. For any other type the search is an `OPAQUE_CALL`, and a
specification that contains it is rejected. A search follows the ownership rules of an indexed read: in a `@Pure` function it
needs a unique array.

`src`, `dst` and `arr` may be shared, and two shared arrays may be the same array. A new array passed directly as the destination, as in
`src.copyInto(arrayOfNulls(n))`, is `UNSUPPORTED_OWNERSHIP`: store it in a `@Unique` local first.

Bulk ranges are half-open. Each call proves `0 <= from <= to <= size`; copying
also proves `0 <= destinationOffset <= dst.size` and that the copied range fits.
Omitted starts and offsets are zero, and omitted ends are the receiver size.
Explicit arguments are evaluated once in source order.

### Constant arrays

The size of a table that a `private val` of an `object` or companion holds is known wherever the property is read, and its
elements usually are too:

```kotlin
class VarInt {
    companion object {
        private val LENGTHS = IntArray(65) { (63 - it) / 7 }
    }

    fun lengthAt(zeros: Int): Int {
        preconditions { 0 <= zeros && zeros <= 64 }
        postconditions<Int> { it == (63 - zeros) / 7 }
        return LENGTHS[zeros]
    }
}
```

The initializer must be `Array(n) { ... }` or `C(n) { ... }`, for a [primitive array](#primitive-arrays) class `C` with that
constructor, where `n` is a literal or a `const val`. The declared type, if there is one, is the type of the initializer.

- **Never written.** Every use of the property in its file is `table[i]`, as a read, or `table.size`. Any other use, such as
  passing the array on, assigning it to a local, iterating over it or `table[i] += 1`, makes size and elements unknown.
- **Initialized before every read.** No code of the program can run before the array is stored. The object has no superclass
  or interface; nor has the class of a companion, except that it may be an enum class. The initializer, those of the properties
  above it in the object other than `const val`s, and what creates the entries of the enum class may contain only:
  - literals, reads of a parameter, conditions, `?:`, and operators and conversions of primitive types;
  - reads of a `const val` without a receiver, or whose receiver is `this` or the name of an object or class. A read such as
    `self().COUNT` calls a function;
  - the creation of an array of one of these classes, from a size alone or with a lambda that keeps to this list;
  - `table[i]` and `table.size` of a constant array above the property in the same object, which the read names or uses as
    `this`;
  - for an enum class, its entries, the stored `val`s of an entry, and `entries.find { ... }` with a lambda that keeps to this
    list. No other operation on `entries` is allowed.

  An `init` block or a delegate above the property, or in the enum class, is not allowed either.

An element read in executable code, including the argument of `verify`, gives the value of the lambda at the index when the
body of the lambda is one expression of literals, `const val`s, its parameter, conditions and operators on numbers, and the
read names the object or uses it as `this`. In
`Array(8) { id -> WireType.entries.find { it.id == id } ?: INVALID }` only the size is known. In contracts and other
specifications the size is known and the elements are not.

### Multisets

A `Multiset<Int>` states which elements a collection holds, counted with
multiplicity and in no order. It exists only in specifications and `@Pure`
functions. `multisetOf(...)` builds one, and `contents(arr)` gives the elements
of a unique `IntArray`. The operators `+`, `-`, `count`, `in` and `size` are
described in `Builtins.kt`. Any element type other than `Int` is a compile
error.

A postcondition `contents(arr) == old(contents(arr))` says the function only
permuted the array. Together with a sortedness condition it specifies a sort.
For a linked structure, write a recursive `@Pure` function that returns a
`Multiset<Int>`.

```kotlin
fun swap(arr: @Unique @Borrowed IntArray, i: Int, j: Int) {
    preconditions {
        0 <= i && i < arr.size
        0 <= j && j < arr.size
    }
    postconditions<Unit> { contents(arr) == old(contents(arr)) }
    val tmp = arr[i]
    arr[i] = arr[j]
    arr[j] = tmp
}
```

The verifier relates `contents(arr)` to individual elements only at element
reads it already knows of. A quantified fact such as "every element equals
`v`" does not prove `v in contents(arr)` on its own. A statement naming one
element, such as `verify(arr[0] == v)`, supplies that read.

### Pure functions and specifications

Specification blocks (`preconditions`, `postconditions`, `loopInvariants`,
`verify` and their contents) borrow their arguments: they move nothing. In executable code, a call of a
`@Pure` function borrows its arguments when its result is a value type. With another result it
may return the object of a parameter without annotations, or an object below it, so the
caller gives up a unique argument for such a parameter, as in a call of any other function. An inline function called in a specification
borrows its arguments too, so `c.let { it.x }` may read a `@Borrowed` `c`. Specifications read
`var` properties through unique paths and, as
[Unique and shared paths](#unique-and-shared-paths) describes, of shared objects.

A `@Pure` function may read `var` properties through its `@Unique` parameters, and
of an object that it takes as a shared parameter or receiver:

```kotlin
class Counter(var n: Int) {
    @Pure fun next(): Int = if (n < 100) n + 1 else n
}

fun reset(c: Counter) {
    postconditions<Unit> { c.next() == 1 }
    c.n = 0
}
```

Its value depends only on its arguments and on the values that the properties of these objects have when it is
called. So `c.next()` stays the same until a write that may hit `c` or a point that forgets the `var` properties of
shared objects. The function may pass the parameter on to another such function. It must return a value type, a nullable one or `Unit`,
and it may not implement an observer. A call may also pass an object that the caller owns, unless the function reads a
property that a subclass of the argument's type declares.

Such a function may also read [held arrays](#held-arrays) and further objects, starting from a shared parameter and going through stored
properties and elements of held arrays. It can therefore be recursive over a tree:

```kotlin
class Node(var n: Int, var next: Node?, var items: @Unique Array<Any?>) {
    init { require(items.size == 0 || items[0] != null) }
    @Law @Pure fun first() = items.size == 0 || items[0] != null

    @Pure fun bounded(k: Int, depth: Int): Boolean {
        preconditions { 0 <= depth; decreases(depth) }
        return n <= k && (depth == 0 || forAll<Int> {
            (0 <= it && it < items.size && items[it] is Node) implies (items[it] as Node).bounded(k, depth - 1)
        })
    }
}
```

- The [measure](#termination-of-pure-functions) is usually an `Int`, because shared mutable objects can form a cycle.
- An object is reached by a chain such as `c.next!!.next`, or by a `val` or a local `var` that is never reassigned and
  initialized with such a chain. A choice such as `if (first) c.next else c` is rejected.
- Only elements of held arrays can be read, not those of other shared arrays.
- An argument that the caller owns is rejected with `UNSUPPORTED_FEATURE`.
- After a write to a property or element that such functions read, or a point that forgets these properties, nothing
  is known of the value of a recursive function beyond what its definition gives in the new state, even if the write
  cannot reach the tree of the argument.
- The function may rely on the [class laws](#class-laws) of the parameter and of every object it reaches from it, as far
  as they are known for shared objects. A call, also in a specification, must establish these laws for all shared objects.
  So no such function can be called between a write that breaks a law of any shared object and the point where the law holds
  again, except the laws themselves and the functions they call.

In a specification, such a call needs an argument that is a variable, a property, an array element or `null`. The call is
rejected with `UNSUPPORTED_OWNERSHIP` where a read of the `var` property of the argument would be.

The contract and the body of a `@Pure` function may also rely on the class laws of each shared parameter through
which it reads only `var` properties of the parameter itself. These are the laws that the declared type of the parameter
has or inherits, as far as they are known for shared objects and read no array elements. Each call, also in a
specification, must establish them. Between a write that breaks a law and the point where it holds again, the only such functions that can be called on that object are the laws themselves
and the functions they call.
A failure is a `VERIFICATION_CONDITION_NOT_ESTABLISHED` that names the law and the parameter.

Specifications, laws and `@Pure` function bodies evaluate `&&`, `||` and `if`
as Kotlin does. The preconditions and reads in the right operand of `&&` need
to hold only where the left operand is true, in the right operand of `||` only
where it is false, and in a branch of an `if` only where the condition selects
that branch. A law `size <= 0 || at(0) != null` needs the precondition of `at`
only when `size > 0`. The infix `and` and `or` evaluate both operands, so
`(b != 0) and (a / b > 0)` needs `b != 0` for its division.

In specifications, laws and `@Pure` bodies, `x as T` requires proof of its runtime
type check, and `x!!` requires proof that `x` is non-null. Failures report
`CAST_NOT_ESTABLISHED` and `NULL_ASSERTION_NOT_ESTABLISHED`. An earlier guard may
establish these obligations. `as?` returns the operand on a successful runtime
check and null otherwise. These operations supply no permissions or generic-argument
facts; type-parameter casts check the erased bound. Reference-array casts requiring runtime
component checks, including `as?`, are unsupported; a compiler-proven redundant
component check is permitted. Primitive-array casts use their nominal runtime type.
Represented signed and unsigned integers, `Boolean`, `Char` and `String` are
subtypes of erased `Comparable`.

A read through a cast, smart cast, `!!` or safe-call subject uses the source
owned path's presentation: its root's declared type, or its last owned field's
declared type. Only mutable fields on that presentation's base-class chain are
held. For `b: @Unique Base`, `(b as? Sub)?.count` can read `Base.count`, while
`(b as Sub).extra` cannot read a mutable field declared only by `Sub`. Thus this
foundation does not support subtype-only mutable-field reads. An interface
presentation supplies no concrete class ownership after a downcast. Shared sources
remain shared, and the pure result restrictions below apply through these views.

### Pure functions without a body

SnaKt does not see the body of a `@Pure` function that is `@NeverVerify` or `@NeverConvert`, that is an interface member, or
that is a model of an external specification. If an argument may lead to a mutable object that the function does not own,
the function may read any shared state. Two calls with the same arguments are then known to agree only if nothing
is written, and no point forgets the `var` properties of shared objects, between them:

```kotlin
class Cell(var n: Int)

@Pure @NeverVerify fun weight(c: Cell): Int = c.n * 2

fun twice(c: Cell) {
    val before = weight(c)
    verify(weight(c) == before)
    c.n = 5 // weight(c) is unknown from here on
}
```

A function of primitive values, strings, `@Immutable` values, or final or sealed classes built from these with `val`s
keeps its value. So does an interface member called on an object that the caller owns, as long as its other
arguments are such values. A class law may not call a function that may read shared state (`INVALID_LAW`), and neither may a
termination measure or the contract of a `@Synchronized` function. A verified implementation of an observer may call one only
if the observer itself takes an argument that may lead to a mutable object (`UNSUPPORTED_FEATURE`).

### Pure callback parameters

A non-inline function can mark a unary callback parameter `f: @Pure (A) -> B`, where each of
`A` and `B` is `Int`, `Boolean` or an unconstrained type parameter of the function or its class. The function must be
one of:

- a top-level function;
- a private member of a class, object or interface;
- a member of a final class or object that does not override anything.

Other members are unsupported, including final members of an open class: a subclass can make such a member implement
an interface member whose parameter is not `@Pure`, and a call through the interface would pass an unchecked callback.
Members of local classes and anonymous objects, extensions, functions with context parameters, pure functions and
external models cannot declare these parameters either.

The callback has no default. In its declaration it can be invoked, including in specifications, and
passed on as the argument of another `@Pure` callback parameter. Each invocation returns the same
value for the same argument. The annotation does not change Kotlin's function subtyping.

A verified call supplies a lambda literal, an unbound, unadapted reference to a source `@Pure` top-level
function, or the caller's own `@Pure` parameter. The callee's contract then speaks about that same callback:

```kotlin
class Interval(val size: Int) {
    fun count(p: @Pure (Int) -> Boolean): Int {
        preconditions { size >= 0 }
        postconditions<Int> { r ->
            (r == 0) implies forAll<Int> { i -> (i in 0 until size) implies !p(i) }
        }
        return countFrom(p, 0)
    }

    private fun countFrom(p: @Pure (Int) -> Boolean, from: Int): Int {
        preconditions { from in 0..size }
        postconditions<Int> { r ->
            r in 0..(size - from)
            (r == 0) implies forAll<Int> { i -> (i in from until size) implies !p(i) }
        }
        if (from == size) return 0
        val rest = countFrom(p, from + 1)
        return if (p(from)) rest + 1 else rest
    }
}
```

For a lambda or a reference, the verifier checks the callback's executable expression and uses its defining equation to
reason about the call. The expression can use literals, the callback's own parameter, wrapping `Int`
addition, subtraction and multiplication, `Int` division by a constant other than zero or −1, comparisons
of two `Int`s, `==` and `!=` on two `Int`s or two `Boolean`s, and `&&`, `||` and `!`. It can call a source `@Pure`
top-level function that is not recursive, whose body returns one such expression and whose file declares no top-level
property; the call passes every argument. The function must be declared in the module being compiled, so a function of
a common source set cannot be called from a callback in a platform source set. Any other call, such as `elements.contains(it)`, is rejected, because it may
read mutable state or run arbitrary code.
Integer operations selected for overflow checking are unsupported in callback bodies. Passing an
unchecked function value, passing the callback to a parameter that is not `@Pure`, storing or returning it, or
taking a reference to the function that accepts the callback is unsupported. In a generic `map` contract, `r[i] === f(xs[i])` states
that both expressions denote the same modeled value. `r[i] == f(xs[i])` is unsupported there for an unconstrained
result type (see [Equality](#equality)).

### Read-only view locals

In specifications, laws and `@Pure` bodies, a reference-valued local `val` is a
view when its initializer is a parameter, receiver or `this`, followed by final,
non-overriding backing `val` fields, optionally refined by `as`, `as?`, `!!` or
smart casts. Views of views compose. The initializer is evaluated once; every
ownership check and read uses the source path and its presentation. A view
creates no owned root, permission or invariant assumption. A nullable view has
no ownership on either branch.

Owned-source views may be observed by field reads, type and equality tests,
passed to `@Pure` calls or specification builtins, and used to
initialize another view. Duplicate and overlapping unique arguments are checked
against the source paths. Returning, forwarding through a non-view initializer,
assigning, storing or capturing an owned-source view is rejected with
`UNSUPPORTED_OWNERSHIP` (`BORROWED_VIEW_ESCAPE`). Shared-source flows retain the
ordinary shared-value rules.

An owned-source view cannot cross an inline actual-to-formal value, receiver or
context binding, including template and annotated inline callees. Lexical
reads inside an inline lambda are supported only when every expanded use obeys
the view rules; returning, forwarding or capturing the view is rejected. There
is no inline view propagation or general borrowing across writes or moves.

A stable view in `old(...)` denotes its evaluated object and requires the
source's old-state permissions. Specification clauses may declare views;
quantifier and trigger blocks reject local declarations with
`UNSUPPORTED_FEATURE`. Uncast aliases outside the stable view grammar retain
the limitation recorded in [Soundness](docs/soundness.md#non-view-owned-aliases).
Cast-bearing non-view aliases and refinements of their local lineage are rejected.

A specification may index a unique array with a `@Pure` call that borrows the
array's owner, as in `elementData[positiveMod(head + i)]`, also inside `forAll`.
The call's preconditions must hold in the state the specification reads: in a
postcondition that is the state after the call, so a precondition that reads a
`var` property needs the property framed by an earlier clause, such as
`elementData.size == old(elementData.size)`. Inside `old(...)` the call reads
the state before the call.

```kotlin
class Ring(var elementData: @Unique Array<Any?>) {
    @Pure @Unique @Borrowed fun positiveMod(i: Int): Int {
        preconditions { i >= 0 && i - elementData.size < elementData.size }
        return if (i >= elementData.size) i - elementData.size else i
    }

    @Unique @Borrowed fun get(index: Int): Any? {
        preconditions { index >= 0 && index < elementData.size }
        postconditions<Any?> { result ->
            elementData.size == old(elementData.size)
            result === elementData[positiveMod(index)]
        }
        return elementData[positiveMod(index)]
    }
}
```

A `@Pure` function cannot return an alias into data its caller still owns: it takes
the arguments of parameters without annotations that it may return. Its
result cannot be `@Unique`. A function with a `@Unique` parameter must return a
value type, with an exception for direct element reads of a unique `Array<T>`,
optionally wrapped in an `as` cast that needs no runtime check: the cast's erased
target is a supertype of the element type, as in `a[i] as T` for a type parameter
`T`. A checked cast such as `a[i] as Payload` is rejected even when a precondition
establishes it.
Array elements are shared values (see [Array<T>](#arrayt)); returning one transfers
no ownership. Pure observers may also return shared observations. Returning an
owned path from a unique receiver or parameter reports `PURITY_VIOLATION` during
conversion. Pure element reads prove bounds and result typing without inhaling
result invariants.

```kotlin
@Pure
fun isSorted(n: @Unique Node?): Boolean {
    preconditions { decreases(n) }
    if (n == null) return true
    val m = n.next
    return if (m == null) true else n.value <= m.value && isSorted(m)
}
```

In a postcondition, a parameter the function consumed has no readable `var`
properties. Its default `val` properties and its identity remain readable.

The verifier expands a recursive `@Pure` function's definition one level at
each application it sees. When a proof needs a deeper level, the body must
mention that application itself. The
[`unique_tree_recursion.kt`](formver.compiler-plugin/testData/diagnostics/language/pure_functions/unique_tree_recursion.kt)
fixture demonstrates this in `rotateLeft`: assertions expose `cappedSize(right)`
before the move and `cappedSize(t)` after it. The size observer saturates at a cap
so its arithmetic remains within `Int`. An unrestricted recursive node count
can overflow even when its recursion terminates; under `overflow_checks=all` the same fixture
includes that negative case.

### Termination of pure functions

A recursive `@Pure` function must declare a termination measure with
`decreases(...)` in its `preconditions` block. Without one, a definition such
as `loopy(x) == loopy(x) + 1` would let callers prove `false`. A function is
recursive when it can reach itself through calls in its specification or body,
directly, through other functions, or through the laws of a class whose
predicate it unfolds. Non-recursive functions need no measure.

```kotlin
@Pure
fun smallAckermann(m: Int, n: Int): Int {
    preconditions {
        0 <= m && m <= 1
        0 <= n && n <= 2147483646 - m
        decreases(m, n)
    }
    postconditions<Int> { r -> r == m + n + 1 }
    return if (m == 0) n + 1
    else if (n == 0) smallAckermann(m - 1, 1)
    else smallAckermann(m - 1, smallAckermann(m, n - 1))
}
```

The input bounds and result contract also keep the arithmetic within `Int`; a
termination measure alone does not prevent overflow. This example and its
unbounded counterpart, which fails under `overflow_checks=all`, are in
[`termination.kt`](formver.compiler-plugin/testData/diagnostics/language/pure_functions/termination.kt).

Each argument of `decreases` is a measure, and several measures are compared
lexicographically. A measure is one of:

- An `Int`, ordered as a natural number: it must decrease and stay
  non-negative at each recursive call.
- An owned reference to an object of a class, not an interface, ordered by the
  nesting of its unique predicate. A call on an owned field of a `@Unique`
  parameter, as in `length(n.next)`, decreases it. A nullable owned reference
  also decreases when the call passes `null`.
- A shared class reference, ordered by the depth of its immutable constructor
  fields. A final `val` with default storage that directly stores a class
  reference from a primary-constructor parameter is smaller than its receiver,
  including when the field contains `null`. Both classes must be ordinary
  source classes.

Each recursive call, including the calls of mutually recursive functions, must
decrease the measure; the verifier reports `TERMINATION_NOT_ESTABLISHED` at a
call where it does not. A recursive function with no measure is reported as
`MISSING_TERMINATION_MEASURE`, together with the call cycle, and is not
verified; its callers see no definition for it. `INVALID_TERMINATION_MEASURE`
rejects a second `decreases` in one function and a measure of any other type.

Mutable and computed properties and elements of collections or arrays do not
supply a depth decrease: they can lead back to the same node.

A measure can decrease through arithmetic rather than subtraction. The
[`remainder_decreases.kt`](formver.compiler-plugin/testData/diagnostics/language/pure_functions/remainder_decreases.kt)
fixture encodes Euclid's recursion with measure `n`: when `m >= 0` and `n > 0`,
`m % n` is nonnegative and strictly smaller than `n`.

### Termination of functions and loops

A function that is not `@Pure` keeps partial correctness: its contract holds
when it returns. With `decreases(...)` in its `preconditions` block it is
termination-checked: the proof also shows that every call returns or exits
abnormally, by an exception or by `Nothing`. Each measure is an `Int` or an
ordinary source class reference. A reference uses immutable constructor depth,
not owned predicate nesting.

```kotlin
fun countDown(n: Int): Int {
    preconditions {
        n >= 0
        decreases(n)
    }
    return if (n == 0) 0 else countDown(n - 1)
}
```

A termination-checked function obeys these rules; each broken rule is
reported as `TERMINATION_NOT_ESTABLISHED` at the call:

- A call of a function in its recursion cycle, one that can call it back
  through calls of source functions, must decrease its measure. The callee's
  measure, given the call's arguments, must be lexicographically smaller than
  the caller's measure on entry, compared over the positions both have. Each
  function of the cycle needs a measure, and a call of an `inline` function
  of the cycle that is not `@Pure` is rejected, since inlining it leaves no
  call to check.
  A call of a member that may be overridden is rejected, in the cycle or not.
- Any other source callee must be termination-checked, or be final, not
  recursive, have no loop other than a `for` over a range, `String` or `ByteArray`, contain no rejected
  construct, and call only such functions. A [lemma](#lemmas) counts as
  termination-checked. A source constructor includes its
  class's superinterface delegates, property initializers and `init` blocks; a function includes its
  parameters' default values, declared or inherited from a function it
  overrides; a top-level function includes the property initializers of its file,
  and an object member or a constructor includes the construction of the objects
  that initializing its class creates: the object itself and the companion objects
  of the class and its supertypes, superclass constructors included. So does the
  checked function itself. A call also includes the default values that it
  evaluates for the arguments it omits, as code of the caller: a call in one of
  them that is in the caller's recursion cycle must decrease the caller's
  measure. A property
  read is a call of its getter. An open or abstract member may be overridden by
  one that does not terminate, and is never known to terminate. A measure counts
  only when it is a single `decreases` with supported measure types; the trust report
  lists a measured callee as `skipped` or `@NeverVerify` when nothing verifies it.
- No lambda in it may call a function of its recursion cycle.
- Library calls, opaque calls and library operators among them, are assumed to
  terminate, also when a source callee makes them. The trust report lists each
  as `assumed terminating` under the checked function.

The analysis visits every element of the body except annotations and rejects, with
`TERMINATION_NOT_ESTABLISHED` naming the construct, any construct that can run
code and that it does not handle. The `preconditions`, `postconditions`
and `loopInvariants` blocks and `decreases` are not executed and are not
analysed; the arguments of `verify` and similar calls are analysed. The rejected
constructs include:

- callable references, such as `::f`;
- delegated properties, local or read through a member;
- function values: reading one, passing one to a library function, or invoking
  one;
- `==` and `!=` between class instances, which call `equals`, unless one side
  is `null`;
- string templates of class instances, which call `toString`;
- a library call with a receiver or argument whose type is not a primitive, a
  `String`, a lambda or a final library class with such type arguments, since
  the library may call back into source code, as `toString` on an `Any` does;
  this covers a setter's assigned value, and the iterator of a `for` loop over
  anything other than a range, `String` or `ByteArray`;
- a delegation from a source constructor to a library superclass constructor
  other than `Any()`, which may call an overridden member on the new object;
- calls of generated members, such as a data class's `copy`;
- loops inside lambdas;
- naming a source object that has initializers, and reading an entry of a source
  enum; naming any other object or companion object runs its constructor, which
  must terminate;
- initializing a source enum class whose entries have constructor arguments or
  bodies, as calling a member of its companion object does;
- omitting an argument whose default value is inherited from a library function,
  and a default value that evaluates itself;
- anonymous objects, local classes and any other construct not listed as
  handled in `conversion/TerminationGraph.kt`.

A loop declares its variant with `decreases(...)` in its `loopInvariants`
block, with `Int` measures compared lexicographically. Each iteration that goes
back to the loop head, at the end of the body or by `continue`, must make the
variant smaller than at the start of the iteration and the start value
non-negative. An iteration of a `while` or `for` loop whose condition changes
state starts before the condition, so the variant is evaluated there, where the
condition is not known to hold, and what the condition does to it counts. Any
other iteration starts at its body. Otherwise `TERMINATION_NOT_ESTABLISHED` is
reported at the loop. A
variant is checked in any function. In a termination-checked function each
`while` or `do`-`while` loop needs one, or `MISSING_TERMINATION_MEASURE` is reported at the
loop; a `for` lowered to a range or index loop terminates by construction.

```kotlin
var i = 0
while (i < n) {
    loopInvariants {
        i >= 0
        decreases(n - i)
    }
    i++
}
```

The fixtures in
[`termination/`](formver.compiler-plugin/testData/diagnostics/language/termination/)
cover recursion, mutual recursion, loops and callees, each with failing cases.

Limits: object measures are available only to `@Pure` functions.

### Lemmas

A `@Lemma` function returns `Unit` and exists to prove its postconditions. Its body is the proof, and a recursive call
is the induction hypothesis:

```kotlin
@Pure
fun double(n: Int): Int {
    preconditions { 0 <= n && n <= 1000; decreases(n) }
    return if (n == 0) 0 else 2 + double(n - 1)
}

@Lemma
fun doubleIsSum(n: Int) {
    preconditions { 0 <= n && n <= 1000; decreases(n) }
    postconditions<Unit> { double(n) == n + n }
    if (n > 0) doubleIsSum(n - 1)
}

fun caller() {
    doubleIsSum(500)
    verify(double(500) == 1000)
}
```

A call proves the lemma's preconditions and gives its postconditions, as any call does. A lemma may be called in the
body of a lemma or of any other function that is not `@Pure`, but not in a specification.

Lemmas are never run. The plugin removes each call of a lemma, of `verify` and of `preconditions` from compiled code, with its
receivers and arguments, and compiles a lemma to an empty body. It does so whether or not the calling function was verified. A
call of a lemma compiled in another module is removed too; as for any library function without an external
specification, such a call gives no postconditions.

In a build without Jormungandr, a call of a lemma would run and evaluate its arguments. Put it in a `proof` block, which is
never run, if the code is also compiled without Jormungandr:

```kotlin
fun twice(n: Int): Int {
    preconditions { 0 <= n && n <= 1000 }
    postconditions<Int> { it == double(n) }
    proof { doubleIsSum(n) }
    return n + n
}
```

The block is a lambda literal that contains only calls of `verify`, `refute` and lemmas. They are checked where the block
stands, and what they prove holds after it.

Because a removed call has no effect, these rules apply:

- A lemma is termination-checked as described under [Termination of functions and loops](#termination-of-functions-and-loops).
  It needs `decreases` only if it is recursive, and each `while` loop in it needs a variant. Constructs rejected there
  only because running them may call source code, such as `==` between class instances, a library call with an argument
  of a class type, or the initializers of the file, are accepted in a lemma.
- No exception may leave a lemma. An operation that may throw is an error of
  [Exception freedom](#exception-freedom) unless it is proved not to. `throwsOnlyIf` is an unsupported construct on a lemma.
- A lemma may assign its own locals. Any other effect in its body is a `PURITY_VIOLATION`: a write to a property or
  an array, a call of a function that is neither `@Pure` nor a lemma, an object creation, a function value, or `try`.
  An `inline` function is checked where it is inlined, and `==` counts as a call of a declared `equals` that is not
  `@Pure`.
- A receiver or argument of a lemma call, like an argument of `verify`, may not have an effect, throw or leave the
  calling function. A cast or `!!` in one must be proved to succeed. It may not call a constructor or another function
  that is not `@Pure` either; assign the result to a local first.
- A lemma is called directly. A callable reference to a lemma and a safe call `x?.lemma()` are unsupported constructs:
  compiled code keeps the reference, and evaluates `x` for the null test.
- A lemma must have a body and may not be `@Pure`, `open`, an override, `inline`, an `operator` or a local function;
  `INVALID_LEMMA` names the broken rule.

String concatenation in a lemma's body is a `PURITY_VIOLATION`, except in the arguments of `verify`, `refute` and lemma
calls, since a lemma cannot rely on the result fitting in memory. A lemma may take a `@Borrowed @Unique` parameter. As
after any call that borrows an object, the caller then knows about the object only what the postconditions state, so
state what stays unchanged, as in `c.value == old(c.value)`.

The fixtures in [`lemmas/`](formver.compiler-plugin/testData/diagnostics/specifications/lemmas/) have further examples
and a failing case for each rule.

### Rejected constructs

Each of these is a compile error:

- A downcast move: `val s: @Unique Sub = base as Sub`.
- A lambda that is not called in place and captures a root annotated
  `@Unique` or `@Borrowed`: `fun f(n: @Unique Node) { later { consume(n) } }`.
- An anonymous object or local class that captures an owned root, and a local
  function that captures a root annotated `@Unique` or `@Borrowed`.
- `@Unique` on a declaration whose type is a type parameter:
  `class Box<T>(var item: @Unique T)`.
- An override that does not repeat the `@Unique` and `@Borrowed` annotations
  of a declaration it overrides, on value and context parameters, receivers and result, and on the types inside them, such as
  the parameter of a function type: `(@Borrowed Node) -> Unit` does not override `(Node) -> Unit`. The same holds for a member
  that a class inherits for another supertype, forwards with `by` or has generated as a data or value class; the error is then
  on the class. A library member that only borrows its receiver,
  such as the `name` of an enum, may implement a member without annotations for its receiver.
- An `actual` declaration that does not repeat the `@Unique` and `@Borrowed`
  annotations of its `expect` declaration, in the same places. The same holds for a member that an `actual` class inherits and
  for each member of the class that an `actual typealias` names; the error is then on the class or the type alias.
- A default value that aliases a `@Unique` parameter, or that is itself
  `@Unique` and aliases another parameter: `fun f(c: @Unique Node, d: Node = c)`.
- `try` in a function that owns anything outside that `try`'s body: a
  signature with `@Unique` or `@Borrowed`, or an owned local declared anywhere
  but inside the `try` body, including in its `catch` or `finally`. An owned
  local declared inside the `try` body is allowed, as is passing a fresh
  object straight to a call, as in `try { consume(Node(1, null)) }`. A `try` in the body of an
  `inline` function or of a lambda that Kotlin inlines counts as a `try` in each function that the body is inlined into:
  the error is at the `try`, and each such function that owns anything outside it is not verified.
- A write through a unique path whose right-hand side assigns the path or a part of it, or moves its object to another
  owner: `c.n = run { c = other; 5 }`, `c.n = run { h.cell = c; 5 }`, `a[0] += run { h.data = a; 1 }`.
  SnaKt reports `UNSUPPORTED_OWNERSHIP` if an operand of a compound assignment, increment or decrement may
  replace part of the owned receiver path, including when evaluating an index.
- Using a unique path after an accessor call on it, or after a call to a
  member that does not borrow `this`: `n.describe()` consumes `n` unless
  `describe` is `@Borrowed`, with or without `@Unique`.
- `@Unique` or `@Borrowed` on a function without a dispatch receiver.
- Using a list after walking it with a cursor. A step `p = p.next` moves the
  node, so the loop consumes the list:

  ```kotlin
  var p: @Unique Node? = head
  while (p != null) { p = p.next }
  return head                     // error: head was moved
  ```

Open properties, overriding properties and properties with a custom getter
or setter are calls, not fields. Through an owned path they carry no stable
facts, and reading one consumes that path. Through a shared path, a `var` with
a default getter and a custom setter keeps its value as described in
[Unique and shared paths](#unique-and-shared-paths), unless it can be
overridden.

## Exceptions boundary

Resource exhaustion is outside the verification safety claim. String values have at most `Int.MAX_VALUE` UTF-16 code units. Executable concatenation whose combined length exceeds that limit takes an abnormal exit, an `OutOfMemoryError` on the JVM; an enclosing `catch` may receive it, and no `throwsOnlyIf` condition is checked where it leaves the function. On normal return its length is the sum. Pure and specification concatenation requires no size precondition: its result is a bounded String, with exact concatenation semantics guarded by the combined length fitting within the limit. Above that limit the result is unspecified.

Growing a collection past `Int.MAX_VALUE` elements is resource exhaustion and outside the verification safety claim; collection calls retain their ordinary exception handling. The growth models (`plus` of an element on a `Collection`, `MutableList.add` and `add(index, element)`, `MutableSet.add`, `MutableMap.put` and `MutableMap.set`) require no size precondition; on normal return the size is the old size plus the elements added. Executable overflow may raise an `OutOfMemoryError` for `ArrayList` growth or a `NegativeArraySizeException` for `Collection.plus`, which allocates `ArrayList(size + 1)`.

## Additional Plugin Options

See the [configuration reference](docs/configuration.md) for Gradle and compiler
options.
