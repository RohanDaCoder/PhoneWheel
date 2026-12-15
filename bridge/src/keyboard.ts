import { dlopen, FFIType } from "bun:ffi";
import type { CanonicalState } from "./protocol";

// Set-scan-code map (HID-independent, layout independent)
const SCAN: Record<string, number> = {
  A: 0x1E, B: 0x30, C: 0x2E, D: 0x20, E: 0x12, F: 0x21, G: 0x22, H: 0x23, I: 0x17, J: 0x18,
  K: 0x25, L: 0x26, M: 0x32, N: 0x31, O: 0x18, P: 0x19, Q: 0x10, R: 0x13, S: 0x1F,
  T: 0x14, U: 0x16, V: 0x2F, W: 0x11, X: 0x2D, Y: 0x15, Z: 0x2C,
  SPACE: 0x39, COMMA: 0x33, DOT: 0x34, SLASH: 0x35, MINUS: 0x0C, EQUAL: 0x0D, TAB: 0x0F,
  BRACKET_L: 0x1A, BRACKET_R: 0x1B, SEMICOLON: 0x27, APOSTROPHE: 0x28,
  UP: 0x48, DOWN: 0x50, LEFT: 0x4B, RIGHT: 0x4D,
  NUM1: 0x02, NUM2: 0x03, NUM3: 0x04, NUM4: 0x05, NUM5: 0x06, NUM6: 0x07, NUM7: 0x08, NUM8: 0x09, NUM9: 0x0A, NUM0: 0x0B,
};
const EXTENDED = new Set(["UP", "DOWN", "LEFT", "RIGHT"]);
const KEYEVENTF_SCANCODE = 0x0008, KEYEVENTF_KEYUP = 0x0002, KEYEVENTF_EXTENDEDKEY = 0x0001;
const PULSE_KEYS = ["gearUp", "gearDn", "cruiseUp", "cruiseDn"]; // rising-edge tap buttons

export class KeyboardOutput {
  name = "keyboard";
  private sendInput: any;
  private keys: any;
  private held = new Map<string, { name: string }>();
  private prevBtn: Record<string, boolean> = {};
  private pulseUntil = new Map<string, number>();
  private buf = new Uint8Array(40); // x64 INPUT
  private view = new DataView(this.buf.buffer);

  constructor(cfg: any) {
    const { symbols } = dlopen("user32.dll", {
      SendInput: { args: [FFIType.u32, FFIType.ptr, FFIType.i32], returns: FFIType.u32 },
    });
    this.sendInput = symbols.SendInput;
    this.keys = cfg;
  }

  private emit(scan: number, extended: boolean, down: boolean) {
    this.buf.fill(0);
    this.view.setUint32(0, 1, true); // INPUT_KEYBOARD
    this.view.setUint16(10, scan, true);
    let flags = KEYEVENTF_SCANCODE | (down ? 0 : KEYEVENTF_KEYUP) | (extended ? KEYEVENTF_EXTENDEDKEY : 0);
    this.view.setUint32(12, flags, true);
    this.sendInput(1, this.buf, 40);
  }
  private setKey(logical: string, down: boolean) {
    const name = this.keys[logical];
    if (!name) return;
    const scan = SCAN[name.toUpperCase()];
    if (scan === undefined) { console.warn(`[keyboard] unknown key '${name}' for ${logical}`); return; }
    const isDown = this.held.has(logical);
    if (down && !isDown) { this.emit(scan, EXTENDED.has(name.toUpperCase()), true); this.held.set(logical, { name }); }
    else if (!down && isDown) { this.emit(scan, EXTENDED.has(name.toUpperCase()), false); this.held.delete(logical); }
  }

  apply(s: CanonicalState) {
    const now = performance.now();
    const pwmMs = this.keys.pwmMs ?? 100;
    const pwmOn = (v: number) => v <= 0.02 ? false : v >= 0.98 ? true : (now % pwmMs) < v * pwmMs;

    this.setKey("steerLeft", s.steerNorm < -0.06);
    this.setKey("steerRight", s.steerNorm > 0.06);
    this.setKey("throttle", pwmOn(s.throttle));
    this.setKey("brake", pwmOn(s.brake));
    this.setKey("handbrake", !!s.btn.hb);

    this.setKey("il", !!s.btn.il || !!s.btn.hz);   // hazard holds both indicator keys
    this.setKey("ir", !!s.btn.ir || !!s.btn.hz);
    for (const k of ["horn", "lights", "dip", "cruise", "eng", "map", "wiper"]) this.setKey(k, !!s.btn[k]);
    for (const k of PULSE_KEYS) {
      const cur = !!s.btn[k], prev = !!this.prevBtn[k];
      if (cur && !prev) this.pulseUntil.set(k, now + 70);
      this.setKey(k, now < (this.pulseUntil.get(k) ?? 0));
      this.prevBtn[k] = cur;
    }
  }

  release() {
    for (const logical of [...this.held.keys()]) this.setKey(logical, false);
  }
}

export class DryOutput {
  name = "dry-run";
  private last = 0;
  apply(s: CanonicalState) {
    const now = performance.now();
    if (now - this.last < 200) return;
    this.last = now;
    const on = Object.entries(s.btn).filter(([, v]) => v).map(([k]) => k).join(",") || "-";
    console.log(`[dry] steer=${s.steerNorm.toFixed(2)} thr=${s.throttle.toFixed(2)} brk=${s.brake.toFixed(2)} btn=${on} conn=${s.connected}`);
  }
  release() { console.log("[dry] released"); }
}
