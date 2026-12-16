#!/usr/bin/env bun
/**
 * ETS2 Gyro Wheel bridge (Bun native APIs)
 *  phone --TCP 127.0.0.1:42424 (adb reverse)--> Bun.listen
 *        --UDP 0.0.0.0:42424 (Wi-Fi)----------> Bun.udpSocket
 *  outputs: bun:ffi -> vJoyInterface.dll (analog) | user32 SendInput (keyboard)
 *  dashboard: Bun.serve HTTP + WebSocket live state on httpPort.
 * Run: bun run src/index.ts [--mode auto|vjoy|keyboard|dry] [--port N] [--http-port N]
 */
import { VJoyOutput } from "./vjoy";
import { KeyboardOutput, DryOutput } from "./keyboard";
import { parsePhoneMessage, emptyRaw, type RawState, type CanonicalState } from "./protocol";
import configJson from "../config.json";

type Output = { name: string; apply(s: CanonicalState): void; release(): void };

const args = process.argv.slice(2);
const arg = (k: string) => { const i = args.indexOf(k); return i >= 0 ? args[i + 1] : undefined; };
const cfg: any = structuredClone(configJson);
const PORT = Number(arg("--port") ?? cfg.port ?? 42424);
const HTTP_PORT = Number(arg("--http-port") ?? cfg.httpPort ?? 8787);
const MODE = arg("--mode") ?? cfg.mode ?? "auto";

// ---------------- state ----------------
let raw: RawState = emptyRaw();
let lastSeen = 0;
let centerOffset = 0;
let smoothedNorm = 0;
const clients = new Set<any>();

let pktCount = 0;
let lastTs = -1;
function ingest(text: string) {
  const s = parsePhoneMessage(text);
  if (!s) return;
  if (s.flush) {
    // stream disabled on phone: drop queue, zero output now, ignore anything older than flush ts
    if (s.ts !== undefined) lastTs = s.ts;
    raw = emptyRaw(); lastSeen = 0;
    try { output.apply(canonical()); } catch (e: any) { eventLog(`[output] ${e.message}`); }
    return;
  }
  if (s.ts !== undefined) {
    if (s.ts < lastTs) return; // stale/queued packet from before flush — drop
    lastTs = s.ts;
  }
  raw = s; lastSeen = performance.now(); pktCount++;
  // apply immediately on ingest (not next 10ms loop tick) to cut pipeline latency
  try { output.apply(canonical()); } catch (e: any) { eventLog(`[output] ${e.message}`); }
}

function canonical(): CanonicalState {
  const connected = performance.now() - lastSeen < 2000;
  const st = cfg.steer;
  let deg = connected ? raw.steer - centerOffset : 0;
  if (raw.modeTouch) deg = connected ? raw.steer : 0; // touch: no deadzone, no center offset (gyro disabled on phone)
  else deg = Math.abs(deg) < st.deadzoneDeg ? 0 : deg - Math.sign(deg) * st.deadzoneDeg;
  const target = Math.max(-1, Math.min(1, (deg * st.sensitivity) / st.maxDeg));
  smoothedNorm += (st.smoothing ?? 0.4) * (target - smoothedNorm);
  if (!connected) smoothedNorm *= 0.8;
  const btn: Record<string, boolean> = {};
  for (const k of Object.keys(raw.btn)) btn[k] = connected ? !!raw.btn[k] : false;
  return {
    steerNorm: Math.abs(smoothedNorm) < 0.001 ? 0 : smoothedNorm,
    throttle: connected ? raw.thr : 0,
    brake: connected ? raw.brk : 0,
    btn,
    rawSteerDeg: raw.steer,
    connected,
    rtt: connected ? (raw.rtt ?? 0) : 0,
  };
}

// ---------------- output backend ----------------
function makeOutput(): Output {
  if (MODE === "dry") return new DryOutput();
  if (MODE === "keyboard") return new KeyboardOutput(cfg.keyboard);
  if (MODE === "postmsg") return new KeyboardOutput(cfg.keyboard, "postmsg", cfg.windowTitle ?? "Euro Truck Simulator 2");
  if (MODE === "vjoy") return new VJoyOutput(cfg.vjoy);
  try {
    return new VJoyOutput(cfg.vjoy);
  } catch (e: any) {
    console.warn(`[bridge] vJoy unavailable (${e.message}) -> postmsg fallback`);
    try {
      return new KeyboardOutput(cfg.keyboard, "postmsg", cfg.windowTitle ?? "Euro Truck Simulator 2");
    } catch (e2: any) {
      console.warn(`[bridge] postmsg unavailable (${e2.message}) -> keyboard fallback`);
      return new KeyboardOutput(cfg.keyboard);
    }
  }
}
const output: Output = makeOutput();
console.log(`[bridge] output=${output.name} gamePort=${PORT} dashboard=http://localhost:${HTTP_PORT}`);

