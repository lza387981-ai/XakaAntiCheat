# XakaAntiCheat

Staff-reviewed anti-cheat alert plugin for Paper servers.

## Current build
- Target: Paper 1.21.11, Java 21.
- `/acList`: opens the staff alert GUI.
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
The enabled Reach check is a conservative heuristic based on distance to the target hitbox with a ping allowance. It is an alert for moderator review, not proof.
AutoClicker and movement checks are disabled by default: ordinary Bukkit damage/move events alone are not sufficient to reliably distinguish cheats from legitimate input, latency, effects, knockback, and server conditions. This plugin is an early staff-alert system, **not a complete competitive anti-cheat and not a substitute for a dedicated, thoroughly tested anti-cheat**. Do not use alerts alone as grounds for punishment.

## Build
Run `mvn -B clean package`. The jar is produced at `target/XakaAntiCheat-1.0.0.jar`.
