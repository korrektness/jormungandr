# Soundness

Jormungandr proves a Kotlin function correct by verifying a Viper program. The proof
says something about the Kotlin program only where the encoding agrees with
Kotlin's semantics. This page lists each place where the encoding assumes a fact
it does not prove: what it assumes, why that is sound, and the test that tries to
abuse it. A test that abuses an assumption must fail verification or be
rejected.

Source paths are relative to
`formver.compiler-plugin/core/src/org/jetbrains/kotlin/formver/core/`, test
paths to `formver.compiler-plugin/testData/diagnostics/`.

## Reading a result

A verified function is correct relative to the contracts it calls. That makes
three things part of every result:

- **Bodiless contracts.** A call uses the callee's header: its pre- and
  postconditions, laws and observer facts. `embeddings/callables/FunctionSignature.kt` emits a header
  without a body for a callee in another declaration, for an abstract or
  interface member, and for `@NeverVerify`. The result holds only if every
  implementation that can be reached verifies too. Code that Jormungandr does not
  verify because of `@NeverVerify` or `@NeverConvert`, on the declaration or a
  class containing it, or on a constructor of the class it constructs, is
  trusted to meet its declared signature: its pre- and postconditions and its
  `@Unique` and `@Borrowed` annotations. Uniqueness and locality checking skips
  it outside its specifications, and still checks its callers against that
  signature (`facts/OptOuts.kt`,
  `ownership/annotations/opt_outs.kt`). A program is verified when
  every declaration in it is: a client of a class whose own law fails still
  verifies, because it relies on the constructor's promise
  (`language/soundness/construction_proof_facts.kt::constructImpossible`).
- **Library contracts.** `conversion/StdLibConverter.kt` gives Kotlin library
  functions and properties contracts by declaration and signature, and external specifications give library
  declarations contracts, observers and laws (see "External specifications"
  below). They are trusted for the library's code. An override in the
  sources is checked against the contract of an external specification that
  applies to it, and trusted to comply with the rest, such as purity.
- **Opaque calls.** For a call or read reported as `OPAQUE_CALL`
  (SPECIFICATIONS.md, "Verification Control"), the result says nothing about
  what the call computes. Test: `language/reporting/opaque_calls.kt::firstQuote,tableEntry`.
- **Skipped declarations.** A declaration that Jormungandr does not verify reports
  `VERIFICATION_SKIPPED` with a reason. A body converted without that warning is
  verified, including the body of a local function, which is a declaration of
  its own (`language/soundness/local_functions.kt`). It knows the values it
  captures only through the facts at its declaration
  (SPECIFICATIONS.md, "Local functions and classes").

## Non-view owned aliases

