# XakaAntiCheat

GrimAC-backed staff alert and moderation GUI for Paper servers.

## Current build
- Target: Paper 1.21.11, Java 21.
- `/acList`: opens the staff alert GUI.
- When GrimAC is installed, XakaAntiCheat subscribes to Grim's public API flag events and forwards check name, VL and verbose details into the same cases GUI.
- GrimAC is an optional soft dependency at load time but is required for packet-aware detection; install its own plugin jar alongside XakaAntiCheat. XakaAntiCheat does not bundle or modify GrimAC.
- Click a player head to inspect the case.
- Start Spectator follow; stop it from `/acList` or `/ac stop`.
- Close a case to remove it from the active list. A later detection can create a new case.
- Active cases are stored in `plugins/XakaAntiCheat/cases.yml` and survive restarts.
- Staff alerts are sent to players with `xakaac.mod`.
- `/ac reload`, `/ac alerts` (admin only).
- **No automatic bans, kicks, or punishments.** Moderators make all enforcement decisions.

## Permissions
- `xakaac.mod`: view alerts, inspect cases, spectate, close cases.
- `xakaac.admin`: reload config and toggle alert broadcasts; inherits moderator permission.
- Both default to operators.

## Detection limitations
Detection is provided by GrimAC when installed. XakaAntiCheat listens to Grim's public FlagEvent API and stores the check name, violation level and verbose diagnostic in the staff case. The small built-in Bukkit heuristics are disabled by default to avoid duplicate/noisy alerts. GrimAC performs the actual packet-aware checks; XakaAntiCheat provides the moderation workflow. Alerts are evidence for review, not automatic proof. Do not use alerts alone as grounds for punishment.

## Build
Run `mvn -B clean package`. The jar is produced at `target/XakaAntiCheat-1.0.0.jar`.
