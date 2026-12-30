# ADR 004: R8 optimization, and whether `-dontoptimize` is needed

**Status:** Needs Investigation | **Date:** December 30, 2026 | **Owner:** A3

## Context
The handoff mentions `-dontoptimize`. No commit on any branch contains it, checked December 29, 2026. Release builds use `proguard-android-optimize.txt` with `minifyEnabled` and `shrinkResources` (`Android/app/build.gradle`), so optimization is **on**.

A release build that crashed when the tutorial closed was replaced by a later one. Whether R8 caused it is `Unverified`.

## Decision
None yet. Do not add `-dontoptimize`: it makes the app bigger and slower and can hide the real cause.

## To find out
1. Build a release APK from `main` with the shipped settings. Open it, finish the tutorial, switch lists, sign in and restore.
2. If something crashes, retrace it with `mapping.txt` and name the class.
3. Fix it with the narrowest `-keep` rule, with a comment that says what breaks without it.
4. If nothing crashes, mark this `Accepted: optimization stays on`.

## Must stay true either way
CI tests a debug build, which never runs R8. A release build has to be opened on an emulator before anyone gets it (RFC 001).
