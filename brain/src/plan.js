// Pure logic (no Cloudflare APIs): builds the prompt, and validates what the AI answers.
// The AI can only ever produce actions from the list below; anything else is dropped here and again in the mod.

const NAME = /^[a-z0-9_-]{1,24}$/;

// Items the bot knows how to get. RAW items are mined; the rest are crafted or smelted.
const RAW_ITEMS = ['oak_log', 'cobblestone', 'coal', 'raw_iron', 'diamond', 'sand', 'dirt', 'gravel'];
const ITEMS = [
  ...RAW_ITEMS, 'oak_planks', 'stick', 'crafting_table', 'torch', 'wooden_pickaxe', 'wooden_sword',
  'stone_pickaxe', 'iron_pickaxe', 'stone_sword', 'iron_sword', 'furnace', 'iron_ingot',
  'beef', 'porkchop', 'mutton', 'chicken', 'cooked_beef', 'cooked_porkchop', 'cooked_mutton', 'cooked_chicken',
];
const SYNONYMS = {
  iron: 'raw_iron', iron_ore: 'raw_iron', wood: 'oak_log', log: 'oak_log', logs: 'oak_log', stone: 'cobblestone',
  cobble: 'cobblestone', diamonds: 'diamond', planks: 'oak_planks', plank: 'oak_planks', sticks: 'stick',
  torches: 'torch', pickaxe: 'wooden_pickaxe', table: 'crafting_table', ingot: 'iron_ingot', ingots: 'iron_ingot',
  iron_ingots: 'iron_ingot', steak: 'cooked_beef', steaks: 'cooked_beef', food: 'cooked_beef', meat: 'cooked_beef',
  cooked_pork: 'cooked_porkchop', pork: 'porkchop', cow: 'beef',
};

const cleanItem = (v) => {
  if (typeof v !== 'string') return null;
  const s = v.toLowerCase().trim().replace(/\s+/g, '_');
  const item = SYNONYMS[s] || s;
  return ITEMS.includes(item) ? item : null;
};

const clampInt = (v, lo, hi, dflt) => {
  const n = Math.round(Number(v));
  return Number.isFinite(n) ? Math.min(hi, Math.max(lo, n)) : dflt;
};

const cleanName = (n) => {
  if (typeof n !== 'string') return null;
  const s = n.toLowerCase().trim().replace(/\s+/g, '_');
  return NAME.test(s) ? s : null;
};

export function validateAction(a) {
  if (!a || typeof a !== 'object' || typeof a.do !== 'string') return null;
  switch (a.do) {
    case 'come':
    case 'follow':
    case 'stop':
    case 'look_at_me':
    case 'jump':
    case 'find_village':
      return { do: a.do };
    case 'sneak':
      return { do: 'sneak', on: a.on !== false };
    case 'goto': {
      const [x, y, z] = [a.x, a.y, a.z].map(Number);
      if (![x, y, z].every(Number.isFinite)) return null;
      return {
        do: 'goto',
        x: clampInt(x, -30000000, 30000000, 0),
        y: clampInt(y, -64, 320, 64),
        z: clampInt(z, -30000000, 30000000, 0),
      };
    }
    case 'go_place': {
      const name = cleanName(a.name);
      return name ? { do: 'go_place', name } : null;
    }
    case 'set_place': {
      const name = cleanName(a.name);
      return name ? { do: 'set_place', name, where: a.where === 'owner' ? 'owner' : 'here' } : null;
    }
    case 'mine': {
      const item = cleanItem(a.item);
      return item && RAW_ITEMS.includes(item) ? { do: 'mine', item, count: clampInt(a.count, 1, 64, 5) } : null;
    }
    case 'get_item': {
      const item = cleanItem(a.item);
      return item ? { do: 'get_item', item, count: clampInt(a.count, 1, 64, 1) } : null;
    }
    case 'give': {
      const item = cleanItem(a.item);
      return item ? { do: 'give', item, count: clampInt(a.count, 1, 64, 1) } : null;
    }
    case 'guard_area':
      return { do: 'guard_area', center: a.center === 'here' ? 'here' : 'owner', radius: clampInt(a.radius, 4, 32, 12) };
    case 'explore':
      return { do: 'explore', radius: clampInt(a.radius, 20, 150, 60) };
    default:
      return null;
  }
}

export function validatePlan(raw) {
  const out = { reply: '', actions: [] };
  if (!raw || typeof raw !== 'object') return out;
  if (typeof raw.reply === 'string') out.reply = raw.reply.replace(/\s+/g, ' ').trim().slice(0, 200);
  const list = Array.isArray(raw.actions) ? raw.actions : [];
  for (const a of list) {
    if (out.actions.length >= 3) break;
    const v = validateAction(a);
    if (v) out.actions.push(v);
  }
  return out;
}

