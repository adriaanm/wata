# Formal Specification Plan

This document tracks the progress of distilling formal specifications from the Wata codebase.

## Current Status

### Completed
- ✅ Specl notes documented in `specs/specl.md`
- ✅ Learned Specl patterns from examples at `/Users/adriaan/g/specl/specl/examples/`
- ✅ Created first working spec: `specs/auth.specl`
  - Models Matrix auth flow: unauthenticated → logged_in → logged_out
  - Verified with MAX_USERS=2 (27 states, all invariants pass)
  - Demonstrates: dict state, parametrized actions, guards, invariants

### In Progress
- Using auth.specl as template for additional subsystem specs

## Next Steps

### Phase 1: Foundation (Current Phase)
- [x] Review Specl examples and syntax more thoroughly
- [ ] Create auth state machine spec first (simpler than sync)
- [ ] Verify invariants hold before adding complex behaviors
- [ ] Establish pattern for Wata Specl specs

### Phase 2: Expand to Other Subsystems
- [ ] Room membership (join → invite → leave)
- [ ] Receipt propagation
- [ ] DM room deduplication
- [ ] Event ordering and deduplication

### Phase 3: Full Sync Protocol
- [ ] Incremental sync with room events
- [ ] Long-polling mechanics
- [ ] Account data synchronization

## Approach

1. **Model small, verifiable pieces first** - Start with auth (3 states, simple transitions)
2. **Use invariants to express safety properties** - These drive the design of actions
3. **Leverage Specl's strengths** - Dict comprehensions, parametrized actions, quantifiers
4. **Follow Specl patterns from examples**:
   - Dict init: `{p: 0 for p in 0..N}` NOT `{}`
   - Dict update: `dict = dict | {key: value}`
   - Nested update: `dict = dict | {i: dict[i] | {j: val}}`
   - All `require` before any assignments
5. **Iterate with small constants** - N=2, small ranges for state values

## Open Questions

None currently - answered by Specl examples study:
1. ✅ Nested dict access IS supported with correct syntax
2. ✅ Auth state machine is the right starting point (simple, finite states)
3. ✅ Pattern established: process ensemble with dict state, parametrized actions

## Reference Examples

Useful Specl examples at `/Users/adriaan/g/specl/specl/examples/`:

| Example | Relevance | What to Learn |
|---------|-----------|----------------|
| `specs/auth.specl` | ✅ Auth state machine | Simple state transitions, process ensemble, guards |
| `ProcessStates.specl` | State machine | Simple state transitions, process ensemble |
| `TwoPhaseCommit.specl` | Coordination protocols | Message passing, distributed coordination |
| `DistributedCounter.specl` | State sync | Dict-based state, replica management |
| `Transfer.specl` | Invariants | Conservation properties, atomic updates |

## auth.specl - What It Models

Based on Matrix C-S API endpoints from `docs/wata-matrix-spec.md`:

**State:**
- `authState: Dict[userId, 0..2]` - 0=unauthenticated, 1=logged_in, 2=logged_out
- `isAuthenticated: Dict[userId, Bool]` - Tracks valid session state

**Actions:**
- `Login(userId)` - Models POST /login, transitions 0→1
- `Whoami(userId)` - Models GET /account/whoami (read-only, requires authState=1)
- `Logout(userId)` - Models POST /logout, transitions 1→2
- `ReLogin(userId)` - Models re-login after logout, transitions 2→1

**Invariants:**
- `ValidAuthState` - All authState values are 0, 1, or 2
- `AuthConsistent` - isAuthenticated matches authState (only true when logged_in)

**Key Patterns Learned:**
1. Dict init with comprehension: `{u: 0 for u in 0..MAX_USERS}`
2. Dict update: `dict = dict | {key: value}`
3. Guards with `require` must come before assignments
4. Boolean flags instead of sentinel values for type simplicity
