// Cloudflare Worker: POST /think turns a player's sentence into a validated plan.
// Tries Workers AI first (free daily allowance), then Gemini / Groq if you add their keys as secrets.
import { buildMessages, extractJson, sanitizeContext, validatePlan } from './plan.js';

const COOLDOWN_MS = 60_000;
const cooldown = {}; // provider name -> time it may be used again (per Worker instance)

const json = (obj, status = 200) =>
  new Response(JSON.stringify(obj), { status, headers: { 'content-type': 'application/json' } });

function safeEqual(a, b) {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

const providers = {
  async workersai(env, messages) {
    if (!env.AI) throw new Error('no AI binding');
    const res = await env.AI.run(env.MODEL || '@cf/meta/llama-3.1-8b-instruct-fp8', {
      messages,
      max_tokens: 250,
      temperature: 0.2,
    });
    return typeof res === 'string' ? res : res?.response;
  },

  async gemini(env, messages) {
    if (!env.GEMINI_API_KEY) throw new Error('no key');
    const model = env.GEMINI_MODEL || 'gemini-2.0-flash';
    const res = await fetch(
      `https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent?key=${env.GEMINI_API_KEY}`,
      {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          systemInstruction: { parts: [{ text: messages[0].content }] },
          contents: [{ role: 'user', parts: [{ text: messages[1].content }] }],
          generationConfig: { responseMimeType: 'application/json', maxOutputTokens: 250, temperature: 0.2 },
        }),
      },
    );
    if (!res.ok) throw Object.assign(new Error(`gemini ${res.status}`), { status: res.status });
    const data = await res.json();
    return data.candidates?.[0]?.content?.parts?.[0]?.text;
  },

  async groq(env, messages) {
    if (!env.GROQ_API_KEY) throw new Error('no key');
    const res = await fetch('https://api.groq.com/openai/v1/chat/completions', {
      method: 'POST',
      headers: { 'content-type': 'application/json', authorization: `Bearer ${env.GROQ_API_KEY}` },
      body: JSON.stringify({
        model: env.GROQ_MODEL || 'llama-3.1-8b-instant',
        messages,
        max_tokens: 250,
        temperature: 0.2,
        response_format: { type: 'json_object' },
      }),
    });
    if (!res.ok) throw Object.assign(new Error(`groq ${res.status}`), { status: res.status });
    const data = await res.json();
    return data.choices?.[0]?.message?.content;
  },
};

export async function think(env, messages) {
  for (const name of Object.keys(providers)) {
    if ((cooldown[name] || 0) > Date.now()) continue;
    try {
      const plan = validatePlan(extractJson(await providers[name](env, messages)));
      if (plan.reply || plan.actions.length) return plan;
    } catch {
      cooldown[name] = Date.now() + COOLDOWN_MS; // out of allowance, rate limited, or not configured: skip for a minute
    }
  }
  return null;
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === 'GET' && url.pathname === '/') return new Response('botbrain brain: ok');
    if (request.method !== 'POST' || url.pathname !== '/think') return new Response('not found', { status: 404 });

    const auth = request.headers.get('authorization') || '';
    if (!env.BRAIN_TOKEN || !safeEqual(auth, `Bearer ${env.BRAIN_TOKEN}`)) {
      return new Response('unauthorized', { status: 401 });
    }

    let body;
    try {
      body = await request.json();
    } catch {
      return new Response('bad json', { status: 400 });
    }
    const ctx = sanitizeContext(body);
    if (!ctx) return new Response('bad context', { status: 400 });

    const plan = await think(env, buildMessages(ctx));
    if (!plan) return json({ error: 'no AI available right now' }, 503);
    return json(plan);
  },
};
