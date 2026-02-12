# Formal Specification Plan

This document tracks the progress of distilling formal specifications from the Wata codebase.

## Current Status

### Completed
- ✅ Specl notes documented in `specs/specl.md`
- ✅ Learned Specl patterns from examples at `/Users/adriaan/g/specl/specl/examples/`
- ✅ Created auth.specl - Matrix auth flow (27 states, all pass)
- ✅ Created room-membership.specl - Room membership transitions (56 states, all pass)
- ✅ Created receipts.specl - Read receipt propagation (64 states, all pass)
- ✅ Created dm-deduplication.specl - DM room deduplication (16 states, all pass)

### In Progress
- Using existing specs as templates for additional subsystems

## Next Steps

### Phase 1: Foundation ✅ Complete
- [x] Review Specl examples and syntax more thoroughly
- [x] Create auth state machine spec first (simpler than sync)
- [x] Verify invariants hold before adding complex behaviors
- [x] Establish pattern for Wata Specl specs

### Phase 2: Expand to Other Subsystems
- [x] Room membership (join → invite → leave) ✅ room-membership.specl
- [x] Receipt propagation ✅ receipts.specl
- [x] DM room deduplication ✅ dm-deduplication.specl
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
| `specs/room-membership.specl` | ✅ Room membership | Nested dicts, multi-party state, invite/join/leave |
| `specs/receipts.specl` | ✅ Read receipts | Set-based state, client/server separation |
| `specs/dm-deduplication.specl` | ✅ DM deduplication | Deterministic selection, race conditions, cache consistency |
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

## room-membership.specl - What It Models

Based on Matrix C-S API endpoints from `docs/wata-matrix-spec.md`:

**State:**
- `membership: Dict[userId, Dict[roomId, 0..3]]` - 0=invite, 1=join, 2=leave, 3=ban
- `inRoom: Dict[userId, Dict[roomId, Bool]]` - Tracks physical room presence

**Actions:**
- `Invite(inviter, invitee, roomId)` - Models POST /invite
- `Join(userId, roomId)` - Models POST /join (or auto-join)
- `Leave(userId, roomId)` - Models POST /leave
- `Kick(kicker, kickee, roomId)` - Models kick via membership change
- `Ban(banner, banee, roomId)` - Models ban via membership change

**Invariants:**
- `ValidMembershipState` - All values are 0, 1, 2, or 3
- `InRoomConsistent` - inRoom matches membership (only true when joined)
- `BanNotInRoom` - Banned users are not in room

**Key Patterns Learned:**
1. Nested dict state: `Dict[userId, Dict[roomId, state]]`
2. Nested dict update: `dict = dict | {u: dict[u] | {r: val}}`
3. Conditional init with if-then-else
4. Multi-party state transitions (inviter affects invitee's state)

Verified with MAX_USERS=2, MAX_ROOMS=0 (56 states, all pass)

## receipts.specl - What It Models

Based on Matrix receipt API from `docs/wata-matrix-spec.md`:

**State:**
- `readBy: Dict[messageId, Set[userId]]` - Local state: who read each message
- `receiptsSent: Dict[messageId, Set[userId]]` - Server state: receipts received

**Actions:**
- `MarkRead(userId, messageId)` - User marks message as read (sends receipt)
- `PropagateReceipt(messageId, reader)` - Sync delivers receipt to others

**Invariants:**
- `ReadByMonotonic` - Users never un-read a message (monotonic)
- `ReceiptsPropagate` - receiptsSent is subset of readBy
- `ValidUserIds` - All user IDs are in valid range

**Key Patterns Learned:**
1. Set-based state for multi-user tracking
2. len() for subset comparison in invariants
3. Server vs client state separation

Verified with MAX_USERS=1, MAX_MESSAGES=2 (64 states, all pass)

## dm-deduplication.specl - What It Models

Based on DMRoomService deduplication logic from `specs/flows/dm-deduplication.md`:

**State:**
- `primaryRoom: Dict[userA, Dict[userB, roomId]]` - Which room is primary for each pair
- `roomTimestamp: Dict[roomId, timestamp]` - Creation time for selection
- `roomMembers: Dict[roomId, Set[users]]` - Who's in each room

**Actions:**
- `CreateDMRoom(userA, userB, roomId, ts)` - Creates DM room, sets as primary
- `GetDMRoom(requester, other)` - Reads cached primary room (no state change)
- `ResolveDuplicates(userA, userB)` - Models selection algorithm (placeholder)

**Invariants:**
- `PrimaryRoomDefined` - Primary room is valid or MAX_ROOMS sentinel
- `PrimaryRoomHasMembers` - Primary room contains both users
- `TimestampsMonotonic` - Timestamps don't decrease

**Key Patterns Learned:**
1. Sentinel values (MAX_ROOMS for "no room")
2. Double-nested dict updates
3. Race condition modeling in state machine
4. Deterministic selection despite concurrent operations

Verified with MAX_USERS=1, MAX_ROOMS=1 (16 states, all pass)
