# Uniqueness Module

This module implements the `@Unique` checker for the SnaKt compiler plugin (`formver.compiler-plugin:uniqueness`).

## Scope

The module is responsible for:
- interpreting `@Unique` as a FIR type attribute
- resolving declared uniqueness of symbols/expressions
- tracking the uniqueness state across the control flow of a function
- reporting uniqueness diagnostics (mismatch, use-after-move, escaping/leaking moved subpaths, unique-argument collisions)

`@Borrowed` behavior is provided by the locality module and consumed here to restore borrowed values after calls.

## Strategy

The checker tracks two kinds of uniqueness:

1. **Declared uniqueness (flow-insensitive)**
   - Tracks uniqueness requirements from types and declarations.
   - Used by type-like assignment/call/return/throw compatibility checks.

2. **State uniqueness (aka "actual" uniqueness)**
   - Tracks which concrete access paths are moved at each CFG point.
   - Used for use-after-move and consistency checks (escape/exit).

## Core Mechanism

### Uniqueness attribute and attribute checking

- `UniquenessAttributeExtension.kt` in the `facts` module maps the `@Unique` annotation to `UniquenessAttribute`.
- `Uniqueness.kt` defines the actual uniqueness lattice:
  - `Unique < Unknown < Shared < Moved`
- `TypeRefUniquenessAttributeChecker.kt` checks which type references can carry uniqueness annotations.
- On a function, `@Unique` and `@Borrowed` describe its dispatch receiver; `DispatchReceiverAnnotationPlacementChecker`
  rejects them on a function that has none.

### Path models

- Paths are represented as symbol sequences (`Path.kt`).
- Both access information and uniqueness state are represented by tries (`PathTrie.kt`):
  - `AccessState = PathTrie<Access>`
  - `UniquenessState = PathTrie<Uniqueness>`
- `ExpressionAccessStateResolver.kt` extracts the paths touched by each expression.
- The dispatch receiver `this` of a member function is a path rooted at its class symbol, so `this.f` and an
  implicit `f` are `[C, f]`. It is a path only where it is not shared: in a member function annotated `@Unique`
  (`this` is `Unique`) or `@Borrowed` alone (`Unknown`, and local). Elsewhere, including under construction, `this`
  is no path. `DispatchReceiverOwnership.kt` in the locality module reads the function-level annotations and finds
  the member that binds `this`. A call from construction code may still pass `this` to a member that owns it, when
  `isLendableConstructionReceiver` in `ConstructionEscape.kt` allows it.

### CFG uniqueness state analysis

`GraphUniquenessStatesAnalyzer.kt` computes a fixed point over the following CFG nodes:

- **Initialization**
  - The initial state contains the uniqueness information of the function's parameters and of a dispatch receiver
    that is not shared.

- **Variable declaration/assignment**
  - Project RHS' uniqueness substate into LHS' path.
  - Initialize LHS path to declared uniqueness.
  - When the LHS has several possible paths (a conditional receiver), join each path's old substate with the one
    the two steps above would write.
  - Move RHS access paths, unless the declaration is in a read-only context.

- **Function-call enter**
  - Move every operand whose `OperandMode` is not `Read`. `CallTransfer.kt` holds the rules that give each receiver,
    context argument and value argument its mode. A `vararg` element has the mode of its parameter.
  - Share instead an inferred local that the call may keep (`MayKeep`), unless it is the dispatch receiver.

- **Function-call exit**
  - Restore the operands whose mode is `Lend` or `LendOwned`.

- **Accessor calls**
  - A property access through a custom or overridable accessor moves its receivers and context arguments, then
    restores borrowed ones. Default field accesses do not call this transfer.
  - The read of `f` in a call `a.f(x)` of a property's value has no CFG node. `GraphSteps.kt` in the `facts` module gives it
    a step after its receiver and before the arguments, and the analysis treats it like any other property access.

- **Delegated constructor calls**
  - A call of a superclass constructor, or of another constructor of the same class, moves its arguments by their
    modes and then restores those that it lends.

- **Construction order**
  - The state after a constructor is the state before the first property initializer or `init` block of its class, and
    the state after each of those is the state before the next.
  - The body of a secondary constructor starts in the state after its delegated call and after the last initializer.
  - The code after an object literal starts in the state before the literal.

- **Return / throw**
  - Move the escaped expression paths.

- **Merges**
  - Join incoming states path-wise.

- **Subgraphs**
  - Default arguments and lambdas called in place (arguments of inline functions, and lambdas with a `callsInPlace`
    contract) are analyzed as part of the enclosing function's flow. The control-flow graph gives such a lambda a
    back edge when it may run more than once. A lambda called in place starts with its own parameters at their
    declared uniqueness.
  - Other lambdas, anonymous objects and local classes are analyzed as separate functions. The function checkers
    skip lambdas called in place, since the enclosing function's analysis covers them.

