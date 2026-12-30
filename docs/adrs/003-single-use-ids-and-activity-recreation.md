# ADR 003: Item ids are single use, and switching lists recreates the activity

**Status:** Accepted, records what is built | **Date:** December 30, 2026

## Context
Two separate choices guard against the same kind of bug: something old arriving late and changing the wrong thing.

## Decision
1. **An item id counts once.** Only the first `add` of an id has any effect, in both replays. Undoing a delete creates a new id.
2. **Switching lists recreates `GroceryActivity`.** Each list has its own database file. Starting over discards every callback, timer and request that belonged to the previous list.

## Consequences
- A late or repeated `add` cannot bring back a deleted item.
- A callback for list A cannot write into list B.
- Anything attached to an item by id, such as a claim, must be carried over when an undo makes a new id.
- Switching lists costs a full screen build. `handOver` in `Motion.kt` covers the seam. State that must survive goes through saved state or disk.

## Changing it takes
- Ids: a versioned `add`, handled by both replays, with journals for delete, undo and late arrival.
- Recreation: one owner object per list that cancels all its work, and a test that switches lists during a slow sync, a voice recording and a restore. Not worth it unless switching is measurably slow.
