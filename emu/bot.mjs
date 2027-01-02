// The real bot with an invented Telegram, for the app in the emulator.
import https from "node:https"; import http from "node:http"; import fs from "node:fs";
const { Room } = await import(process.argv[2]);
const data = new Map(), sent = []; let alarm = null, n = 0; const OWNER = 7;
const storage = { get: async (k) => structuredClone(data.get(k)), put: async (k, v) => void data.set(k, structuredClone(v)), delete: async (k) => data.delete(k), setAlarm: async (t) => { alarm = t; }, deleteAlarm: async () => { alarm = null; } };
const FETCH = async (url, o) => { if (url.startsWith("https://api.telegram.org/")) { const m = url.split("/").pop(); if (m === "sendMessage") sent.push(JSON.parse(o.body)); else sent.push({ method: m }); return Response.json({ ok: true, result: { username: "deneme_bot" } }); } return { status: 200, headers: new Headers() }; };
const room = new Room({ storage }, { BOT_TOKEN: "1:x", FETCH });
setInterval(async () => { if (alarm !== null && alarm <= Date.now()) { alarm = null; await room.alarm(); } }, 500);
const up = async (u) => room.fetch(new Request("https://10.0.2.2:8443/telegram", { method: "POST", body: JSON.stringify({ update_id: ++n, ...u }), headers: { "X-Telegram-Bot-Api-Secret-Token": await room.hookSecret() } }));
const serve = async (q, r) => { const b = []; for await (const c of q) b.push(c); const a = await room.fetch(new Request("https://10.0.2.2:8443" + q.url, { method: q.method, headers: q.headers, ...(q.method === "POST" ? { body: Buffer.concat(b) } : {}) })); r.writeHead(a.status, { "Content-Type": "application/json" }); r.end(Buffer.from(await a.arrayBuffer())); };
https.createServer({ key: fs.readFileSync("ca/key.pem"), cert: fs.readFileSync("ca/cert.pem") }, serve).listen(8443);
http.createServer(async (q, r) => { const b = []; for await (const c of q) b.push(c); const j = b.length ? JSON.parse(Buffer.concat(b)) : {}; const from = { id: j.from ?? OWNER, first_name: j.name ?? "Deneme" };
  if (q.url === "/text") await up({ message: { from, chat: { id: from.id, type: "private" }, text: j.text } });
  if (q.url === "/press") await up({ callback_query: { id: "1", from, message: { chat: { type: "private" } }, data: j.data } });
  r.end(JSON.stringify(sent)); }).listen(8081);
const page = await (await room.fetch(new Request("https://10.0.2.2:8443/"))).text();
await up({ message: { from: { id: OWNER }, chat: { id: OWNER, type: "private" }, text: "/start " + /start=(\w+)/.exec(page)[1] } });
console.log("ready");