`ReadOnlyContext.kt` in the `facts` module defines the read-only contexts.

`ConstructionRecord.kt` records the uses that the construction code of a class makes of `this`. It takes the code from
`initializationCode` in `facts`, which lists every piece of code that a class runs outside a function body, so a new kind
of class code needs a case there and one in the record. `ConstructionEscape.kt` decides from the uses whether construction
lets `this` escape. `core` decides from them whether the class keeps the constructor discipline, which properties
construction may change, and whether construction may share `this`.

### Diagnostics

Checkers consume the above analyses:

- Type-compatibility checkers (`UniquenessTypeCheckers.kt`)
  - assignment/call/qualified-access/return/throw mismatches
  - a mismatch at a constructor call whose construction lets `this` escape names how it escapes
    (`ConstructionEscape.kt`)
- `FunctionUseAfterMoveChecker.kt`
  - reports `INVALID_MOVED_ACCESS`, including implicit context arguments at calls and property accesses, in functions
    and in the initializers of member properties, superinterface delegates and `init` blocks
- `FunctionEscapeUniquenessConsistencyChecker.kt`
  - reports moved subpaths on escaping values, in functions and in the same initializers: the value of a `return` or a
    `throw`, and each operand that the `CallTransfer` of a call, an accessor, an `==`, a string template or a store does not
    only read. A value that a store gives to an owned path without a setter does not escape.
- `FunctionExitUniquenessConsistencyChecker.kt`
  - reports moved subpaths left in borrowed locals at function exit
- `FunctionCaptureUniquenessChecker.kt`
  - rejects unique or borrowed captures by declarations that are not called in place, including context parameters
  - specified lambdas transfer their owned captures through `GraphUniquenessStatesAnalyzer.kt`
- `PureFunctionResultChecker.kt`
  - reports a `@Unique` result on a `@Pure` function, and a result that is not a value type on a `@Pure` function
    with a `@Unique` parameter
- `HeldArrayChecker.kt` rejects every use of a [held array](../../SPECIFICATIONS.md#held-arrays) that it does not
  list as a read, and each misplaced `@Held`. `HeldArrays.kt` decides which properties are held.
- `OwnerMarks.kt` recognizes the token classes, [owner marks](../../SPECIFICATIONS.md#owner-marks) and token slots.
- `UniquePredPlacementChecker.kt`
  - reports a `UniquePred` constructed outside the arguments of a specification builtin
- `ExpressionArgumentUniquenessCollisionChecker.kt`
  - reports equal or overlapping arguments of one call when one of their parameters is unique
  - checks setter values against receivers and context arguments, and default values against parameters and receivers

### Facade for the converter

`UniquenessFacts.kt` is the session component through which the core converter reads the analysis.
`analysis(function)` returns `null` when the uniqueness or locality checkers report an error in the function; it
decides this by running those checkers over the function against a reporter that only counts errors. Otherwise it
returns a `FunctionUniquenessAnalysis` that maps FIR elements to the uniqueness state before and after them, and
resolves the declared uniqueness of symbols.

`FunctionUniquenessAnalysis.callTransfer` returns the `CallTransfer` of a call, a property access, an assignment, an
`==` or a string template: the mode of each operand, the paths it may denote, and the state in which the call takes it.

## Current Test Coverage

Uniqueness diagnostics are primarily covered by:

`formver.compiler-plugin/testData/diagnostics/ownership/`

Current scenarios include:
- annotation targeting
- local/property assignments
- call argument checking and collisions
- aliasing behavior
- receiver/context parameter behavior
- return/throw escape consistency
- loops, `when`, `try/catch`, nullable flows
- lambdas called in place
- constructor/operator cases

## Current Limitations / Untested Behavior

Known limitations in current code/tests:

- **Caught `throw` handling is conservative**
  - Throw expressions are treated as escapes/exits even when locally caught.
  - See TODOs in:
    - `FunctionEscapeUniquenessConsistencyChecker.kt`
    - `FunctionExitUniquenessConsistencyChecker.kt`
  - Also documented in `ownership/control_flow/throw_ownership.kt`.

- **Invoke-call uniqueness contracts**
  - `ExpressionArgumentUniquenessesMapper.kt` currently uses `TODO: Implement uniqueness contract resolution`.
  - This means that the parameters of higher-order functions cannot be specified as `@Unique`.

- **Property path receiver support**
  - `QualifiedAccessPathReceiverResolver.kt` currently handles only property accesses with backing fields through dispatch receiver.
