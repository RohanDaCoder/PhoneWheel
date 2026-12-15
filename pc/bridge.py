#!/usr/bin/env python3
"""
ETS2 Gyro Wheel - PC bridge
Phone (rotation vector) --UDP:42424--> this script --> ETS2

Modes:
  vjoy      Analog steering via vJoy device 1, X axis. Needs vJoy driver + pyvjoy
            (pip install pyvjoy). In ETS2: Options > Controls > set steering axis = vJoy X.
  keyboard  Holds A/D (ETS2 default keyboard steer) proportional to tilt, Space = handbrake.
            Works immediately, no driver. In ETS2: keep keyboard controls enabled.

Run:  python bridge.py            (GUI)
      python bridge.py --cli --mode keyboard
      python bridge.py --cli --mode vjoy --sens 1.5 --deadzone 4
"""
import argparse, ctypes, socket, sys, threading, time

PORT = 42424
MAX_ANGLE = 45.0          # phone degrees at full lock (before sensitivity)
VJOY_MAX = 32768

# ---------- keyboard backend (SendInput, scan codes) ----------
VK = {'A': 0x1E, 'D': 0x20, 'SPACE': 0x39}
user32 = ctypes.windll.user32
class KEYBDINPUT(ctypes.Structure):
    _fields_ = [("wVk", ctypes.c_ushort), ("wScan", ctypes.c_ushort),
                ("dwFlags", ctypes.c_ulong), ("time", ctypes.c_ulong),
                ("dwExtraInfo", ctypes.POINTER(ctypes.c_ulong))]
class INPUT(ctypes.Structure):
    class _I(ctypes.Union):
        _fields_ = [("ki", KEYBDINPUT)]
    _anonymous_ = ["i"]
    _fields_ = [("type", ctypes.c_uint), ("i", _I)]

def key_event(name, down):
    extra = ctypes.c_ulong(0)
    ki = KEYBDINPUT(0, VK[name], 0 if down else 0x0002, 0, ctypes.pointer(extra))
    inp = INPUT(type=1); inp.i.ki = ki
    user32.SendInput(1, ctypes.pointer(inp), ctypes.sizeof(inp))

class KeyboardOut:
    def __init__(self): self.held = set()
    def _set(self, name, down):
        if down and name not in self.held:
            key_event(name, True); self.held.add(name)
        elif not down and name in self.held:
            key_event(name, False); self.held.discard(name)
    def steer(self, angle_deg, deadzone):
        left = angle_deg < -deadzone     # rotate phone CCW / tilt left = steer left
        right = angle_deg > deadzone
        # sign check: yawZ positive = clockwise viewed from driver = turn right
        self._set('A', left); self._set('D', right)
    def handbrake(self, on): self._set('SPACE', bool(on))
    def release_all(self):
        for n in list(self.held): self._set(n, False)

