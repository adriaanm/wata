# Specl - Formal Specification Language

Modern alternative to TLA+ for concurrent and distributed systems.
- **Syntax**: Clean (no `\` operators like TLA+)
- **Frame semantics**: Implicit (no UNCHANGED needed)
- **Model checker**: Rust-based, fast (1M+ states/sec)

## Grammar Constraints

### `let` statements
- **ONLY allowed in invariants**, NOT in actions
- Workaround: Use helper functions (`func`) for reusable logic

### Dict Updates
```specl
dict = dict | {key: value}
```
**NESTED dict access IS supported** in actions:
```specl
votesGranted = votesGranted | {i: votesGranted[i] | {j: true}}
```
The key is using `=` (assignment) not `|` in the inner update.

### State Model

```specl
var name: Type           // Simple variable
var dict: Dict[K, V]     // Key-value collection
var seq: Seq[T]          // Ordered list
```

### Dict Initialization (IMPORTANT!)

```specl
// ❌ WRONG: {} is inferred as Set
var state: Dict[Int, Int]
init { state = {} }  // Type error!

// ✅ CORRECT: Use comprehension with empty range
init { state = {p: 0 for p in 0..N} }     // N+1 entries
init { state = {p: 0 for p in 1..0} }    // Empty dict (1..0 = empty)
```

### Actions

```specl
action Name(params) {        // Parameters with types/ranges
  require condition           // Guard (must come FIRST)
  variable = value         // Assignment
  and ...                 // Atomic multi-variable update
}
```

**Key Rules:**
- ALL `require` statements MUST come BEFORE any assignments
- Use `=` for assignment (NOT `==` which is comparison)
- Variables not mentioned stay unchanged (implicit frame)

### Invariants

```specl
invariant Name { expression }  // Safety property (holds in all reachable states)

all x in set: P(x)        // Universal quantifier
```

## Key Differences from TLA+

| Feature | Specl | TLA+ |
|--------|------|------|
| Syntax | `=` (assignment) | `:=` |
| Frame | Implicit (no UNCHANGED) | Explicit UNCHANGED |
| Speed | Rust-based (1M+ /sec) | Java TLC |

## Common Patterns from Examples

### Dict Update Patterns

**Single entry update:**
```specl
// From DistributedCounter.specl
action Increment(r: 0..1) {
    require counter[r] < 5
    counter = counter | { r: counter[r] + 1 }
}
```

**Multiple entries update atomically:**
```specl
// From Transfer.specl - atomic transfer
action AliceToBob() {
    require alice >= 1
    alice = alice - 1 and bob = bob + 1
}
```

**Nested dict update:**
```specl
// Outer dict update with inner dict access
votesGranted = votesGranted | {i: votesGranted[i] | {j: true}}
```

### Message Passing Pattern

From TwoPhaseCommit.specl - track sent/received messages with sets:
```specl
var preparedMsgs: Set[0..MAX_RM]
var commitSent: Bool

action RMPrepare(r: 0..MAX_RM) {
    require rmState[r] == 0
    rmState = rmState | { r: 1 }
    and preparedMsgs = preparedMsgs union { r }  // Track sent message
}

action TMRcvPrepared(r: 0..MAX_RM) {
    require r in preparedMsgs  // Guard: message must exist
    tmPrepared = tmPrepared union { r }
}
```

### Process Ensemble Pattern

From ProcessStates.specl - model N identical processes:
```specl
var state: Dict[0..1, 0..1]  // 2 processes, 2 states (0=idle, 1=working)

init {
    state = {p: 0 for p in 0..1}  // All start idle
}

action Start(p: 0..1) {
    require state[p] == 0  // Guard: must be idle
    state = state | { p: 1 }
}
```

## Learnings from Sync Spec Attempt

1. **Nested dict access IS supported** - The parse error was likely due to syntax, not a fundamental limitation
2. **Dict initialization matters** - Use comprehensions, NOT `{}`
3. **Start simpler** - Model auth or a small subset first before complex operations
4. **Helper functions** - Can't use `let` in actions; use `func` for reusable logic
5. **Test frequently** - Use small constants (N=2), run checker often
6. **Focus on invariants first** - Define safety properties, then build actions
