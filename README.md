# XakaAntiCheat

Standalone detection and staff moderation plugin for Paper servers.

## Current build
- Target: Paper 1.21.11, Java 21.
- No GrimAC dependency is required.
- `/acList`: opens the staff alert GUI; click a player head to inspect the case.
- Start Spectator follow; stop it from `/acList` or `/ac stop`.
- `/checkspawn`, `/check <player>`, and `/uncheck <player>` provide a moderator-led check flow.
- Active cases are stored in `plugins/XakaAntiCheat/cases.yml` and survive restarts.
- Staff alerts are sent to players with `xakaac.mod`.
- `/ac reload`, `/ac alerts` (admin only).
- Moderators decide all bans. The plugin does not automatically ban or kick players.

## Built-in checks
- Combat signals: KillAura/back-hit angle, TriggerBot timing, rapid hits, multi-target switching, AimAssist-like snap patterns.
- Hitbox/reach: distance to the nearest point of the victim's bounding box, with a conservative ping allowance.
- Movement: Speed and Fly heuristics.
- AutoClicker: repeated swing-interval consistency.
- Knockback: delayed response sampling.

## Server-side mitigation
With `enforcement.cancel-extreme-attacks: true`, the server rejects melee hits only when the hit direction is extremely far outside the attacker's view or the measured distance exceeds the configured hard limit plus ping allowance. This does not disable cheat software on a player's device; it prevents selected implausible actions from being accepted by the server. Keep the thresholds conservative and test with normal players before enabling on a live competitive server.

## Permissions
- `xakaac.mod`: view alerts, inspect cases, spectate, close cases, and run player checks.
- `xakaac.admin`: reload config and toggle alert broadcasts; inherits moderator permission.
- Both default to operators.

## Limitations
Bukkit/Paper events do not expose every client packet or enough information to reliably prove every cheat type. These checks are heuristic signals, not proof. Do not punish from a single alert; review repeated evidence and server context. Some advanced packet-level checks require a dedicated packet analysis layer and extensive testing.

## Build
Run `mvn -B clean package`. The jar is produced at `target/XakaAntiCheat-1.0.0.jar`.
