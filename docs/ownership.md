# Ownership model

Read this before changing how SnaKt decides who owns an object, and when a result that involves `@Unique` or `@Borrowed`
surprises you. The page states the model as rules, so that you can work out what a combination of constructs does without
reading the implementation, and name the rule that a false verification breaks.
[Ownership](../SPECIFICATIONS.md#ownership) in `SPECIFICATIONS.md` says what users may write, [Soundness](soundness.md) lists
what the encoding assumes, and [Architecture](architecture.md) says which file does what.

Source paths without a module are relative to `formver.compiler-plugin/core/src/org/jetbrains/kotlin/formver/core/`, and
fixture paths to `formver.compiler-plugin/testData/diagnostics/`.

## The invariant

The encoding keeps the value of a `var` property in one of two stores.

- **The unique predicate of the object.** Each class has a Viper predicate that holds the permissions to the `var` fields
  of an object, the unique predicates of its `@Unique` properties, and its class laws. Code that holds the predicate reads
  and writes the fields themselves, and no other code can.
- **The shared state.** It models the objects that no function owns: for a `var` property, one Viper field that maps
  every object to the value of the property on it ([Shared `var` properties](soundness.md#shared-var-properties)). Every
  method may write the shared state, so a fact about it lasts only until code runs that may change it.

The elements of an array follow the same split ([Arrays](soundness.md#arrays),
[Shared array elements](soundness.md#shared-array-elements)).

**Code reaches an object through one store at a time.** While a function holds the predicate of an object, no code that
runs reads or writes that object through the shared state. The one planned exception is a loan to a `@Borrowed`
parameter ([M2](#m2-lend)): the callee uses the object through the shared state while the lender, which does not run
during the call, keeps the predicate. Both stores forget across the loan: the shared state before it, and the values
under the predicate after it.

Viper checks that a permission exists wherever the encoding uses one. A function that wrongly counts on a predicate
therefore fails verification, and makes no false claim verify. Viper does not check that no other code reaches the same
object through the shared state. If some code did, a fact proved through one store would survive a write through the
other. Only the ownership rules exclude that, together with the assumption that the program has no data race. When you
read or change a piece of the encoding, ask one question: can an object whose predicate some function holds be reached
here as a shared object?

## Paths and their states

A function *owns* an object when it holds the unique predicate of the object. It holds the predicate at an *owned path*:
a parameter, receiver or local followed by `@Unique` properties, such as `b` or `h.cell.next`. An *inferred local* is a
local declared without a type.

At each point of a body a path is in one of these states:

| State | Meaning | A use of the path |
|:------|:--------|:------------------|
| held | The function holds the predicate here. | Reads and writes go through the predicate. |
| given away | The predicate went to another path, or the object went to code that owns it or may keep it. | An error, until an assignment gives the path an object again. |
| shared | The function holds no predicate for the object and may keep it: a parameter without annotations, a result that is not unique, an inferred local that gave its object up, or a path under [A4](#a4-property-of-an-object-that-no-path-of-the-function-owns) or [V4](#v4-path-whose-type-has-no-predicate). | Reads and writes go through the shared state. |
| borrowed | The path is a `@Borrowed` parameter without `@Unique`. The function holds no predicate for it and may not keep the object. In an inlined body [B1](#b1-inlined-body) can make it held instead. | Reads and writes go through the shared state. |

A held path can have *holes*: paths below it whose predicate was moved out. An object with a hole cannot leave the
function through a call, a `return` or a `throw` until an assignment fills the hole.

A path that is declared owned is either held or an error to use. Only an inferred local is a path that can be held at
one point and shared, and still usable, at a later one.

Two analyses keep this state, and a program is accepted only when both accept it.

- The flow analysis of `uniqueness` (`GraphUniquenessStatesAnalyzer.kt`) gives each path one of `Unique`, `Unknown`
  (borrowed), `Shared` or `Moved` at each point. Its checkers report the errors that name a moved, shared or borrowed
  path.
- `linearization/FoldState.kt` records for each owned path whether its predicate is held, how far it is unfolded and
  which holes it has, and emits the `fold` and `unfold` statements. It reports `UNSUPPORTED_OWNERSHIP` where the code
  needs a predicate that it does not hold.

Declarations choose the encoding, and the state checks the choice (`conversion/OwnershipFrame.kt::ownsBefore,ownsAfter`):
an access goes through the predicate, and a store leaves its target owned, when every part of the path is declared
`@Unique`. Otherwise the access goes through the shared state. An inferred local has no declaration to go by, so its
state at that point chooses. Rules
[A3](#a3-access-through-a-receiver-that-is-not-one-owned-path), [A4](#a4-property-of-an-object-that-no-path-of-the-function-owns),
[V4](#v4-path-whose-type-has-no-predicate), [B1](#b1-inlined-body) and [L1](#l1-function-value) state where a declaration
alone does not decide.

## Modes

A call, a store, an access through an accessor, an `==` and a string template take each operand in one of five modes
(`OperandMode` in `CallTransfer.kt` of `uniqueness`). A `return`, a `throw` and the creation of a function value take
their objects as [E2](#e2-return), [F3](#f3-throw-and-exceptional-exits) and [L1](#l1-function-value) say. The mode follows
from the declaration of what receives the object, except for the readers of [M1](#m1-read) and the library calls of
[T1](#t1-trusted-signature). A value *carries an object* unless its type is a value type, such as `Int`, `Boolean` or
`String` (`carriesObject` in `ValueType.kt` of `uniqueness`); the modes matter only for values that carry one.

| Mode | Receiver is declared | The step needs | After the step |
|:-----|:---------------------|:---------------|:---------------|
| Read | a reader that neither writes nor keeps the object | a path that is not given away | Nothing changes. |
| Lend | `@Borrowed` | no hole | A held path is still held. Every `var` value under it is unknown. |
| LendOwned | `@Unique @Borrowed` | held, no hole | The path is still held. The values under it are what the postcondition of the callee states. |
| Give | `@Unique` | held, or a new unique value; no hole, unless the receiver is an owned path of this function | The path is given away. An owned path that receives the object holds it. |
| MayKeep | no annotation | no hole | The object is shared from here on. |

Three consequences cover most of the encoding.

1. **Owned to shared forgets.** When an owned object becomes shared, the shared state does not describe it yet, so the
   encoding forgets what it knew about the shared state. An array and a list or iterator of the library have rules of
   their own ([Shared array elements](soundness.md#shared-array-elements),
   [Sharing a list or iterator](soundness.md#sharing-a-list-or-iterator)).
2. **Shared never becomes owned.** Ownership comes only from a `@Unique` parameter or receiver, a new unique value
   ([M6](#m6-result-of-a-call)), the object under construction ([K2](#k2-construction-code)) and a move from a held path.
3. **A loan forgets values.** During a Lend the callee writes the object through the shared state, so the lender keeps
   the predicate and loses the `var` values under it.

## Rules

Each rule gives its premises, the transition of the state, what it rejects, and fixtures as its cases. A declaration
that a rule rejects is not verified. A case is accepted unless a diagnostic follows it, and the diagnostic named is the
one that the rule predicts; the fixture may report others beside it. `VERIFICATION_CONDITION_NOT_ESTABLISHED` after a
case means that a claim about a forgotten value fails there.

### Entry and exit

#### E1. Entry of a body

- Premises: none.
- Transition: the body holds each parameter and receiver that is declared `@Unique`, with or without `@Borrowed`, and
  whose type has a predicate ([V4](#v4-path-whose-type-has-no-predicate)), folded and without holes. A `@Borrowed`
  parameter without `@Unique` is borrowed, and a parameter without annotations is shared.
- Rejects: nothing.
- Cases: `ownership/functions/call.kt::consume unique,borrow unique-borrowed`.

#### E2. `return`

- Premises: the value is taken by Give ([M4](#m4-give)) when the function returns `@Unique`, and by MayKeep
  ([M5](#m5-maykeep)) otherwise.
- Transition: control leaves the body, by [E3](#e3-exit-of-a-body).
- Rejects: what the mode of the value rejects.
- Cases: `ownership/control_flow/return.kt::return unique`; `ownership/control_flow/return.kt::return shared from unique function`
  (`UNIQUENESS_MISMATCH`); `ownership/control_flow/return.kt::return borrowed` (`LOCALITY_MISMATCH`).

#### E3. Exit of a body

- Premises: at a `return`, a `throw` and the end of the body, no `@Borrowed` parameter or receiver, with or without
  `@Unique`, is given away or has a hole.
- Transition: the folded predicate of a `@Unique` result goes to the caller, and the postcondition hands back the folded
  predicate of each `@Unique @Borrowed` parameter. A `@Unique` dispatch receiver without `@Borrowed`, of a class with
  laws, is folded if the body still holds it, so its laws must hold there. Every other predicate that the function
  still holds is dropped, which is safe because no other code reaches its object.
- Rejects: a borrowed path that was moved or has a hole there (`EXIT_UNIQUENESS_INCONSISTENCY`).
- Cases: `language/classes/ownership/unique_partial_moves.kt::refillEach`;
  `ownership/annotations/consistency.kt::consume child of borrowed unique and then return` (`EXIT_UNIQUENESS_INCONSISTENCY`).

### Accesses

#### A1. Access through a path declared owned

- Premises: the path `p` of the receiver is held.
- Transition: the fold state unfolds `p` where the access to `p.f` needs it. Reading a `@Unique` property yields the
  path `p.f` and moves nothing. Writing a `@Unique` property is the store of [V1](#v1-store-to-a-path-declared-unique).
  Writing any other property takes a value that carries an object by MayKeep.
- Rejects: an access where `p` or a prefix of it is given away (`INVALID_MOVED_ACCESS`).
- Cases: `ownership/classes/accessor_receiver.kt::field read keeps receiver`;
  `ownership/annotations/consistency.kt::consume parent then access child` (`INVALID_MOVED_ACCESS`).

#### A2. Access through an inferred local

- Premises: none.
- Transition: where the local is held, as [A1](#a1-access-through-a-path-declared-owned). Where it is shared, as
  [A3](#a3-access-through-a-receiver-that-is-not-one-owned-path).
- Rejects: an access where the local is given away (`INVALID_MOVED_ACCESS`).
- Cases: `ownership/inference/shared_inferred_locals.kt::read after passing to a shared parameter`;
  `ownership/inference/shared_inferred_locals_rejected.kt::inferred local copied into an annotated local is moved`
  (`INVALID_MOVED_ACCESS`).

#### A3. Access through a receiver that is not one owned path

- Premises: the receiver is a shared or borrowed path, or an expression that is not a path, such as a conditional.
- Transition: the read or write goes through the shared state. A write takes a value that carries an object by MayKeep.
  A read through a receiver that is not a path and may denote a held path gives an unknown value.
- Rejects: a write through a receiver that is not a path and may denote a held path, such as `(if (c) a else b).n = 0`
  with a unique `a` (`UNSUPPORTED_OWNERSHIP`). This covers a write to an array element, `fill`, the destination of
  `copyInto` and an update of a `StringBuilder`.
- Cases: `ownership/conditional_write_receiver.kt::setSharedArm`;
  `ownership/conditional_write_receiver.kt::setField,setIf,append` (`UNSUPPORTED_OWNERSHIP`).

#### A4. Property of an object that no path of the function owns

- Premises: the root of the path is a property of a shared `this`, a property of a call result, or a top-level or
  `object` property. The object under construction is not such a root ([K2](#k2-construction-code)).
- Transition: the encoding reads and writes the path through the shared state, even where the property is declared
  `@Unique`. The flow analysis still tracks the moves of a property that is annotated `@Unique`.
- Rejects: a use of an annotated top-level property after a move (`INVALID_MOVED_ACCESS`), and a top-level property
  declared without a type where a unique value is required (`UNIQUENESS_MISMATCH`).
- Cases: `ownership/inference/inferred_top_level_properties.kt::read twice`, which passes the property twice to a parameter that
  may keep it; `ownership/inference/top_level_properties_rejected.kt::annotated top-level property is moved` (`INVALID_MOVED_ACCESS`);
  `ownership/inference/top_level_properties_rejected.kt::inferred top-level property passed to an owning parameter`
  (`UNIQUENESS_MISMATCH`).

#### A5. Property with an accessor

- Premises: the property can be overridden, has a custom getter or setter, or is delegated. The `size` of a modelled array
  is not such a property, whatever getter the library declares ([M1](#m1-read)).
- Transition: the access is a call. It takes its receivers in the modes that the accessor declares, so an accessor that
  does not borrow its receiver gives the receiver away. A `@Pure` getter whose result carries no object only reads its
  receiver ([M1](#m1-read)). A setter takes the value as the property declares, even on a shared receiver. A value
  given to a setter cannot have holes because it leaves the caller, unlike a store into an owned path ([V1](#v1-store-to-a-path-declared-unique)).
- Rejects: what the modes reject.
- Cases: `ownership/classes/accessor_receiver.kt::borrowed extension getter keeps receiver`;
  `ownership/classes/accessor_receiver.kt::custom getter moves receiver,open property moves receiver,setter takes ownership even on a shared receiver` (`INVALID_MOVED_ACCESS`).

### Locals and stores

#### V1. Store to a path declared `@Unique`

- Premises: the value is taken by Give ([M4](#m4-give)). It may have holes.
- Transition: the path holds the predicate of the value, with the holes of the source. What the path held before is
  dropped.
- Rejects: a shared value (`UNIQUENESS_MISMATCH`) and a borrowed one (`LOCALITY_MISMATCH`).
- Cases: `ownership/values/assign_property.kt::assign unique to unique subproperty`;
  `language/classes/ownership/unique_partial_moves.kt::moveOpenSubtree`;
  `ownership/values/assign_property.kt::assign shared to unique subproperty` (`UNIQUENESS_MISMATCH`).

#### V2. Store to a local or property whose declared type is not `@Unique`

- Premises: the value is taken by MayKeep ([M5](#m5-maykeep)).
- Transition: as M5.
- Rejects: what MayKeep rejects.
- Cases: `language/classes/ownership/unique_partial_moves.kt::storeRefilled`;
  `language/classes/ownership/unique_partial_moves.kt::storeThroughHole` (`ESCAPE_UNIQUENESS_INCONSISTENCY`).

#### V3. Inferred local

- Premises: none.
- Transition: the local is held when its initializer is a call of a function that returns `@Unique`, or a held path
  other than a whole inferred local. A constructor call does not count. Otherwise it is shared. Copying a whole inferred
  local into another makes both shared. A MayKeep of the whole local makes it shared instead of given away, except as the
  dispatch receiver of a call, which gives it away. Assigning it a shared value makes it shared, and a borrowed value
  makes it borrowed. Where control flow joins, it is shared if it is shared on any edge.
- Rejects: a shared local where a declaration requires a unique value (`UNIQUENESS_MISMATCH`).
- Cases: `ownership/values/assign_local.kt::declare from unique call`;
  `ownership/values/assign_local.kt::declare from constructor` (`UNIQUENESS_MISMATCH`);
  `ownership/inference/shared_inferred_locals.kt::facts are lost after copying into an inferred local,shared on one branch`
  (`VERIFICATION_CONDITION_NOT_ESTABLISHED`).

#### V4. Path whose type has no predicate

- Premises: the static type of the path is not a class with a unique predicate. `Any` and a `@Manual` class are such
  types.
- Transition: the object at the path is read and written as a shared one, even where the path is `@Unique`. A move to
  the path, and a loan to a parameter of such a type, forget the shared state as [M5](#m5-maykeep) does.
- Rejects: nothing.
- Cases: `language/shared_state/shared_untracked_owner.kt::staleAnyLocal,staleAnyProperty`
  (`VERIFICATION_CONDITION_NOT_ESTABLISHED`).

### Operands

#### O1. Evaluation

- Premises: none.
- Transition: the operands of a step are evaluated in Kotlin's order, each at its own point. A call takes them, each in
  its mode, once all are evaluated.
- Rejects: a part of a string template or of an `==` that reads a path after the implicit call of an earlier part kept
  its object (`INVALID_MOVED_ACCESS`).
- Cases: `language/ownership/moved_operands.kt::keepsUnrelated`;
  `ownership/implicit_calls.kt::laterPartReadsKept` (`INVALID_MOVED_ACCESS`).

#### O2. Overlapping operands

- Premises: in a call, a property access, a setter call and the default arguments of a call, no operand that goes to a
  `@Unique` parameter denotes the same path as another operand, or a path that extends the other, or that the other
  extends, through `@Unique` properties only.
- Transition: none.
- Rejects: `INVALID_DUPLICATE_UNIQUE_ARGUMENT` for the same path and `INVALID_OVERLAPPING_UNIQUE_ARGUMENTS` for an
  extension.
- Cases: `ownership/functions/call.kt::pass unique twice to consumeBoth` (`INVALID_DUPLICATE_UNIQUE_ARGUMENT`);
  `ownership/functions/call.kt::pass unique subproperty and parent to consumeBoth` (`INVALID_OVERLAPPING_UNIQUE_ARGUMENTS`);
  `language/classes/ownership/unique_borrowed_shared.kt::passOneObjectTwice` (`INVALID_DUPLICATE_UNIQUE_ARGUMENT`), next to
  `language/classes/ownership/unique_borrowed_shared.kt::passDistinctObjects`.

#### O3. Operand that a later operand moves

[Operands that a later operand moves](soundness.md#operands-that-a-later-operand-moves) argues this rule.

- Premises: no later operand moved the object of an operand taken by MayKeep to another owner. No later operand moved
  the object of an operand taken by Give or LendOwned to another owner, or shared it or a part of it. The value of a
  write to a property or an element does not move the object of the receiver to another owner. For an inline call,
  neither a later operand nor the body assigns a variable or a property that an operand reads, as `c = other` does, or
  moves the object of an operand that the body does not own. A write through the operand, such as `c.n = 1`, assigns
  no such path.
- Transition: where a later operand may have moved the object of an operand taken by Lend, or of the receiver of a
  shared write, the function forgets the `var` values under the paths that may hold the object.
- Rejects: a step that breaks a premise (`UNSUPPORTED_OWNERSHIP`).
- Cases: `language/ownership/moved_operands.kt::movesUnrelated`;
  `language/ownership/moved_operands.kt::movesVariable` (`VERIFICATION_CONDITION_NOT_ESTABLISHED`);
  `language/ownership/moved_operands.kt::keptByConstructor,assignsProperty` (`UNSUPPORTED_OWNERSHIP`);
  `ownership/shared_operands.kt::call` (`UNSUPPORTED_OWNERSHIP`).

### The modes

#### M1. Read

- Premises: one of these holds.
  - The step is in a specification or in the body of a `@Pure` function.
  - The operand is the receiver of a read of a property without an accessor or of the `size` of a modelled array, or a
    spread array.
  - The callee is an element access or a bulk operation of an array, a `StringBuilder` operation, or a loop over a
    collection or an array. The value that `set` or `fill` stores and the initial accumulator of a loop are taken by
    MayKeep instead.
  - The callee is `@Pure`, its result carries no object and it makes no implicit call that may keep an operand. Its
    `@Unique` parameters are taken by LendOwned instead.
  - The operand belongs to an `==` or a string template whose implicit `equals` or `toString` cannot keep it.
  - The operand is the dispatch receiver of a final member extension that never uses it.
- Transition: none.
- Rejects: a read of a path that is given away (`INVALID_MOVED_ACCESS`).
- Cases: `ownership/stdlib/generic_array.kt::copyBorrowsBothArrays`;
  `ownership/stdlib/generic_array.kt::fillMovesValue` (`INVALID_MOVED_ACCESS` at a use of the element that `fill` kept);
  `language/members/unused_dispatch_receiver.kt::writeInt`;
  `stdlib/array/unsigned_arrays.kt::swapEnds`;
  `stdlib/array/unsigned_arrays.kt::sizeAfterMove` (`INVALID_MOVED_ACCESS`).

#### M2. Lend

- Premises: the parameter is `@Borrowed` without `@Unique`. No held path that the operand may denote has a hole.
- Transition: the predicate is folded and the shared state is forgotten before the step. After the step a held path is
  still held and every `var` value under it is unknown. An owned array instead gives its elements to the shared state
  for the call and takes them back, so the caller knows what the postcondition of the callee says about them. An operand
  that is not a path forgets the `var` values of every object that it may denote.
- Rejects: a path with a hole (`ESCAPE_UNIQUENESS_INCONSISTENCY`) and a path that is given away (`INVALID_MOVED_ACCESS`).
- Cases: `ownership/functions/call.kt::borrow unique`;
  `language/classes/ownership/unique_borrowed_shared.kt::passToBorrowed` (`VERIFICATION_CONDITION_NOT_ESTABLISHED`);
  `ownership/functions/call.kt::borrow after consuming unique` (`INVALID_MOVED_ACCESS`);
  `ownership/conditional_write_receiver.kt::passShared` (`VERIFICATION_CONDITION_NOT_ESTABLISHED`).

#### M3. LendOwned

- Premises: the parameter is `@Unique @Borrowed` and its type has a predicate; otherwise the loan is a Lend
  ([V4](#v4-path-whose-type-has-no-predicate)). The operand is a held path without holes, or a new unique value.
- Transition: the precondition of the callee takes the folded predicate and its postcondition returns it. After the
  step the path is held, and the values under it are what the postcondition states. A `@Pure` callee changes none of
  them ([S2](#s2-pure-function)).
- Rejects: an operand that is shared or borrowed (`UNIQUENESS_MISMATCH`), given away (`INVALID_MOVED_ACCESS`) or has a hole
  (`ESCAPE_UNIQUENESS_INCONSISTENCY`).
- Cases: `language/classes/ownership/unique_borrowed_shared.kt::passToUniqueBorrowed`.

#### M4. Give

- Premises: the receiver is a `@Unique` parameter, property, local or result. The operand is a new unique value, or a
  held path that is not a `@Unique @Borrowed` parameter. It has no hole, unless the receiver is an owned path of this
  function ([V1](#v1-store-to-a-path-declared-unique)).
- Transition: the path is given away. Where the receiver is an owned path of this function, that path holds the
  predicate.
- Rejects: an operand that is shared (`UNIQUENESS_MISMATCH`), borrowed (`LOCALITY_MISMATCH`), given away
  (`INVALID_MOVED_ACCESS`) or has a hole (`ESCAPE_UNIQUENESS_INCONSISTENCY`).
- Cases: `ownership/functions/call.kt::consume unique`;
  `ownership/functions/call.kt::consume shared` (`UNIQUENESS_MISMATCH`);
  `ownership/functions/call.kt::consume unique-borrowed` (`LOCALITY_MISMATCH`).

#### M5. MayKeep

- Premises: the receiver has no annotation, and [T1](#t1-trusted-signature) does not make the step a Lend. No held path
  that the operand may denote has a hole.
- Transition: the object is shared from here on. The encoding drops its predicate and forgets the shared state, as
  consequence 1 says. A path declared owned is given away. An inferred local is shared, as [V3](#v3-inferred-local) says.
- Rejects: a path with a hole (`ESCAPE_UNIQUENESS_INCONSISTENCY`), a path that is given away (`INVALID_MOVED_ACCESS`) and a
  borrowed value (`LOCALITY_MISMATCH`).
- Cases: `ownership/functions/call.kt::share unique`;
  `ownership/functions/call.kt::share partially moved` (`ESCAPE_UNIQUENESS_INCONSISTENCY`);
  `ownership/functions/call.kt::borrow after sharing unique` (`INVALID_MOVED_ACCESS`);
  `ownership/functions/call.kt::share borrowed` (`LOCALITY_MISMATCH`).

#### M6. Result of a call

- Premises: none.
- Transition: these are new unique values: the result of a function that declares it `@Unique`, of a constructor call
  ([K1](#k1-constructor-call)), and of an array factory or copy. So is a conditional or a block whose every branch
  yields one or leaves abnormally. Any other result is shared. The declaration decides before its type parameters are
  replaced, so a result typed by a type parameter is shared; `run`, `let` and `with` have the uniqueness of the result
  of their lambda. The result of a call through a function value is shared, except for a callable reference that is
  called directly or through a local `val`.
- Rejects: a shared result where a unique value is required (`UNIQUENESS_MISMATCH`).
- Cases: `ownership/functions/function_value_results.kt::direct`;
  `ownership/functions/function_value_results.kt::reassigned` (`UNIQUENESS_MISMATCH`);
  `ownership/generics/generic_call_results.kt::runCall`;
  `ownership/generics/generic_call_results.kt::sameCall` (`UNIQUENESS_MISMATCH`).

#### M7. Borrowed value

- Premises: a `@Borrowed` value goes only to a `@Borrowed` parameter or into a local. It is not returned, thrown, stored
  in a property, passed to a parameter that may keep or own it, or captured by code that runs later.
- Transition: none.
- Rejects: `LOCALITY_MISMATCH`.
- Cases: `ownership/functions/call.kt::borrow borrowed`;
  `ownership/functions/call.kt::share borrowed` (`LOCALITY_MISMATCH`);
  `ownership/functions/capture_rejected.kt::lambda captures borrowed parameter` (`LOCALITY_MISMATCH`).

### Control flow

#### F1. Join

- Premises: none.
- Transition: after an `if`, `when`, `?:`, `&&` or `||`, a path is held only if every edge into the join holds it, and
  it has the holes of all of them. Where edges join at a label, as after a `break` or in a handler, a root stays held
  only if every edge holds it with the same holes. A path that is given away on some edge is given away. An inferred
  local that is shared on some edge is shared. A predicate that only some edges hold is dropped. The flow analysis
  keeps joined paths only as deep as the longest path that the body names, and a hole below that depth makes the path
  at that depth given away.
- Rejects: nothing at the join. A later use of a path that some edge gave away is rejected.
- Cases: `ownership/control_flow/when_expression.kt::when statement only borrows`;
  `ownership/control_flow/when_expression.kt::when statement consumes in one branch` (`INVALID_MOVED_ACCESS`);
  `ownership/control_flow/when_expression.kt::when consumes different subproperties` (`ESCAPE_UNIQUENESS_INCONSISTENCY`);
  `ownership/lists/list_reversal_ownership.kt::reading a path that a join truncated is a use after move` (`INVALID_MOVED_ACCESS`).

#### F2. Loop

- Premises: the state at the loop head is the join of the entry and of every back edge.
- Transition: the predicates held at the head are part of the loop invariant, so Viper checks that each iteration
  restores them. A root that the loop does not use is set aside at the entry and returned unchanged at the exit.
- Rejects: a use, after the loop or in a later iteration, of a path that an iteration gives away
  (`INVALID_MOVED_ACCESS`), and a loop that uses a root which the flow analysis finds unique at the head and the fold
  state does not hold at the entry (`UNSUPPORTED_OWNERSHIP`).
- Cases: `language/classes/ownership/unique_loop_framing.kt::loopKeepsOtherRoot`;
  `ownership/control_flow/loop.kt::consume unique inside while` (`INVALID_MOVED_ACCESS`);
  `language/classes/ownership/unique_loop_heads.kt::pickThenLoop` (`UNSUPPORTED_OWNERSHIP`).

#### F3. `throw` and exceptional exits

- Premises: the value of a `throw` is not borrowed and has no hole.
- Transition: `throw v` gives the path of `v` away. The exceptional exit of a step leaves from the ownership state
  before the step, to each enclosing handler and out of the body. The exceptional exit of a call also forgets the
  shared state, as the entry linked under [F4](#f4-try) says.
- Rejects: a borrowed value (`LOCALITY_MISMATCH`) and a value with a hole (`ESCAPE_UNIQUENESS_INCONSISTENCY`).
- Cases: `ownership/control_flow/throw_ownership.kt::throw unique`;
  `ownership/control_flow/throw_ownership.kt::throw borrowed` (`LOCALITY_MISMATCH`);
  `ownership/control_flow/throw_ownership.kt::throw unique subproperty after moving subpath` (`ESCAPE_UNIQUENESS_INCONSISTENCY`).

#### F4. `try`

[Exceptions inside `try`](soundness.md#exceptions-inside-try) argues this rule.

- Premises: the signature of the body carries neither `@Unique` nor `@Borrowed`, and every path that is owned or
  borrowed somewhere in the body is rooted at a local declared inside the `try` block. The same must hold of every
  body that this one is inlined into: for a lambda called in place, the function that runs it.
- Transition: a handler starts from the join of the exceptional exits in the `try` block. It can name no object that
  the throwing step may have changed as an owned one.
- Rejects: a `try` that breaks a premise (`UNSUPPORTED_OWNERSHIP`). An exception therefore travels up until it reaches a
  function that owns nothing outside the `try` block.
- Cases: `language/classes/ownership/unique_try.kt::tryWithUniqueLocal`;
  `language/classes/ownership/unique_try.kt::tryWithUniqueParameter,tryWithUniqueLocalBeforeTry` (`UNSUPPORTED_OWNERSHIP`).

### Bodies that run in place

An inlined body is the body of an `inline` function, or a lambda that is called in place. The fold state runs through
it as part of the function around it. The flow analysis checks the body of an inline function on its own, against its
signature, and a lambda called in place as part of the function that it is written in. An `inline` function that is
`@Pure` is called, not inlined.

#### B1. Inlined body

- Premises: each argument is taken in the mode of its parameter, on entry to the body.
- Transition: a `@Unique` parameter holds the predicate, which is dropped at the end of the body. A `@Unique @Borrowed`
  parameter, and a `@Borrowed` parameter whose argument is a path that the caller owns, holds the predicate during the
  body and in every body nested in it, and hands it back at the end. A `@Borrowed` parameter whose argument the caller
  does not own is a Lend for the whole body. A parameter without annotations is a MayKeep on entry.
- Rejects: the cases of [O3](#o3-operand-that-a-later-operand-moves) for an inline call (`UNSUPPORTED_OWNERSHIP`).
- Cases: `language/inlining/inline_unique_arguments.kt::pathToBorrowed`;
  `language/inlining/inline_unique_arguments.kt::capturedBorrow`, where the claim about the value before the call fails;
  `language/inlining/inline_unique_arguments.kt::lambdaReassignsRetainedPath` (`UNSUPPORTED_OWNERSHIP`);
  `language/inlining/inline_unique.kt::lambdaReadsConsumedArgument` (`UNSUPPORTED_OWNERSHIP`).

#### B2. Lambda called in place

- Premises: the lambda is an argument of an inline function, among them `run`, `let`, `also`, `apply` and `with`.
- Transition: the body runs in the flow where it is called, and what it captures is in the state of the enclosing
  function there. Its own annotated parameters are bound as B1 binds those of an inline function. A parameter without
  annotations is shared, whatever the inline function passes to it. A lambda with a `callsInPlace` contract that the
  conversion keeps as a value, as for a function that is not inline, shares what it captures where it is created
  ([L1](#l1-function-value)).
- Rejects: what the steps of the body reject in that state.
- Cases: `ownership/functions/lambda.kt::borrow in run then consume after`;
  `ownership/functions/lambda.kt::consume in run then consume after` (`INVALID_MOVED_ACCESS`);
  `language/inlining/inline_unique_arguments.kt::annotatedLambdaParameter`.

#### B3. Default argument

- Premises: none.
- Transition: a default value in the sources is evaluated in the caller as an operand, before the call takes any
  operand. A default value that is compiled gives an unknown value, and its evaluation forgets the shared state and the
  `var` values of the owned operands of the call, except in the Kotlin library.
- Rejects: a default value that aliases a `@Unique` parameter, or that is `@Unique` and aliases another parameter
  (`INVALID_DUPLICATE_UNIQUE_ARGUMENT`, `INVALID_OVERLAPPING_UNIQUE_ARGUMENTS`).
- Cases: `ownership/functions/default_argument.kt::assign unique default argument from constructor call`;
  `ownership/functions/default_argument.kt::share unique parameter as default argument` (`INVALID_DUPLICATE_UNIQUE_ARGUMENT`).

### Code that runs later

#### L1. Function value

A lambda that is not called in place, a local function, an anonymous object and a local class may run at any time, any
number of times.

- Premises: no root that it captures is annotated `@Unique` or `@Borrowed`. An anonymous object or a local class
  captures no owned root at all.
- Transition: creating it shares every object that it captures, so an inferred local that a lambda or a local function
  captures is shared from the creation on. A local `var` that it assigns holds an unknown value from the creation on.
  Its body is checked as a function of its own, in which every capture is shared. A supported delegated local capture
  retains an already-shared delegate, not the result of reading the property. See
  [Lambda values](../SPECIFICATIONS.md#lambda-values) and
  [Inner classes and anonymous objects](../SPECIFICATIONS.md#inner-classes-and-anonymous-objects).
- Rejects: the captures above (`INVALID_UNIQUENESS_CAPTURE`, with `LOCALITY_MISMATCH` for a borrowed root), and a lambda
  value with a `@Unique` parameter or receiver (`UNSUPPORTED_FEATURE`).
- Cases: `ownership/functions/capture_accepted.kt::separate lambda captures shared parameter`;
  `ownership/functions/capture_rejected.kt::lambda captures unique parameter` (`INVALID_UNIQUENESS_CAPTURE`);
  `language/functions/lambda_values.kt::ownedParameters` (`UNSUPPORTED_FEATURE`).

#### L2. Callable reference

- Premises: the receiver that a bound reference captures is not an owned path, and no operand of a call through the
  reference is one.
- Transition: the reference evaluates and keeps its receiver where it is created.
- Rejects: an owned receiver or operand (`UNSUPPORTED_OWNERSHIP`), and a borrowed one (`LOCALITY_MISMATCH`).
- Cases: `language/call_forms/callback_call_forms.kt::CallableReference.verifies`;
  `language/call_forms/callback_call_forms.kt::CallableReference.kept` (`UNSUPPORTED_OWNERSHIP`);
  `language/call_forms/callback_call_forms.kt::CallableReference.borrowed` (`LOCALITY_MISMATCH`).

### Construction

#### K1. Constructor call

- Premises: the arguments are taken in the modes of the parameters.
- Transition: the result is a new unique value. It is shared when the construction code of the class lets `this`
  escape ([K2](#k2-construction-code)), or when the constructor of a library superclass can use `this`.
- Rejects: a unique use of an object whose construction lets `this` escape (`SHARED_CONSTRUCTION_MISMATCH`).
- Cases: `ownership/classes/construction_escape.kt::accept constructions that keep this`;
  `ownership/classes/construction_escape.kt::reject escaping constructions where uniqueness is required`
  (`SHARED_CONSTRUCTION_MISMATCH`).

#### K2. Construction code

- Premises: none.
- Transition: `this` is held unfolded, and its initialized `@Unique` properties are owned paths. Initializers and `init`
  blocks run in order on one state, and the rules above apply to them. Construction code lets `this` escape when it
  uses `this` other than to read or write a field, to pass it to a `@Borrowed` parameter, or to call a member that
  borrows `this` (`@Borrowed`, `@Unique @Borrowed` or `@Unique @Pure`).
  [Annotations](../SPECIFICATIONS.md#annotations) gives the full list.
- Rejects: what the rules above reject in construction code. An escape is no error in the class;
  [K1](#k1-constructor-call) makes every object of the class shared.
- Cases: `ownership/classes/construction_escape.kt::accept constructions that keep this`;
  `ownership/classes/constructor.kt::E` (`INVALID_MOVED_ACCESS`).

### Specifications and pure functions

#### S1. Specification

- Premises: a contract, a `verify` and an invariant read every operand ([M1](#m1-read)).
- Transition: none.
- Rejects: a read of a path that is given away (`INVALID_MOVED_ACCESS`); in a postcondition, a read of a `var` property
  of a parameter that the function consumes (`UNSUPPORTED_OWNERSHIP`); a shared operand for a `@Unique` parameter
  (`UNIQUENESS_MISMATCH`).
- Cases: `ownership/functions/pure_spec.kt::consume sorted`;
  `ownership/owned_queries.kt::sharedList` (`INVALID_MOVED_ACCESS`);
  `language/pure_functions/var_reads_without_unique.kt::postconditionConsumed` (`UNSUPPORTED_OWNERSHIP`);
  `ownership/functions/pure_postconditions.kt::shared` (`UNIQUENESS_MISMATCH`).

#### S2. `@Pure` function

- Premises: none.
- Transition: a `@Unique` parameter, receiver or `this` of a `@Pure` function is borrowed, as `@Unique @Borrowed`.
- Rejects: a `@Unique` result (`INVALID_PURE_UNIQUE_RESULT`). In a function with a `@Unique` parameter or receiver, a
  result that carries an object, other than an element of a shared array (`INVALID_PURE_REFERENCE_RESULT`).
- Cases: `ownership/functions/pure.kt::value`; `ownership/functions/pure.kt::alias` (`INVALID_PURE_REFERENCE_RESULT`);
  `ownership/functions/pure.kt::fresh` (`INVALID_PURE_UNIQUE_RESULT`).

### Code without a converted body

#### T1. Trusted signature

- Premises: the callee is `@NeverConvert` or `@NeverVerify` code, an abstract member, library code or a function
  value.
- Transition: the modes that a declaration in the sources declares are trusted: it keeps nothing that it borrows, and
  what it returns as `@Unique` is reachable from nowhere else. A library declaration has no annotations, so its
  operands are taken by MayKeep, with three exceptions: a
  [non-retaining library call](soundness.md#non-retaining-library-calls) borrows them, the operations of
  [M1](#m1-read) read them, and a member with an [external specification](../SPECIFICATIONS.md#external-specifications)
  takes an owned receiver as its model declares. A function value takes a `@Borrowed` parameter by Lend and every other
  operand by MayKeep.
- Rejects: nothing beyond what the modes reject.
- Cases: `ownership/annotations/opt_outs.kt::caller keeps borrowed argument`;
  `ownership/annotations/opt_outs.kt::caller reuses moved argument` (`INVALID_MOVED_ACCESS`);
  `language/soundness/function_object_effects.kt::callbackKeepsOwnership`.

## Working out a construct

1. List the objects that the construct takes, and find the mode of each from the declaration of what receives it.
2. For each, read what its mode needs. That is what the state must hold before the step, and what the encoding emits
   there: a fold, a check of the class laws, a forgetting of the shared state.
3. Decide which store each read and write uses: the predicate if the path is held and is declared `@Unique` all the
   way, or is a parameter that [B1](#b1-inlined-body) makes held; the shared state otherwise.
4. Find every way that control leaves the construct. Each is an edge into a join, a `return` or an exceptional exit, and
   the rules for control flow say which state it needs.
5. Read what each mode leaves, for the state after the construct.
6. Ask the one question: can some code reach a held object through the shared state after the construct? If it makes a
   second reference to a held object, such as a temporary, a result that is its own operand, or a function value, then
   the fold state must record that reference, or the path must be given up.

Two examples, each with the fixture that shows the result.

A lambda called in place inside an inline function writes through a `@Borrowed` parameter:

```kotlin
inline fun setInLambda(c: @Borrowed Counter) {
    run { c.x = 1 }
}

fun capturedBorrow(c: @Unique @Borrowed Counter) {
    c.x = 0
    setInLambda(c)
    verify(c.x == 1)
}
```

By [B1](#b1-inlined-body), the argument is a path that the caller owns, so the parameter holds the predicate during the
body and in the body of `run`, which [B2](#b2-lambda-called-in-place) puts in the same flow. By
[A1](#a1-access-through-a-path-declared-owned), the write goes through the predicate. The caller has the predicate back
after the call, so `c.x == 1` verifies and `c.x == 0` does not
(`language/inlining/inline_unique_arguments.kt::capturedBorrow`). A write through the shared state there would leave
`c.x == 0` under the predicate: one object in both stores.

A conditional names one of two held objects:

```kotlin
fun setField(a: @Unique @Borrowed Cell, b: @Unique @Borrowed Cell, c: Boolean) {
    (if (c) a else b).n = 0
}

fun passShared(a: @Unique @Borrowed Cell, b: @Unique @Borrowed Cell, c: Boolean) {
    zeroShared(if (c) a else b)
}
```

The receiver in `setField` is no path, so no predicate can take the write, and it may denote a held path, so the shared
state must not take it: [A3](#a3-access-through-a-receiver-that-is-not-one-owned-path) rejects the write. In `passShared`
the parameter of `zeroShared` is `@Borrowed`, so the step is a Lend of an operand that is not a path: by
[M2](#m2-lend) the caller forgets the `var` values of `a` and of `b` (`ownership/conditional_write_receiver.kt::setField,passShared`).

## Naming the rule that a false claim breaks

A false claim involving an owned object can arise when code reaches the object through both stores: the function proves
a fact through a held predicate, and a write through the shared state changes the object without touching the predicate.
For such a claim, find the write, then ask how its code came to reach the object.

| The second reference came from | Rule that excludes it |
|:-------------------------------|:----------------------|
| An access through a receiver that may denote a held path | [A3](#a3-access-through-a-receiver-that-is-not-one-owned-path) |
| A callee or an object that kept an operand | [M5](#m5-maykeep), or [M2](#m2-lend) and [M7](#m7-borrowed-value) if the parameter is `@Borrowed` |
| The same object passed twice in one step | [O2](#o2-overlapping-operands) |
| An operand that a later operand moved or shared | [O3](#o3-operand-that-a-later-operand-moves) |
| One branch of a conditional | [F1](#f1-join) |
| An earlier iteration of a loop | [F2](#f2-loop) |
| A handler that runs after a step threw | [F3](#f3-throw-and-exceptional-exits), [F4](#f4-try) |
| A body nested in an inlined body | [B1](#b1-inlined-body), [B2](#b2-lambda-called-in-place) |
| A function value, a local function, an object or a callable reference that captured it | [L1](#l1-function-value), [L2](#l2-callable-reference) |
| Construction code that passed `this` on | [K2](#k2-construction-code) |
| A callee without a converted body | [T1](#t1-trusted-signature), which is an assumption |

A program that a rule rejects and SnaKt accepts is a defect. Report it to the operator with its reproducer and keep it
out of the repository, because the repository is public.

## What is assumed

The rules cover converted bodies. For a callee without one, [T1](#t1-trusted-signature) trusts the signature.
[Soundness](soundness.md) states these assumptions: [Reading a result](soundness.md#reading-a-result),
[Non-retaining library calls](soundness.md#non-retaining-library-calls),
[Fresh results of library calls on objects that are not owned](soundness.md#fresh-results-of-library-calls-on-objects-that-are-not-owned),
[Calls of function objects](soundness.md#calls-of-function-objects), [Snapshot iterators](soundness.md#snapshot-iterators),
[External specifications](soundness.md#external-specifications) and [Allocation](soundness.md#allocation). The shared state
also assumes that the program has no data race ([Shared `var` properties](soundness.md#shared-var-properties)).

It also argues why some rules are sound: [Unique borrows](soundness.md#unique-borrows) for M2 and M3,
[Operands that a later operand moves](soundness.md#operands-that-a-later-operand-moves) for O3,
[Exceptions inside `try`](soundness.md#exceptions-inside-try) for F3 and F4,
[Shared inferred locals](soundness.md#shared-inferred-locals) for V3 and
[Construction facts](soundness.md#construction-facts) for K1 and K2.

## Outside the model

These features add states or transfers that the rules above do not describe. Read their own sections before changing
them.

| Feature | Where |
|:--------|:------|
| Read-only view locals, which give a second name to an owned path | [Read-only view locals](../SPECIFICATIONS.md#read-only-view-locals), [Non-view owned aliases](soundness.md#non-view-owned-aliases) |
| `@Held` arrays | [Held arrays](soundness.md#held-arrays) |
| Owner marks | [Owner marks](soundness.md#owner-marks) |
| Family views | [Family transfers and observer views](soundness.md#family-transfers-and-observer-views) |
| Lambdas with a specification, which own what they capture | [Callable specifications](../SPECIFICATIONS.md#callable-specifications) |
