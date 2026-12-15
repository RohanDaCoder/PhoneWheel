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
          // vJoy 2.2.2 (BrunnerInnovation) dropped InitVJD: AcquireVJD initializes (returns 1 = success).
          AcquireVJD: { args: [FFIType.u32], returns: FFIType.u32 },
          RelinquishVJD: { args: [FFIType.u32], returns: FFIType.u32 },
          GetVJDStatus: { args: [FFIType.u32], returns: FFIType.i32 },
          SetAxis: { args: [FFIType.i32, FFIType.u32, FFIType.u32], returns: FFIType.u32 },
          SetBtn: { args: [FFIType.u8, FFIType.u32, FFIType.u32], returns: FFIType.u32 },
        }).symbols;
        break;
      } catch (e) { lastErr = e; }
    }
    if (!this.syms) throw new Error(`vJoyInterface.dll not found (install vJoy driver): ${lastErr}`);
    this.dev = cfg.deviceId ?? 1;
    this.axes = cfg.axes; this.invert = cfg.invert ?? {}; this.buttons = cfg.buttons ?? {};
    const status = this.syms.GetVJDStatus?.(this.dev); // enum: OWN=0 FREE=1 BUSY=2 MISS=3 UNKN=4
    if (status === 2) throw new Error(`vJoy device ${this.dev} busy (owned by another app)`);
    if (status === 3 || status === 4) throw new Error(`vJoy device ${this.dev} missing/unknown (status=${status}); enable it in vJoyConf`);
    if (!this.syms.AcquireVJD(this.dev)) throw new Error("AcquireVJD failed (device busy/not enabled)");
  }

  private axisVal(norm: number, invert: boolean): number {
    let v = invert ? 1 - norm : norm;
    v = Math.min(1, Math.max(0, v));
    return Math.max(1, Math.min(AXIS_MAX, Math.round(1 + v * (AXIS_MAX - 1))));
  }

  apply(s: CanonicalState) {
    const { SetAxis, SetBtn } = this.syms;
    // SDK/inc/vjoyinterface.h (BrunnerInnovation vJoy 2.2.2): SetAxis(Value, rID/DeviceID, Axis) — device BEFORE axis.
    SetAxis(this.axisVal((s.steerNorm + 1) / 2, false), this.dev, this.axes.steer);
    SetAxis(this.axisVal(s.throttle, !!this.invert.throttle), this.dev, this.axes.throttle);
    SetAxis(this.axisVal(s.brake, !!this.invert.brake), this.dev, this.axes.brake);
    for (const [key, id] of Object.entries(this.buttons)) SetBtn(s.btn[key] ? 1 : 0, this.dev, id);
  }

  release() {
    try {
      const c: CanonicalState = { steerNorm: 0, throttle: 0, brake: 0, btn: {}, rawSteerDeg: 0, connected: false, rtt: 0 };
      this.apply(c);
      this.syms.RelinquishVJD?.(this.dev);
    } catch { /* already gone */ }
  }
}
