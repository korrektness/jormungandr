# Architecture

Read this before changing how SnaKt checks, converts or verifies Kotlin. It says which file owns each stage, which files
a kind of change touches, which question each design rule answers in one place, and which separate code paths handle calls.

Paths without a module are relative to
`formver.compiler-plugin/core/src/org/jetbrains/kotlin/formver/core/`.

## From Kotlin to a proof

The plugin runs inside the Kotlin compiler as a set of checkers over FIR, the compiler's resolved syntax tree. Each
function, property accessor and class becomes a Viper program of its own. That program contains the bodies it
proves and only the headers of everything they call.

1. **Registration.** `FormalVerificationPluginComponentRegistrar.kt` in `cli` reads the options into a
   `PluginConfiguration` and registers the checkers of `locality`, `uniqueness` and `plugin`.
2. **Ownership checks.** `locality` checks `@Borrowed` and `uniqueness` checks `@Unique`, both before any Viper exists. The
   flow analysis (`GraphUniquenessStatesAnalyzer.kt`) also tells conversion, through `conversion/OwnershipFrame.kt`, what
   a loop holds, and whether a local of inferred uniqueness is owned at a point. For any other path, conversion reads an
   access as owned, and a store as leaving its target owned, when the path is declared `@Unique`, and
   `linearization/FoldState.kt` rejects the access if the path was moved. The module's [README](../formver.compiler-plugin/uniqueness/README.md) describes the
   analysis, and the [ownership model](ownership.md) states the rules that both stages enforce.
3. **Entry points.** `ViperPoweredDeclarationChecker.kt` in `plugin` drives the stages below for functions, accessors and the default values of
   parameters.
   `ViperPoweredClassChecker.kt` does so for constructors, laws and inherited or `by`-forwarded members, and
   `ViperPoweredPropertyChecker.kt` for the initializers and delegates of top-level properties, with their lambdas and callbacks.
4. **Conversion**, from FIR to `ExpEmbedding`, SnaKt's own expression tree. `conversion/ProgramConverter.kt` holds the state
   of one program and embeds declarations, signatures and types. `conversion/StmtConversionVisitor.kt` converts bodies,
   with a `StmtConversionContext` for the current scope.
5. **Validation.** `ProgramConverter.validateAll` checks purity (`purity/`) and reports `VERIFICATION_SKIPPED`. The program
   goes no further after a conversion error.
6. **Linearization**, from `ExpEmbedding` to Viper statements and expressions. `linearization/LinearizationVisitor.kt` does
   the work. `linearization/FoldState.kt` tracks which unique predicates are held, and so where to fold and unfold.
   Specifications go through `linearization/PureExpLinearizer.kt` and `@Pure` bodies through
   `linearization/PureFunBodyLinearizer.kt`.
7. **Viper program.** `ProgramConverter.buildProgram` assembles SnaKt's own Viper syntax tree (`ast/` in `viper`), names are
   resolved ([Name mangling](../formver.compiler-plugin/core/src/org/jetbrains/kotlin/formver/core/names/NameMangling.md)),
   and `SiliconFrontend.kt` checks its consistency. `EmittedProgram.kt::emitProgram` in `plugin` runs stages 6 and 7 for
   every entry point.
