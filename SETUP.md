# BotBrain 0.1.0 (first test build) - Fabric 26.3

New here? Read **HOW_TO_MAKE_THE_JAR.md** (make the jar) then **FIRST_TEST.md** (a step-by-step first test). This file is the full reference.

Talk to bots like a person: "Hey Bob, could you guard this house", "Bob get me some iron", "Bob make a stone pickaxe".
Bodies are **Carpet's fake players**; an AI in your own free Cloudflare Worker turns your sentences into actions.
Nothing runs on your PC, and online-mode doesn't matter.

## 1. Build the mod (GitHub does it for you)
1. Make a free GitHub repository and upload everything in this folder (keep the folders, including `.github`).
2. Open the **Actions** tab and wait for the run to finish. It also runs the pathfinder checks and the brain tests.
3. Download the **botbrain-mod** artifact: `botbrain-mc26.3-0.1.0.jar`.
   If a job shows a red X, copy the error text and send it to me. The mod has never been compiled against 26.3,
   so a small fix is likely.

## 2. Put the brain online (Cloudflare, free)
1. Cloudflare dashboard > Workers & Pages > Create > Import a repository > pick your repo > set **Root directory** to `brain`.
2. After it deploys, open the Worker > Settings > Variables and Secrets > add a **Secret** named `BRAIN_TOKEN`
   with a long random value (20+ characters). This is the password your server uses.
