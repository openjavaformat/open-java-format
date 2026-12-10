#!/usr/bin/env bash
# Sets up a fresh worktree: trusts mise.toml and compiles everything once so the first real Gradle run starts
# from a warm build.
#
# bb runs this for worktrees it creates itself; for worktrees made with `git worktree add` (see .bb/AGENTS.md
# of the workspace) the agent runs it by hand from the worktree root.
#
# It installs no JDK: Temurin 21 comes from the `mise install` of the README, once per machine. `mise install`
# rebuilds mise's shims even when every tool is installed, and an agent in a sandbox cannot write them.
set -euo pipefail

# mise refuses to read a mise.toml it has not been told to trust, and a new worktree is a new path.
mise trust

# Compiles every module's main classes, no tests. A failure here should not stop the worktree from opening.
./gradlew --console=plain compileJava || echo "warning: ./gradlew compileJava failed, the worktree is still usable" >&2
