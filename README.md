<p align="center"><img src="docs/thumbnail.png" width="160" alt="BotBrain"></p>

# BotBrain

**Talk to Carpet bots in plain English.** Spawn a bot, then chat with it like another player:
*"Hey Bob, could you guard this house?"*, *"Bob get me some iron"*, *"Bob go look for a village"*.
Bob walks, mines, crafts, smelts, hunts, cooks, fights, brings you things, and looks after himself.

> **Status: early alpha, first test build.** The logic has automated tests, but it has not been run on a live 26.3 server yet.
> Expect rough edges and please report what you see (see FIRST_TEST.md).

## What the bots can do
- **Move:** come, follow, go to coordinates, go to remembered places ("home", "base", "village"). Opens wooden doors, wades through
  shallow water, steps up and down, avoids lava, fire and cacti.
- **Gather and make:** logs, stone, coal, iron, diamonds, sand, dirt, gravel. Crafts planks, sticks, tables, torches, furnaces,
  wooden/stone/iron pickaxes and swords. Smelts iron and cooks meat in a real furnace. Ask for an item and it works out the whole chain
  ("get an iron pickaxe" = wood, table, wooden pickaxe, stone, stone pickaxe, iron, coal, furnace, smelting, crafting).
- **Dig:** tunnels to buried ore through natural stone and dirt only (never your builds), never into water or lava.
- **Hunt and eat:** hunts cows, pigs, sheep and chickens, cooks the meat, eats when hungry, brings you food.
- **Guard:** stands watch over a spot and fights hostile mobs with its best sword (creepers it backs away from).
- **Explore:** wanders and reports ore, finds villages.
- **Deliver:** "bring me 10 cobblestone" fetches it and drops it at your feet.
- **Stay alive:** runs from creepers, flees when badly hurt (to you, to "home", or away), rests, then goes back to work.
  Places torches in the dark.

## How it works
The bots' bodies are [Carpet](https://github.com/gnembon/fabric-carpet) fake players, driven through Carpet's own `/player` command,
so nothing depends on server internals that change between versions. Short commands ("come", "follow me", "stop") are understood
instantly by simple rules. Longer sentences go to an optional AI brain that runs in your own free Cloudflare Worker and turns them into
a short list of allowed actions. Without the AI, the rule commands still work.

## Requirements
- Minecraft **26.3**, Java 25
- Fabric Loader 0.19.5 or newer, Fabric API for 26.3
- **Carpet** for 26.3 (provides the bots' bodies)
- Optional: a free Cloudflare account for the AI brain (the `brain/` folder)

## Quick start
1. Put the BotBrain jar, Fabric API and Carpet in your server's `mods` folder.
2. Start the server and run `/bot diagnose`.
3. Run `/bot Bob spawn`, then say `Hey Bob, come here` in chat.

## Commands
`/bot <name> spawn | leave | come | follow | stop | goto x y z | do <carpet action> | say <text>` ·
`/bot list | reload | help | diagnose`.
Only the player who spawned a bot can command it. Spawning uses Carpet's own permission check.

## Limits
Bots walk (no swimming, boats or ladders), farm and build are not in yet, planks are always oak, tables and furnaces are placed
instantly, and it needs Carpet. See SETUP.md for the full list.

## Credits and license
Built on [Fabric](https://fabricmc.net) and [Carpet](https://github.com/gnembon/fabric-carpet) by gnembon and contributors.
MIT licensed (see LICENSE).