/** Pull a JSON object out of whatever the model returned (plain, fenced, or with chatter around it). */
export function extractJson(text) {
  if (text && typeof text === 'object') return text;
  if (typeof text !== 'string') return null;
  const cleaned = text.replace(/```(?:json)?/gi, '');
  const start = cleaned.indexOf('{');
  const end = cleaned.lastIndexOf('}');
  if (start < 0 || end <= start) return null;
  try {
    return JSON.parse(cleaned.slice(start, end + 1));
  } catch {
    return null;
  }
}

const pos3 = (v) =>
  Array.isArray(v) && v.length === 3 && v.every((n) => Number.isFinite(Number(n))) ? v.map((n) => Math.round(Number(n))) : null;

/** Whitelist and trim what the Minecraft mod sent, so nothing odd reaches the prompt. */
export function sanitizeContext(raw) {
  if (!raw || typeof raw !== 'object') return null;
  const name = (s, n = 16) => (typeof s === 'string' && /^[A-Za-z0-9_]{1,16}$/.test(s) ? s.slice(0, n) : null);
  const bot = name(raw.bot);
  const speaker = name(raw.speaker);
  if (!bot || !speaker || typeof raw.message !== 'string') return null;
  const ctx = { bot, speaker, message: raw.message.replace(/\s+/g, ' ').trim().slice(0, 200) };
  if (!ctx.message) return null;
  const pos = pos3(raw.pos);
  if (pos) ctx.pos = pos;
  const sp = pos3(raw.speaker_pos);
  if (sp) ctx.speaker_pos = sp;
  if (Number.isFinite(Number(raw.health))) ctx.health = Math.round(Number(raw.health));
  if (Number.isFinite(Number(raw.food))) ctx.food = Math.round(Number(raw.food));
  if (typeof raw.task === 'string') ctx.task = raw.task.slice(0, 80);
  if (Array.isArray(raw.inventory)) {
    ctx.inventory = raw.inventory.filter((s) => typeof s === 'string').slice(0, 8).map((s) => s.slice(0, 30));
  }
  if (raw.places && typeof raw.places === 'object') {
    const places = {};
    for (const [k, v] of Object.entries(raw.places).slice(0, 12)) {
      const n = cleanName(k);
      const p = pos3(v);
      if (n && p) places[n] = p;
    }
    ctx.places = places;
  }
  return ctx;
}

export function buildMessages(ctx) {
  const system = `You are ${ctx.bot}, a friendly Minecraft player helping ${ctx.speaker}. You live in the game world and talk like a normal player: short, casual, at most 12 words.
Reply with ONLY a JSON object: {"reply":"<what you say in chat>","actions":[...]}
Allowed actions (use only these, at most 3, in order):
{"do":"come"} walk to the player | {"do":"follow"} keep following the player | {"do":"stop"} stand still
{"do":"goto","x":0,"y":64,"z":0} walk to coordinates | {"do":"go_place","name":"home"} walk to a remembered place
{"do":"set_place","name":"home","where":"here"|"owner"} remember a place (here = where you stand, owner = where the player stands)
{"do":"guard_area","center":"owner"|"here","radius":12} stand guard and fight hostile mobs around a spot ("this house" = center owner)
{"do":"explore","radius":60} wander and look around | {"do":"find_village"} explore until a village is found
{"do":"mine","item":"raw_iron","count":10} gather blocks for yourself: oak_log, cobblestone, coal, raw_iron, diamond, sand, dirt, gravel (you make any tool you need first)
{"do":"get_item","item":"stone_pickaxe","count":1} get or make an item for yourself, gathering, crafting and smelting as needed: oak_planks, stick, crafting_table, torch, wooden_pickaxe, wooden_sword, stone_pickaxe, iron_pickaxe, stone_sword, iron_sword, furnace, iron_ingot; food: beef/porkchop/mutton/chicken (hunted raw) and cooked_beef/cooked_porkchop/cooked_mutton/cooked_chicken (hunted then smelted)
{"do":"give","item":"cobblestone","count":10} fetch the item if needed, then walk to the player and drop it for them ("bring me", "give me")
{"do":"look_at_me"} | {"do":"jump"} | {"do":"sneak","on":true}
You cannot build or farm yet. You can tunnel to buried ore, and you eat and place torches by yourself.
Rules: if the request is unclear, ask ONE short question and use "actions":[]. If you can't do it, say so in the reply with no actions. For questions like "what are you doing?" answer from the context with no actions. Never invent actions or places. Use only the context for facts about yourself.
Examples:
"go look for a village" -> {"reply":"on it, I'll look around","actions":[{"do":"find_village"}]}
"could you guard this house" -> {"reply":"sure, I'll keep watch here","actions":[{"do":"guard_area","center":"owner","radius":12}]}
"remember this spot as base then follow me" -> {"reply":"base saved","actions":[{"do":"set_place","name":"base","where":"owner"},{"do":"follow"}]}
"get me some iron" -> {"reply":"I'll mine some iron","actions":[{"do":"mine","item":"raw_iron","count":5}]}
"make yourself a stone pickaxe" -> {"reply":"sure, making one","actions":[{"do":"get_item","item":"stone_pickaxe","count":1}]}
"get some food" -> {"reply":"I'll hunt and cook some","actions":[{"do":"get_item","item":"cooked_beef","count":4}]}
"bring me 10 cobblestone" -> {"reply":"coming right up","actions":[{"do":"give","item":"cobblestone","count":10}]}
"build me a castle" -> {"reply":"I can't build yet","actions":[]}`;
  const user = `Context: ${JSON.stringify(ctx)}\nPlayer says: ${ctx.message}`;
  return [
    { role: 'system', content: system },
    { role: 'user', content: user },
  ];
}
