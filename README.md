# Capture Core

One screen-capture permission for **Snap Note** and **Float AI** on Onyx BOOX.

Android lets only one app capture the screen at a time: when a second app starts capturing, the
first one is stopped and has to ask "Start now?" again. Capture Core holds the capture for both:
you answer "Start now?" once, and it stays on while Capture Core runs (shown by its notification).
Snap Note and Float AI ask it for screenshots; without Capture Core installed they use their own
capture as before.

Nothing is recorded or saved: only the newest screen frame is kept in memory, and a copy goes to
the app that asked (in shared memory). Only Snap Note and Float AI are allowed to ask.

The `boox-improvements` branch keeps test APKs in GitHub Actions under **Artifacts**. It does not replace the public release. Rotation reuses the current capture session. If the display has not produced a fresh frame within two seconds of a request that needs one, the caller gets `noframe` instead of an earlier screen.

## Install

Download **CaptureCore.apk** from the [latest release](https://github.com/hasanardamaden/core-app/releases/download/latest/CaptureCore.apk)
and open it on the BOOX. Open Capture Core once and tap **Turn on now** (or just take a screenshot
in Snap Note / Float AI: the first one asks "Start now?").

## Keep it running on BOOX

BOOX closes background apps aggressively. If it stops Capture Core, the next screenshot asks
"Start now?" once more. To avoid that:

1. App Management → Capture Core (and Snap Note, Float AI): turn **off** freezing / auto-freeze.
2. Allow background running (button in the app; on BOOX also "Allow background running" / "Auto-start" if listed).
3. Lock Capture Core in recent apps.

## For the apps (protocol)

Bind to `com.capturecore.app/.CaptureService` and talk with `Messenger` messages:

| Message | Data | Answer |
|---|---|---|
| `1` capture (arg1 = id) | `delay` (ms to wait first), `since` (uptime ms; only a newer frame, up to 2 s) | `2` result: `ok`, `w`, `h`, `mem` (SharedMemory, RGBA w×h×4) — or `error`: `consent` (open `.ConsentActivity`), `noframe`, `denied` |
| `3` wait until on (arg1 = id) | | `4` ready: `ok` (false = "Start now?" refused) |