// ---------------- phone listeners ----------------
const tcpClients = new Set<any>();
let lastUdpReply = 0;
const tcpServer = Bun.listen({
  hostname: "127.0.0.1",
  port: PORT,
  socket: {
    open(sock: any) { eventLog(`[tcp] phone connected ${sock.remoteAddress}:${sock.remotePort}`); sock.data = Buffer.alloc(0); tcpClients.add(sock); try { sock.write(`HELLO ${output.name.toUpperCase()}\n`); } catch {} },
    data(sock: any, data: Uint8Array) {
      lastTransport = "tcp/adb";
      sock.data = Buffer.concat([sock.data, Buffer.from(data)]);
      let idx: number;
      while ((idx = sock.data.indexOf(0x0a)) >= 0) {
        const line = sock.data.subarray(0, idx).toString();
        sock.data = sock.data.subarray(idx + 1);
        ingest(line);
        if (pktCount % 3 === 0 && raw.ts !== undefined) { try { sock.write(`PONG ${raw.ts}\n`); } catch {} }
      }
    },
    close(sock: any) { tcpClients.delete(sock); eventLog("[tcp] phone disconnected"); },
    error(_s: any, e: Error) { console.log("[tcp] error", e.message); },
  },
});
console.log(`[tcp] listening 127.0.0.1:${tcpServer.port} (adb reverse tcp:${PORT} tcp:${PORT})`);

const udpServer: any = await Bun.udpSocket({
  port: PORT,
  socket: {
    data(_sock: any, buf: Uint8Array, port: number, addr: string) {
      lastTransport = "udp/wifi";
      if (addr !== "127.0.0.1" && addr !== lastPhoneIp) { lastPhoneIp = addr; eventLog(`[udp] phone detected at ${addr}`); }
      ingest(new TextDecoder().decode(buf));
      const now = performance.now();
      if (now - lastUdpReply > 900) { lastUdpReply = now; try { _sock.send(`HELLO ${output.name.toUpperCase()}\n`, port, addr); } catch (e: any) { console.log("[udp] HELLO reply failed:", e.message); } }
      if (pktCount % 3 === 0 && raw.ts !== undefined) { try { _sock.send(`PONG ${raw.ts}\n`, port, addr); } catch (e: any) { console.log("[udp] PONG reply failed:", e.message); } }
    },
    error(_s: any, e: Error) { console.log("[udp] error", e.message); },
  },
});
console.log(`[udp] listening 0.0.0.0:${udpServer.port} (set PC LAN IP in phone app)`);

// ---------------- LAN auto-discovery beacon ----------------
const BEACON_PORT = 42425;
let lastPhoneIp = "-";
const beacon: any = await Bun.udpSocket({
  port: BEACON_PORT,
  socket: {
    data(_sock: any, buf: Uint8Array, port: number, addr: string) {
      if (buf.toString().startsWith("DISCOVER")) {
        try { _sock.send(`GYROWHEEL_BRIDGE ${PORT} ${output.name.toUpperCase()}`, port, addr); } catch {}
      }
    },
    error(_s: any, e: Error) { console.log("[beacon] error", e.message); },
  },
});
try { beacon.setBroadcast(true); } catch {}
setInterval(() => { try { beacon.send(`GYROWHEEL_BRIDGE ${PORT} ${output.name.toUpperCase()}`, BEACON_PORT, "255.255.255.255"); } catch {} }, 1000);
console.log(`[beacon] broadcasting GYROWHEEL_BRIDGE on udp/${BEACON_PORT} (phone auto-detects this PC)`);