8. **Verification.** `conversion/ExecutionAudit.kt` checks that conversion skipped nothing that runs, that `nodeKind` in `facts` lists each node, and that each operand of a
   call was recorded as evaluated; [Accounting for executed FIR](soundness.md#accounting-for-executed-fir) says what that establishes. Then `SiliconFrontend.kt` runs Silicon and Z3. `FormattedError.kt` in `plugin` maps a verifier error to a Kotlin source position and
   `FailureToFirRenderer.kt` in `formver.common` words it.

Conversion-mode tests stop before stage 8. In tests, `VerificationFacade.kt` runs that stage in place of the checker.

## Modules

| Module | Holds |
|:-------|:------|
| `formver.annotations` | The annotations and specification functions that user code calls |
| `formver.common` | Diagnostics, configuration, external specification lookup and the trust report |
| `formver.compiler-plugin:cli` | Plugin registration and compiler options |
| `formver.compiler-plugin:facts` | Facts about the Kotlin program that the other modules read: what a node does when it runs, which expression gives a value, the code a class or a file runs at initialization, member pairs, implicit calls, library callables with a treatment of their own, purity and specification contexts, verification opt-outs, and the `@Unique` and `@Immutable` type attributes. It depends on no other module of the compiler plugin. |
| `formver.compiler-plugin:locality` | `@Borrowed`, and the type-attribute checking that `uniqueness` shares |
| `formver.compiler-plugin:uniqueness` | `@Unique`, `@Immutable` and the ownership flow analysis |
| `formver.compiler-plugin:core` | Conversion, purity and linearization |
| `formver.compiler-plugin:viper` | The Viper syntax tree, Silicon and the outcome cache |
| `formver.compiler-plugin:plugin` | Checkers that drive verification, error reporting, and bundled library specifications |
| `formver.gradle-plugin` | The Gradle plugin and its options |
| `formver.test-runner` | The JVM that `agent-scripts/test.sh` keeps between runs |

## Design rules

Each question below has one place that answers it. Change the answer there, and make new code read it from there, because
two answers to one question drift apart and the proof then rests on the wrong one.

| Question | Answered in | Read by |
|:---------|:------------|:--------|
| What a call or a store may do with each operand that the program writes (`OperandMode`), and which paths of the program the operand may denote | `CallTransfer.kt` in `uniqueness`. `UniquenessFacts.kt::transferAt` gives the `CallTransfer` of one call. | The flow analysis (`GraphUniquenessStatesAnalyzer.kt`), which moves, shares and restores operands by these modes. `FunctionEscapeUniquenessConsistencyChecker.kt`, which checks non-read operands for moved fields, except values stored into owned paths without a setter. The encoding, through `conversion/OperandModes.kt` and `conversion/OperandPaths.kt`. |
| Which slots a call fills in written order, which defaults it runs, and where each value goes in the signature | `conversion/CallSlots.kt::callSlots` uses `FirUtils.kt::parameterArguments` for the written parameters. `CallSlots.omittedArguments` resolves defaults in declaration order, including inherited defaults. | Ordinary calls, constructor delegation, class laws, construction effects and termination. Inline functions, lambdas and class-law observers use `formalSlots` for the declaration. `conversion/InlineCallConversion.kt::inlineParameters` orders a lambda's slots by function type, with context parameters before the extension receiver. |
| When each operand of a call is evaluated, and where Kotlin null-checks it | The operand binders of `conversion/CheckedConversions.kt`. Only they build an `EvaluatedOperands`, and its values are read only inside `around`. | Every conversion of a call, store or access. `conversion/ExecutionAudit.kt` checks that each operand was recorded. |
| In which order a call or a store with an effect takes its steps | `linearization/InvocationLinearizer.kt`, for an `Invocation`. Only the functions of `embeddings/expression/Invocation.kt` build one, and each one whose call can throw takes the exit as an argument without a default. | The conversions in the [table of call forms](#code-paths-for-calls-and-accesses) |
| Which code a class or a file runs outside the bodies of functions and accessors | `initializationCode` in `InitializationCode.kt` of `facts`, a list of pieces with their kinds | Construction (`conversion/PrimaryConstruction.kt`, `conversion/ConstructionCode.kt`, `conversion/TopLevelInitialization.kt`, `conversion/InitializerCallbacks.kt`, `conversion/ConstantArrays.kt`), `ConstructionRecord.kt` in `uniqueness`, and the execution audit, which checks that conversion passed each piece |
| In which ownership state a piece of construction code starts | `GraphUniquenessStatesAnalyzer.kt::handOn,resume` in `uniqueness`: the state after a constructor and its delegated call is the state before the first initializer, each initializer hands its state to the next, and the body of a secondary constructor starts after them | The ownership checkers of `uniqueness` |
| Whether a law is part of the predicate of its class or interface | `conversion/LawFailures.kt::lawFailures`, the reasons that a law is rejected. A law with none is part of the predicate. | `LawDeclarationChecker` in `LawCheckers.kt` of `plugin`, which reports each reason as `INVALID_LAW`, and `conversion/LawEncoding.kt` and `conversion/SharedLaws.kt`, which leave a rejected law out of every program |
| Which exceptions may leave a body | The condition of its signature, `CompleteFunctionSignature.throwsOnlyIf`. `conversion/ThrowsCondition.kt` gives a signature without a `throwsOnlyIf` block its default. | The conversion of the body of a function, an inline function, an accessor, a constructor, a lambda program and a top-level initializer, which checks every exit with `exceptionEscape` |
| Whether a cast may give a value a writable collection type | `conversion/ImmutableCollections.kt::rejectCastToWritableView` | `StmtConversionVisitor.kt`, for `as`, `as?` and smart casts |
| Which declarations a member of a class must keep the promises of | `memberPairs` in `MemberPairs.kt` of `facts`, which pairs each member that objects of a class run with every declaration a caller can name for it | `conversion/MemberObligations.kt::contractCheck`, `MemberOwnershipChecker.kt` in `uniqueness`, and `MemberContractCheckers.kt`, `ObserverCheckers.kt` and `LawCheckers.kt` in `plugin` |
| What a FIR node does when it runs: nothing beyond its children, control flow, or an invocation | `nodeKind` in `NodeKind.kt` of `facts` | `conversion/ExecutionAudit.kt`, `conversion/TerminationGraph.kt`, `conversion/OverflowSensitivity.kt`, and `ConstructionRecord.kt` in `uniqueness`. List a new type of node there first. |
| Whether a type carries an object | The enum `ValueType` in `ValueType.kt` of `uniqueness` lists the types that carry none. `conversion/KotlinTypeEmbedding.kt` maps each entry to a `ValueTypeEmbedding`, and only those embeddings have an injection. A missing injection does not mean that a value carries an object: a nullable value type and `Unit` have none either. | The ownership checkers, through `ConeKotlinType.carriesObject`, and the encoding, through that function and `TypeEmbedding.carriesObject` in `embeddings/types/TypeEmbedding.kt` |

The encoding answers for an operand only where the checker gives no answer. `conversion/OperandModes.kt` holds the modes of
operands that the program does not write, such as those of a generated call, and of code that the checker does not analyse.
`objectsOf` in `linearization/DenotedObjects.kt` adds what only the encoding knows about an evaluated operand: the variable it
was stored in, and the temporaries that hold new objects. `denotedObjects` there answers for an expression without a checker
answer: an operand that the program does not write, an operand with a path whose root has no variable in the converted code, or
the value of a `return`. A converter that inserts a call that the program writes names its operands with `withCallSite`. In a body
that the checker answers for, a named operand without a recorded mode is an internal error. Use the site that the checker saw:
`componentN` passes its receiver to a synthetic property read, but its transfer belongs to the call. A template passes a
generated accumulator and a written part to `String.plus`. The `getValue` or `setValue` inside a delegated accessor is a
different call from the property access, so its generated arguments use the delegate method's signature.

## Where a change goes

Update `SPECIFICATIONS.md` with every change that users can observe.

| Change | Files |
|:-------|:------|
| Convert a new Kotlin construct | `conversion/StmtConversionVisitor.kt`, usually calling a file of its own in `conversion/` |
| New `ExpEmbedding` node | `embeddings/expression/`, where the node implements one of the kinds in `NodeKinds.kt`, `embeddings/ExpVisitor.kt`, `linearization/LinearizationVisitor.kt`, `purity/ExpPurityVisitor.kt`. The compiler rejects these visitors until they handle the node, and for a new `CallNode` also the queries that match calls. `DebugTreeViewVisitor.kt` falls back to a generic rendering instead. |
| Contract for a library declaration | A file in `formver.compiler-plugin/plugin/resources/external-specs`. `conversion/StdLibConverter.kt::stdLibContract` matches built-in contracts by library declaration and signature, for conversion, opaque diagnostics and trust reporting. |
| Fact that SnaKt assumes without proof | `TrustReport.kt`, `conversion/TrustedAssumptionCollector.kt`, and in [Soundness](soundness.md) both [The trust report](soundness.md#the-trust-report) and an entry in the [Register](soundness.md#register) that names a test abusing the assumption |
| New diagnostic | `FailureKind` in `Failure.kt`, its wording in `FailureToFirRenderer.kt`, and the section of `SPECIFICATIONS.md` on the feature |
| Compiler option | `FormalVerificationPluginNames.kt`, `PluginConfiguration.kt`, `FormalVerificationCommandLineProcessor.kt`, `FormalVerificationPluginComponentRegistrar.kt`, then `FormVerExtension.kt` and `FormVerSubplugin.kt` for Gradle, and [Configuration](configuration.md) |
| Annotation or specification function | `Annotations.kt` or `Builtins.kt` in `formver.annotations`, and the API dump that `./gradlew :formver.annotations:apiDump` writes |

## Code paths for calls and accesses

### Adding or tracing a call

Find the form in the table below, then follow its converter to the owners in [Design rules](#design-rules). For a new
form, reuse those owners rather than deciding argument order, operand modes or invocation effects in the converter. Check
sibling rows that use the changed decision, including generated calls and calls inside construction. The
[ownership model](ownership.md#operands) states the rules; the `snakt-encoding` skill covers the other conversion checks.

For example, consider `receiver().f(second = effectB(), first = effectA())`, where `f` also has an omitted parameter
with a default. For an ordinary call:

1. `CallSlots.kt::callSlots` maps the receiver and written arguments to slots in written order; `omittedArguments`
   resolves the omitted parameter's default. Formal order is separate: `first` precedes `second` in the signature.
2. `evaluateCallArguments` uses the binders in `CheckedConversions.kt` to evaluate `receiver()`, `effectB()` and
   `effectA()` once, in that order, then evaluates the default. It binds values for reuse in formal order and puts
   platform null checks at Kotlin's evaluation points. An exception in an earlier operand prevents later evaluation.
3. `CallTransfer` supplies the modes and paths for the written operands; `OperandModes.kt` and `OperandPaths.kt` carry
   them into conversion. The call takes the values after evaluation, subject to the overlap and later-move rules in
   [O1–O3](ownership.md#operands). Generated operands use the fallback described in [Design rules](#design-rules).
4. `insertCallAt` selects the invocation treatment. `InvocationLinearizer` orders the effects and exceptional exit of a
   method invocation; a Viper function call uses its own linearization path. The default's own calls have their own effects.

For other forms, the table identifies the entry point; do not assume they all use `evaluateCallArguments` or have the
same receiver and default timing. Use the `FirUtils.kt` argument helpers, not `argumentList` alone, which omits context
arguments and receivers. Bind an operand used twice or only in one branch at its evaluation point. Add a row and a
[call-form fixture](developing.md#call-forms) when introducing a distinct path. Check the independent FIR analyses listed
after the table.

### Conversion paths

Kotlin has many forms of call, and they do not share one conversion function. A change to how arguments, receivers,
exceptions, ownership or trust are handled usually applies to several rows of the table below.

`conversion/CheckedConversions.kt` holds the operand binders. `operandOf` and `convertExpecting` convert an operand with the null
check of a platform type, and `convertCondition` does the same for a condition. `evaluateOperands` and `evaluateInOrder` order the
operands of one call, and `evaluateNext` gives the value of one operand that is read in order. `bindOperand` binds one operand whose
value is read later, out of order or more than once. `convertExpecting` also takes the result of each branch of `if`, `when`, `try`
and `?:`, with the type of the whole expression. `declaredArgumentTypes` gives the type Kotlin checks an operand against, and
`rejectUncheckedPlatformValues` rejects a call or assignment where Kotlin lets null through although the static type excludes it.
`rejectUncheckedOverrideResult` does so for the result of an override, and `returnsUncheckedNull`
(`conversion/MemberObligations.kt`) for a member that a class inherits or forwards with `by`. `SPECIFICATIONS.md`, under
[Verification Control](../SPECIFICATIONS.md#verification-control), says where a null platform value throws.

These forms become an `Invocation`:

- a call of a function that has a Viper method, and a call of a custom setter, from `embeddings/expression/Invocation.kt::invokeMethod`;
- code that has no Viper method and that the program does not show, from `conversion/Invocation.kt::runUnmodelled`,
  `conversion/Invocation.kt::invokeFunctionValue` or `conversion/UnownedLibraryMembers.kt::uncheckedMember`: a call
  of a function value, an unchecked library member, a compiled default value and a `String.trim` reference. Its value is a
  separate expression after the `Invocation`;
- a read of an opaque property, a Java field or the storage of a delegate, from `conversion/Invocation.kt::readUnmodelled`;
- an `equals` that SnaKt does not know and the `toString` calls of a concatenation, from `conversion/Invocation.kt::runImplicitCall`.
  For an `==` whose `equals` is neither value nor identity equality, `passToGeneratedCode` there evaluates the operands and gives
  up those that the callee may keep, and the comparison follows it;
- a store to a backing field or an array element, from `writeProperty` and `writeElement` in `embeddings/expression/Invocation.kt`;
- `StringBuilder.append` and `clear`, which return their receiver, and `fill` and `copyInto` on an array, of which `copyInto`
  returns its destination.

`copyOf` and `copyOfRange` are the allocation `embeddings/expression/ArrayCopy.kt`. A call of a Viper function stays a
`FunctionCall` expression and shares `LinearizationVisitor.kt::evaluateCallOperands` with `InvocationLinearizer.kt` for operand order and
ownership checks. `conversion/Effects.kt` gives the evidence with which an `Invocation`, a property access or an exceptional exit
keeps the facts about shared objects. A `changes` clause keeps more of them, in `linearization/CallChanges.kt`.

| Kotlin form | Converted by |
|:------------|:-------------|
| Ordinary call, including reordered arguments, defaults, data class `copy` and `@Pure` callback parameters | `conversion/FunctionCallConversion.kt::convertOrdinaryFunctionCall` uses `conversion/CallArgumentConversion.kt::evaluateCallArguments` for evaluation and `conversion/ExceptionFreeLibraryCalls.kt::insertCallAt` for invocation. `CallSlots` separates written order from the formal order of values and ownership sources. |
| `require`, `check` and `error` | `conversion/FunctionCallConversion.kt::convertGuard` in code where SnaKt tracks exceptions, unless a user model applies; otherwise the general case |
| Vararg elements | `conversion/VarargConversion.kt::convertVarargArray` |
| Arrays, ranges, `StringBuilder`, keyed collections, `componentN`, collection functions such as `map`, `proof` blocks and other calls with a conversion of their own | `conversion/FunctionCallConversion.kt::convertCallOf` tries `callHandlers`, then `convertModelCall` for receiver ownership, searches and loop templates, then `convertGetOrPut` and `libraryModelHandlers`. `ExternalSpecificationRegistry.functionBinding` identifies the model. A user model skips loop templates and the last list; it replaces `getOrPut` only with a specification. |
| Membership in a range written at the test | `conversion/RangeConversion.kt` for `Int`, `Long` and `Char`, otherwise the ordinary path. `conversion/RangeEvaluation.kt` says for both when Kotlin evaluates the upper end |
| Member of a specified library class on a receiver the caller does not own | `conversion/UnownedLibraryMembers.kt::withModelReceiver` handles both calls and properties. `conversion/ImmutableCollections.kt::convertImmutableMember` uses `evaluateCallArguments` for calls on immutable views. |
| Call of a function value | `FunctionValues.kt::isFunctionValueInvoke` in `facts` identifies the function type's `invoke` for conversion, locality, uniqueness and `@OnlyRunsArgument`. `GraphSteps.kt` in `facts` places the read of `f` in `f(x)`, which has no node in Kotlin's control-flow graph, for the flow analyses. Both `f(x)` and `f.invoke(x)` go through `conversion/FunctionValueCalls.kt::convertFunctionValueCall`. `prepareInvocation` there selects a `@Pure` application, a reference adapter, an inline body or `conversion/Invocation.kt::invokeFunctionValue`. Scope functions use it with generated inputs. An `invoke` declared on a class or SAM interface is an ordinary member call. |
| Call of an `@OnlyRunsArgument` function with a lambda literal | `conversion/OnlyRunsArgument.kt::convertCallThatOnlyRunsArgument` |
| Callable reference | `conversion/CallableReferences.kt` |
| SAM conversion | `conversion/SamValues.kt` |
| Inline function | `conversion/InlineCallConversion.kt::insertInlineFunctionCall` |
| `==`, `<`, string templates, and the `equals` and `hashCode` of a searched value | `ImplicitCalls.kt` in `facts` (which operands the callee may keep), `conversion/KotlinEquality.kt`, `conversion/ComparableOrder.kt`, `conversion/Concatenation.kt` (the order of `toString` calls), and `StmtConversionVisitor.kt::visitComparisonExpression,visitStringConcatenationCall` |
| Property read and write | `StmtConversionVisitor.kt::visitPropertyAccessExpression,visitVariableAssignment`, both through `conversion/PropertyAccessConversion.kt::embedPropertyAccess`. `conversion/PropertyEmbeddingConstruction.kt::buildPropertyEmbedding` chooses the getter and setter. `embeddings/properties/CustomAccessors.kt` invokes them; a pure function representing immutable storage is not a call to user code. |
| Delegated property | `conversion/DelegatedProperties.kt` |
| Java field, and top-level or library property | `conversion/OpaqueCalls.kt`; opaque reads use `readUnmodelled`, custom getters use the same call path as other getters |
| Safe call | `StmtConversionVisitor.kt::visitSafeCallExpression,visitCheckedSafeCallSubject` |
| `for` over a range, `String` or `ByteArray` | `conversion/ForRangeConversion.kt` and `conversion/ForElementConversion.kt` |
| `super(...)` and `this(...)` | `conversion/PrimaryConstruction.kt::superArguments` evaluates the written arguments in the delegating context and source defaults in the parent constructor's context. `callLibrarySuperclass` models a library superclass. |
| Superinterface delegate, as in `class C : I by f()` | `conversion/PrimaryConstruction.kt::initializeMembers`, as a field of the class |
| Superclass call of an anonymous object | `conversion/AnonymousConstruction.kt` |
| Constructor call of an enum entry | `conversion/EnumConstruction.kt`, `conversion/PrimaryConstruction.kt::passSuperArguments` |
| Observer calls and constructor delegation inside class laws | `conversion/ClassLawExpansion.kt`, `conversion/ClassLawConstruction.kt` |
| Call of a `@Pure` function that reads a `var` or a held array of an object it does not own | `conversion/Pictures.kt`, `conversion/PicturedFunction.kt`, `linearization/PictureReads.kt`, `linearization/LinearizationVisitor.kt::visitFunctionCall` |
| Call of a `@Pure` function without a converted body, whose value may depend on shared state | `conversion/SharedStateReaders.kt`, `conversion/SharedColumns.kt`, `linearization/LinearizationVisitor.kt::visitFunctionCall,visitRepresentationObserverCall` |
| Shared write to a property that a class law reads | `conversion/SharedLaws.kt`, `conversion/SharedColumns.kt` |
| Call and body of a function with a `changes` clause, and shared facts across a constructor call | `conversion/ChangesClause.kt`, `conversion/InitializationEffects.kt`, `conversion/ConstructionCode.kt`, `linearization/CallChanges.kt`, `linearization/Linearizer.kt::checkChange,checkUnknownChange` |
| Array that a class law indexes, and `@Held` | `uniqueness/plugin/HeldArrays.kt`, `uniqueness/plugin/HeldArrayChecker.kt`, `conversion/SharedColumns.kt` |
| Owner mark, token slot, `live` and `frozen` | `uniqueness/plugin/OwnerMarks.kt`, `plugin/compiler/OwnerMarkCheckers.kt`, `conversion/OwnerMarkEncoding.kt`, `linearization/OwnerMarkWrites.kt` |

These analyses walk the same calls in FIR on their own, so a new form of call can need a case in each:
`conversion/TerminationGraph.kt`, `conversion/OverflowSensitivity.kt`, `conversion/ExecutionAudit.kt` and, in `uniqueness`,
`GraphUniquenessStatesAnalyzer.kt` and `EffectiveCallFacts.kt`.

## From a symptom to a stage

| Symptom | Where to look |
|:--------|:--------------|
| `INTERNAL_ERROR` "Conversion of … omitted …" | A conversion dropped a call, read, write or throw. Convert it, or call `executionAudit.consume` on it when the new lowering accounts for its effect. |
| Another `INTERNAL_ERROR` | An invariant broke during conversion or linearization, at the source position given |
| `UNSUPPORTED_FEATURE` | The `UnsupportedFeatureException` or `reportUnsupportedFeature` with that message |
| `UNSUPPORTED_OWNERSHIP` | Conversion rejected the construct (`ConversionOwnershipCondition` in `ConversionConditions.kt`), or linearization needs a predicate that `linearization/FoldState.kt` does not hold (`FoldOwnershipCondition.kt`) |
| `VERIFICATION_SKIPPED` | An earlier diagnostic on the same declaration; the message gives the reason |
| `OPAQUE_CALL`, `UNCHECKED_LIBRARY_CALL` | The library function or property has no contract, or its contract needs an owned receiver |
| An assertion that should hold fails | Read the fixture's `.viper.txt`, starting from the failing method, for the fact that is missing |
| An assertion that should fail verifies | Contradictory facts, which `agent-scripts/test.sh --vacuity` finds, or a fact that is false at runtime |
| A diagnostic at the wrong place or with the wrong words | `FormattedError.kt` in `plugin`, or `FailureToFirRenderer.kt` |
