export interface RawState {
  steer: number;   // degrees, delta vs phone CENTER
  thr: number;     // 0..1
  brk: number;     // 0..1
  btn: Record<string, boolean>;
}

export interface CanonicalState {
  steerNorm: number; // -1..1 after deadzone/sensitivity/range
  throttle: number;  // 0..1
  brake: number;     // 0..1
  btn: Record<string, boolean>;
  rawSteerDeg: number;
  connected: boolean;
}

export const BUTTON_KEYS = ["hb", "il", "ir", "hz", "horn", "lights", "dip", "gearUp", "gearDn", "cruiseUp", "cruiseDn", "cruise", "eng", "map", "wiper"] as const;

export function emptyRaw(): RawState {
  const btn: Record<string, boolean> = {};
  for (const k of BUTTON_KEYS) btn[k] = false;
  return { steer: 0, thr: 0, brk: 0, btn };
}

const clamp01 = (n: number) => (Number.isFinite(n) ? Math.min(1, Math.max(0, n)) : 0);

/** Parse one phone JSON line/datagram. Returns null on garbage (also ignores legacy STEER:a:b). */
export function parsePhoneMessage(text: string): RawState | null {
  text = text.trim();
  if (!text) return null;
  if (text.startsWith("STEER:")) {
    const p = text.split(":");
    const s = parseFloat(p[1] ?? "0");
    return { ...emptyRaw(), steer: Number.isFinite(s) ? s : 0, btn: { ...emptyRaw().btn, hb: p[2] === "1" } };
  }
  try {
    const o = JSON.parse(text);
    const raw = emptyRaw();
    raw.steer = Number(o.steer ?? 0) || 0;
    raw.thr = clamp01(Number(o.thr ?? 0));
    raw.brk = clamp01(Number(o.brk ?? 0));
    const b = o.btn ?? {};
    for (const k of BUTTON_KEYS) raw.btn[k] = !!b[k];
    return raw;
  } catch {
    return null;
  }
}