In read-only code, an uncast local alias outside the
[stable view grammar](../SPECIFICATIONS.md#read-only-view-locals), such as an
alias of a mutable owned field, receives a separate uniqueness root. The
checker can therefore track two roots for one object. Viper permission
accounting and pure-result restrictions still apply, but this is a limitation
of the uniqueness analysis. `language/pure_functions/pure_casts.kt::plainMutableAlias`
exercises this boundary; the cast-bearing laundering controls in that fixture
must be rejected.

## The trust report

Jormungandr lists the trusted pieces that each verified declaration's program uses:

- `bundled spec` and `user spec`: the external binding of a class or callable
  that the program calls or reads, from a spec that Jormungandr bundles or one the
  user supplies (SPECIFICATIONS.md, "External specifications").
- `rebinds verified`: such a binding of a declaration that Jormungandr verified in
  the dependency. The spec's contract replaces the one Jormungandr proved, so the
  proof does not cover it. SPECIFICATIONS.md, "External specifications", says
  which dependencies Jormungandr recognises as verified.
- `@NeverVerify` and `@NeverConvert`: a callee or custom accessor that Jormungandr
  does not verify, through its own annotation or a containing class's.
- `skipped`: a callee or custom accessor of the module that Jormungandr skipped with
  `VERIFICATION_SKIPPED`. The program uses its contract, which nothing proves.
- `comparable order`: a function's [`@TrustedComparable`](#comparable-ordering) assumption.
- `unchecked initializer`: a file, object or enum of the module whose initializers are not known to change no other object and to
  raise no exception. Every program assumes both of a first use (see [First use](#first-use)).
- `floating point`: an operation of `Double` or `Float`, the comparison of values of two types, or the `equals` of boxed values, of
  which the program assumes what [Floating point](#floating-point) states.
- `numeric coercion`: a `coerceAtLeast`, `coerceAtMost` or `coerceIn` on `Int`, `Long`, `Double` or `Float` that is assumed to have
  its stdlib definition; see [Floating point](#floating-point).
- `throwsOnlyIf`: the `throwsOnlyIf` condition that an external binding gives a
  library function the program calls. A call may be assumed to throw only
  where it holds (SPECIFICATIONS.md, "Conditions for throwing").
- `library contract`: a contract that `conversion/StdLibConverter.kt` gives a
  library function or property by declaration and signature.
- `opaque library call`: a library callable without a model that the program
  calls or reads as the opaque library call (SPECIFICATIONS.md, "Verification
  Control").
- `opaque expression`: an executed expression whose lowering accounts for its
  effects but gives its result only the facts of its static type.
- `non-retaining library call`: a standard-library callable without a model
  that borrows its receiver and arguments because Jormungandr assumes it keeps no
  reference to them (see "Non-retaining library calls" below).
- `snapshot iterator`: `List.iterator()` bound to the bundled model, whose contract assumes the
  list is not mutated through any reference while the iterator is live (see "Snapshot iterators" below).
- `pure element equality`: a collection query bound to a bundled `@Pure` model
  that compares elements or keys (see "Element equality in pure collection queries" below), or a
  [search of an array](#searches-of-arrays).
- `assumed terminating`: a library callable, operators included, that a
  termination-checked function or one of its source callees calls; see [Termination of functions and loops](#termination-of-functions-and-loops).

- `no data race`: a `var` property that the program reads on an object the function does not own, the elements of an
  array class of which it reads such an array, or the `key` or `value` of map entries;
  see [Shared `var` properties](#shared-var-properties), [Shared array elements](#shared-array-elements)
  and [Map entries](#map-entries).

- `library superclass`: an abstract collection class of `kotlin.collections` that a class extends, directly or through
  source classes, whose laws the program assumes of shared objects. Its constructor is assumed not to use `this`; see
  [Shared writes to law-bound fields](#shared-writes-to-law-bound-fields).

- `unchecked cast`: the source text of an unchecked cast whose target names a type parameter with
  `@LawfulEquality`; see [Lawful equality of type parameters](#lawful-equality-of-type-parameters). Casts with the same
  text in one declaration's program are one entry.

The report also lists the arithmetic semantic opt-ins described in
SPECIFICATIONS.md, "Integer arithmetic". Semantic opt-ins are separate from trusted
assumptions and excluded from trust counts. They introduce no trust-register entry.

The report's first line counts the verified declarations, those that rely on a
trusted piece, and the distinct trusted pieces they rely on, in total and by kind.

A call to a verified declaration in the same module does not add a `skipped`
entry, but it can add a named assumption such as `comparable order`.
`verification_targets_selection` applies to the whole module, so a declaration
it leaves out has no verified caller. A declaration is listed once its
verification succeeds, whether the verifier ran or the verification cache held
the result.
[Trust reports](configuration.md#trust-reports) describes output configuration;
`specifications/external/trust_report.kt` exercises the report.

## Accounting for executed FIR

Before a successfully converted program goes to verification, `ExecutionAudit` walks each converted FIR body independently of the expression converter. `nodeKind` in `facts` says what each node does: nothing beyond what its children do, control flow, or an invocation. The audit checks that conversion consumed each control flow node, each invocation and each supplied argument of a delegated constructor call. This includes constructor delegation, superinterface delegates, property initializers and `init` blocks. `initializationCode` in `facts` lists each piece of code that a member of a class or a file runs outside the body of a function or accessor, with its kind. The audit checks that conversion passed each property initializer, delegate, superinterface delegate and `init` block to it, so a member that construction skips is an `INTERNAL_ERROR` too. A property delegate, an explicit backing field or a member of an unknown kind in a class whose constructor is converted is an `UNSUPPORTED_FEATURE`. An unconsumed node is an `INTERNAL_ERROR` at its source, naming the declaration and node kind. So is a node of a type that `nodeKind` does not list, whether or not conversion consumed it.

A specialized lowering accounts for the individual nodes it implements: the primitive `compareTo` in a comparison, the property target of a write, the range used for membership, or the progression and iterator operations of a range loop. Its operands remain subject to the check. Nested functions and classes have their own execution roots. The default value of a parameter is audited in its own program, not where a call evaluates it. The audit checks an inline body when conversion enters it; it cannot detect that an entire inline body was never entered.

The audit also checks the operands of each function call, property access, assignment, delegated constructor call, `==` and string template: receivers, context arguments and arguments, apart from literals and lambda literals. An operand binder such as `evaluateOperands` gives an operand the null check of its declared type at the point where Kotlin makes it, and records the operand. Some conversions record an operand themselves with `ExecutionAudit.evaluate`, and the audit establishes nothing about how they convert it. An operand that nothing recorded is an `INTERNAL_ERROR`. The audit does not check the order in which a conversion reads the values a binder gave it.

Node identity establishes coverage, not evaluation order, multiplicity, or correctness of the generated code.

## The vacuity check

An assertion verifies vacuously when the verifier's facts at that point
contradict each other. `refute(false)` fails exactly there.

`./agent-scripts/test.sh --vacuity [pattern]` runs the full pipeline with
`refute false` added at the entry and at the end of every Viper method body.
The probes are not reported as verification errors, so goldens still apply. A
probe at a method's end covers only the paths that reach it: a contradiction
confined to one branch needs a probe inside that branch
(`language/reporting/refute.kt::branchHidden,branchProbed`). A declaration that
fails verification is not checked, because a probe after the failure fails too.

A context that is contradictory on purpose has a mark in its test data file, on
a line of its own:

```
// VACUOUS: <declaration> <Viper method> <ENTRY|EXIT>
```

A test fails when a probe fails that has no mark, and when a marked probe does
not fail. Each mark covers one probe. The failing test and the list at the end of
the run give the mark's text. A method whose end no path reaches fails its exit
probe, so the marked contexts are of these kinds:

- The body always throws, itself or through a call:
  `language/control_flow/exception_sites.kt::errorCrash`,
  `language/classes/laws/class_law_transitive_hierarchy.kt::SecondaryMiddle`.
- The body never terminates, including a lemma that recursion rejects:
  `language/termination/callees.kt::loopInLambda`,
  `specifications/lemmas/lemma_rejections.kt::unmeasuredPing`.
- A value of type `Nothing` is assumed: `language/invariants/havoc.kt::A,havocNothing`.
- A class law cannot hold (see "Reading a result"):
  `language/soundness/construction_proof_facts.kt::constructImpossible`.
- The fixture states a contradictory contract:
  `language/soundness/file_batch.kt::usesContradiction`,
  `specifications/external/spec_partial_vacuity.kt::partiallyVacuous`.
- A String exceeds its length bound, where the JVM throws:
  `language/strings/string_domain.kt::overlongExecutableExit`.
- A known unsoundness in the register below:
  `language/soundness/erased_generics.kt::castArrayElement`.

External specifications have a check of their own, which runs in every
compilation (SPECIFICATIONS.md, "External specifications"). The bundled ones
are checked by `specifications/external/bundled_spec_vacuity.kt`.

The check finds an inconsistent context only. A fact that is consistent but false
at runtime needs a test that must fail; the register below lists them.

## Register

### First use

The first use of a file, an object, a companion object or an enum runs its initializers, and a reference to one is converted as a
read that runs nothing. Every program therefore assumes that these initializers change no object that exists and raise no exception;
on the JVM an exception there reaches the code that made the first use as an `ExceptionInInitializerError`. The assumption is
checked at each initializer of the source, as [Frames of shared objects](#frames-of-shared-objects) describes, and the trust report
lists each file, object and enum that the check does not accept as `unchecked initializer`. Nothing checks the initializers of a
compiled dependency.

Tests: `language/soundness/first_use_exceptions.kt::usesThrowing`, which verifies under `throwsOnlyIf { false }` and whose trust
report lists `Throwing`, `Requiring` and the file that declares `parsed`; `language/shared_state/changes_clause_initializers.kt::keepsAtFirstUse`.

### Termination of `@Pure` functions

A `@Pure` function becomes a Viper function, whose definition is an axiom. The
axiom is sound only if a total function satisfies it, so a recursive `@Pure`
function, direct or mutual, needs a termination measure, which Viper checks.
Without one it is rejected. SPECIFICATIONS.md, "Pure functions and
specifications", has the rules.

The measures are ordered by axioms in `domains/TerminationDomains.kt`: an `Int`
decreases to a smaller `Int` and is bounded below by 0, `false` is below `true`,
and an owned object is below the objects whose predicates contain its predicate. These
are the orders of Viper's `decreases` library. Once a program has a measure,
every function without one is declared terminating, which holds because a
recursive `@Pure` function without a measure is rejected.

Test: `language/pure_functions/termination.kt::growing,loopyFalse`.

### Depth of immutable constructor fields

A shared reference in a function's `decreases` clause uses an unbounded
integer rank. An executable function also uses this rank for an owned reference. A getter may assert `0 <= depth(result) < depth(receiver)`
only for a final `val` with default backing storage that
stores a class reference directly from a primary-constructor parameter. Both
classes must be ordinary source classes. Nullable fields can return `null`,
which is a leaf of the rank relation.

A primary constructor receives its arguments before it can expose its
receiver. Each ranked edge therefore points to a reference already available
before that constructor starts, or to `null`. A rank exists even when several
parents share the same child. This assumes ordinary Kotlin construction,
without reflective writes to final fields or mechanisms that bypass the
constructor. No rank fact follows from a mutable, computed, or overridable
property, or from the contents of a collection, array, or function value.

Test: `language/pure_functions/immutable_reference_termination.kt`.

### Termination of functions and loops

A function without `decreases` is proved partially correct only: a call that
never returns satisfies any postcondition. A termination-checked function, and
any loop with a variant, is proved to terminate, with an abnormal exit counting
as termination. SPECIFICATIONS.md, "Termination of functions and loops", has
the rules.

Each program verifies one function, with the others as headers, so Silver's
termination plugin cannot see a cycle through other functions. Jormungandr finds the
recursion cycle on the Kotlin call graph instead (`conversion/TerminationGraph.kt`).
At each call of the cycle it calls a body-less method whose precondition states
that the callee's measure at the arguments is below the caller's measure in the
pre-state. The check compares `Int` values and reference depths as integers
with lower bound zero. A loop saves its integer variant at the start of each
iteration and asserts the decrease at each jump back to its head.

The analysis rejects any construct it does not handle, so an unanticipated
construct cannot hide a call. The trusted parts are: library and opaque callees
terminate, each listed in the trust report by the one function that assumes it;
a `for` over a range terminates, which its bound invariants
make true; and a final source callee that is not recursive, has no other loop
and calls only terminating functions terminates. Calls through a function
object, of open members, of generated members, and of the recursion cycle from
inside a lambda, whose body may be verified apart, are rejected rather than
trusted. A library call that receives a value of a type a source class may
implement is rejected, since the library may call back into it. A measured
source callee is relied on to be verified: its own program checks its measure,
and the trust report lists it when it is skipped or `@NeverVerify`.

Test: `language/termination/recursive_functions.kt::stuck,unbounded,pong,ding`,
`language/termination/loop_termination_measures.kt::stalls,skips,missingVariant`,
`language/termination/callees.kt::caller,callsOpen,callsFunctionObject`.

### Lemmas and erased calls

Compiled code contains no call of a `@Lemma` function, of `verify` or of `preconditions`, nor their arguments (`GhostCallEraser`). A proof
that uses a lemma's postconditions therefore relies on the lemma alone: were it run, it would return normally and
change nothing. Its termination analysis differs from that of other functions (`conversion/TerminationGraph.kt`):

- Every lemma is checked, with or without a measure. What matters is that its proof is well-founded, so the analysis
  tolerates constructs that could reach source code only when run, and rejects those that could hide a call of a lemma,
  such as callable references.
- `LemmaBodyVisitor` checks the converted body, so whatever the analysis tolerates still may call only `@Pure`
  functions and lemmas. It checks an equality and a cast in the form that executed code evaluates, which may call
  `equals` or raise an exception where the specification form does not.

A lemma has the condition `throwsOnlyIf { false }`. Resource exhaustion checks no such condition, and code after a
concatenation assumes that the result fits. That assumption is justified only by running the concatenation, so a lemma
body may not contain one, and a concatenation in the arguments of `verify` or of a lemma assumes nothing.

Arguments are evaluated as specifications: casts and `!!` in them are obligations, and an effect or a call of a
constructor or function that is not `@Pure` is a `PURITY_VIOLATION`, also in an operand of a `@Pure` call. An effect that
conversion leaves out, a call of a library member on a receiver that is not owned or a write to a Java field, leaves an
`UnmodeledEffect` node, which is not pure. A function that Jormungandr does not verify gets no such check, so an effect written in the arguments of
a removed call there is lost. A caller relies on the verification of a lemma as on that of any callee; the trust
report lists one that is `skipped` or `@NeverVerify`.

Tests: `specifications/lemmas/lemma_rejections.kt::unmeasured,notDecreasing,unmeasuredPing,unmeasuredLoop,throughReference,throughInline,throwing,assertsNonNull,exhaustsMemory,assignsConcatenation,passesConcatenation,callsEquals,writesField,callsImpure,argumentWrites,nestedArgumentWrites,verifyWrites,verifyConstructs,verifyInlinesThrow,defaultArgumentThrows,verifyAddsToShared,argumentRemovesFromShared,writesJavaField,referencesLemma,safelyCalls,argumentReturns,argumentThrows,argumentConcatenates,verifyConcatenates`,
`GhostCallErasureTest`.

### Pure cast definedness

`domains/CastDefinedness.kt` supplies body-verified identity functions. Their
application preconditions check runtime subtype membership or non-nullness in
pure bodies and specifications; their postconditions prove operand identity.
Pure lowering inhales no cast invariants and acquires no ownership. Statement
casts retain exceptional-exit lowering. The supported targets and footprint
limits are specified in SPECIFICATIONS.md, "Pure functions and specifications".
Generic reads retain the assumption in [Type invariants](#type-invariants).

Tests: `language/pure_functions/pure_casts.kt`, including a failing pure
callee checked in its caller's verification program.

### Shared writes to law-bound fields

A class law that `conversion/SharedLaws.kt::sharedLaws` accepts holds for every shared object at each *sync point*: a
point that forgets the shared `var` properties, a call of a function that is not `@Pure`, a `throw` or an operation that may throw, a loop head and the end
of a method. A shared write may break it in between. SPECIFICATIONS.md, "Class laws", has the rule.

The program states each such law as a quantifier over the fields of `sharedRoot()` (see
[Shared `var` properties](#shared-var-properties)), guarded by the membership of the object in the set
`shared_published`. The quantifier is in the pre- and postcondition of every method and in every loop head, and follows
every point that forgets the fields. The argument is an induction over the sync points of an execution:

- a write changes one object, and the writer proves the quantifier for all objects before other code runs;
- an object that the function owns is folded, which proves its laws, before it becomes shared
  (`FoldState.kt::establishLaws`). This does not depend on the shared properties that the function itself uses, because
  the code that receives the object is verified in another program. A call without a Viper method gives up each operand
  that it may keep (`linearization/InvocationLinearizer.kt::UnmodelledSteps.handOver`), as a library collection does with
  an element stored in it;
- a law reads only `var`s that its own class declares, so a write through a supertype is checked against every law that
  reads the field;
- the set holds only objects whose laws have been established. It says nothing of an object under construction;
- no superclass constructor shares the object before its own class has established the laws. `sharedLaws` checks the
  construction code of source superclasses. It assumes that the constructors of the abstract collection classes of
  `kotlin.collections`, and of the Java classes that these extend, do not use `this`; the trust report lists this as
  `library superclass`. A class with any other library superclass has no such laws, because that constructor may call an
  override;
- an inherited library method may call overrides, which assume the laws. The call of that method is a sync point, and
  library code is assumed to change properties of the program only by running verified code, which proves the laws again.

The program assumes that an object is in the set where it uses the object as a shared one: at a read or write of a `var`
property, and for an argument or a result. In a program where a `@Pure` function requires class laws, it also assumes that the
set is closed under the reads of the program (`conversion/PublishedReferences.kt`): the value of a stored property, or an
element of a held array, of an object in the set is in the set too. This gives contracts and loop invariants the laws of
objects such as `b.root`. It is part of the laws there and follows each check of them, as the next argument needs:

- a shared object refers only to shared objects, and each of these established its laws before it became shared. This includes
  an object whose constructor stores `this` in a shared object, which proves the laws first;
- a write that breaks a law of any object in the set is found by the check that precedes the assumption;
- an object under construction that no shared object refers to is not in the set, and no fact puts it there;
- an element counts only if it has the runtime type that it is read as, or the declaration of the array gives that type.
  An unchecked cast could otherwise put a value that stands for no object in the set.

The set only grows. The laws are assumed only of the state at the last sync
point, so the assumption gives nothing about writes since then.

After a call that borrows an owned object through a shared path, the caller assumes the object's class laws again. The
callee proves the laws above. No verified code can write a field that any other law reads through a shared path: such a
write is rejected, and a law may read a `var` of an owned child only when the `var` carries `@LawBound`.

Tests: `language/classes/laws/shared_write_laws.kt`,
`language/shared_state/shared_laws.kt`, whose `storesBroken` stores an owned object in a library list,
`language/shared_state/shared_laws_classes.kt`,
`language/shared_state/shared_pure_trees_contracts.kt::tooStrong,changed,broken,brokenAtCall,brokenAtLoop,brokenElement,Leaking,Early,castCell`,
`language/classes/laws/library_superclass_laws.kt::get,set,removeAt,reset,breakBeforeLibraryCall,breakBeforeEquals,fillInStackTrace`.

### Held arrays

`Holder.holder` (`domains/SharedStateDomain.kt`) is an uninterpreted function from an array to the object that holds it. A law
over elements of a [held array](../SPECIFICATIONS.md#held-arrays) states `holder(array) == object` beside the law, and the
program assumes that equation where an owned object becomes shared and where a shared object's held property is assigned.
The assumption is consistent because one array is never held by two shared objects. A held property is `@Unique`. The
uniqueness checker requires a unique array wherever one is stored in it, whether or not the function owns the object
(`uniqueness/plugin/HeldArrays.kt::storesOnlyUnique`), and the store moves the array, so
the function cannot store or write it again. `HeldArrayChecker` lets no code take the array out. The equation is what separates the arrays of two objects, so a write to one keeps the law of the
other.

The elements of held arrays have fields of `sharedRoot()` of their own, apart from those of other
[shared arrays](#shared-array-elements). A write outside a held property does not change them, which holds because no
other path reaches a held array for writing: a `@Held` parameter is read-only.

Both arguments trust that code which SnaKt does not verify keeps a held array in its property and does not write it.

The trust report does not list this assumption.

Tests: `language/shared_state/held_arrays.kt::aliasWrite,breakWrite,replaceBroken`,
`language/shared_state/held_arrays_rejected.kt::changeThroughAlias,keepAlias,writeThroughParameter,reuseStored,storeShared,storeTwice`.

### Owner marks

The token slots of all objects are one field of `sharedRoot()`, `shared_token`. A token is live when the slot of
`holder(token)` contains it (`conversion/OwnerMarkEncoding.kt::OwnerMarkState`), and `mark` is an uninterpreted function
from an object to its owner mark. SPECIFICATIONS.md, "Owner marks", has the rules. They are quantifiers like the shared class
laws, with the same argument about sync points. Beyond that argument the program assumes:

- **One holder.** `holder(token) == object` where a token enters a slot. A slot is `@Unique`, the uniqueness checker requires a
  unique token wherever one is stored in it (`uniqueness/plugin/HeldArrays.kt::storesOnlyUnique`), and a read of a slot
  gives a shared token. So a token enters one slot, once, and a token that left its slot is never live again.
- **An unused token.** No object has the token as its mark when it enters a slot, because an object that stores a token as its mark
  shares it. The rules about stored objects therefore hold after the write if they held before it
  (`linearization/OwnerMarkWrites.kt::installToken`), and `replaceToken` proves them before.
- **Fixed marks.** `mark(object)` is the value of the `@OwnerMark` property, which verified code never assigns. `mark` is `null` for
  primitive values, for `null` and for the final classes of the program without an owner mark.
- **New objects.** A constructor of a class with an owner mark or a token slot does not pass `this` on, so no shared path
  has reached the object when the call returns. The caller then moves its properties to the shared state.
- **Quiet constructors.** Such a constructor, and one of a token class, leaves the shared state unchanged when its code only
  computes values and stores them in the new object (`conversion/QuietConstruction.kt`). The visitor of [constructors under a `changes`
  clause](#frames-of-shared-objects) decides this, and the constructor's method has it as a postcondition. It skips a `preconditions`
  block, which never runs.

No function owns an object with a token slot or an owner mark. An owner could move the token out of the slot after it had
lent the object, and could write an object without the proof that it is not frozen.

The trust report does not list these assumptions about code that SnaKt does not verify: that it assigns no owner mark, puts
no token into a second slot or back into one, and keeps the two rules for writes.

Tests: `language/shared_state/quiet_construction.kt::createsInner,createsOmitting`, `language/shared_state/owner_marks.kt`, `language/shared_state/owner_marks_classes.kt`,
`language/shared_state/owner_marks_rejected.kt::returnRetiredToken,copyToken,copyGenericToken,changeThroughAlias,own,LeakingNode,LeakingBuilder`.

### Calls of function objects

An ordinary function object has no contract, and its call is a call without a Viper method. It may write to each
argument that it borrows: the caller keeps the predicate of such an owned argument and forgets the values under it.
Its class laws are assumed again, as after any shared borrow. The caller gives up every other owned argument, which
the function object may keep. A function object
cannot capture state the caller owns: uniqueness checking rejects capturing an
annotated owned root, and a root it inferred owned becomes shared at the
capture (see "Lambda values"). A function object stored in an object during
its construction cannot capture that object either: such a construction makes
its objects shared (SPECIFICATIONS.md, "Annotations").

Tests: `language/soundness/function_object_effects.kt`,
`language/classes/laws/law_function_property.kt`.

### Operands that a later operand moves

A call or a write evaluates an operand before the operands after it, which may move its object to another path that the function
owns. The callee, or the write, then reaches that object as a shared one, while the function holds its predicate at the new path.
`linearization/FoldState.kt::placesAfterMove` finds the paths that may hold the object: `FoldState` records every
move and every loan to a callee that may move objects between its arguments, and the point at which each operand and each
temporary read its path. Before the call or the write, the program forgets the values under these paths. They are all the
paths that the function owns, except where only callees that borrowed an owner may have moved the object: then they are the
arguments of those calls. An inline call is rejected where its operands or its body move an object that it takes for a parameter without
ownership, since the body may write to the object at any point. A write to a property or an element of an object is rejected
where the value written moved that object to another owner: conversion reads a path that is declared `@Unique` as owned, and
`FoldState` no longer holds it.

A callee may keep the object of a parameter that is neither `@Borrowed` nor `@Unique`, or return it. If the function moved the object to another owner, a
write through one reference would leave facts about the other stale, at any point after the call.
`linearization/FoldState.kt::mayHaveOtherOwner` finds these operands from the same record, and the call or the store is rejected with
`UNSUPPORTED_OWNERSHIP`. This covers functions, `@Pure` ones unless their result is a value type, constructors, receivers, operators, setters, function objects, library calls, the value that a property store, an array store or `fill` keeps, and the elements of a vararg array, both when the array is built and when its call runs. An object that a later
operand only shares has no owner, so it is accepted.

A `@Unique` parameter needs an object that has no other owner and that no other code refers to. The call is rejected in the same way
where a later operand may have moved the object to another owner: Viper still has its predicate, so the verifier alone would
accept the call, and `FoldState` would go on holding the object at its new path. Sharing an object also leaves its predicate behind.
`FoldState` records each object that a call, a store or a lambda value takes as a shared one, also where a conditional may
denote several. `linearization/FoldState.kt::mayBeShared` finds an operand whose object, or a part of it, a later operand shared, and
the call is rejected with `UNSUPPORTED_OWNERSHIP`. Both rules cover functions, `@Pure` ones too, constructors, receivers and operators.

An inline call stores such an operand in a temporary, which takes the predicate on entry to the body, after all operands have been
evaluated. Until then the function holds the object at its path, so a write by a later operand is accounted for there. Both rules
apply on entry. A call where a later operand stored another object at the path is rejected too, because the predicate held there is
no longer that of the operand.

Tests: `ownership/shared_operands.kt`, `ownership/values/vararg_operand_moves.kt`, `language/ownership/moved_operands.kt`.

### Pure callback parameters

A direct invocation of a checked `@Pure` parameter has a stable application term, indexed by a token
for the callback and the modeled argument. The token describes behavior, not Kotlin's function-object
identity: it cannot be tested for identity or stored, and can be passed on only to another `@Pure` parameter,
which receives the same token. When the receiving parameter has a type parameter as its result type and the forwarded
one returns `Int` or `Boolean`, the two use different application functions, and the call equates them on the forwarded
callback's input type. A caller supplies the defining
equation only for arguments of the callback's input type. A callback cannot mutate or store an
argument, but may return it. An `Int`-valued application produces a result in the JVM `Int` range.

The defining equation is assumed for every call of the function, so no call may reach the function without its callback
being checked. A call through an overridden or implemented member checks callbacks against that member's parameters,
which need not be `@Pure`. Only functions that no such call reaches can therefore have `@Pure` parameters: top-level
functions, private members, and non-overriding members of final classes. A final member of an open class is excluded
because a subclass can inherit it as the implementation of an interface member. References to functions with `@Pure`
parameters are rejected.

A verified call must supply a forwarded `@Pure` parameter or code in the total expression fragment. The operations are
built in on `Int` and `Boolean`; division requires a literal divisor other than zero or −1, so it cannot throw
or overflow. A call in the fragment is replaced by the body of its target, a source `@Pure` top-level function whose
body is itself in the fragment; recursive targets are rejected, so the replacement ends. The fragment rejects
integer operations selected for overflow checking and excludes
state access, allocation, explicit throws, and loops. External models cannot require pure callbacks. A named
reference may not run top-level property initialization. Code invoked outside verified callers is conditional on the
same obligation, as with other function preconditions. Kotlin does not enforce the type annotation at
runtime.

Tests: `diagnostics/language/functions/pure_callbacks.kt`,
`diagnostics/language/functions/pure_callback_members.kt`,
`diagnostics/language/functions/pure_callbacks_rejected.kt`.

### `Int.compareTo`

`compareTo` returns -1, 0 or 1, as on the JVM.

Test: `language/arithmetic/compare_to.kt`.

### Comparable ordering

`@TrustedComparable` requires the runtime `compareTo` implementations reached through `T : Comparable<T>`
to terminate, return normally and have no effects. Their exact `Int` results must depend only on the two
modeled operands, not on mutable state, erased boxing identity or the time of the call. Kotlin does not
check these requirements. The annotated declaration and code that uses it rely on this assumption; the
trust report names that declaration.

The [JVM natural-order laws](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Comparable.html#compareTo(T))
require sign reversal on swapping operands, transitivity of the strict order, and equal signs when either
of two operands that compare as zero is compared to a third operand. Jormungandr encodes these as sign reversal
and transitivity of the non-strict order. The order can tie distinct values and need not agree with Kotlin
`equals`. Each compatible set of operands must admit this order; the domain leaves comparisons between
unrelated sets unconstrained except for the ordering laws.

On two boxed values of the same type among `Byte`, `Short`, `Int`, `Long` and `Char`, the order is the numeric
order, as their `compareTo` implementations define it. This lets a caller at such a type use a generic
ordering contract. No other type argument, including a class whose `compareTo` breaks the laws, gets a concrete
order: what a caller proves there through the callee's contract or `@Pure` definition rests on the callee's
assumption, which the caller's trust report entry names.

`diagnostics/language/operators/comparable_order.kt` checks that the ordering laws do not extend to an
unannotated call, a concrete override or an arbitrary interface receiver, and that they imply neither
strictness at a tie nor exact negation of the comparison result. It also checks that a comparison evaluates
its receiver before its argument and that an override must satisfy its inherited ordering clause.
`diagnostics/language/operators/comparable_order_callers.kt` checks that wrong generic bodies and wrong callers
fail, that a tie does not imply identity, that the operators are rejected in a contract without the annotation or
under a nullable bound, and that callers with an unlawful class report the assumption.

### Exceptions inside `try`

A `catch` sees the state at each site that can throw in the `try` body, as
SPECIFICATIONS.md, "Exceptions", lists them, including an `==` that calls an
`equals` other than value or identity equality. The site's exceptional exit
jumps to each enclosing `catch` before the site's effects apply; a call's
`catch` sees the state before the call. That is sound because the only owned
state a `try` body may hold belongs to locals declared in it, and the function
owns nothing else (SPECIFICATIONS.md, "Rejected constructs"). The check runs where the `try` is converted
(`conversion/StmtConversionContext.kt::holdsOwnership`), so for a `try` in an inlined body it covers every function that
the body is inlined into. A `catch`,
`finally` or later code cannot name those locals, so the permissions an
exceptional exit carries for them go unused; they cover objects no other owned
path reaches. An exceptional exit of a call forgets the shared state, which the callee may have written, except as [Frames of shared objects](#frames-of-shared-objects) says.
So does that of `copyInto`, which may have copied some elements when a store throws an `ArrayStoreException`. A single store and `fill` throw it
before they write anything (`conversion/ArrayStoreOperands.kt::storeMayThrow`). A failing arithmetic operation, and an
primitive array, `Array<T>` or String index out of bounds, is a proof obligation instead, so a
`catch` never needs to see it. An unmatched
exhaustive `when` has no edge: see "Closed hierarchies".

Tests: `language/control_flow/exception_sites.kt::midTry,castCatch,sharedGetCatch,shortArrayCatch`,
`language/soundness/implicit_throws.kt`,
`language/soundness/array_store_exceptions.kt`,
`language/soundness/equality.kt::equalsCatch`,
`language/classes/ownership/unique_try.kt::tryWithUniqueLocal,tryWithUniqueLocalBeforeTry,tryWithUniqueLocalInCatch,inlinedTryWithUniqueParameter,inlinedTryWithUniqueLocalBeforeCall,tryWithUniqueLocalInLambda`.

### Conditions for throwing

A function `f` with `throwsOnlyIf` has a Viper function `throws_f` whose
precondition is the method's and whose body is the condition
(`throwsConditionFunction`). Each exceptional exit of `f` asserts
`old(throws_f(parameters))` before its `inhale false`, and every site that may
throw, calls included, gets an exceptional exit (`mayThrow`), so no escaping
path skips the assertion. A catch may still receive any exception, so the
paths into a `catch` are unchanged. The exit after the assertion ends in
`inhale false`, so the ownership state it carries reaches no other path.

A call to a callee with a condition branches, just before the Viper call,
into `inhale throws_g(arguments)`, for a callee `g`, followed by the caller's exceptional
exit. The callee proved its condition in its entry state, which is the state
at that point. Inhaling the function application checks its precondition,
which is the callee's precondition in the same state; the call checks the
same precondition, so a failure of the inhale is not reported
(`ReportedVerifierErrors.add`) and the call reports it. A call that dispatches
to an override assumes the condition of the declaration it names: the
refinement method of each override asserts, after calling it, that the
override's condition in the call's state implies the overridden condition in
the entry state (`OverrideRefinement.kt`).

Each of these bodies is checked this way against the condition of its signature
(`CompleteFunctionSignature.throwsOnlyIf`, `exceptionEscape`): a function, a
constructor, an inline function, a property accessor, a lambda program and the
initializer of a top-level property. The own program of
an inline function checks no escape at a call of a function parameter that
Kotlin inlines (`isInlinedParameterOfCheckedFunction`). No caller relies on
that program: each one converts the body again with the lambda it passes and
checks every exit against its own condition. A read or write of a property
whose accessors are exception-free by default (`hasExceptionFreeAccessors`)
assumes the default condition of the accessor header. Each accessor that the
sources write proves it, a generated accessor of a backing field does not
throw, and `propertyCheck` (`conversion/MemberObligations.kt`) refuses a class
whose implementation of such a property is delegated, `lateinit` or outside
the sources.

The assertion uses entry state, while the condition's precondition is the
method's; `old(...)` evaluates both in the entry heap, where the precondition
held. JVM failures such as `StackOverflowError` can leave any method and are
outside the claim, as SPECIFICATIONS.md, "Conditions for throwing", states.
An external model's condition is trusted like the rest of its contract; the
contradiction check of external specifications does not cover it.

Tests: `specifications/throws_only_if.kt::throwTooOften,requireTooStrict,callerTooStrict,callerBreaksPrecondition,callerOfUnspecifiedForbidden,currentStateIsNotEntryState,caughtStillChecked,Loose,Unclaused,inlineTooOften,inlineRunsStored,callerOfInlineForbidden,callerOfInlineParameter`,
`specifications/exception_free_by_default.kt::Gauge,readsDelegated,Computed,Deferred,Unset,uncalledInline,runsStored,passesThrowing,keepsThrowing,startsThrowing`,
`specifications/external/throws_only_if_external.kt::digitTooStrict,unclausedLibraryCall`,
`specifications/throws_only_if_varint.kt::readVarintTooEager`.

### Exceptional postconditions

The function body checks each block whose declared exception class is the exact class of the thrown value. A final,
non-null static class determines that class; a general superclass type does not. The
operand is evaluated before the check, and exceptions raised by evaluating it are separate exits. Any modeled
exceptional exit whose class is unknown asserts `false`; an opaque call therefore cannot establish a contract by
reusing its entry state as the state after throwing. `try` is unsupported in a function with these contracts, so
a `finally` block cannot mutate the heap after the check. The same JVM failure boundary as for `throwsOnlyIf`
applies. Callers receive no assumptions from these blocks.

A check binds the block parameter to the evaluated exception object. Viper `old` reads the method-entry heap and
may not read the exception parameter, which is not an entry value. A current-state mutable read needs retained
ownership or a [shared `var` property](#shared-var-properties), as in a normal postcondition; checking the clause
neither inhales permissions nor assumes its truth.

Tests: `specifications/exceptional_postconditions.kt`, `language/shared_state/shared_properties_exceptions.kt`.

### Exception-free library calls

`isExceptionFreeLibraryCall` (`conversion/ExceptionFreeLibraryCalls.kt`) gives
no exceptional exit to `to`, to the `Pair` and `Triple` constructors, and to
`toString`, `hashCode` and `equals` on a receiver whose static type is
`String`, `Char`, `Boolean` or a signed or unsigned primitive number type. The
claim rests on the library's implementations of these final classes, which
Jormungandr does not check; the check names the receiver's static type, so a call on
`Any` or a type parameter keeps its exit. The bundled model of `Map.getValue`
gives the condition `!containsKey(key)`, trusted like the model's other
clauses: it relies on the map's `get` and `containsKey` not throwing, as the
`@Pure` models of those members already do.

Tests: `specifications/exception_free_library_calls.kt::showsInt,hashesString,constructsPair,hashesAny,showsAny,lookupPresent,lookupMissing`.

The same check covers further library calls on trusted knowledge of their
implementations: the `StringBuilder` constructors without a capacity or `CharSequence`, collection
factories that only allocate (a hashed factory's `vararg` overload only for a
key type among those final types), and `add(element)` on a `MutableList` or
`ArrayList` that a `mutableListOf`, `arrayListOf` or `ArrayList` constructor
call created, directly or through a `val` that cannot be overridden and has no
custom getter. Such a `val` is assumed initialized wherever it is read, as all
field reads are. Concatenation and `StringBuilder.append` past
`Int.MAX_VALUE` code units leave by `resourceExhaustionExit`
(`conversion/StmtConversionContext.kt`): catches may receive the exit, and it
checks no `throwsOnlyIf` condition, also after a `finally` block, since resource exhaustion is outside the
claim. Growing a collection past `Int.MAX_VALUE` elements is resource exhaustion and outside the safety claim; collection calls retain their ordinary exception handling. The growth models of `Collection.plus`, `MutableList.add`, `MutableSet.add` and `MutableMap.put`/`set` have no size precondition and give the new size on normal return. The JVM may raise `OutOfMemoryError`, or `NegativeArraySizeException` from `ArrayList(size + 1)` in `Collection.plus`. `buildString`, `buildList`, `buildSet` and `buildMap` run their lambda
on an unconstrained shared builder and return an unconstrained value; the
claim that the call itself throws nothing else rests on their library
implementations.

Tests: `specifications/exception_free_allocations.kt::concatenates,concatenatesAny,templatesAny,buildsWithCapacity,buildsStringThrowing,anySet,anyMap,addsToLocal,addsToParameter,addsToVar`.

### Arrays

A primitive array's predicate holds a sequence of integers bounded by its element type, including signed
16-bit `ShortArray` elements. The model assumes JVM primitive array reads and writes preserve these values and that
new `ShortArray` elements are zero. An `Array<T>`'s
predicate holds a sequence of references with no element-type invariant. Both
predicates tie the sequence length to a heap-independent length function, since
an array's length never changes. Generic reads rely on the static-typing
assumption in "Type invariants". Disjoint copies, on `Array<T>` and the signed
primitive arrays, splice the source sequence into the destination sequence. Filling splices in a sequence of the
specified length that repeats the element. `copyOf`, and on the signed primitive arrays `copyOfRange`, gives a new array a
slice of the source, which `copyOf(newSize)` pads with zeros, or with nulls on `Array<T>`. There
it also assumes that each kept element has the static type `T`, as a read of the element would. On a shared source or destination they read and write the
elements described in [Shared array elements](#shared-array-elements). These encodings trust the
documented stdlib bulk-operation contracts, including that a copy shares no storage with its source; a copy within one owned array has no encoding.

Access, bounds and factory behaviour are specified in `SPECIFICATIONS.md`,
"Primitive arrays", "Array<T>" and "Exceptions". The encodings live in
`embeddings/types/PrimitiveArrayEmbedding.kt`, `embeddings/types/GenericArrayEmbedding.kt`,
`linearization/LinearizationVisitor.kt`, `linearization/InvocationLinearizer.kt` and `linearization/ArrayAccess.kt`.

Pure shared-element results follow SPECIFICATIONS.md, "Pure functions and specifications".
Their SSA reads assume no result invariants. Contract reads can use the typed
projection described in [Type invariants](#type-invariants). Element reads unfold the array
predicate around the sequence lookup. Residual trust remains the erased-type boundary in
[Type invariants](#type-invariants); the reader rule introduces no element ownership
or additional typing assumption.

A specification's element read unfolds the array predicate around the sequence
alone, so a `@Pure` call in the index takes the owner's predicate folded and
proves its own preconditions; this assumes nothing.

Tests: `language/pure_functions/array_element_readers.kt`,
`language/pure_functions/pure_contract_calls.kt::getPastEnd,copyShifted,growWrongHeap`,
`stdlib/array/int_array_elements.kt::readPastEnd`,
`stdlib/array/short_array.kt`,
`stdlib/array/generic_array_elements.kt::readPastEnd,newArrayNonNull`,
`stdlib/array/generic_array_bulk.kt::copyGrow,fillWindow,copyPastEnd,selfCopy`,
`stdlib/array/shared_array_bulk.kt::copyKeepsOtherSlots,copiedElementsDiffer,copiesDiffer,copyToAlias,fillReplaces,shiftPastEnd`,
`stdlib/array/primitive_array_copy.kt::grow,growOneShort,pastDestination,selfCopy`,
`stdlib/array/primitive_array_fill_copy_of.kt::growZeroesOneMore,fillPastWindow,negativeSize,rangePastEnd`,
`ownership/stdlib/generic_array.kt::fillMovesValue,copyResultMovesDestination`,
`language/soundness/erased_generics.kt::castArrayElement`,
`language/control_flow/exception_sites.kt::sharedGetCatch,shortArrayCatch`.

### `StringBuilder`

A `StringBuilder`'s predicate holds its contents as a String: at most
`Int.MAX_VALUE` characters, each a `Char`. A builder from a constructor whose parameters are all `Int` capacities is empty; another constructor
states nothing about the contents. On a shared
builder, `length` and `toString` give arbitrary values and an append is dropped
(`embeddings/types/StringBuilderEmbedding.kt`). For `append(CharSequence, Int, Int)` with a non-null `String`
argument, `linearization/InvocationLinearizer.kt` relies on the documented half-open range, the return of the
same builder and the bounds check before the write. It checks the bounds even on a shared builder. The trust
report does not list these intrinsic operations.

Tests: `stdlib/string_builder/append_slice.kt::sliceOrder,invalidSlice,reversedSlice`,
`stdlib/string_builder/string_builder_specs.kt::wrongLength,appendSharedForgets`,
`language/strings/string_domain.kt::overlongBuilderAppend`.

### Value ranges

`domains/IntegerBounds.kt` and the injections of `domains/Injection.kt` give
each `Int`, `Long`, `Short`, `Byte` and `Char` its JVM range, each `UByte`, `UShort`,
`UInt` and `ULong` its unsigned range, and each String at
most `Int.MAX_VALUE` characters, each a `Char`. A quantified variable of these
types ranges over the same values. The injection into `Ref` is one-to-one, so
equal values are equal references; "Boxed identity" says why `===` cannot
observe that.

`embeddings/expression/IntegerOperators.kt::wrapLong` normalizes a mathematical
result `p` before injection: with `H = 2^63` and `M = 2^64`, it returns
`p - M * floor((p + H) / M)`. Viper division by positive `M` is floor division.
The floor inequality places the result in `[-H, H)`, and its difference from `p`
is a multiple of `M`; these uniquely determine the signed 64-bit result even for
full-range products. The constants are mathematical AST expressions. Injection
therefore asserts bounds on the normalized value, rather than the raw product.
A bounded operation applies `domains/BoundedIntegerDomain.kt::bounded` to its mathematical result `p`. The axiom
for each type states two facts of every application: the value is in the type's range, and it equals `p` when `p`
is in range. Kotlin computes the representative of `p` modulo the type's width, for arithmetic, narrowing,
signed/unsigned and Char conversions, `MIN_VALUE / -1` and `floorDiv` alike. That representative depends only on `p`
and the type, lies in the type's range, and is `p` itself when `p` does, so it is a model of the axiom and no
trusted assumption is introduced. The axiom states nothing else about an out-of-range `p`. A zero divisor has no
mathematical result, so the nonzero check stays a precondition in every mode.
The mode selection rules live in SPECIFICATIONS.md, "Integer arithmetic".

Division by a variable is nonlinear, and Z3 often cannot derive the sign or size of the result from the equation that defines
it. The Viper functions for division and remainder therefore also state linear facts
(`IntegerOperators.kt::quotientBounds,smallDividendRemainder`). These functions have no body, so Viper assumes the facts
without a proof, as it does the defining equation. Each fact follows from that equation for all integers, so none of them
is a new assumption. Let `b > 0` and let `q` be `a / b` rounded toward zero or down:

- If `a >= 0`, then `0 <= a / b <= a` because `b >= 1`. Both roundings give the floor, so `0 <= q <= a`.
- If `a < 0`, then `a <= a / b < 0`. Rounding to an adjacent integer does not pass the integers `a` and `0`, so
  `a <= q <= 0`.
- If `a >= b`, then `a / b >= 1`, so `q >= 1`.
- If `0 <= a < b`, then `0 <= a / b < 1`, so `q = 0` and the remainder `a - q * b` is `a`.

A bounded division equals `q` for every positive divisor, because only a division by -1 can leave the type's range. The
functions state no such fact for a negative divisor.

Unsigned values are mathematical integers, not reinterpreted signed bits. Their wrapping arithmetic and
`@WrappingNarrowing` conversions reduce the result into the target range modulo 2^8, 2^16, 2^32 or 2^64
(`IntegerOperators.kt::wrapInto`), which is Kotlin's reinterpretation of the low bits. Division and remainder use
Viper's `\` and `%`, which agree with Kotlin's truncating division on non-negative operands. Unsigned bounds above `Long.MAX_VALUE`
are sums of literals (`IntegerBounds.literal`). The runtime types and injections of unsigned types are declared only
in programs that use one.

Tests: `language/arithmetic/unsigned_arithmetic.kt`, `stdlib/array/unsigned_arrays.kt`,
`language/arithmetic/checked_integer.kt::subOverflow,constantOverflow`,
`language/arithmetic/bounded_arithmetic.kt`, `language/arithmetic/variable_divisor.kt`,
`language/arithmetic/overflow_sensitive.kt`,
`language/arithmetic/overflow_sensitive_file.kt`, `language/arithmetic/overflow_sensitive_variables.kt`,
`language/arithmetic/wrapping_arithmetic.kt`, `language/arithmetic/wrapping_long_arithmetic.kt`
(endpoint products, signed negative products, checked isolation and branch-local
nonvacuity probes), `language/strings/string_domain.kt::overlongPureResult`.

### String literals

A String literal is a bodiless function (`domains/StringLiteralFunction.kt`)
whose postconditions give the literal's length and its character at each index.
They are computed from the literal's value.

Test: `stdlib/strings/long_literals.kt::wrongLengthOfLongLiteral`.

### String and byte array loops

`conversion/ForElementConversion.kt` models the standard `for` loop over a `String` or `ByteArray` as indexed
reads from the original receiver, in order, up to its fixed length. It relies on Kotlin iteration order and on a byte
array read observing the value at that iteration, not a copy taken at loop entry. As with `for` over `indices`,
the trust report does not list the compiler's loop lowering.

Tests: `language/control_flow/for_ranges.kt::notAlwaysDigits,bytesCanChange`.

### String members

The bundled specifications of `first()` and `last()` (`formver.compiler-plugin/plugin/resources/external-specs/Strings.kt`)
state, for a `String` receiver only, that the call throws only when the string is empty and otherwise returns its first or
last character. The trust report lists them as `bundled spec`. An explicit `toString()` that resolves to the member of
`String` is assumed to return its receiver (`conversion/Concatenation.kt::convertStringToString`); the trust report does
not list this assumption.

Tests: `specifications/external/stdlib_strings.kt::firstIsNotSecond,lastIsNotFirst,firstOfOtherSequence,lastMayThrow,toStringOfStringIsNotAnother`.

### Unconverted bodies

Callers use constructor headers. Jormungandr verifies the constructors, property
initializers and `init` blocks of every source class against those headers
(SPECIFICATIONS.md, "Verification Control"). For an enum, it verifies them for the arguments of each entry, with
the initializers in the entry's body (`entryConstruction` in `conversion/EnumConstruction.kt`). A construction it cannot convert or
that breaks the construction discipline is skipped, and its header then states
no field values. The initializer and the delegate of a top-level property are a Viper method of their own
(`conversion/TopLevelInitialization.kt`), which exports no facts and, under `exception_free_by_default`, is checked
to raise no exception; a read of such a
property is an opaque call. One that is a literal, a `const val`, an object or an enum entry, and the initializer of a
`const` property, has nothing to check and gets no program.

The default value of a parameter is a Viper method of its own (`conversion/DefaultValues.kt`), verified for every receiver and
earlier parameter of their types. It assumes no precondition of the function. A default value that is a literal, a `const val`,
an object, an enum entry or an earlier parameter has nothing to check and gets no program. Nor does one of an enum constructor that
an entry runs: only the enum's own construction can call it, and the entries verify the default values that they use. Calls do not rely on this proof: each
call that omits the argument converts the default value again, with its own arguments.

Property accessor bodies are verified against their callers' header
(SPECIFICATIONS.md, "Verification Control"). The header of a setter states the
setter's contract only where every write checks it: `conversion/SetterContracts.kt`
rejects a contract that an override could replace, or whose precondition a write
through a supertype could skip. Such a header has the name of its class, so setters
of properties with the same name in other classes have their own.

Tests: `language/soundness/accessors.kt`,
`language/properties/setter_contracts.kt`,
`language/soundness/constructor_bodies.kt`,
`language/soundness/law_free_constructors.kt`,
`language/soundness/construction_skips.kt`,
`language/functions/default_value_programs.kt`.

### Family transfers and observer views

`embeddings/types/FamilyTransfer.kt` and `ObserverBinding.kt` hand one object
between its class presentation and an interface presentation, and assume that
the observers of the two agree. Nothing proves that the two footprints are the
same.

Tests: `language/soundness/footprints.kt`,
`language/classes/laws/zero_law_roundtrip.kt::permanentZeroLaws`,
`language/classes/observers/observer_domains.kt::outsideWindow`.

### Type invariants

After a read, a cast, a call result or a generic adaptation, the encoding
inhales the value's type and access invariants
(`embeddings/expression/TypeOp.kt`). The same holds for the parameters at the
entry of a function or a custom accessor (`ProgramConverter.registerAccessor`).
Kotlin typing justifies
them, except for a type argument: the encoding assumes that a value has its
substituted type argument, but the JVM checks it only where Kotlin inserts a
cast. The substituted parameter and result type conditions of calls on instantiated
generic receivers are part of this assumption. Their member contracts come from
the declaration and are verified against its erased bounds.
`IterationSequence.get` and the collection templates apply this
substituted element-type assumption to each indexed element of their
iteration snapshot. An unchecked
cast to `Cell<Int>`, `List<Int>` or a type parameter `T` gives a value read as
`Any` a type it does not have, and an assertion about that type can verify with
a false result.

Two runtime checks compare with a type that the encoding does not have: one against a `reified` type parameter,
which stands for its bounds, and a cast to an array type, whose component type the encoding drops. Unless the static type
of the value already decides such a check, its success implies the bound or the array class, and its failure implies
nothing (`UndecidedCheck`). `is` and `as?` then have an arbitrary outcome, and `as` may throw.
Test: `language/types/undecided_type_checks.kt`.

An eligible `List<T>` or `Array<T>` read in a contract applies a projection to
the underlying read. The projection preserves an element that already has the
substituted type and leaves other results unspecified within that type. It
relies on the same erased-type assumption: a successful read in a well-typed
Kotlin execution already has the substituted type. The underlying read still
requires its bounds and permissions. The projection needs an independent
inhabitant of the result type, since even an empty collection can have an
uninhabited element type. Jormungandr recognizes null as a witness for nullable
nominal types. It recognizes a source class without type parameters as having
instances when no law restricts it and the types of its properties, inherited
ones included, have values themselves; a sealed class also needs a subclass
with instances. An `init` block that always throws makes no difference: no
fact about instances comes from `init` blocks, so an instance contradicts
nothing that a proof assumes.

Tests: `language/types/typed_collection_elements.kt` for contract reads,
nullable results, and bounds; `language/soundness/erased_generics.kt` and
`language/soundness/erased_iteration.kt`, whose `UNSOUND` cases verify,
`language/classes/interfaces/interface_family_downcast.kt::downcast`,
`language/classes/members/generic_member_contracts.kt`.

### Casts to mutable views

A library function may return a view of its receiver, as `List.subList` does, and an iterator reads the collection it came from.
The model of such a function borrows the receiver, so the owner keeps its facts while the view lives. A write through the view
would change the owner's collection without the owner's knowledge. A view has a read-only type, so the write needs a cast:
an `as` or `as?` cast, or a smart cast, to a subtype of `MutableIterable`, `MutableMap`, `MutableIterator` or
`MutableMap.MutableEntry` is `UNSUPPORTED_FEATURE` if the operand type is not a subtype of any of them
(`rejectCastToWritableView` in `conversion/ImmutableCollections.kt`). This restriction does not apply to an `is` test alone.
Code that Jormungandr does not verify is trusted not to write a read-only collection or iterator that it receives.

Tests: `language/soundness/mutable_view_casts.kt`, `ownership/values/immutable_collections.kt::castToMutable`.

### Immutable collections

The observers of an `@Immutable` collection are uninterpreted functions of the collection that take no permission, apart from
one to the version of the shared state for an [observer that may read it](#pure-functions-without-a-converted-body)
(`conversion/ImmutableTwins.kt`). Their contracts and the laws of the collection's model are postconditions, so they hold
for every value of the collection's type. An owned collection gives its observers' values to them once, where the
collection becomes immutable. The checkers let only fresh results become immutable, after which no path owns the
collection.

This assumes that no code modifies the collection afterwards:

- a read-only collection that code Jormungandr does not verify casts to `MutableList`, `MutableSet` or `MutableMap` and then
  modifies breaks the assumption. In verified code such a cast is unsupported; see [Casts to mutable views](#casts-to-mutable-views);
- a library function with a model, called on a read-only collection, must not modify it. The bundled models describe
  functions that do not. A user's external specification of a function on a read-only collection asserts this too;
- code that Jormungandr does not verify must pass only collections that nothing modifies to an `@Immutable` parameter.

A call of a library function on an immutable collection is verified as a call on an owned collection with the same
elements, so its postcondition says nothing about the identity of the receiver.

Tests: `ownership/values/immutable_collections.kt`, `ownership/annotations/immutable_declarations.kt`,
`specifications/payment_ledger.kt`.

### Shared `var` properties

For each `var` property that a program reads on an object the function does not own, the program has one field of the
object `sharedRoot()` (`domains/SharedStateDomain.kt`). It maps every object to the property's value on it, so a write
through one reference is seen through every alias. The field belongs to the original declaration of the property, so an
access through a subclass of a generic class or through a type argument uses the same field, and the annotations and
accessors of that declaration decide whether the access forgets. The value has the property's type and carries no
ownership. [Shared writes to law-bound fields](#shared-writes-to-law-bound-fields) describes its laws. Every method takes and returns full permission to these fields, so a call forgets all of them
except what the callee's postcondition and its [`changes` clause](#frames-of-shared-objects) state, and except after a
[constructor that writes only new objects](#frames-of-shared-objects). A loop head keeps only what the loop invariants state.

The program also forgets them:

- at a call without a contract, including a call of a function object, a dynamic `equals` and an exceptional exit of a
  call or of a function object, but not at a constructor call that [writes only new objects](#frames-of-shared-objects). A library function of `kotlin`, `kotlin.math`, `kotlin.ranges` or `kotlin.text` that
  takes and returns only primitive values, `String` and `Unit` runs no code of the program and keeps them. So do the
  concatenation, with `+` or in a string template, of values whose static types are primitive types, `String` or their
  nullable types, and the calls under [Calls on library objects](#calls-on-library-objects);
- where an owned object other than an array may become shared: the values it holds as an owned object are not in these
  fields. An array has no `var` properties, and an object stored in it is shared from that store on. This includes
  a move to a place whose type has no unique predicate, such as `Any`, `Any?` or a `@Manual` class, and a loan to a
  parameter of such a type, even when the place is `@Unique`: its object is read and written as a shared one.
  [Sharing a list or iterator](#sharing-a-list-or-iterator) of the library forgets nothing;
- where a call, also one of a `@Pure` function, omits an argument whose default value is compiled
  (`conversion/CallArgumentConversion.kt::compiledDefault`). The caller also forgets what the owned arguments before it hold,
  as at a call of a function object ([Calls of function objects](#calls-of-function-objects)). A function in a package of the Kotlin library is assumed to change nothing there;
- at a constructor call, except that of a primitive array from its size alone, such as `ByteArray(n)`, which runs no code
  of the program, that of a quiet constructor ([Owner marks](#owner-marks)) and that of a constructor that
  [writes only new objects](#frames-of-shared-objects); on entry to a `@Synchronized` function,
  and at every access of a property or Java field that is not known to run no code of the program and to see no write of
  another thread.

A `var` with a default getter and a custom setter also has such a field, unless it can be overridden, is delegated or
synchronizes threads. A read through a shared path takes the value from the field instead of calling the getter. Every
write goes through the field or forgets it: the setter's writes to `field` update it on the setter's `this`, a call of
the setter forgets it except for what the setter's contract states, and a write through a supertype's property calls a
setter that forgets it. `field` in a function or class nested in the accessor denotes the accessor's `this`, and is an
unsupported construct where that object is not known. On an owned object the getter is called, whose result is arbitrary.

Known are a stored property of the program with default accessors that nothing overrides and no `by` delegates, unless
it is `@Volatile` or has a `@Synchronized` accessor and the function does not own the object; an abstract `val` of a
sealed class or interface that every class below it implements with such a `val`; a `@Pure` property of
the program that nothing overrides and no `by` delegates; a final Java field; `modCount` of
`java.util.AbstractList`, which is not volatile; the size of an array or a string;
`size`, `lastIndex` and `indices` of a collection that the function owns; and the properties of `Pair`, `Triple`,
`IndexedValue`, enum entries and progressions. An exception raised by the program's own operation, such as a failed
cast, keeps the properties. `require`, `check` and `error` keep them only when the message is a `String`, since other
messages run `toString`.

Between these points the program assumes that no other thread writes the property. The trust report lists this as
`no data race` for each such property. A program with a data race on it is outside the guarantee. A `@Volatile` property,
and a `var` with a `@Synchronized` accessor, has an arbitrary value at each read. So do a property of a library,
`@Manual` or interface type and a delegated one, unless a bundled model gives its value, as for the `key` and `value` of a
[`Map.Entry`](#map-entries). A write to a property that the program reads on no shared object is dropped. A `componentN` call reads
its property in the same way. A generated `==` forgets where it reads such a `@Volatile` or `@Synchronized` property,
and takes the other `var` properties it compares as arbitrary values.

An `==` reads its operands as shared objects, unless `equals` is value or identity equality. The shared fields say nothing about an
operand that the function owns, so the program forgets them for it before the comparison
(`linearization/OwnershipChecks.kt::shareYieldedOwned`), which also proves its class laws. Where `equals` may run code of the
program (`implicitlyKeptOperands` in `facts`), that code may keep the operands: the function gives up those that it owns, and the
comparison is rejected when a later operand moved one to another owner. A generated, `@Pure` or lawful `equals` that runs no such code
keeps nothing, so the function goes on owning the operand.

A call of a `@Pure` function keeps the fields, since its body changes nothing and sees no write of another thread. A
source function or property that is `@Pure` may not be `@Synchronized`
(`plugin/src/org/jetbrains/kotlin/formver/plugin/compiler/PureCheckers.kt` under `formver.compiler-plugin/`), and its
body may not read a `@Volatile` property or one with a `@Synchronized` accessor
(`language/pure_functions/pure_synchronized_rejected.kt`), nor a Java field that is not final. Bundled models marked
`@Pure` are trusted.

The first use of a class, an `object`, an enum or a file runs its initialisers. The program assumes that they do not
change `var` properties of objects that already exist, nor rely on a class law that a shared write has broken at that
point, and keeps the shared state at such a use.

A contract may read these properties, since caller and callee state it over the same fields. The function `throws_f` of
a `throwsOnlyIf` condition requires full permission to them. A body evaluates it in the entry state, and a caller
assumes it in the state just before the call, before the exceptional exit forgets the fields. An exceptional
postcondition reads the fields at the `throw`, which keeps them. A contract may not read them where the
fields are not those the caller sees: in a `@Synchronized` function, on a parameter the function consumes, through
a cast that leaves the owned part of an object, or through the variable of a quantifier over references. A class law, and a
`@Pure` function a law calls, may not read a `var` of another shared object: a write to it does not check the law. A
termination measure may not either.

A `@Pure` function reads these properties of its shared parameters from [pictures](#pictures-of-shared-objects).

Tests: `language/shared_state/shared_generic_superclass.kt`, `language/shared_state/shared_generic_volatile.kt`,
`language/shared_state/shared_properties.kt`, `language/shared_state/shared_properties_rejected.kt`,
`language/shared_state/shared_properties_ownership.kt`, `language/shared_state/shared_properties_specifications.kt`,
`language/shared_state/shared_property_laws.kt`, `language/shared_state/shared_property_synchronization.kt`,
`language/shared_state/shared_properties_exceptions.kt`,
`language/shared_state/shared_untracked_owner.kt`,
`language/classes/laws/library_superclass_laws.kt::countModification,modifications`,
`language/shared_state/array_allocation.kt::advances,elementsAcross,initializerWrites`,
`language/shared_state/changes_clause_compiled_defaults.kt::omitsWithoutClause,omitsOwned,omitsOwnedInLoop,omitsOwnedProperty,omitsConditional,omitsAfterMove,omitsAfterReplacement,omitsAfterCallback,lendsPropertyWithDefault`,
`language/properties/setter_contracts.kt::forgetsWrite,shareElement,writeWithoutContract,writeThroughAlias,writeThroughSupertype,run`,
`language/classes/ownership/untracked_write.kt::writeThroughSharedParameter`,
`ownership/owned_equality.kt`, `ownership/implicit_calls.kt`.

### Frames of shared objects

A caller assumes the [`changes` clause](../SPECIFICATIONS.md#frames-of-shared-objects) of its callee after the call and on its exceptional exit: each
field of `sharedRoot()` for properties, tokens or elements maps every object outside the clause as it did before (`SharedColumns.kt::frames`). The callee's program does
not prove this quantifier. It has fields only for what it reads, so the quantifier would say nothing of a write to another property. Each
effect is checked where it occurs instead (`linearization/Linearizer.kt::checkChange,checkUnknownChange`): the object of a write, and of each
entry in the clause of a called function, is listed or new, and an operation that may change anything fails. This holds at every point of
the body, so also where an exception leaves it, and does not depend on the fields of the program.

`NewObject.isNew` (`domains/SharedStateDomain.kt`) is an uninterpreted predicate. The body assumes it of objects that it has created or owned, and nothing
denies it of others. The caller's assumption covers new objects too. It says that a field had the final value before the object was shared, when the
field says nothing about the object. The caller must not know another value at that point:

- it cannot name an object that did not exist;
- an object that it owned and never shared has no known value in the fields;
- an object that it lent has one, which is stale while the caller owns the object again. A call that passes an owned object to a `@Unique` parameter
  therefore gives no frame once the function has shared an owned object (`linearization/CallChanges.kt`).

After a call of a constructor that changes no existing object, the caller assumes that every field of `sharedRoot()` for properties, tokens or
elements is as it was before the call (`linearization/CallChanges.kt`), in every program and without a clause. The argument above about new
objects applies, with the same exception for an owned object given to a `@Unique` parameter. On the exceptional exit, the caller assumes the frame of a
clause without objects.

The caller then also assumes that the version of the shared state, on which
[`@Pure` functions without a converted body](#pure-functions-without-a-converted-body) depend, is the same. Such a function reads only what
its arguments lead to. From an object that existed before the call these are objects that existed too, and the constructor changes none of
them, also no `StringBuilder` or library collection. No call before the construction names the new object. A `changes` clause and the
exceptional exit leave the version unknown.

Where the result of a constructor call is stored as a shared object, returned as one or passed to a parameter that does not own it, the program
assumes that these fields hold the properties that the constructor's postcondition gives
(`linearization/OwnershipChecks.kt::shareNewObject`). This needs the constructor to give its caller the only path to the object: no code can
have named the object before, so nothing is known of its entries. An object whose construction lets `this` escape gets no such facts, and neither
does one that the function has owned under a name. A write that stores the new object in a property also assumes that the receiver, which
is evaluated before the call, is another object.

`conversion/InitializationEffects.kt::onlyInitializes` decides from the source that a constructor changes no existing object. The visitor in
`conversion/ConstructionCode.kt` lists the constructs that it allows and rejects every other one. It rejects a call that runs a
default argument unless it calls a constructor in the source, whose default values the visitor checks with its class. An omitted
vararg without a default creates an empty array, but one with a default can write to an existing object even in a call of a
`@Pure` function (`language/shared_state/quiet_construction.kt::createsWithInheritedDefault`). A read of an enum entry counts
as a first use of the enum, described below. An assignment counts
only on `this` of the class under construction. The check relies on constructors of `kotlin`, `kotlin.collections`, `java.lang` and `java.util`
whose parameters are primitive values and strings to run no code of the program, apart from overrides that a superclass constructor calls.
`uniqueness/src/org/jetbrains/kotlin/formver/uniqueness/plugin/LibrarySuperclass.kt::constructorMayUse` decides whether it can call one. It assumes that the constructors of a `Throwable` in these
packages call no other member of the object than `fillInStackTrace`, and that those of `Enum` and the abstract collection classes call none. The same decision applies to
the superclass call in a construction proof, which also assumes that these constructors throw nothing when they run no code of the program
(`conversion/ExceptionFreeLibraryCalls.kt::isExceptionFreeSuperclassConstructor`).

No program accounts for the initializers that a first use of a file, an object, a companion object or an enum runs: a reference to one
is converted as a read that runs nothing, with or without a clause. Each program assumes that they change no
other object that exists and raise no exception ([First use](#first-use)). The check is made at the initializer and not at its
uses, since a use can hide in an omitted argument, an `equals` or a dependency. `conversion/InitializationEffects.kt::UncheckedInitializers`
applies the walk above to each initializer in the source that the compilation covers, and there accepts only code that is also known
to raise nothing: a read of a `lateinit` property is not accepted, and a library call only when it is one that an exception-free function may make
(`conversion/ExceptionFreeLibraryCalls.kt::isExceptionFreeLibraryCall,isExceptionFreeSuperclassConstructor`). This leaves out integer arithmetic and
comparison, which are library calls. The trust report of every verified declaration lists those that it does not accept,
whether or not the declaration can reach them. It lists none of a compiled dependency, for which the assumption is unchecked. An
incremental compilation updates the list of a declaration only when it compiles that declaration.

The clause of a function that SnaKt does not verify is trusted, as the rest of its contract is.

Tests: `language/shared_state/changes_clause.kt`, `language/shared_state/changes_clause_arrays.kt`,
`language/shared_state/changes_clause_initializers.kt`, whose trust report lists the initializers, also for `keepsAtFirstUse`, which has no clause,
`language/shared_state/changes_clause_compiled_defaults.kt::constructsOmitting,omits`,
`language/shared_state/changes_clause_ownership.kt::constructsWriting,constructsCalling,constructsDerived,constructsInner,givesAfterLoan`,
`language/shared_state/construction_keeps_facts.kt`, `language/shared_state/changes_clause_owner_marks.kt::retiresToken,retiresUnlisted`, `language/shared_state/changes_clause_conditional.kt`,
`language/shared_state/changes_clause_rejected.kt`.

### Calls on library objects

These calls keep the [shared `var` properties](#shared-var-properties) and the
[elements of shared arrays](#shared-array-elements) (`conversion/LibraryObjects.kt::runsOnlyLibraryCode`, which `conversion/Effects.kt::callEffect` reads), unless the user
supplies a model of the function:

- `mutableListOf` and `arrayListOf`, and `iterator()` on an array;
- `add`, `clear`, `get`, `isEmpty`, `iterator`, `listIterator`, `removeAt`, `set` and `size` on a list that such a
  function or an `ArrayList` constructor created;
- `add`, `hasNext`, `hasPrevious`, `next`, `nextIndex`, `previous`, `previousIndex`, `remove` and `set` on an iterator
  that an array or such a list gave.

The receiver is known to be such an object when it is the creating call itself or a `val` that this call initializes,
without a delegate or custom getter, that nothing overrides. The object of a `val` stays the same when other code reaches it.
Any other list or iterator, such as a parameter or a `var`, may be an implementation of the program, so its calls forget.
`contains`, `indexOf` and `remove(element)` on a list run the `equals` of its elements, so they forget too.

Jormungandr trusts that the library runs no code of the program in these calls, and writes no `var` property or array of the
program. A class law of a shared object must hold at such a call, since the call may throw. An argument that the function
owns becomes shared, which forgets as for any other call. An exceptional exit keeps the shared state only where the call is a
member with a model on a receiver that the function does not own.

A function with a [`changes` clause](#frames-of-shared-objects) may make these calls, whatever its clause lists.

Such a call may change the list or iterator itself, so it makes the version of the shared state unknown, on which
[`@Pure` functions without a converted body](#pure-functions-without-a-converted-body) depend.

Tests: `language/shared_state/shared_library_calls.kt`.

### Sharing a list or iterator

An owned object whose static type is a list or iterator type of `kotlin.collections` with a model has nothing in the fields of
`sharedRoot()`, so giving it a shared path forgets nothing (`conversion/TypeResolver.kt::isModelledSequence`):

- it is an object of a library class. A class of the program with such a supertype has a supertype with a model, so its constructors
  give shared objects ([External specifications](../SPECIFICATIONS.md#external-specifications)), about which the fields are up to date;
- its elements are up to date in the fields too. An owned object becomes an element only by a call, which forgets where it shares
  the object. So a use of `list[0]` as a shared object forgets nothing either.

Under any other static type, such as `Any` or a class of the program, the object may be one of the program, so sharing it forgets.

Tests: `language/shared_state/shared_library_lists.kt`, `language/shared_state/owned_list_shared_elements.kt`.

### Pictures of shared objects

A `@Pure` function that reads a `var` property of a shared parameter becomes a Viper function with one more parameter, a
*picture* of that object (`conversion/Pictures.kt`, `domains/PictureDomain.kt`). A picture is a tuple of the values that the properties have
on the object, so the function needs no permission and its definition holds in every state. The domain has only the
projections of the tuple as axioms. A call builds the picture where it is evaluated, after its arguments:

- for a shared argument, from the fields of `sharedRoot()`, so everything that forgets or writes these fields applies to the
  next call;
- for an owned argument, from its predicate, since the fields of `sharedRoot()` hold stale values for it. A property that the
  type of the argument does not declare has no known value, and a call of a function that reads it is unsupported;
- for an argument that may be either, after the program forgets the fields;
- inside another such function, by passing the parameter's own picture on.

The function requires, of each object in its pictures that are not trees, the class laws of its declared type that
[hold for shared objects](#shared-writes-to-law-bound-fields), stated over the picture. It does not
require a law that reads array elements, which such a picture does not hold. A law may be broken where a call evaluates the
function, because such a call is not a sync point, so each call proves the laws, and the function's body and
postconditions are proved from them. Class laws and the functions that they expand do not require any law. Their truth
decides whether a law holds, and a law is stated over fields and not over calls of these functions.

Where the function also reads a held array or another object through the parameter, the picture is a *tree*
(`conversion/PicturedFunction.kt`, `domains/PictureTreeDomain.kt`): what can be read from the object in one state, following
stored properties and elements of held arrays without end. A call builds it from the fields of `sharedRoot()` and the object.
The axioms define the trees of a state: the value of each property on the root, the elements of its held arrays, and the
tree of each object that these refer to. They hold for cyclic objects too, since a pair of a state and an object is a
model of a tree. A child has a tree only if it is null or an instance of a class whose objects the functions read. Every
function requires that a tree is that of its parameter, which each call proves.

- A `val` does not depend on the state. The program states that its getter gives the values of a fixed map, which
  the axioms can mention.
- No axiom relates the trees of two states. After a write or a point that forgets the fields, a call has a new tree.
- For an object that the function owns, the fields of `sharedRoot()` hold stale values, so a call that passes one is
  unsupported.
- Trees may be infinite, so a recursive function needs a measure that does not rest on the tree. The depth measure of a
  shared reference decreases only through immutable constructor fields.
- A function requires of a tree that it is lawful: `lawfulTree(p)`, an abstract Viper function, says that the class laws hold
  for the root of `p`, stated over `p`, and that the trees of the objects the root refers to are lawful. The latter needs a root
  whose class has the property, an index in range, and an element of the type that it is read as, unless the array's declared
  type gives that. A tree has values for other cases too, and they stand for no object. Laws and the functions they expand do
  not require a lawful tree.
- Where the class laws of all shared objects hold, SnaKt assumes that the tree of every published object is lawful
  (`SharedColumns.lawfulTrees`). This is not proved in Viper. It holds because a shared object refers only to shared objects,
  which satisfy their laws there. The assumption is part of the laws in contracts and loop invariants, and follows each check
  of the laws. A call of a function that requires a lawful tree checks the laws first, so it fails between two writes that
  break and restore a law, whichever object they write.
- A local of a `@Pure` function stands for its initializer only if the function never assigns it.

Pictures assume nothing that [Shared `var` properties](#shared-var-properties), [Held arrays](#held-arrays) and
[shared array elements](#shared-array-elements) do not.

Tests: `language/shared_state/shared_pure_functions.kt::wrongPost,notDecreasing,wrongSet,writeSeen,writeAlias,unknownCall,unknownEquals,reference,oldState,quantifiedWrite,ownedWrite,ownedOrShared,inlineArgument,ownedNullable`,
`language/shared_state/shared_pure_functions_laws.kt::unguarded,between,verifyBetween,lawBetween,ownedRange,elementLaw,repair`,
`language/shared_state/shared_pure_functions_rejected.kt`,
`language/shared_state/shared_pure_trees.kt::uncheckedNext,notDecreasing,unfolds,cyclic,writeChild,oldPicture,unknownCall,change,reference`,
`language/shared_state/shared_pure_trees_arrays.kt::unbounded,uncast,child,finds,writesOther,readsFirstBits`,
`language/shared_state/shared_pure_trees_laws.kt::nonZero,between,verifyBetween,quantifiedBetween,Leaking,unrelatedRoot,otherElements`,
`language/shared_state/shared_pure_trees_rejected.kt`.

### Pure functions without a converted body

A program has no body for a `@Pure` function that is `@NeverVerify` or `@NeverConvert`, for an observer called through its
interface, or for a function of an external model. Where an argument of such a function may lead to an object that can
change and that the function does not own, its value depends on the whole shared state
(`conversion/SharedStateReaders.kt`). `sharedRoot()` then has one more field, an integer *version*, and the Viper function
requires a permission to it, so two calls are known to agree only where the version is the same. Every write of a
property, an array element or a `StringBuilder` makes the version unknown, also a write that the program otherwise drops,
and so does every point that forgets the fields of `sharedRoot()`. A call of a
[constructor that writes only new objects](#frames-of-shared-objects) keeps it. A `@Pure` function that calls such a function depends on
the version too. On an `@Immutable` collection the version is an argument of the content function.

An argument cannot lead to such an object when its type is a primitive type, `String`, an enum without a `var` or a body of an entry, an
`@Immutable` type, or a final or sealed class that stores only such values in `val`s, in itself, its superclasses and
the classes below a sealed one. A value of an open class or an interface may. For a parameter whose type is a type parameter,
the static types of the arguments that the program passes decide.

Trusted are:

- such a function reads only what its arguments lead to, and no other mutable state, such as a top-level `var`;
- an observer called through its interface, and a member of an external model, reads of the objects it owns only state that
  they own. An implementation that is verified and calls a function that depends on the shared state is rejected where its
  observer does not. One that is `@NeverVerify` is trusted;
- a bundled model does not depend on shared state, apart from the `key` and `value` of a [map entry](#map-entries). Its queries of elements are modelled only for
  [known equality](#element-equality-in-pure-collection-queries).

A class law that calls such a function is an `INVALID_LAW`, and a termination measure that does is unsupported. An interface
law that passes a value which may lead to such an object, in a program where the function depends on the version, is not
assumed or proved there.

Tests: `language/shared_state/shared_pure_without_body.kt`, `language/shared_state/shared_pure_without_body_rejected.kt`.

### Shared array elements

For each array class of which a program reads by index or searches an array it does not own, `sharedRoot()` has one
field that maps every array to the sequence of its elements (`ElementMapDomain` in `domains/SharedStateDomain.kt`). A primitive
element is stored boxed. A write replaces the sequence of one array, so it is seen through every alias, and a write to
an array of another class changes nothing. The rules for [shared `var` properties](#shared-var-properties) on calls,
loops, exceptions, contracts and data races hold for these fields too, and the points that forget the properties forget
the elements.

The domain assumes that every map gives an array a sequence of the same length, and the size function of the array
equals that length. An update with a sequence of another length is unspecified, so the axioms hold in the model that
maps each array to the sequences of its length. An element read has the static element type
([Type invariants](#type-invariants)).

An owned array has its elements in its predicate, and what the field says about it is stale. Where the array becomes
shared or is lent as a shared one, the field takes the contents from the predicate, and after a call that
borrows it the predicate takes them from the field; after an inline call or a call of a function object it holds fresh
values. Where an expression that may denote an owned array is read or shared, such as `a ?: b`, and where control flow
joins and only one path owns an array, the program makes only the elements of that array unknown. It forgets all the
fields for an array that is held in a property or by a `@Held` parameter, or whose field a class law reads. It also
forgets them all when an operand evaluated before the read or call assigns the variable, as in
`(if (c) a else b)[run { a = arrayOfNulls(2); 0 }]`, and when the variable is out of scope where the paths join. A local
that the function still owns at a `return` changes nothing there, since no code after the `return` can use it. An
owned object that contains an array forgets them when it becomes shared.

In a program without the field for a class, a copy out of a shared array of that class gives unknown elements and a write
to one is dropped.

Tests: `language/shared_state/shared_array_elements.kt::aliasedArrays,aliasThroughAny,loopWithoutInvariant,unknownCall,unknownEquals,volatileRead,caughtException,writeAfterLoan,mayReadOwned,pureRead,synchronizedContract,quantifiedArrays`,
`language/shared_state/shared_joins.kt::staleAfterBranch,staleAfterAlias,staleAfterLabel,staleAfterReassignedReceiver,staleAfterMove,staleAfterReassignedArgument`,
`language/shared_state/shared_returns.kt::nullOrArrayWrongElement,freshOrSharedWrongElement,localWrittenThroughAlias`,
`stdlib/array/shared_array_bulk.kt::copyToAlias,fillReplaces`.

### Shared inferred locals

A local declared without a type that is passed to a parameter that neither
owns nor borrows it, stored in a property or local that neither owns nor
borrows it, or assigned a shared value, becomes shared instead of being
reported. A local declared without a type that receives it is shared as well,
so the two aliases are never both unique (SPECIFICATIONS.md, "Inferred
locals"). The uniqueness checker records it as shared from that point, joining
over control flow, and the encoding forgets the shared state at that point and reads its `var` fields as
[shared ones](#shared-var-properties) from there. Where a declaration requires a unique value, the checker compares
against the flow-sensitive state of the local and rejects a shared one
(`uniqueness/plugin/EffectiveUniquenessChecker.kt` under
`formver.compiler-plugin/uniqueness/src/org/jetbrains/kotlin/formver/`). A
call on it to a library member whose model owns its receiver is the opaque
library call, which assumes no contract.

Tests: `ownership/inference/shared_inferred_locals.kt::facts after sharing are lost,shared on one branch,assigned a shared value,facts are lost after storing in a shared property,facts are lost after storing in a shared local,facts are lost after copying into an inferred local,facts are lost after assigning to an inferred local,modelled member on a shared collection`,
`ownership/inference/shared_inferred_locals_rejected.kt`.

### Values that hold no function

A value of type `Nothing` or `Nothing?`, such as `null` or a `throw`,
satisfies every locality contract on a function type (SPECIFICATIONS.md,
"Annotations"). Such a value is never invoked: `null` must be checked before a
call, and a `throw` produces no value. A join of it with a function value
takes that function's contract, so `if (b) null else f` is checked against
`f`. The flag is `FunctionTypeFact.holdsNoFunction`, set by
`FunctionTypeFact.noFunction`. It is applied in
`type/contract/plugin/FunctionTypeFactJudgment.kt` (satisfaction) and
`type/contract/plugin/FunctionTypeFactUnifier.kt` (join identity), and
`TerminalLocalityContractResolver`
(`locality/contract/plugin/ExpressionLocalityContractResolver.kt` under
`formver.compiler-plugin/locality/src/org/jetbrains/kotlin/formver/`) produces it.
The `type/` paths are under the same base.

Tests: `formver.compiler-plugin/locality/testData/diagnostics/contract/null_value.kt`,
`formver.compiler-plugin/locality/testData/diagnostics/contract/null_value_rejected.kt`.

### Unique borrows

After a call that borrows an owned value, the callee's verified postcondition
returns the predicate; state the callee could change is havocked. A parameter that is `@Borrowed` but not `@Unique`
is shared in the callee, so the shared state is forgotten before the loan. An owned array has no properties: its loan
only gives its elements to the shared state ([Shared array elements](#shared-array-elements)).

A call of a member extension that leaves its dispatch receiver unused neither moves nor havocs that receiver beyond
the parts its other arguments lend. The receiver is unused when the callee declares no class and no expression of
it is `super` or bound to a class's `this`; the callee's source must be known and be the code that runs, so it is
final and overrides nothing. This adds no assumption.

Tests: `language/classes/ownership/unique_borrowed_shared.kt::passToBorrowed,passOneObjectTwice`,
`language/classes/interfaces/interface_borrowed_upcast.kt::lostField,inlineLostField`,
`language/members/unused_dispatch_receiver.kt::aliased,aliasedInLambda,aliasedInContract,aliasedInDefault,writeOpen`.

### Non-retaining library calls

A final standard-library callable without a model whose result and value
parameters are all primitives, `String`, `Unit` or `Nothing`, that has no
context parameters, no receiver of a function type and some receiver that can
be owned (one that is none of those types, an array or an object declaration)
borrows its receivers and arguments
(`formver.common/src/org/jetbrains/kotlin/formver/common/NonRetainingLibraryCalls.kt`).
A parameter of any other type could store the receiver or an owned argument,
so such members are excluded. Jormungandr trusts that such a callable keeps no
reference to its receiver; the trust report lists each callable the program
calls this way as `non-retaining library call`, whether or not the call is
also opaque. After the call, an owned receiver keeps only its class invariants
and laws. A receiver or argument of an interface
type may reach source code through calls the library makes on it, such as
`iterator()` inside `Iterable<T>.sum()`; the assumption covers that code too.

Tests: `specifications/external/stdlib_opaque_members.kt::keepsOnlyInvariants,reliesOnChangedState`.

### Snapshot iterators

The bundled model of `List.iterator()`
(`formver.compiler-plugin/plugin/resources/external-specs/Collections.kt`)
returns an owned iterator whose remaining elements are the list's elements at
the call. The real iterator reads the list as it is at each `next()`. Jormungandr
trusts that a `List` is not mutated through any reference while an iterator
over it is live. A caller that owns the list cannot mutate it through a
`List`-typed reference, but a `MutableList` passed to a borrowed `List`
parameter can return such an iterator and be mutated afterwards; the trust report lists the bound callable as
`snapshot iterator`. `iterator()` on a receiver whose static type is
`MutableList` or another mutable collection resolves to a different callable,
which has no model and converts as the opaque library call.

A `for` loop over a `List` that is not owned does not use the model's
contract: the loop's iterator is owned, with unconstrained remaining elements.
Only the loop calls `hasNext()` and `next()` on it, once per step, so the
elements a real iterator returns are always some such sequence; this assumes
nothing about the list.

Tests: `specifications/external/stdlib_member_specs.kt::iterates,iteratesTooFar,iteratesMutableList`,
`language/control_flow/for_collections.kt::mutatedThroughAlias`,
`language/control_flow/for_collections_fail.kt`.

### Element equality in pure collection queries

The bundled models of `Collection.contains`, `List.contains`, `List.indexOf`, `Set.contains`, `Map.containsKey`,
`Map.containsValue` and `Map.get` are `@Pure`, so a call has no exceptional exit and changes no state. A call uses
its model only when the static type of the argument has known equality (`hasKnownEquality` in
`conversion/KotlinEquality.kt`), so its `equals` is modelled. The library may also call its `hashCode`, which is then
that of `Any` or `Enum`, generated for a data class, or [proved lawful](#lawful-equality). Jormungandr trusts that the first
three neither throw nor have effects; the trust report lists each bound query a verified declaration calls as
`pure element equality`. A call with any other argument is an
[opaque call](#reading-a-result) that may also change shared state (`convertUnknownEqualityQuery` in
`conversion/KeyedCollections.kt`). A receiver that cannot use the model takes the unchecked path instead. A search with
unknown equality is impure on both paths. The caller gives up an owned argument whose `equals` or `hashCode` may run code of the
program (`implicitlyKeptOperands` in `ImplicitCalls.kt` of `facts`), although the model is `@Pure`.

Tests: `specifications/external/stdlib_member_specs.kt::mapSet`, `language/soundness/unknown_equality.kt`,
`ownership/owned_queries.kt`.

### Searches of arrays

`contains` and `indexOf` on `Array<T>` and on the signed primitive arrays with an element model are functions of the
array's elements and the searched value (`domains/ArraySearch.kt`), unless the user supplies a model of them. Their contract says that the index is that of the first
element equal to the value, and is -1 when no element is. Such an index exists for every sequence, so the contract is
consistent. The elements of a reference array are compared with `lawfulEquals`, which agrees with the `equals` of the
searched value because the search is modelled only when the static type of that value has known equality. For a `Double` or a
`Float`, `lawfulEquals` is the boxed `equals` that the library runs, which nothing relates to a primitive `==`.

The trusted facts are that the library compares the elements in index order with the `equals` of the searched value, and
does nothing else. The trust report lists each search as `pure element equality`. A search for any other value is an opaque
call that may throw and change shared state. Of its result SnaKt assumes only that an `indexOf` of an `Array<T>` gives -1
or an index of the array, whatever `equals` does: the library returns an index it has visited, and the size of an array
does not change. The trust report lists such a search as an `opaque library call`.

Tests: `language/soundness/lawful_search.kt::findsPresent,foundIsNotIdentical,searchFollowsWrite,sharedSearchAfterCall,sharedSearchAfterAliasWrite,unknownSearch,unknownIndexBounds,unknownIndexReassigned,unknownSearchKeepsOwned,intSearch,sharedCharSearch,floatingSearch,replaceMayRemove,writeInLoop`.

### Allocation

A fresh object has exactly the class it was constructed as.

Test: `language/soundness/construction_proof_facts.kt::allocationExactType`.

### Collection builder allocation

`embeddings/expression/CollectionListAllocation.kt` is the shared trusted
allocation boundary for collection builders. It allocates a fresh, unaliased
owned List and binds its iteration observer to the computed sequence. The
List model relates size and indexed elements to that observer; the allocator
adds no other element facts or ownership of referenced elements. `map` and
`filter` construct the sequence by executing their lambdas through the inline
call path.

Test: `language/inlining/collection_hofs.kt::collectionAllocatorAbuse`
checks consistency, rejects source identity and an unconstrained element value.

### Element equality in collections

The collection specifications state membership, and that the elements of a set and the keys of a map are distinct,
only of values with fixed equality, which the next section defines. The `equals` of such a value is modelled, and no
write changes it. Its `hashCode` agrees with that `equals` and does not change: a class that writes its own has fixed
equality only when it [proves this](#lawful-equality). The trusted fact is that the `hashCode` of `Any` and `Enum`, and
the one generated for a data class, do the same. SPECIFICATIONS.md, "Equality", has the rules.

Tests: `language/soundness/equality.kt::setAddById,listContainsById`,
`language/soundness/unknown_equality.kt::changedSetElement,removeTwice,addTwice,putTwice`,
`language/soundness/lawful_equality.kt::changedHashCode`.

### Lawful equality

A class with `@LawfulEquality` proves the laws that SPECIFICATIONS.md, "Lawful equality", lists. `conversion/EqualityLaws.kt`
builds one method per law in the program of the class, and `isPure` treats its `equals` and `hashCode` as `@Pure`. A caller
uses the bodies of the two functions and does not repeat the proof, so a class whose proof fails or is turned off with
`@NeverVerify` leaves its callers relying on an unproved fact; the class then has an error or a trust-report entry.

An uninterpreted function stands for the `hashCode`, without a model from the user, of a value that compares by value or
identity in `@Pure` functions.
The trusted fact is that this `hashCode` gives one result per value for as long as the program runs.

Tests: `language/soundness/lawful_equality.kt::NotReflexive,NotSymmetric,NotTransitive,EqualsAll,HashDisagrees,PartialEquals,Mutable,usesContradictory,undeclaredSearches,equalKeyMayChange,equalTaggedMayChange`.

### Keyed frames of mutable maps and sets

After `MutableMap.put`, `set` and `remove`, and `MutableSet.add` and `remove`, the bundled models keep the presence and
the value of every key `k` for which `fixedUnequal(k, key)` holds. `domains/FixedEquality.kt` defines it: both values
have fixed equality, and `k == key` is false. A value has fixed equality when it is `null` or its runtime type is

- one whose values compare by value: `Int`, `Long`, `Short`, `Byte`, the unsigned integer types, `Char`, `Boolean`,
  `String` or `Unit`;
- `Double` or `Float`, whose boxed `equals` is the relation described under [Floating point](#floating-point);
- a class with identity equality (SPECIFICATIONS.md, "Equality") that does not override `hashCode`; no write can change
  its `==`;
- a class with [`@LawfulEquality`](#lawful-equality), whose `equals` reads nothing that a write can change;
- a source data class with generated `equals` and `hashCode` whose components are all `val`s, not `@Unique`, of such types
  except `Double` and `Float`.

The predicate never holds provably for a value of another type, so such a key gets no frame: a `var` component
can change the key's `equals` after insertion, and an `equals` that Jormungandr does not know can match a key whose own
`equals` denies it. `registerFixedEquality` in `conversion/KotlinEquality.kt` chooses the classes.

The trusted facts are that the library finds the entry of a key by `==`, and changes no other entry. A sorted map or
set whose ordering disagrees with `==` breaks the first; the library's own contract for `MutableMap` and `MutableSet`
excludes it.

`getOrPut` with a lambda literal, on an owned map read from `this`, a parameter or a `val` without accessor code, is
converted to the body of the library function: `get`, then the lambda and `put` when that gives `null`
(`conversion/KeyedCollections.kt`). For a key whose static type does not have known equality, a `get` with the bundled
model is an opaque call.

Tests: `specifications/external/stdlib_associative_frames.kt::restockChangesAnother,setRemovesAnother,sameKeyMayChange,distinctDataMayBeEqual,changingKeys,nestedChangingKeys,openComponentKeys,declaredEqualsKeys,genericKeys,secondBoundHasIdentity`,
`specifications/external/stdlib_get_or_put.kt::getOrPutMayInsert`,
`language/soundness/unknown_equality.kt::getOrPutTwice`.

### Copies of sets and maps

`+` and `-` of an element on a `Set` and `mapValues` on a `Map` build a hash table from the elements or keys of the receiver.
Values that differed when they were added can be equal by then, and the copy keeps one of them. The bundled models therefore
state the size and the order of the copy only when, for each two elements or keys of the receiver, both have
[fixed equality](#keyed-frames-of-mutable-maps-and-sets) or the two are `knownUnequal`. Otherwise they state only bounds that hold
when values merge. `-` compares each element with the removed one by the `equals` of the element. What it says about the
removed one needs, for each element, fixed equality or that the two are `knownUnequal`.

A caller knows the elements or keys of the receiver to have fixed equality from their static type: at these calls the program
assumes that they have it, as at a read of one of them (`assumeRehashedTypes` in `conversion/KeyedCollections.kt`).

`knownUnequal` and `equalsItself` in `domains/FixedEquality.kt` hold for instances of source data classes with a
generated `equals`: two instances are unequal when a `val` component of known equality differs, and an instance equals
itself, because the generated `equals` compares every component and starts with an identity check. Nothing is assumed
about components of any other type.

Tests: `language/soundness/rehashed_copies.kt`, `specifications/payment_ledger.kt::settle,offer`, whose `settleAmongEqual`,
`offerAmongEqual`, `offerDuplicate` and `settleTwice` fail.

### Lawful equality of type parameters

On a `@LawfulEquality` type parameter, `==` is the function `lawfulEquals` of `domains/FixedEquality.kt`, which compares
the representatives of its operands. This holds for every value that the parameter can have, because
`requireLawfulTypeArguments` in `conversion/KotlinEquality.kt` accepts only type arguments with
[known equality](#lawful-equality): values that are equal then have the same runtime type, so the equalities of
all these types together are one equivalence relation. In a caller, `lawfulEquals` agrees with the `equals` of each
class that `registerFixedEquality` registers.

`hashCode` on such a value, without a model from the user, is the function `lawfulHash`, in executed code too. It is a function of the representative that
`lawfulEquals` compares, so equal values share it. In a caller it is the `hashCode` of each registered `@LawfulEquality`
class, the uninterpreted hash of a value compared by reference, and 0 for `null`. These facts agree because such a
class [proves](#lawful-equality) that equal instances have equal hash codes. For every other type that the parameter can
have, the trusted fact is that the `hashCode` that the library or the compiler supplies agrees with `equals` and never
changes, as under [Element equality in collections](#element-equality-in-collections). A `hashCode` that writes shared
state cannot run here: a type argument that declares its own `hashCode` must be a `@LawfulEquality` class, whose `hashCode`
is checked to be pure.

A function is called only with type arguments that pass this check, because overrides and `actual` functions must repeat
the annotation (`LawfulOverrideChecker`, `LawfulActualFunctionChecker` and `LawfulActualClassChecker` in the plugin's
`LawCheckers.kt`) and callable
references are rejected.

An unchecked cast whose target names such a parameter, such as `x as E` or `cells[i] as Tree<E>`, is trusted to give a value of
its target type (`isTrustedLawfulCast` in `conversion/LawfulClassArguments.kt`). The runtime compares at most the class, so a value
of another type passes the cast, and proofs then use an equality for it that its `equals` may not have. The trust report
lists each such cast as an `unchecked cast`. Every other cast to a type that names the parameter is rejected unless the static
type of the operand establishes the target.

For a class parameter, `LawfulClassArgumentCheckers.kt` checks written types and the resolved types of qualified
accesses, including constructor results. It expands type aliases and inspects nested arguments. Finality prevents a
subclass from choosing a type argument, and invariance prevents subtyping from changing it. The parameter cannot
appear in a supertype, whose members could otherwise take values of the parameter type without the equality obligation.
A star projection hides the parameter rather than substituting its unconstrained upper bound.

A runtime check compares only classes, so it accepts a `Box<String>` as a `Box<Int>`. `LawfulClassCastChecker` therefore
rejects an `as` or `as?` cast whose target names a constrained argument that the operand's static type does not establish,
except the trusted casts above, in which each constrained argument names a type parameter with `@LawfulEquality`. This
covers the arguments in the bounds of the type parameters that the target names, as with `T : List<Box<Int>>`.
In an inline function, `as`, `as?` and `is` can instead name a `reified` type parameter, and Kotlin reports no unchecked
cast. `LawfulReifiedArgumentChecker` rejects each call, property access and callable reference that gives a reified
parameter a type naming a constrained argument, directly, inside another type argument or through the bounds of a type
parameter. It includes the calls that the compiler generates for delegates, loops and destructuring. A function that
forwards its own unconstrained reified parameter is checked where it receives the type. The check exempts `arrayOf`,
`arrayOfNulls`, `emptyArray` and `toTypedArray` of the Kotlin library, which use the parameter only to create an array.

A cast to a type that mentions a type parameter without such a bound is accepted when the parameter is not `reified`, as
in `fun <T> coerce(x: Any): T = x as T`; so is `safeCast<List<T>>(x)` with that `T`. A call `coerce<Box<Int>>(x)` relies
on the [erased-type assumption](#type-invariants), as does `coerce<Int>(x)`. The guarantees also rely on code outside
Jormungandr respecting the class and function type argument rules.

Lawful `==` uses the pure `lawfulEquals` relation and leaves shared state intact. `===` never runs an `equals` method;
its boxed execution path preserves the effects of operand evaluation without adding a shared-state write.

Tests: `language/soundness/lawful_type_parameter.kt`,
`language/soundness/lawful_unchecked_cast.kt`, whose `UNSOUND` case verifies,
`language/soundness/lawful_search.kt::Disagreeing,Retiring,sharedHashIsNotEquality,unknownHashMayRetireToken,unknownHashInContract,passesWrongHash,undeclaredHash`,
`language/soundness/equality.kt::alternatingComparesTwice,actualDeclares,Aliased,Inheriting,Declaring`.

### Boxed identity

[Specification identity](../SPECIFICATIONS.md#equality) compares model references;
its scope includes source specifications and laws. External model elements have
the exemption defined there. This specification relation introduces no new assumption.

An ordinary executed comparison with potentially boxed operands evaluates its
operands in order and yields an unconstrained Boolean. Boxing does not call
Kotlin code, write captures, or retain either operand. Resource exhaustion can
reach an enclosing catch after either operand, including before the right operand
executes. Contracts retain specification identity, and `@Pure` bodies reject
potentially boxed identity tests.

Tests: `diagnostics/language/reporting/unsupported_constructs.kt` checks
operand order, arbitrary results, boxing failure, and escaping jumps.
`diagnostics/language/soundness/equality.kt` and `spec_identity.kt` exercise
executed and specification identity.

### Floating point

[Floating point](../SPECIFICATIONS.md#floating-point) operations are bodiless functions of the operand values. The
assumption is that each of them is deterministic on its target platform: the same operation on the same values gives
the same value, up to the payload of a NaN, which none of the modelled operations observes. Boxed `equals` on
`Double` and `Float` is assumed reflexive. A comparison is identified by its operator and by the declared and smart
cast types of its operands, since Kotlin chooses between primitive and boxed semantics by those types.

A primitive comparison of two operands declared `Double`, or two declared `Float`, is assumed to follow IEEE 754.
`FloatingOrderDomain.kt` states this with two functions of a value: `isNaN`, and an integer `rank` that orders all
values except NaN. A comparison is true exactly when neither operand is NaN and the ranks compare the same way. The
facts are consistent because the bits of a value, read as a `Double`, give such a rank, with one rank for `0.0` and
`-0.0`; literals have that rank. `rank` says nothing about `equals`, `compareTo` or arithmetic. A comparison of a
`Float` with a `Double` has no facts, because Kotlin/JS represents a `Float` as a number that need not be rounded to
`Float` precision.

`coerceAtMost`, `coerceAtLeast` and the two-bound `coerceIn` with an `Int`, `Long`, `Double` or `Float` receiver type are assumed to have their
stdlib definitions, which use the primitive comparisons. The generic functions of the same names on other types use `compareTo` and stay
opaque calls.

The [trust report](#the-trust-report) lists each floating point operation, each pair of types whose values are compared, the boxed
`equals` of each class and each coercion that the program of a declaration uses. A coercion of `Double` or `Float` also gives the entry of
the comparison it makes. A literal, or a literal with a minus sign, gives no entry.

Tests: `diagnostics/language/floating_point/floating_point.kt`, `diagnostics/language/floating_point/trust.kt`,
`diagnostics/language/floating_point/ordering.kt::cappedNaN,cappedAtNaN,raisedNaN,clampedNaN,totalWithNaN,signedZerosDiffer,compareToIsTotalOrder,orderingFromCompareTo,genericCoercion,boundedOrder,smartCastOrder,mixedWidths`.

### Construction facts

A constructor fixes each default `val` getter once per receiver, and its header
relates parameters to fields. Write and reach analysis removes any relation that
the construction can invalidate. A construction that lets `this` escape gives
its object shared and states nothing about its fields. An object of a source class with an externally modelled supertype,
such as a list, is shared as well, and its constructor states nothing about its `var` properties. In an open class, the
construction may call on `this` only members that are fixed for every subclass,
checked through the bodies and default arguments of the members it calls; a subclass override could
otherwise run before the subclass's fields are assigned.

Tests: `language/soundness/construction_proof_facts.kt::overriddenValInit`,
`language/classes/constructors/construction_writes.kt`,
`language/classes/laws/library_superclass_laws.kt::Builder,Unproved`,
`language/soundness/law_free_constructors.kt::ExtWrite`,
`language/soundness/open_dispatch_chain.kt`, `language/soundness/construction_hidden_dispatch.kt`.

### Generated data-class copies

Kotlin's generated `copy` passes its parameters to the primary constructor.
For source classes with verified construction, the copy contract equates each
non-owned, default-backed primary-constructor `val` on the result with its
argument. Omitted arguments are reads on the original receiver, not reads on
the copy. The contract does not give these facts for mutable fields,
`@Manual` fields, body properties, or user-defined overloads named `copy`.
The copy contract also has the preconditions of the primary constructor, over the arguments of `copy`, since the class laws
that a caller assumes of the result are proved from them.

Tests: `language/classes/constructors/primary_constructor_preconditions.kt::copiesInvalid,copiesGenericInvalid`.

### Lambda creation facts

A lifted lambda keeps the facts about its captures that hold at every creation
site and cannot change afterwards.

Test: `language/pure_functions/lifted_lambda_creation_facts.kt`.

### Lambda values

A lambda value is a fresh value of its function type, or of its interface type
for an ordinary SAM conversion, with no other facts. Invocation uses the
function-object or interface method model, respectively; neither gives the
caller facts about the callback body. Its holder may run it at any later point, so from its creation on each local `var` it assigns reads as an
arbitrary value of its type. A `var` it only reads stays tracked, since running it cannot change the `var`
(`language/functions/lambda_values.kt`). The conversion keeps a flag per assigned `var`, set at
creation, and a read under the flag havocs the `var` first. Under the flag a read that Kotlin
smart-casts gives a value of the smart-cast type (`smartCastSharedRead` in `conversion/LambdaValues.kt`).
Kotlin has tested the `var` before such a read, and rejects the smart cast when code that may run in between can
assign a value outside the type (`language/functions/shared_var_smart_casts.kt::nullWritten,nullWrittenByEarlierLambda,nullWrittenByLaterLambda`).
A `var` that no
lambda value assigns stays tracked. A captured object is shared: an annotated
owned root cannot be captured, and a root the uniqueness checker inferred owned
becomes shared at the capture: the conversion gives up whatever share of its
unique predicate the function holds there, so its field reads give arbitrary
values and a later use that needs ownership fails. Capturing a root the fold
state does not hold gives up nothing: its reads are already arbitrary, and the
root may equal a held one in the encoding. A borrowed view is always given up,
as the fold state tracks it under its source. A
lambda that Kotlin marks as called in place has no flags; if the conversion
has to keep one that assigns a captured `var` that has no flag as a value, it rejects it.

A supported reference that escapes a function body has a synthetic lambda
body with the reference's input types. A receiver-free constructor captures
nothing, and an unbound member call uses the first argument as its receiver.
A bound call reads an immutable snapshot taken at creation. The snapshot has
the receiver expression's resolved type at that point, including any smart
cast; it does not depend on flow facts about the original variable when the
callback runs. Capturing a receiver that carries ownership is unsupported.
The adapter assumes only runtime types for its arguments, never permissions.
Owned and borrowed inputs and target formals, including a receiver or external
model's formals, prevent materialization.
Ordinary call conversion checks the target, including its external
specification, without giving the holder any facts about the callback.
Conversion rejects materialization where the checker cannot schedule this body.

The body of a lambda value written in a function body is a Viper method of its
own with no contract (`valueMethod` in `conversion/LambdaValues.kt`), verified
in its own program. Its inputs are shared: `registerLambdaValueBody` rejects one that is `@Unique`, which a function type cannot state. So is the body of a lambda value or ordinary SAM literal
that a property initializer, delegate, `init` block, constructor, enum entry or
superinterface delegate creates (`conversion/InitializerCallbacks.kt`). Where no
program converts that code, the callbacks are found in the source, and the code
that creates them is checked only in the default value of a parameter, which has its own program. A callback there that captures an owned or
borrowed variable is rejected, as is a SAM conversion of anything but a literal.
A callable reference in such code is not checked. Each captured `val`, parameter or receiver
is one shared value of its type, declared on entry.

The type Kotlin resolved for a stable read is proved wherever the program
tracks the value from the test to the read. It is assumed at the entry of a body verified in its
own program, where the tests are out of sight (`captureTypesOnEntry` in
`conversion/CaptureFlowTypes.kt`), and for the fresh value that stands for a
smart-cast read of a shared `var` (above). The entry assumptions of a lambda
value, anonymous object method or local function are the types, as casts erase them, that
Kotlin's data-flow analysis gives a capture at the entry, and gives a path of
member `val`s with default getters below a capture that the body reads, when that analysis calls the
value stable. They include no type arguments, permissions or equalities.
Kotlin has established these types on every path to the creation, a stable
value never changes, and the body runs only after the creation; a local
function is created at its declaration. The types
are Kotlin's: they rest on the Kotlin contracts and trusted `equals`
implementations it accepts, as the smart casts of the compiled code do. Kotlin rejects a direct
read of a `val` before its initialization, and the constructor discipline
rejects member calls on an object under construction, which could read it
indirectly. A member that such a call reaches is still verified
alone, as if its `val`s were stable; the skipped constructor is where the
violation is reported.

When an anonymous object extends a class and adds only supported overrides and private helper methods, construction checks the superclass call, including its arguments, exceptions and initialization. The constructor discipline rejects virtual dispatch on the receiver throughout the superclass chain, including through a final member. On normal return the enclosing body receives an arbitrary value of the literal's non-null nominal type, without equalities about its fields or captures. Each method body is a separate verification obligation; constructing the object does not give a caller a summary of that body.
For a literal that only implements an interface, the verifier produces the nominal result without converting the implicit `Any()` call. No member code executes at creation. The interface hierarchy must be available as source to check its laws, observers and inherited implementation obligations.

A supported delegated local capture introduces one shared value of the delegate's type at method entry. `val x by p`
stores the shared parameter itself, so the delegate reference survives the creator and does not change between reads.
No creator facts or smart-cast facts about `x` are imported. Each access still invokes the resolved `getValue`, including
its effects and possible exceptional exit. A final delegated member uses the ordinary member-delegate abstraction,
with an arbitrary shared delegate of its type at each access. A delegated accessor result is not a path through owned
storage.

Each read of a captured `var` is a fresh unconstrained value, and a write to it
is evaluated and dropped. Captured objects are shared in the body. Annotated
owned roots are never captured, as the uniqueness checker rejects that.

Tests: `language/functions/capture_flow_types.kt`, `language/functions/capture_path_flow_types.kt`, `language/functions/lambda_escaping.kt`, `language/functions/lambda_values.kt`,
`language/functions/ordinary_sam.kt`, `ownership/functions/capture_rejected.kt`, `language/classes/members/anonymous_delegated_captures.kt`.

### Functions that only run their argument

A call in common code of a function marked `@OnlyRunsArgument` keeps what is known about shared state except for the
effects of the lambda it passes. `OnlyRunsArgumentChecker` establishes this from the body of the `actual` function, when
the platform that declares it is compiled with the plugin, and `OnlyRunsArgumentActualChecker` reports an `actual`
function without the annotation. A common declaration is verified before the `actual` function is checked, so the result
stands only for a platform whose compilation reports neither. Two facts are trusted: `kotlin.assert`, `check` and
`require` change nothing when they return, and the initialisers that reading a top-level `val` may run change no shared
state, as [Shared `var` properties](#shared-var-properties) assumes. An exceptional exit forgets the shared state, so
nothing is claimed there.

Test: `language/functions/only_runs_argument.kt`, whose `actual` functions `twice`, `writes`, `leaks`, `callsWriter`,
`writesInDefault`, `returnsFromThrow`, `returnsFromNothing`, `readsLocked`, `locks` and `unmarked` are rejected.

### Override refinement

An override's contract is checked against legal states of the subclass, built by
inhaling the subclass predicate minus the superclass part.

`memberPairs` (`MemberPairs.kt` in the `facts` module) pairs each member that objects of a class run with every declaration that a
caller can name for it: the declarations it overrides, the declaration of an inherited implementation, and the `expect`
member of an `actual` class or type alias. `actualPair` does so for a top-level `actual` declaration. The ownership,
platform-result, and contract checks use these pairs, as do the observer and law checks for implicit implementations.
`contractCheck` (`conversion/MemberObligations.kt`) settles the contract of each pair. A refinement is proved when the
promise has a specification, when the implementation has a precondition other than a `decreases` clause, or when the implementation may throw where the
promise is exception-free by default; `needsRefinement` decides the same for a lambda against the `invoke` it implements.
A pair of a property has no contract to refine; it is refused when callers of the promise assume that its accessors throw nothing
and the implementation's accessors are not checked for that.
A pair needs no refinement of its own when a declaration that the implementation overrides directly is checked against the
promise, or when the implementation is `@Pure` or has no body in the sources and is checked against the promise where it is
declared. A pair that needs a refinement which no program can hold is an unsupported construct: a member that an object literal,
an `actual` class or the class of an `actual typealias` does not declare as its own, a `@Pure` member forwarded with `by`, and
a member whose origin `implementationAmong` does not classify.

An inherited member of a library class and a member generated for a data or value class have no body to verify. The
refinement method calls them with their own contract: that of the external model, which is trusted, or for a generated
member the declared types alone (`ProgramConverter.registerMemberObligation`).

A member forwarded with `by` has no body to verify. Its refinement method calls the member of the interface after `by` on
an arbitrary object of that type, and asserts the inherited contract about `this`
(`InheritedMemberSignature.kt::registerForwardingMember`). The delegate's class has its own
obligation to implement that interface, so this adds no assumption about source delegates. A library
delegate is trusted to return values of its Kotlin types, as a library call is.

Tests: `language/classes/inheritance/override_contracts_negative.kt`,
`language/classes/inheritance/inherited_implementation_obligations.kt::InheritedRestricted,InheritedHonestIdle`,
`language/classes/inheritance/unwritten_implementations.kt::Component,ReplacedHash,ListAsEmpty`,
`language/classes/inheritance/delegated_members.kt::ForwardsPlain,ForwardsFluent,StrongerPrecondition,ForwardsThrowing`.

### Unreachable points

A site's exceptional exit ends in `inhale false` after its edges to the
enclosing `catch` blocks (`StmtConversionContext.exceptionalExit`), and after
any `throwsOnlyIf` and exceptional postcondition checks. Outside a `try`, in a
function without either kind of exceptional contract, a call has no exceptional
exit: the exception leaves the function, where no postcondition is claimed.
`throw` and a call that returns `Nothing` have no normal successor, so `inhale
false` follows them too. Ownership bookkeeping marks an explicit `throw` exit
dead after its checks; a merge takes its state from the edges that reach it. For the supported abnormal arms of
owned conditional moves, see SPECIFICATIONS.md, "Moves".

Tests: `language/control_flow/throw_control_flow.kt::throwCaughtSkipsState`,
`language/negative/try_catch_verification_limits.kt::useException`,
`language/classes/ownership/conditional_owned_storage.kt`.

### Property reads

A context property calls its getter or setter with the resolved context arguments; it has no backing field.
The access gives no property-specific result facts unless the getter has a specification or is a pure function.

A read of a top-level property without a custom getter, of a property that is
not a backing field, or of a Java field gives an arbitrary value of its
type; a platform type is nullable. A write to a Java field is dropped. A read of a top-level property with a custom
getter calls the getter: a `@Pure` getter with a body calls that pure function, and any other custom getter is called and its result is an arbitrary value of its type. A getter cannot write to state the caller owns, because locality rejects passing it an owned receiver.

Each named `object` has a nullary pure function returning a reference of its non-null Kotlin type. The function
gives no permissions or facts about the object's contents. Its postcondition states that every non-null value of the
object's type is its result. This assumes that nothing creates a second instance, as reflection or Java
deserialization can. An enum entry has no such fact, since its type has other values. The non-null type
assumption applies even during class initialization: a cycle that reads the singleton before the JVM assigns its
instance field can observe `null`, which verification does not model.

A final default-backed `val` of a source object or companion has its literal
initializer value if the object's initialization consists only of literal or
`const val` property initializers and does not run other code. The verifier
requires no delegates or `init` blocks, and no supertype other than `Any` on
the object or, for a companion, its enclosing class. These restrictions avoid
callbacks that could read the default JVM field value before assignment.

The getter of a [constant array](../SPECIFICATIONS.md#constant-arrays) states the array's size, and an executable read
of an element assumes the initializer's value at that index (`conversion/ConstantArrays.kt`). Two checks justify this:

- the property is private, so its file contains every use of it, and each use reads an element or the size. No other
  reference to the array exists, so nothing writes it;
- the class initialization that precedes the property's assignment runs no code of the program, so no code reads the
  property while it is `null`. `QuietInitialization` accepts only the constructs that SPECIFICATIONS.md lists. Members of
  primitive types and array constructors are library code that calls at most the given lambda, which is checked too. An
  earlier constant array is stored by then. On an enum class, reading an entry or a stored final `val` with a default getter runs nothing,
  and the generated `entries` is a library list. `find` on it iterates with the library's iterator and passes each entry
  to its checked lambda; it calls no `equals`, `hashCode` or `toString`. Other operations on `entries`, such as
  `joinToString`, may call a member that an entry overrides, so they are not accepted.

A fact about an element is tied to one read and not to the shared elements, whose map domain has a value for every
sequence of the array's length.

Tests: `stdlib/array/constant_arrays.kt::pastEnd,wrongElement,elementFromOtherArray,receiverFirst,read,toString`,
`language/soundness/property_reads.kt`,
`language/soundness/accessors.kt::topLevelReadsDiffer`,
`language/libraries/java_static_calls.kt::staticFieldIsOpaque`,
`diagnostics/language/properties/delegated_and_java_fields_fail.kt::javaFieldWriteIsNotKept`,
`diagnostics/language/classes/members/companion_objects.kt::useObject,objectPropertyIsKnown,checkAnswer`,
`diagnostics/language/pure_functions/immutable_tree_quantified_contracts.kt::leafIsTheObject,nullableLeafMayBeNull,entryIsNotTheOnlyValue`.

### Iteration sizes

Iteration observers exist only for Collections and Maps and for the sequences
built from them; an `Iterable` that is not a `Collection` is rejected
(`conversion/IterationSequenceConversion.kt`). The List, Set and Map
specifications state that the observed sequence has `size` elements. That
assumes a collection has at most `Int.MAX_VALUE` elements: the JVM's `size`
gives `Int.MAX_VALUE` for a larger one.

Test: `language/soundness/iterable_size.kt::countVisited,iterableObserver`.

### Fresh results of library calls on objects that are not owned

An unchecked library call of an extension whose model declares its result
`@Unique` and consumes no parameter, such as `map`, `filter` or `mapValues`,
gives an owned result with unconstrained contents
(`specifiesFreshExtensionResult` in `ExternalReceiverPolicy.kt` of the uniqueness module).
This trusts the model's `@Unique` result to mean the library returns an object
that no other reference reaches. An extension that consumes a `@Unique`
parameter, such as `orEmpty`, can return that parameter, so its result on an
object that is not owned stays shared. Member calls are excluded, since a
source implementation of the receiver's type can override them.

Tests: `language/inlining/shared_collection_hofs.kt::sharedMapThenLoop,sharedFilterThenAny,sharedFilterForEach,sharedMapThenCheckedMap,sharedOrEmptyAliasesReceiver`.

### Reads of collections that are not owned

A read of `size`, `lastIndex` or `indices` on a collection that is not owned forgets the shared state: a source
implementation can run code in its `size` getter. The synthetic iterator calls of `for` over a shared list also
forget the shared state, including the final `hasNext` call. [Calls on library objects](#calls-on-library-objects) are the
exception to both. Reads on owned collection receivers use their models.

A read of `size` on a Collection or a Map that is not owned is the unchecked library call, and its result is at least 0
(`convertUnownedSpecifiedMember` in `conversion/UnownedLibraryMembers.kt`).
The JVM's `size` counts elements and gives `Int.MAX_VALUE` for a larger
collection, so this assumes that code outside the sources follows the library's contract. A class of the program that
implements `Collection.size` or `Map.size` proves it: the body of its getter is checked to return at least 0, and a
class that implements one with a property that has no getter body or has a `@Pure` getter, or with a property inherited
from a class of the
program where it does not override the library's `size`, is an unsupported construct (`propertyCheck` in
`conversion/MemberObligations.kt`).

Tests: `language/shared_state/shared_library_sizes.kt`, `language/soundness/collection_size_overrides.kt`.

Tests: `language/shared_state/shared_collection_reads.kt`,
`specifications/external/shared_list_members.kt::sharedSizeNonNegative,sharedSizeMayBeZero`.

### Map entries

The `key` and `value` of a `Map.Entry` depend on the version of the shared state, as a
[`@Pure` function without a converted body](#pure-functions-without-a-converted-body) does
(`conversion/SharedStateReaders.kt`), so every write and every point that forgets the shared state forgets them. This covers
`setValue` on any alias, an update of a map that contains the entry, and a source implementation of `Map.Entry` whose `key` or
`value` is a `var` or has a getter. A read of `key` or `value` through `Map.Entry` may run such a getter, so it forgets the shared state too, unless the entry is
the lambda parameter of a [collection template](../SPECIFICATIONS.md#collection-iteration) over a `Map`. The template applies only to a map that is
owned or `@Immutable`, which is an object of the library, and the program trusts that such a map gives entries of the library
(`StmtConversionContext.libraryEntries`). A read through
the type of a source implementation is a read of that class's own property. The program assumes that no other thread writes what
they read between these points.

The model of `Map` states that the entries of `iterationSequence()` have the keys in `keysSequence()` and the values in
`valuesSequence()`, which depend only on the map (`external-specs/AssociativeCollections.kt`). A function can apply it only to a map that it owns or that is `@Immutable`.
The statement therefore assumes, as every contract of an owned map does, that nothing changes such a map through another path,
an entry included.

Tests: `language/shared_state/shared_entry_values.kt`, `language/inlining/collection_iteration.kt::mapIteration`.

### Closed hierarchies

`==` against an `object` whose `equals` is `Any.equals` or a generated data-object `equals` is a type test, so a value
of the object's type is that object. This holds for a source object and, for a library object, for the version Jormungandr
compiled against.

An exhaustive `when` proves that a branch matches from the enum entries or
sealed inheritors that Jormungandr compiles against (`conversion/ExhaustiveWhen.kt`).
The runtime-type domain also states for any value that membership in a sealed
class or interface implies membership in one of its known direct inheritors.
It uses the non-null sealed type and omits the fact if the inheritor list is
empty or cannot be resolved completely. These facts assume the hierarchy at
run time has no extra direct inheritors, for example from another library
version or from Java bytecode that does not honor Kotlin's sealing rules.
Exhaustiveness for library enums likewise assumes the same entries at run time.
If the runtime hierarchy or enum entries differ, an exhaustive `when` can
throw an exception that the encoding does not route to a `catch`.

Tests: `language/control_flow/exhaustive_when.kt::nonExhaustiveWhen,objectWhen`,
`language/types/nominal_runtime_types.kt::closedOutsideWhen,nullableClosed`,
`language/types/recursive_sealed_expression.kt::swapAnds`.

### Nominal runtime classes

A value's runtime class has one superclass chain. The runtime-type domain
uses the compiled class declarations to fix the ancestors at each depth for
subtypes of a class. It does not fix a slot for interface membership or use
`Nothing` as a runtime class. This assumes the superclass chains at run time
agree with the compiled declarations.

A successful direct constructor call on a nominal class gives the allocation
that exact runtime class, including when the class is open. Delegating to a
superclass constructor during initialization does not allocate another object
or change the receiver's runtime class.

Tests: `language/types/nominal_runtime_types.kt::differentDepths,constructed,delegatedConstruction,openClass,interfaceOverlap,nothingIsNotARuntimeClass`.

### Distinct enum entries

Two entries with different names are different objects, in an enum of any module. The function that denotes an entry
has the postcondition that `entryNameNumber` of its result is the number that the program gives the entry's name
(`EnumEntryDomain`; `registerEnumEntry` in `conversion/TypeResolver.kt`). The numbers say nothing about `ordinal`, `null`
or entries with equal names in different enums. The fact assumes initialized entries: code that runs while the enum
class initializes its entries can read two of them as `null`. A read of an entry that does not exist yet is rejected where the
construction of the enum contains it (`embedEnumEntry` in `conversion/ProgramConverter.kt`), and is not modelled in a function
that the construction calls, nor through `entries` or `values()`.

Tests: `language/types/enums.kt::southDiffers,libraryEntriesDiffer` (fact used),
`language/types/enums.kt::differsFromItself` (false claim).

### Enum entry constructor values

A read of a constructor `val` of a source enum gives the constant one of the entries passes to it
(SPECIFICATIONS.md, "Types"; `enumEntryValueFact` in `conversion/EnumEntryValues.kt`). The fact is a postcondition
of the property's getter function, so it holds at every read, and it assumes the receiver is an initialized entry.
A read that runs while the enum class initializes its entries, in a function that a constructor or an
`init` block calls, may find an entry still `null` on the JVM and throw, which the verifier does not
model. A program that proves a constructor for arguments that no entry passes does not state the fact for that enum. Reflection or `Unsafe` writes to the final backing field break the fact.

Tests: `language/types/enum_constructor_values.kt::top,libraryTop,libraryEntryBits` (fact used),
`language/types/enum_constructor_values.kt::alwaysNarrow,computedTop,defaultedTop,secondaryTop` (false claim and
entries without a fact).

### External specifications

An external specification gives a library declaration a contract, a
`throwsOnlyIf` condition, purity, ownership, observers and laws that Jormungandr does
not prove against the library's code. SPECIFICATIONS.md, "External specifications", has the binding rules and
the contradiction check.

A model that the user supplies replaces what Jormungandr itself assumes about the library callable: `hasUserModel`
(`formver.common/src/org/jetbrains/kotlin/formver/common/ExternalSpecifications.kt`) turns off the built-in conversion of its
calls, the ownership rules that go with that conversion, and the assumption that a call throws nothing. The assumptions that this
register states about library functions hold for calls without such a model. A model that Jormungandr bundles leaves
the built-in conversions in place, and so does a user's model of `getOrPut` that has no specification.

Tests: `specifications/external/library_model_binding.kt`, `specifications/external/iterator_array_binding.kt`,
`specifications/external/search_binding.kt`.

A class with a modelled supertype that is not itself bound, in source or in a
library, constructs shared objects, so a call that owns its receiver through
the model is the opaque library call on it. Two parts of a model still apply to
an object that is not owned: the `key` and `value` of a [`Map.Entry`](#map-entries), which
depend on the shared state, and the iteration sequence a `for` loop or a
collection template reads from an `Iterable`. A source implementation whose
iteration changes between reads breaks the assumption about the sequence, as a
library implementation does. The constructor rule is in
`resolveConstructorResultUniqueness`
(`uniqueness/plugin/SymbolUniquenessResolver.kt` under
`formver.compiler-plugin/uniqueness/src/org/jetbrains/kotlin/formver/`).

Tests: `specifications/external/source_implementation.kt::model member on the object is the unchecked library call,entry implementation may change its key`,
`specifications/external/source_implementation_rejected.kt`. No test runs a
loop over a source implementation.

The contradiction check assumes the precondition for arbitrary arguments and
refutes `false`, so it finds only a specification that contradicts itself for
every input. A postcondition that contradicts itself for some arguments passes
the check, and a call with those arguments proves anything. The specifications
stay trusted.

The bundled specifications are read from the plugin jar's own index and
extracted to a per-user directory. Each compilation compares the extracted
files with the jar's and restores any that differ
(`formver.common/src/org/jetbrains/kotlin/formver/common/ExternalSpecSources.kt`). The Gradle plugin declares the
specification files as inputs of the compile task, so editing one recompiles
its callers.

Tests: `external_spec_ownership.kt::SourceGauge`,
`specifications/external/constructor_binding.kt`, `specifications/external/constructor_invalid.kt`, `specifications/external/constructor_shared.kt`,
`specifications/external/spec_vacuity.kt`, `specifications/external/spec_partial_vacuity.kt`, `specifications/external/bundled_spec_vacuity.kt`,
`formver.compiler-plugin/test/unit/org/jetbrains/kotlin/formver/common/ExternalSpecSourcesTest.kt`, and
`agent-scripts/check-gradle-consumer.sh`, which edits a specification and
rebinds a verified declaration.

### Domain axioms

The runtime-type, multiset, equality-relation, termination, `FieldMap`, `ElementMap`, `Picture`, `PictureTree`, `SharedState` and `Bitwise` domains,
`havoc`, `arraySize` and the operator functions are axiomatised. They have a consistent
model. The `Bitwise` axioms (`domains/BitwiseDomain.kt`) define functions of two integers by total expressions, without
recursion. They also state that a left shift by `d` is at most `2^(bits-1) - 2^(d mod bits)`, which holds because the
result is a multiple of `2^(d mod bits)` below `2^(bits-1)`. For `Int`, they give `and`, `or` and `xor` of x and `1 shl d` as 0, a
sum or a difference when x has no bit from `1 shl d` up, or, for `xor`, when `1 shl d` is one of the leading ones of x.

A program that calls `countLeadingZeroBits` on `Int` or `Long` also gets an axiom that bounds the operand by the powers of
two next to its highest set bit, for each number of leading zeros. The axiom assumes that the operand is in the range of its
type; no number of leading zeros satisfies the bounds for a larger integer.

A program that calls `Int.countOneBits` or `Int.takeLowestOneBit` also gets the axioms of `domains/BitCountFacts.kt`, for
the operations it uses. Each axiom with variables assumes that they are in the range of `Int`. `BitwiseAxiomsTest.kt` proves
every `Bitwise` axiom with Z3's bit-vectors: it translates the axioms that the plugin emits, reads each function as its 32-bit
operation for `Int` or its 64-bit operation for `Long`, with the count as the sum of the 32 bits and the
leading zeros as the number of unsigned right shifts by 0 to 31, or 0 to 63, that give 0, and requires the negation of
each axiom to be unsatisfiable. Integers are vectors of twice the width there, which hold every intermediate value of operands in
range. The definitions of `and`, `or`, `xor` and `shl` are proved for operands in the range of their type. For each type, the one
interpretation satisfies all these axioms, so they do not contradict each other on that range.

Test: the vacuity check (`./agent-scripts/test.sh --vacuity`), which reports a
contradiction they cause in any verified test. `BitwiseOperatorsTest.kt` evaluates the `Bitwise` axioms
on sample operands and compares them with the JVM's operators.