// ---------------- dashboard (Bun.serve + WebSocket) ----------------
const DASHBOARD = `<!doctype html><meta charset=utf8><title>ETS2 Gyro Wheel</title>
<style>body{font-family:Segoe UI,system-ui;background:#14161a;color:#ddd;margin:24px}
h1{color:#7cfc9a;font-weight:600} .bar{height:26px;background:#2a2e35;border-radius:6px;position:relative;margin:6px 0 14px}
.fill{position:absolute;top:0;bottom:0;background:#43a047;border-radius:6px} .fill.red{background:#e53935}
.marker{position:absolute;top:-4px;bottom:-4px;width:4px;background:#7cfc9a;border-radius:2px}
.dot{position:absolute;top:2px;width:22px;height:22px;border-radius:50%;background:#7cfc9a}
.grid{display:flex;gap:8px;flex-wrap:wrap;margin:10px 0} .chip{padding:6px 12px;border-radius:14px;background:#3a3f47}
.chip.on{background:#2e7d32;color:#fff} label{display:block;margin-top:12px;color:#aaa}
input[type=range]{width:340px} button{background:#2e7d32;color:#fff;border:0;padding:10px 22px;border-radius:6px;font-size:15px;cursor:pointer}
small{color:#888}</style>
<h1>ETS2 Gyro Wheel <small id=mode></small></h1>
<div id=conn>…</div>
<label>STEERING <span id=deg></span></label><div class=bar><div class=marker style="left:50%"></div><div class=dot id=steerDot></div></div>
<label>THROTTLE <span id=thrV></span></label><div class=bar><div class=fill id=thr></div></div>
<label>BRAKE <span id=brkV></span></label><div class=bar><div class=fill red id=brk></div></div>
<div class=grid id=chips></div>
<label>Sensitivity <span id=sensV></span></label><input type=range id=sens min=0.3 max=3 step=0.1>
<label>Deadzone (deg) <span id=dzV></span></label><input type=range id=dz min=0 max=12 step=0.5>
<label>Max steer (deg) <span id=maxV></span></label><input type=range id=maxd min=15 max=90 step=5>
<br><br><button id=center>CENTER STEERING</button>
<script>
const chips={}; ["hb","il","ir","hz","horn","lights","dip","gearUp","gearDn","cruiseUp","cruiseDn","cruise","eng","map","wiper"].forEach(k=>{const d=document.createElement("span");d.className="chip";d.textContent=k;chips[k]=d;document.getElementById("chips").appendChild(d)});
const ws=new WebSocket("ws://"+location.host+"/ws");
ws.onmessage=e=>{const s=JSON.parse(e.data);
 document.getElementById("conn").textContent=s.connected?("● phone connected ("+s.transport+")"):"○ waiting for phone…";
 document.getElementById("mode").textContent="["+s.output+"]";
 document.getElementById("deg").textContent=s.rawSteerDeg.toFixed(1)+"° norm "+s.steerNorm.toFixed(2);
 document.getElementById("steerDot").style.left="calc("+(50+s.steerNorm*48)+"% - 11px)";
 document.getElementById("thr").style.width=(s.throttle*100)+"%"; document.getElementById("thrV").textContent=Math.round(s.throttle*100)+"%";
 document.getElementById("brk").style.width=(s.brake*100)+"%"; document.getElementById("brkV").textContent=Math.round(s.brake*100)+"%";
 for(const k in chips) chips[k].classList.toggle("on",!!s.btn[k]);
 const c=s.config.steer;
 if(document.activeElement!==sens){sens.value=c.sensitivity} sensV.textContent=c.sensitivity;
 if(document.activeElement!==dz){dz.value=c.deadzoneDeg} dzV.textContent=c.deadzoneDeg;
 if(document.activeElement!==maxd){maxd.value=c.maxDeg} maxV.textContent=c.maxDeg;
};
const sens=document.getElementById("sens"),dz=document.getElementById("dz"),maxd=document.getElementById("maxd");
async function push(){await fetch("/api/config",{method:"POST",headers:{"content-type":"application/json"},body:JSON.stringify({steer:{sensitivity:+sens.value,deadzoneDeg:+dz.value,maxDeg:+maxd.value}})})}
[sens,dz,maxd].forEach(el=>el.addEventListener("change",push));
document.getElementById("center").onclick=()=>fetch("/api/center",{method:"POST"});
</script>`;