class VJoyOut:
    def __init__(self):
        import pyvjoy
        self.dev = pyvjoy.VJoyDevice(1)
        self.pyvjoy = pyvjoy
    def steer(self, angle_deg, deadzone, sens):
        a = angle_deg
        if abs(a) < deadzone: a = 0.0
        else: a = a - deadzone if a > 0 else a + deadzone
        frac = max(-1.0, min(1.0, (a * sens) / MAX_ANGLE))
        val = int(VJOY_MAX / 2 + frac * VJOY_MAX / 2)
        self.dev.set_axis(self.pyvjoy.HID_USAGE_X, val)
    def handbrake(self, on):
        self.dev.set_button(1, bool(on))
    def release_all(self):
        self.dev.set_axis(self.pyvjoy.HID_USAGE_X, VJOY_MAX // 2)
        self.dev.set_button(1, False)

# ---------- core ----------
class Bridge:
    def __init__(self, mode, sens=1.0, deadzone=3.0):
        self.mode = mode; self.sens = sens; self.deadzone = deadzone
        self.angle = 0.0; self.buttons = 0; self.last_packet = 0.0
        self.offset = 0.0; self.running = False; self.thread = None
        self.out = None; self.err = ""
        self.sock = None
    def init_out(self):
        try:
            self.out = VJoyOut() if self.mode == 'vjoy' else KeyboardOut()
            self.err = ""
        except Exception as e:
            self.err = f"{type(e).__name__}: {e}"
            self.out = KeyboardOut() if self.mode == 'vjoy' else None
            if self.out: self.mode = 'keyboard'
            else: raise
    def center(self): self.offset = self.angle
    def _ingest(self, txt):
        txt = txt.strip()
        if txt.startswith('STEER:'):
            try:
                parts = txt.split(':')
                self.angle = float(parts[1]); self.buttons = int(parts[2]) if len(parts) > 2 else 0
                self.last_packet = time.time()
            except Exception:
                pass
    def _udp_loop(self):
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        s.bind(('0.0.0.0', PORT)); s.settimeout(0.2); self.sock = s
        while self.running:
            try:
                data, _ = s.recvfrom(1024); self._ingest(data.decode('utf-8', 'ignore'))
            except socket.timeout:
                pass
            except Exception:
                pass
        try: s.close()
        except Exception: pass
    def _tcp_loop(self):
        # adb reverse is TCP-only: phone connects to 127.0.0.1:42424 on phone -> tunnel -> here
        srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        srv.bind(('127.0.0.1', PORT)); srv.listen(1); srv.settimeout(0.2)
        while self.running:
            try:
                conn, _ = srv.accept()
            except socket.timeout:
                continue
            except Exception:
                continue
            conn.settimeout(0.2)
            buf = b''
            while self.running:
                try:
                    chunk = conn.recv(4096)
                    if not chunk: break
                    buf += chunk
                    while b'\n' in buf:
                        line, buf = buf.split(b'\n', 1)
                        self._ingest(line.decode('utf-8', 'ignore'))
                except socket.timeout:
                    continue
                except Exception:
                    break
            try: conn.close()
            except Exception: pass
        try: srv.close()
        except Exception: pass
    def _recv_loop(self):
        threading.Thread(target=self._udp_loop, daemon=True).start()
        threading.Thread(target=self._tcp_loop, daemon=True).start()
        last_steer_apply = 0.0
        while self.running:
            # apply at ~100 Hz regardless of packet rate; failsafe center after 2 s silence
            now = time.time()
            if now - last_steer_apply >= 0.01 and self.out:
                last_steer_apply = now
                effective = self.angle - self.offset
                if now - self.last_packet > 2.0:
                    effective = 0.0; self.buttons = 0
                if self.mode == 'vjoy':
                    self.out.steer(effective, self.deadzone, self.sens)
                else:
                    self.out.steer(effective, self.deadzone)
                self.out.handbrake(self.buttons & 1)
    def start(self):
        if self.running: return
        self.init_out()
        self.running = True
        self.thread = threading.Thread(target=self._recv_loop, daemon=True)
        self.thread.start()
    def stop(self):
        self.running = False
        if self.thread: self.thread.join(timeout=1)
        if self.out:
            try: self.out.release_all()
            except Exception: pass
        if self.sock:
            try: self.sock.close()
            except Exception: pass

def cli(b: Bridge):
    print(f"ETS2 Gyro Wheel bridge | mode={b.mode} port={PORT} sens={b.sens} deadzone={b.deadzone}")
    if b.err: print("vJoy unavailable, fell back to keyboard:", b.err)
    print("Phone sends to 127.0.0.1:42424 via 'adb reverse tcp:42424 tcp:42424' (or set PC IP in app for Wi-Fi).")
    print("Press ENTER to re-center (or target phone CENTER), Ctrl+C to quit.")
    b.start()
    try:
        while True:
            inp = input()
            if inp.strip() == '':
                b.center(); print(f"centered at phone angle {b.angle:.1f} deg, offset={b.offset:.1f}")
    except (KeyboardInterrupt, EOFError):
        pass
    finally:
        b.stop(); print("stopped, keys/axis released")

def gui(b: Bridge):
    import tkinter as tk
    root = tk.Tk(); root.title("ETS2 Gyro Wheel Bridge"); root.geometry("440x340")
    mode_var = tk.StringVar(value=b.mode)
    sens_var = tk.DoubleVar(value=b.sens); dz_var = tk.DoubleVar(value=b.deadzone)
    status = tk.StringVar(value="stopped")
    tk.Label(root, text="ETS2 Gyro Wheel").pack(pady=6)
    tk.Label(root, textvariable=status).pack()
    f = tk.Frame(root); f.pack(pady=4)
    tk.Label(f, text="Mode:").grid(row=0, column=0)
    tk.Radiobutton(f, text="vJoy (analog, needs driver)", variable=mode_var, value='vjoy').grid(row=0, column=1, sticky='w')
    tk.Radiobutton(f, text="Keyboard A/D", variable=mode_var, value='keyboard').grid(row=0, column=2, sticky='w')
    tk.Label(root, text="Sensitivity (vJoy)").pack(); tk.Scale(root, from_=0.3, to=3.0, resolution=0.1, variable=sens_var, orient='horizontal', length=320).pack()
    tk.Label(root, text="Deadzone (deg)").pack(); tk.Scale(root, from_=0, to=12, resolution=0.5, variable=dz_var, orient='horizontal', length=320).pack()
    canvas = tk.Canvas(root, width=380, height=46, bg="#14161A"); canvas.pack(pady=6)
    btns = tk.Frame(root); btns.pack(pady=4)
    def toggle():
        if b.running:
            b.stop(); status.set("stopped"); tgl.config(text="START")
        else:
            b.mode = mode_var.get(); b.sens = sens_var.get(); b.deadzone = dz_var.get()
            b.start(); status.set(f"listening UDP {PORT} mode={b.mode}" + (f" ({b.err})" if b.err else ""))
            tgl.config(text="STOP")
    def center():
        b.sens = sens_var.get(); b.deadzone = dz_var.get(); b.center(); status.set(f"centered offset={b.offset:.1f}")
    tgl = tk.Button(btns, text="START", width=14, command=toggle); tgl.pack(side='left', padx=4)
    tk.Button(btns, text="CENTER", width=14, command=center).pack(side='left', padx=4)
    tk.Label(root, text="adb reverse tcp:42424 tcp:42424  •  hold phone like a wheel").pack(pady=4)
    def tick():
        b.sens = sens_var.get(); b.deadzone = dz_var.get()
        canvas.delete('all')
        canvas.create_rectangle(10, 18, 370, 28, fill="#333333", outline="")
        a = b.angle - b.offset
        frac = max(-1, min(1, a / 90.0))
        x = 190 + frac * 170
        canvas.create_line(190, 10, 190, 36, fill="#888888")
        canvas.create_oval(x-8, 15, x+8, 31, fill="#7CFC9A", outline="")
        canvas.create_text(190, 42, text=f"{a:+.1f} deg", fill="#7CFC9A")
        root.after(50, tick)
    tick(); root.mainloop(); b.stop()

if __name__ == '__main__':
    ap = argparse.ArgumentParser()
    ap.add_argument('--cli', action='store_true')
    ap.add_argument('--mode', choices=['vjoy', 'keyboard'], default='keyboard')
    ap.add_argument('--sens', type=float, default=1.2)
    ap.add_argument('--deadzone', type=float, default=3.0)
    args = ap.parse_args()
    b = Bridge(args.mode, args.sens, args.deadzone)
    try:
        gui(b) if not args.cli else cli(b)
    except KeyboardInterrupt:
        b.stop()