3. Open the Worker's address in a browser. It should say "botbrain brain: ok".
It uses Workers AI, which has a free daily allowance (10,000 neurons/day at the time of writing, roughly several hundred
requests; check Cloudflare's current limits). Optional backups for when that runs out: add a secret `GEMINI_API_KEY`
and/or `GROQ_API_KEY`.

## 3. Server
Needs (all for Minecraft 26.3, Java 25): Fabric Loader 0.19.5+, Fabric API 0.161.0+26.3 (or newer), Carpet for 26.3.
1. Put `botbrain-mc26.3-0.1.0.jar`, Fabric API and Carpet in `mods` and start the server once.
2. Open `config/botbrain.properties`: set `brain.url` to your Worker address and `brain.token` to the same secret.
3. In game or console: `/bot reload`. It says whether the AI brain is ON.

## 4. Use it
    /bot Bob spawn          (needs permission to use Carpet's /player)
Then just talk, with the bot's name near the start. Only the player who spawned a bot can command it.
    Hey Bob, could you guard this house?        Bob go look for a village
    Bob mine 10 iron                             Bob get 3 torches
    Bob bring me 10 cobblestone                  Bob make yourself an iron sword
    Bob get some food                            Bob hunt 3 cows       Bob bring me 4 steak
    Bob what do you have                         Bob guard this spot   Bob find a village
    Bob craft a stone pickaxe                    Bob smelt 5 iron
    Bob remember this spot as base               Bob go back to base and follow me
    Bob what are you doing?                      Bob come here          Bob stop
Short exact commands are handled instantly without the AI. Longer or polite sentences go to the AI.
If the AI is off or down, the simple commands (including mine/craft/smelt requests) still work.

Commands: /bot list | reload | <name> spawn | leave | come | follow | stop | goto x y z | do <carpet action> | say <text>

## Mining, crafting and smelting
Ask for an item and the bot works out the whole chain itself. "Bob get an iron pickaxe" means: chop logs, make planks, sticks and
a crafting table, make a wooden pickaxe, mine cobblestone, make a stone pickaxe, mine iron, mine coal, make a furnace, smelt the
iron, and craft the pickaxe. It tells you the plan when it starts and tells you why if it has to stop.
- Items it knows: food (beef, porkchop, mutton, chicken and their cooked versions), logs, planks, sticks, crafting table, torches, wooden/stone/iron pickaxe, wooden sword, furnace, iron ingots,
  and the raw blocks cobblestone, coal, iron, diamond, sand, dirt and gravel.
- Mining: it picks the nearest block of that kind with open air beside it, walks there, equips the best tool and digs for real
  (drops are real items it walks over to pick up). Buried ore is reached by tunnelling (see below).
- Crafting: instant recipe once it has the ingredients. 3x3 recipes need a crafting table within reach; it places its own one
  (instantly, next to it) if there isn't one. Planks are always oak.
- Smelting: uses a real furnace (loads iron and coal, waits about 10 seconds per item, takes the ingots).
- Things it makes stay with it until you ask it to bring them to you.

## Tunnelling, deliveries and swords (new in phase 5)
- **Buried ore:** if no ore is exposed nearby, the bot digs to the nearest buried one. It tunnels level or in one-block stairs and
  prefers walking around over digging when the detour is short. It only digs natural stone, dirt and ore (never planks, bricks,
  cobblestone or anything else that could be part of a build), never into or beside water or lava, never under sand or gravel,
  and only blocks its pickaxe can actually harvest. It skips any ore touching lava. It digs for real, with the best tool it has.
- **Bring me:** "Bob bring me 10 cobblestone" gets the items (crafting or mining as needed), walks to you and drops them at your
  feet. "Give me" and "hand me" work too. Items are tossed the way a player would, and you pick them up.
- **Swords:** when a guard fight starts the bot equips the best sword it carries (wooden, stone, iron, diamond or netherite) and
  can craft wooden, stone and iron swords on request.

## Survival (new in phase 6)
- **Eating:** when its hunger drops to 7 shanks or less, the bot eats the best food it carries (cooked meat, bread, baked potato,
  carrots, apples and so on; never raw chicken or rotten flesh). It pauses whatever it was doing, eats, then carries on. If it is
  starving with nothing to eat it says so, and it warns when badly hurt. Food it is fetching for you is never eaten.
- **Food:** "Bob get some food" (or "hunt 3 cows", "get 4 steak", "bring me cooked porkchop") makes it hunt the right animals (cow,
  pig, sheep, chicken) with its sword if it has one, then cook the meat in a furnace, with coal as fuel.
- **Torches:** when it is working in the dark (low light, so mobs can spawn) it puts a torch down about every 7 blocks. Before
  any job that goes underground (coal, iron, diamond) it makes sure it carries torches and crafts 8 if it has fewer than 4.
  Drop food or torches near a bot and it picks them up like any player.

## Staying alive (new in phase 7)
Bots now look after themselves when monsters turn up. Every quarter second each bot checks for monsters nearby:
- **Creepers:** if one gets within 6 blocks the bot backs off immediately, whatever its health (it never fights them).
- **Hurt:** at 4 hearts or fewer with a monster within 14 blocks, or 6 hearts or fewer with three or more monsters close, it runs.
- **Where it runs:** to its owner if they're within 80 blocks and not surrounded by monsters, otherwise to a place called "home"
  (say "Bob remember this as home"), otherwise directly away from the monsters. It sprints and says it's in trouble.
- **Recovering:** once it has been out of sight for about two seconds it stops and rests (eating if it has food) until it is back
  to 7 hearts, or for at most a minute. If a monster finds it again it runs again.
- **Carrying on:** mining, hunting, guarding, deliveries and crafting plans pause while it runs and rests, then pick up where they
  left off. A guard bot that gets badly hurt retreats, recovers and goes back to its post.
Tip: set a "home" near your base for each player so hurt bots have somewhere to run to.

## What the AI can make a bot do
come, follow, stop, go to coordinates, go to a remembered place, remember a place, guard an area, explore, find a village,
mine, get an item (craft/smelt/hunt as needed), give items to you, look at you, jump, sneak. Anything else it politely declines. The Worker and the mod
both discard anything else, and cap each request at 3 actions.

## Limits
- Walking: steps up 1 block, drops up to 3, opens wooden doors, wades through one-block-deep water; no deep swimming, boats,
  ladders. Digs only for mining jobs. Avoids lava, fire, cacti, cobwebs and berry bushes. Routes up to ~120 blocks.
- Hunting needs animals within about 24 blocks that it can walk to; if there are none it says so and stops.
- Torches are floor torches placed instantly next to the bot, like the crafting table and furnace.
- Running is on foot only: it can't swim, climb ladders or build a shelter, and if it is cornered it just keeps trying.
- Tools wear out. If a pickaxe breaks mid-job the bot stops and says it needs a better tool; ask again and it re-plans.
- Guarding uses the best sword it has, otherwise its fist.
- Village finding is honest exploring within walking range.

## What comes next
8. Farming (so it can make bread and crops), building, sleeping at night