let lastTransport = "-";
const server = Bun.serve({
  port: HTTP_PORT,
  async fetch(req) {
    const url = new URL(req.url);
    if (url.pathname === "/ws") {
      if (server.upgrade(req)) return;
      return new Response("websocket only", { status: 426 });
    }
    if (url.pathname === "/api/state") return Response.json(snapshot());
    if (url.pathname === "/api/config" && req.method === "POST") {
      const body: any = await req.json().catch(() => ({}));
      if (body.steer) Object.assign(cfg.steer, body.steer);
      return Response.json({ ok: true, steer: cfg.steer });
    }
    if (url.pathname === "/api/center" && req.method === "POST") {
      centerOffset = raw.steer;
      return Response.json({ ok: true, centerOffset });
    }
    if (url.pathname === "/" || url.pathname === "/index.html") {
      return new Response(DASHBOARD, { headers: { "content-type": "text/html; charset=utf-8" } });
    }
    return new Response("not found", { status: 404 });
  },
  websocket: {
    open(ws: any) { clients.add(ws); ws.send(JSON.stringify(snapshot())); },
    close(ws: any) { clients.delete(ws); },
    message() {},
  },
});
console.log(`[http] dashboard http://localhost:${server.port}  (ws /ws)`);

function snapshot() {
  const c = canonical();
  return { ...c, output: output.name, transport: lastTransport, phoneIp: lastPhoneIp, config: { steer: cfg.steer } };
}

// ---------------- live single-line status (TTY console only) ----------------
const IS_TTY = !!process.stdout.isTTY;
function bar(v: number, w: number): string {
  const n = Math.round(Math.max(0, Math.min(1, v)) * w);
  return "█".repeat(n) + "░".repeat(w - n);
}
function steerBar(norm: number, w: number): string {
  const chars = Array(w).fill("─");
  chars[Math.floor(w / 2)] = "┼";
  const pos = Math.round(((Math.max(-1, Math.min(1, norm)) + 1) / 2) * (w - 1));
  chars[pos] = "●";
  return chars.join("");
}
function statusLine(): string {
  const s = canonical();
  const cols = process.stdout.columns || 110;
  const sw = cols >= 115 ? 21 : 15;
  const pw = cols >= 115 ? 10 : 8;
  const btns = Object.entries(s.btn).filter(([, v]) => v).map(([k]) => k).join(" ") || "-";
  const deg = `${s.rawSteerDeg >= 0 ? "+" : ""}${s.rawSteerDeg.toFixed(1)}°`;
  return `\x1b[36m[BRIDGE]\x1b[0m ${s.connected ? "\x1b[32mLINK●\x1b[0m" : "\x1b[31mLINK○\x1b[0m"} ${output.name.toUpperCase()} STEER ${steerBar(s.steerNorm, sw)} ${deg}  THR \x1b[32m${bar(s.throttle, pw)}\x1b[0m ${String(Math.round(s.throttle * 100)).padStart(3)}%  BRK \x1b[31m${bar(s.brake, pw)}\x1b[0m ${String(Math.round(s.brake * 100)).padStart(3)}%  [${btns}] RTT ${s.rtt}ms pkt=${pktCount}`;
}
function eventLog(msg: string) {
  if (IS_TTY) process.stdout.write(`\r\x1b[K${msg}\n\r\x1b[K${statusLine()}`);
  else console.log(msg);
}

// center on Enter in terminal too
if (process.stdin.isTTY) {
  process.stdin.on("data", (d: any) => {
    if (String(d).includes("\n")) { centerOffset = raw.steer; eventLog(`[bridge] centered offset=${centerOffset.toFixed(1)}`); }
  });
}

// ---------------- apply loop (10ms) ----------------
let hbFrame = 0;
setInterval(() => {
  if (++hbFrame % 50 === 0) for (const c of [...tcpClients]) { try { c.write(`HB ${output.name.toUpperCase()}\n`); } catch { tcpClients.delete(c); } }
  if (IS_TTY && hbFrame % 10 === 0) process.stdout.write(`\r\x1b[K${statusLine()}`);
  const s = canonical();
  try { output.apply(s); } catch (e: any) { eventLog(`[output] ${e.message}`); }
  if (clients.size && Math.random() < 0.5) {
    const msg = JSON.stringify(snapshot());
    for (const ws of clients) { try { ws.send(msg); } catch { clients.delete(ws); } }
  }
}, 10);

for (const sig of ["SIGINT", "SIGTERM"] as const) {
  process.on(sig, () => {
    if (IS_TTY) process.stdout.write("\r\x1b[K");
    console.log("[bridge] shutting down, releasing controls");
    try { output.release(); } catch {}
    try { tcpServer.stop(); } catch {}
    try { udpServer.close(); } catch {}
    try { server.stop(); } catch {}
    process.exit(0);
  });
}
console.log("[bridge] hold phone like a wheel, tap CENTER on phone. Ctrl+C to quit.");
