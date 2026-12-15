import { dlopen, FFIType } from "bun:ffi";
import type { CanonicalState } from "./protocol";

const AXIS_MAX = 32768;
const candidates = [
  (dll: string) => dll,
  () => String.raw`C:\Program Files\vJoy\x64\vJoyInterface.dll`,
  () => String.raw`C:\Program Files\vJoy\vJoyInterface.dll`,
  () => "vJoyInterface.dll",
];

export class VJoyOutput {
  name = "vjoy";
  private syms: any;
  private dev: number;
  private axes: any;
  private invert: any;
  private buttons: Record<string, number>;

  constructor(cfg: any) {
    let lastErr: unknown = null;
    for (const make of candidates) {
      const path = make(cfg.dll ?? "");
      if (!path) continue;
      try {
        this.syms = dlopen(path, {
          InitVJD: { args: [FFIType.u32], returns: FFIType.u32 },
          AcquireVJD: { args: [FFIType.u32], returns: FFIType.u32 },
          RelinquishVJD: { args: [FFIType.u32], returns: FFIType.u32 },
          SetAxis: { args: [FFIType.i32, FFIType.u32, FFIType.u32], returns: FFIType.u32 },
          SetBtn: { args: [FFIType.u8, FFIType.u32, FFIType.u32], returns: FFIType.u32 },
        }).symbols;
        break;
      } catch (e) { lastErr = e; }
    }
    if (!this.syms) throw new Error(`vJoyInterface.dll not found (install vJoy driver): ${lastErr}`);
    this.dev = cfg.deviceId ?? 1;
    this.axes = cfg.axes; this.invert = cfg.invert ?? {}; this.buttons = cfg.buttons ?? {};
    if (!this.syms.InitVJD(this.dev)) throw new Error("InitVJD failed (vJoy driver not running / device not enabled in vJoyConf)");
    if (!this.syms.AcquireVJD(this.dev)) throw new Error("AcquireVJD failed (device busy/not enabled)");
  }

  private axisVal(norm: number, invert: boolean): number {
    let v = invert ? 1 - norm : norm;
    v = Math.min(1, Math.max(0, v));
    return Math.max(1, Math.min(AXIS_MAX, Math.round(1 + v * (AXIS_MAX - 1))));
  }

  apply(s: CanonicalState) {
    const { SetAxis, SetBtn } = this.syms;
    SetAxis(this.axisVal((s.steerNorm + 1) / 2, false), this.axes.steer, this.dev);
    SetAxis(this.axisVal(s.throttle, !!this.invert.throttle), this.axes.throttle, this.dev);
    SetAxis(this.axisVal(s.brake, !!this.invert.brake), this.axes.brake, this.dev);
    for (const [key, id] of Object.entries(this.buttons)) SetBtn(s.btn[key] ? 1 : 0, this.dev, id);
  }

  release() {
    try {
      const c: CanonicalState = { steerNorm: 0, throttle: 0, brake: 0, btn: {}, rawSteerDeg: 0, connected: false };
      this.apply(c);
      this.syms.RelinquishVJD?.(this.dev);
    } catch { /* already gone */ }
  }
}
