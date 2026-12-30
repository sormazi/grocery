# ADR 002: `room` is for old apps, `place` is the real category

**Status:** Accepted, records what is built | **Date:** December 30, 2026

## Context
Categories grew from a few rooms to nine. Apps already installed know only the first ones, and shared lists mix app versions.

## Decision
Every saved category is written twice (`putRoom` in `HouseLog.kt`): `place` holds the real one, and `room` holds the nearest one an old app knows. Readers use `place` first, then `room`. `olderRoom` maps self-care, medicine and baby to bathroom, and pets and household to other.

## Consequences
- Old apps show a sensible place instead of failing.
- An old app that changes a category writes only `room`, so the finer category is lost for that item. We accept that.
- A new category needs an entry in `olderRoom` before it ships.

## Changing it takes
Proof that no supported app reads `room` any more. There are no usage numbers today, so the share of old apps is `Unverified`. Old changes in the journal and old backups keep `room` forever, so reading it can never be removed.
