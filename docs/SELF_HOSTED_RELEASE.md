# Self-Hosted Packaging and Releases

## Workflow

`.github/workflows/build.yml` runs host-free checks on GitHub's Windows runner. Only successful trusted main pushes or manual main runs can schedule the repository-scoped `salt-extend-windows` runner with `self-hosted`, `Windows`, `X64` and `salt-1.19.3` labels.
The `salt-1.19.3` label is retained as the registered machine selector; packaging 1.0.8 requires Salt 1.20.0 at `SALT_HOME`. Native ABI checks reject an older installation.
New runs cancel older runs on the same branch, including jobs waiting for an offline runner. Each local contract has a 300-second limit, concurrent stdout/stderr draining, and an isolated temporary host profile. The limit leaves room for the full playlist layout/DPI render regression, which normally takes about three minutes. A timed-out contract stops its own process tree and retains its log instead of blocking the package job.

The `salt-build` environment restricts deployment branches to main. `SALT_PACKAGE_ENABLED=true` enables packaging. Environment variables provide `SALT_HOME`, `SALT_JDK_HOME` and a persistent `SALT_KOTLIN_HOME`. The build reads the existing Salt installation, without installing a mod, restarting Salt or reading saved accounts.

The local runner has read-only workflow permissions. Only the separate GitHub-hosted Linux release job receives `contents: write`; checkout does not persist credentials. Actions are pinned to commit hashes. External PRs run only host-free checks, never local packaging.

Public-repository self-hosting is not a security sandbox. Any trusted main workflow/code can execute as the runner user. Keep repository write access restricted; this setup does not claim Windows account isolation or protection from compromised maintainer code.

## Version Policy

Every eligible main run builds and uploads a validated `.spmod` and SHA-256 checksum. Publishing verifies the checksum, manifest/configuration and absence of bundled host/test classes again.

A new `plugin.properties` version creates `v<version>` at the exact build commit. Assets are first uploaded to a draft, checked for completeness, then published as a development prerelease. A version already published is not overwritten; bump the version for new distributable changes. A conflicting existing tag stops publication. Interrupted unpublished drafts can be completed by rerunning the same build.

Published prereleases are not marked as the latest stable release. Actions artifacts remain available for 14 days, independently of permanent release assets.

## Local Runtime

The runner operates on demand. After an authorized push that requires packaging, start the existing registered runner headlessly with `.\run.cmd --once`; it accepts one job and exits automatically when that job completes. Verify that the runner process has stopped and GitHub reports it offline after packaging. Do not create Windows startup entries, scheduled tasks, persistent runner services, or desktop windows for this workflow.

Routine builds disable the interactive desktop fixtures, and the fixtures refuse CI execution. The video clock, offscreen UI and lifecycle checks still run. Real window, Robot, and screen-pacing checks require a separate local `-InteractiveDesktopTests` build and are reported as skipped in CI.

The runner needs an active operator session, the computer awake, network access to GitHub, and the configured JDK and Salt paths. If packaging stays queued, check whether the dedicated runner is online and has the required labels.
The real-window video fixtures are temporarily kept on top so desktop activity cannot obscure pixel sampling. The synthetic PCM throughput probe requires each 64 KiB read to finish within that block's 341 ms playback duration, instead of treating a fixed 250 ms scheduling threshold as an audio underrun.

The persistent Kotlin compiler cache is outside the disposable checkout. A final workflow step removes only checked, absolute paths beneath this job's workspace: `plugin/build`, `core/build`, `scripts/__pycache__` and `.tools`. It never deletes the existing Salt/JDK installation or unrelated development builds.

Disabling `SALT_PACKAGE_ENABLED` stops new local packaging jobs. Remove the repository runner registration when retiring the machine.
