# First test checklist

Goal of the first test: find out what works and what breaks, as quickly as possible. Go in order and stop at the first thing
that fails. Whatever happens, tell me **the step number, what you expected, what happened**, and send the log (see the end).

## Before you start
- A Minecraft **26.3** Fabric server on Java 25 (a fresh test world is best).
- In the server's `mods` folder: **BotBrain jar**, **Fabric API** (26.3), **Carpet** (26.3).
- Make yourself an operator (`op YourName` in the server console).
- Easier first test: `/difficulty peaceful`, `/time set day`, stand near some trees on flat ground, and use survival mode.

## The ladder
**0. It loads.** Start the server. In the console you should see `BotBrain loaded`.
   Then in game: `/bot diagnose`. Expect: BotBrain version, Minecraft 26.3, `Carpet installed: yes`, AI brain OFF (that's fine), no bots.
   - If the server crashes on start or `/bot` doesn't exist: send me `logs/latest.log` (the whole thing).

**1. A bot appears.** `/bot Bob spawn`. Expect a player called Bob where you stand and a chat line saying it asked Carpet to spawn him.
   - Bob not appearing means Carpet's `/player` refused: tell me what the chat/console said.

**2. He hears you.** Say in chat: `Hey Bob, hello`. Expect `<Bob> hey YourName`. Then `Bob look at me` (he turns to face you) and `Bob jump`.
   - No reply at all: the chat hook isn't firing. That's a known risk, send the log.

**3. He walks.** Walk about 15 blocks away on open ground and say `Bob come here`, then `Bob follow me` (walk around), then `Bob stop`.
   Then try `Bob go to` followed by three coordinates near you (use F3 to read your position).
   - Watch for: spinning in place, walking into walls, never starting, or jittering. Tell me which.

**4. He mines and crafts (survival, near trees).** Say `Bob chop some wood`. Expect him to walk to a tree, break logs and collect them.
   Then `Bob get a wooden pickaxe`. Expect a plan line like "on it: get 3 oak log, craft oak planks, ..." and a pickaxe in his inventory.
   Check progress any time with `Bob what do you have` and `Bob what are you doing`.

**5. He guards and survives (turn difficulty back to easy, wait for night or find a monster).**
   Say `Bob guard this spot`, then stay near him at night. Expect him to attack zombies and skeletons that come close and to back off
   from creepers. If he gets badly hurt he should run to you, rest, then go back to his post.
   Also try `Bob find a village` if one is within walking distance.

**6. The AI brain (optional, do this last).** Follow the "Put the brain online" part of SETUP.md, then `/bot reload` (expect "AI brain is ON").
   Try: `Hey Bob, could you guard this house?` and `Bob go look for a village`.

## What to send me
1. The step number and what went wrong, in one sentence.
2. The file `logs/latest.log` from the server folder (or just the lines mentioning `botbrain` and any `ERROR` with the lines under it).
3. The output of `/bot diagnose`.

Do not worry if several things break on the first run: the first real test of 20-odd interacting systems usually finds a handful
of small problems, and each one is usually a one-line fix.
